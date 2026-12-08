package cn.enclavekb.enclave.dicts

import android.content.Context
import android.util.Log
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 整句模型下载（iOS `App/GrammarDownloader.swift` 的安卓版）：
 * 下到 filesDir/rime/grammar.part（断点续传：Range 请求接着下），下完校验文件头（中国大陆线路再校验 sha256），
 * 放进 Rime 用户目录 wanxiang-lts-zh-hans.gram，重新部署。暂停就是停掉下载，已下的部分留着。
 */
object GrammarDownloader {
    enum class Failure { NETWORK, CORRUPT }

    data class State(
        val installed: Boolean = false,
        val enabled: Boolean = true,
        val line: GrammarModel.Line = GrammarModel.Line.GLOBAL,
        val downloading: Boolean = false,
        /** 已下 / 总共（字节）；没开始过是 null。 */
        val received: Long = 0,
        val expected: Long = 0,
        val failure: Failure? = null,
        val downloadedVersion: String? = null,
        val downloadedAt: Long? = null,
        val installedSize: Long? = null,
    ) {
        val fraction: Float get() = if (expected > 0) (received.toFloat() / expected).coerceIn(0f, 1f) else 0f
        val paused: Boolean get() = !downloading && received > 0 && !installed
    }

    private const val TAG = "EnclaveGrammar"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private lateinit var app: Context
    private var job: Job? = null

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val prefs = Prefs.snapshot
        val line = GrammarModel.Line.of(prefs[PrefKeys.grammarLine]) ?: GrammarModel.Line.default(isMainland())
        _state.value = State(
            installed = isValid(file()),
            enabled = Prefs.bool(PrefKeys.grammarEnabled),
            line = line,
            received = partial().length(),
            expected = GrammarModel.APPROXIMATE_SIZE,
            downloadedVersion = prefs[PrefKeys.grammarDownloadedVersion],
            downloadedAt = prefs[PrefKeys.grammarDownloadedAt],
            installedSize = file().takeIf { it.isFile }?.length(),
        )
    }

    /** 没有商店地区可看：按手机的地区判断是不是中国大陆（只决定默认线路，用户可以换）。 */
    fun isMainland(): Boolean = Locale.getDefault().country.equals("CN", ignoreCase = true)

    fun file(context: Context = app) = File(context.filesDir, "rime/user/${GrammarModel.FILE_NAME}")
    private fun partial() = File(app.filesDir, "rime/grammar.part")

    /** 已下载并且开着：部署时用上。 */
    val inUse: Boolean get() = _state.value.installed && _state.value.enabled

    fun isValid(f: File): Boolean = f.isFile && runCatching {
        f.inputStream().use { input -> ByteArray(GrammarModel.header.size).also { input.read(it) }.contentEquals(GrammarModel.header) }
    }.getOrDefault(false)

    fun setEnabled(on: Boolean) {
        _state.update { it.copy(enabled = on) }
        Prefs.setBool(PrefKeys.grammarEnabled, on)
        ExtDictStore.redeploySoon()
    }

    fun setLine(line: GrammarModel.Line) {
        if (line == _state.value.line) return
        // 换线路：已下的一半作废（两条线路的文件不一定一样）。
        pause()
        partial().delete()
        _state.update { it.copy(line = line, received = 0, failure = null) }
        Prefs.launchEdit { it[PrefKeys.grammarLine] = line.raw }
    }

    fun download() {
        if (job?.isActive == true) return
        // 没同意隐私政策前不联网（05）。
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.allowsDictDownload()) return
        _state.update { it.copy(downloading = true, failure = null) }
        job = scope.launch {
            val line = _state.value.line
            val grammar = ExtDictStore.state.value.catalog.grammar
            val url = grammar?.urls?.get(line.raw) ?: line.defaultUrl
            val result = runCatching { fetch(url, grammar?.size) }
            if (result.exceptionOrNull() is CancellationException) return@launch
            if (result.isFailure) {
                Log.w(TAG, "download: ${result.exceptionOrNull()?.javaClass?.simpleName}")
                _state.update { it.copy(downloading = false, failure = Failure.NETWORK) }
                return@launch
            }
            finish(line, grammar)
        }
    }

    fun pause() {
        job?.cancel()
        job = null
        _state.update { it.copy(downloading = false) }
    }

    fun delete() {
        pause()
        partial().delete()
        file().delete()
        Prefs.launchEdit {
            it.remove(PrefKeys.grammarDownloadedVersion); it.remove(PrefKeys.grammarDownloadedAt); it.remove(PrefKeys.grammarDownloadedLine)
        }
        _state.update { it.copy(installed = false, received = 0, downloadedVersion = null, downloadedAt = null, installedSize = null) }
        ExtDictStore.redeploySoon()
    }

    private suspend fun fetch(url: String, size: Long?) {
        val part = partial()
        part.parentFile?.mkdirs()
        var offset = part.length()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
        }
        val code = conn.responseCode
        if (code == 416) return // 已经下完了
        if (code !in 200..299) throw java.io.IOException("HTTP $code")
        if (code == 200 && offset > 0) { part.delete(); offset = 0 } // 服务器不支持续传：从头下
        val total = if (code == 206) offset + conn.contentLengthLong else conn.contentLengthLong.takeIf { it > 0 } ?: size ?: GrammarModel.APPROXIMATE_SIZE
        _state.update { it.copy(expected = total, received = offset) }
        conn.inputStream.use { input ->
            FileOutputStream(part, true).use { out ->
                val buffer = ByteArray(256 * 1024)
                var done = offset
                var shown = 0L
                while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (done - shown > 1_000_000) { shown = done; _state.update { it.copy(received = done) } }
                }
                _state.update { it.copy(received = done) }
            }
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
    }

    private fun finish(line: GrammarModel.Line, grammar: ExtDictCatalog.Grammar?) {
        val part = partial()
        val shaOk = !line.verifiesSha || grammar?.sha256.isNullOrEmpty() || sha256(part) == grammar?.sha256?.lowercase()
        if (!isValid(part) || !shaOk) {
            part.delete()
            _state.update { it.copy(downloading = false, received = 0, failure = Failure.CORRUPT) }
            return
        }
        val target = file()
        target.parentFile?.mkdirs()
        target.delete()
        if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
        val now = System.currentTimeMillis()
        Prefs.launchEdit {
            it[PrefKeys.grammarDownloadedLine] = line.raw
            it[PrefKeys.grammarDownloadedAt] = now
            grammar?.version?.let { v -> it[PrefKeys.grammarDownloadedVersion] = v }
        }
        _state.update {
            it.copy(installed = true, downloading = false, received = 0, downloadedAt = now, downloadedVersion = grammar?.version, installedSize = target.length())
        }
        ExtDictStore.redeploySoon()
    }

    private fun sha256(f: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

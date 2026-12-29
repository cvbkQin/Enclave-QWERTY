package cn.enclavekb.enclave.dicts

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 整句模型下载（iOS `App/GrammarDownloader.swift` 的安卓版）：
 * 下到 filesDir/rime/grammar.part（断点续传：Range 请求接着下），下完校验文件头（中国大陆线路再校验 sha256），
 * 放进 Rime 用户目录 wanxiang-lts-zh-hans.gram，开关开着就重新部署。暂停就是停掉下载，已下的部分留着。
 *
 * 从头下的那一刻记下清单里的 sha256、版本、下载地址（[GrammarStart]，存进设置），继续下载沿用这个地址，
 * 下完拿记下的和现在清单里的都比（iOS GrammarProgress，iOS bug #52：下到一半清单换了版本，不再判成不完整）。
 * 续传带 If-Range：暂停期间服务器上的文件换了，服务器给整个新文件，不会拼出半新半旧的文件。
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
        val verifying: Boolean = false,
        val knownTotal: Boolean = false,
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

    /** 这次下载开始时记下的（内存里这份为准；写进设置时读当时的值，几次写谁先谁后都写成最新的）。 */
    @Volatile private var start = GrammarStart()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val prefs = Prefs.snapshot
        val line = GrammarModel.Line.of(prefs[PrefKeys.grammarLine]) ?: GrammarModel.Line.default(isMainland())
        start = GrammarStart(
            sha256 = prefs[PrefKeys.grammarStartSha],
            version = prefs[PrefKeys.grammarStartVersion],
            url = prefs[PrefKeys.grammarStartUrl],
            validator = prefs[PrefKeys.grammarStartValidator],
            total = prefs[PrefKeys.grammarStartTotal],
        )
        _state.value = State(
            installed = isValid(file()),
            enabled = Prefs.bool(PrefKeys.grammarEnabled),
            line = line,
            received = partial().length(),
            expected = start.total ?: GrammarModel.APPROXIMATE_SIZE,
            knownTotal = (start.total ?: 0L) > 0,
            downloadedVersion = prefs[PrefKeys.grammarDownloadedVersion],
            downloadedAt = prefs[PrefKeys.grammarDownloadedAt],
            installedSize = file().takeIf { it.isFile }?.length(),
        )
    }

    /** 没有商店地区可看：按手机的地区判断是不是中国大陆（只决定默认线路，用户可以换）。和问答联网的默认档共用 [cn.enclavekb.enclave.Region]。 */
    fun isMainland(): Boolean = cn.enclavekb.enclave.Region.isMainland

    fun file(context: Context = app) = File(context.filesDir, "rime/user/${GrammarModel.FILE_NAME}")
    private fun partial() = File(app.filesDir, "rime/grammar.part")

    /** 已下载并且开着：部署时用上。 */
    val inUse: Boolean get() = _state.value.installed && _state.value.enabled

    fun isValid(f: File): Boolean = f.isFile && runCatching {
        f.inputStream().use { input -> ByteArray(GrammarModel.header.size).also { input.read(it) }.contentEquals(GrammarModel.header) }
    }.getOrDefault(false)

    private fun setStart(value: GrammarStart) {
        start = value
        Prefs.launchEdit {
            val s = start
            fun put(key: Preferences.Key<String>, v: String?) { if (v == null) it.remove(key) else it[key] = v }
            put(PrefKeys.grammarStartSha, s.sha256)
            put(PrefKeys.grammarStartVersion, s.version)
            put(PrefKeys.grammarStartUrl, s.url)
            put(PrefKeys.grammarStartValidator, s.validator)
            if (s.total == null) it.remove(PrefKeys.grammarStartTotal) else it[PrefKeys.grammarStartTotal] = s.total
        }
    }

    /** 清单里这条线路的地址，没有用默认的（iOS url(for:)）。 */
    private fun urlFor(line: GrammarModel.Line, grammar: ExtDictCatalog.Grammar?) = grammar?.urls?.get(line.raw) ?: line.defaultUrl

    fun setEnabled(on: Boolean) {
        if (_state.value.verifying || cn.enclavekb.enclave.rime.RimeDeployer.isRunning) return
        _state.update { it.copy(enabled = on) }
        Prefs.setBool(PrefKeys.grammarEnabled, on)
        ExtDictStore.redeploySoon()
    }

    fun setLine(line: GrammarModel.Line) {
        if (line == _state.value.line || _state.value.verifying) return
        // 换线路：已下的一半作废（两条线路的文件不一定一样）。
        pause()
        partial().delete()
        setStart(GrammarStart())
        _state.update { it.copy(line = line, received = 0, failure = null) }
        Prefs.launchEdit { it[PrefKeys.grammarLine] = line.raw }
    }

    fun download() {
        if (job?.isActive == true || _state.value.verifying) return
        if (_state.value.installed && cn.enclavekb.enclave.rime.RimeDeployer.isRunning) return
        // 没同意隐私政策前不联网（05）。
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.allowsDictDownload()) return
        _state.update { it.copy(downloading = true, failure = null) }
        job = scope.launch {
            val line = _state.value.line
            val attempt = suspend { runCatching { prepare(line); fetch(ExtDictStore.state.value.catalog.grammar?.size) } }
            var result = attempt()
            val status = (result.exceptionOrNull() as? HttpStatus)?.code
            if (status != null && status in 400..499) {
                // 地址失效（多半是清单旧了，记着的地址对应的文件已经从服务器上清掉）：已下的作废，下次从头下（iOS 回的不是 200 / 206 时
                // 丢掉续传数据）。大陆线路 404 马上拉清单、按新地址从头再试一次，还是不行才报失败（iOS PR #152 复审 6）。
                partial().delete()
                setStart(GrammarStart())
                _state.update { it.copy(received = 0) }
                if (status == 404 && line.verifiesSha) result = attempt()
            }
            if (result.exceptionOrNull() is CancellationException) return@launch
            if (result.isFailure) {
                Log.w(TAG, "download: ${result.exceptionOrNull()?.javaClass?.simpleName}")
                _state.update { it.copy(downloading = false, failure = Failure.NETWORK) }
                return@launch
            }
            _state.update { it.copy(verifying = true) }
            try {
                finish(line)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(failure = Failure.CORRUPT) }
            } finally {
                _state.update { it.copy(verifying = false, downloading = false) }
            }
        }
    }

    fun pause() {
        job?.cancel()
        job = null
        _state.update { it.copy(downloading = false) }
    }

    fun delete() {
        if (_state.value.verifying || cn.enclavekb.enclave.rime.RimeDeployer.isRunning) return
        pause()
        partial().delete()
        file().delete()
        setStart(GrammarStart())
        Prefs.launchEdit {
            it.remove(PrefKeys.grammarDownloadedVersion); it.remove(PrefKeys.grammarDownloadedAt); it.remove(PrefKeys.grammarDownloadedLine)
        }
        _state.update { it.copy(installed = false, received = 0, downloadedVersion = null, downloadedAt = null, installedSize = null) }
        ExtDictStore.redeploySoon()
    }

    /**
     * 下之前记下这次的清单（iOS start / launchFresh）：
     * - 从头下：大陆线路先拉一次清单（清单旧了，记着的地址对应的文件可能已经从服务器上清掉，iOS PR #152 复审 6；
     *   GitHub 线路不连我们的服务器，不拉），再记下这一刻清单里的 sha256、版本、地址。
     * - 继续下：沿用记下的；这版以前下了一半的没记过，从这次继续起记现在清单里的（iOS PR #153 复核小问题 4）。
     */
    private suspend fun prepare(line: GrammarModel.Line) {
        if (partial().length() > 0) {
            val grammar = ExtDictStore.state.value.catalog.grammar
            val recorded = start.recordingIfMissing(grammar?.sha256?.ifEmpty { null }, grammar?.version)
            setStart(if (recorded.url == null) recorded.copy(url = urlFor(line, grammar)) else recorded)
            return
        }
        // 这次从头下：进度先清成 0，拉清单那几秒里不显示旧的。
        _state.update { it.copy(received = 0) }
        if (line.verifiesSha) {
            // 拉清单不跟着暂停取消：取消在半路会让词库页一直转圈（catalogLoading 留在 true）。拉完再看是不是已经暂停了。
            withContext(NonCancellable) { ExtDictStore.refreshCatalog() }
            currentCoroutineContext().ensureActive()
        }
        val grammar = ExtDictStore.state.value.catalog.grammar
        setStart(GrammarStart(sha256 = grammar?.sha256?.ifEmpty { null }, version = grammar?.version, url = urlFor(line, grammar)))
    }

    /**
     * 下到 grammar.part。续传带 Range 和 If-Range（[GrammarStart.resumeHeaders]），按服务器回的：
     * - 206 而且总长和第一次的一样：接着写。
     * - 200：从头给的整个文件（服务器不支持续传，或者 If-Range 对不上、文件换了）：丢掉已下的，从头写，记下新文件的 ETag 和总长。
     * - 206 但总长变了、416 但已下的和总长对不上：服务器上的文件换了又没认 If-Range：丢掉已下的，再从头请求一次。
     * - 416 而且已下的就是整个文件：已经下完了。
     */
    private suspend fun fetch(size: Long?) {
        val part = partial()
        part.parentFile?.mkdirs()
        repeat(2) {
            val offset = part.length()
            val s = start
            val url = s.url ?: throw java.io.IOException("no url")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                if (offset > 0) GrammarStart.resumeHeaders(offset, s.validator).forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                val code = conn.responseCode
                when {
                    code == 206 && offset > 0 && GrammarStart.sameFile(s.total, conn.getHeaderField("Content-Range")) -> {
                        receive(conn, part, offset, s.total ?: (offset + conn.contentLengthLong))
                        return
                    }
                    code == 416 && offset > 0 && (s.total == null || s.total == offset) -> return
                    code == 200 -> {
                        part.delete()
                        val total = conn.contentLengthLong.takeIf { it > 0 }
                        setStart(start.copy(validator = GrammarStart.validatorOf(conn.getHeaderField("ETag"), conn.getHeaderField("Last-Modified")), total = total))
                        receive(conn, part, 0, total ?: size ?: GrammarModel.APPROXIMATE_SIZE)
                        return
                    }
                    code == 206 || code == 416 -> {
                        Log.w(TAG, "fetch: file changed on server ($code), restarting")
                        part.delete()
                        setStart(start.copy(validator = null, total = null))
                    }
                    else -> throw HttpStatus(code)
                }
            } finally {
                conn.disconnect()
            }
        }
        throw java.io.IOException("restart failed")
    }

    private class HttpStatus(val code: Int) : java.io.IOException("HTTP $code")

    private suspend fun receive(conn: HttpURLConnection, part: File, offset: Long, total: Long) {
        _state.update { it.copy(expected = total, received = offset, knownTotal = (start.total ?: 0L) > 0) }
        conn.inputStream.use { input ->
            FileOutputStream(part, offset > 0).use { out ->
                val buffer = ByteArray(256 * 1024)
                var done = offset
                var shown = 0L
                while (currentCoroutineContext().isActive) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (done - shown > 1_000_000) { shown = done; _state.update { it.copy(received = done) } }
                }
                _state.update { it.copy(received = done) }
            }
        }
        currentCoroutineContext().ensureActive()
    }

    /**
     * 下完校验（iOS finish / install）：文件头对得上，大陆线路再比 sha256，开始时记下的和现在清单里的对上哪个都收下，
     * 记对上的那个版本（[GrammarStart.verdict]）。开关关着：放好就算装完，不部署。
     */
    private suspend fun finish(line: GrammarModel.Line) {
        val part = partial()
        val grammar = ExtDictStore.state.value.catalog.grammar
        val currentSha = grammar?.sha256?.ifEmpty { null }
        val check = start
        val valid = isValid(part)
        val fileSha = if (valid && check.needsFileSha(line.verifiesSha, currentSha)) sha256(part) else null
        val verdict = check.verdict(line.verifiesSha, fileSha, currentSha, grammar?.version)
        if (!valid || !verdict.ok) {
            part.delete()
            setStart(GrammarStart())
            _state.update { it.copy(downloading = false, received = 0, failure = Failure.CORRUPT) }
            return
        }
        currentCoroutineContext().ensureActive()
        val target = file()
        val now = System.currentTimeMillis()
        // 已下载的模型可与基础部署并行校验。只在短暂换入时互斥，失败不预删旧文件。
        cn.enclavekb.enclave.Deploy.deployer.exclusive {
            currentCoroutineContext().ensureActive()
            target.parentFile?.mkdirs()
            java.nio.file.Files.move(part.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            _state.update {
                it.copy(installed = true, received = 0, downloadedAt = now, downloadedVersion = verdict.version, installedSize = target.length())
            }
        }
        setStart(GrammarStart())
        Prefs.launchEdit {
            it[PrefKeys.grammarDownloadedLine] = line.raw
            it[PrefKeys.grammarDownloadedAt] = now
            if (verdict.version == null) it.remove(PrefKeys.grammarDownloadedVersion) else it[PrefKeys.grammarDownloadedVersion] = verdict.version
        }
        if (_state.value.enabled) ExtDictStore.redeploySoon()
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

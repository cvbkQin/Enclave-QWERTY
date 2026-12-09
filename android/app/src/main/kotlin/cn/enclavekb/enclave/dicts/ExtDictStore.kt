package cn.enclavekb.enclave.dicts

import android.content.Context
import android.util.Log
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 扩展词库（iOS `App/ExtDicts.swift`）：内置（随 App 带，assets/ext_dicts/，默认打开）、从在线词库下载、从文件导入三种。
 * 下载和导入的放 filesDir/rime/ext_dicts/；内置词库的服务器新版放 ext_dicts/builtin/。
 * 部署时把打开的词库去重、拷进共享副本、加进 import_tables（见 RimeDeployer）；装、删、开关都重新部署。
 */
object ExtDictStore {
    enum class Kind { BUILTIN, DOWNLOADED, IMPORTED }

    /** 下载和导入的记录（内置的只记关掉和删掉了哪些）。 */
    data class Installed(
        val id: String,
        val kind: Kind,
        val name: String,
        val entries: Int,
        val size: Long,
        val version: String,
        val license: License?,
        val fileName: String?,
        val addedAt: Long,
        val sha256: String?,
    )

    /** 内置词库：id、版本、词条数读 assets/ext_dicts/builtin.json（scripts/build-ext-dicts.py 生成，和 iOS 同一份）。 */
    data class Builtin(val id: String, val entries: Int, val version: String, val size: Long, val sha256: String?)

    /** 一个要接进部署的词库：id、写进版本号的版本、读文本的办法。 */
    class Active(val id: String, val version: String, val read: () -> String)

    data class State(
        val installed: List<Installed> = emptyList(),
        val builtins: List<Builtin> = emptyList(),
        val off: Set<String> = emptySet(),
        val removedBuiltins: Set<String> = emptySet(),
        val builtinServer: Map<String, Installed> = emptyMap(),
        val catalog: ExtDictCatalog = ExtDictCatalog.fallback,
        val catalogLoading: Boolean = false,
        /** id → 已下载的字节比例（0–1）。 */
        val downloads: Map<String, Float> = emptyMap(),
        val error: String? = null,
    ) {
        fun isOn(id: String) = id !in off
        fun builtinVisible(id: String) = id !in removedBuiltins
        fun isDownloaded(id: String) = installed.any { it.id == id }
        fun update(item: ExtDictCatalog.Item): Boolean {
            val local = installed.firstOrNull { it.id == item.id && it.kind == Kind.DOWNLOADED } ?: return false
            return DictUpdatePolicy.isNewer(item.sha256, item.version, local.sha256, local.version)
        }
        val activeCount: Int
            get() = installed.count { it.id !in off } + builtins.count { it.id !in off && it.id !in removedBuiltins }
        val activeEntries: Int
            get() = installed.filter { it.id !in off }.sumOf { it.entries } +
                builtins.filter { it.id !in off && it.id !in removedBuiltins }.sumOf { builtinServer[it.id]?.entries ?: it.entries }
    }

    const val ASSET_DIR = "ext_dicts"
    private const val TAG = "EnclaveExtDicts"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private lateinit var app: Context
    private val jobs = HashMap<String, Job>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val prefs = Prefs.snapshot
        _state.value = State(
            installed = decodeInstalled(prefs[PrefKeys.extDictsInstalled]),
            builtins = loadBuiltins(),
            off = prefs[PrefKeys.extDictsOff].orEmpty(),
            removedBuiltins = prefs[PrefKeys.extDictsRemovedBuiltins].orEmpty(),
            builtinServer = decodeInstalled(prefs[PrefKeys.extDictsBuiltinServer]).associateBy { it.id },
            catalog = prefs[PrefKeys.extDictsCatalog]?.let(ExtDictCatalog::parse) ?: ExtDictCatalog.fallback,
        )
    }

    fun folder(context: Context = app) = File(context.filesDir, "rime/ext_dicts")

    private fun file(id: String) = File(folder(), "ext_$id.dict.yaml")
    private fun builtinServerFile(id: String) = File(folder(), "builtin/ext_$id.dict.yaml")

    // MARK: 部署用

    /** 打开着、文件在的词库（内置的用比 App 自带新的服务器那份）。 */
    fun active(): List<Active> {
        if (!::app.isInitialized) return emptyList()
        val s = _state.value
        val list = ArrayList<Active>()
        for (item in s.installed) {
            if (item.id in s.off) continue
            val f = file(item.id)
            if (f.isFile) list += Active(item.id, item.version + "@" + item.addedAt / 1000) { f.readText() }
        }
        for (b in s.builtins) {
            if (b.id in s.off || b.id in s.removedBuiltins) continue
            val server = s.builtinServer[b.id]
            val serverFile = builtinServerFile(b.id)
            if (server != null && serverFile.isFile && DictUpdatePolicy.usesServerCopy(server.version, b.version)) {
                list += Active(b.id, server.version) { serverFile.readText() }
            } else {
                list += Active(b.id, b.version) { app.assets.open("$ASSET_DIR/ext_${b.id}.dict.yaml").bufferedReader().use { it.readText() } }
            }
        }
        return list
    }

    /** 写进已部署版本号的后缀（iOS ExtDict.versionTag）。 */
    fun versionTag(active: List<Active> = active()): String =
        if (active.isEmpty()) "" else "+ext:" + active.map { "${it.id}@${it.version}" }.sorted().joinToString(",")

    // MARK: 开关、删除

    fun setEnabled(id: String, on: Boolean) {
        val off = if (on) _state.value.off - id else _state.value.off + id
        _state.update { it.copy(off = off) }
        Prefs.launchEdit { it[PrefKeys.extDictsOff] = off }
        redeploySoon()
    }

    fun remove(id: String) {
        val s = _state.value
        if (s.builtins.any { it.id == id }) {
            val removed = s.removedBuiltins + id
            _state.update { it.copy(removedBuiltins = removed) }
            Prefs.launchEdit { it[PrefKeys.extDictsRemovedBuiltins] = removed }
        } else {
            file(id).delete()
            saveInstalled(s.installed.filter { it.id != id })
        }
        redeploySoon()
    }

    fun restoreBuiltin(id: String) {
        val removed = _state.value.removedBuiltins - id
        _state.update { it.copy(removedBuiltins = removed) }
        Prefs.launchEdit { it[PrefKeys.extDictsRemovedBuiltins] = removed }
        redeploySoon()
    }

    fun rename(id: String, name: String) {
        saveInstalled(_state.value.installed.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it })
    }

    private fun saveInstalled(list: List<Installed>) {
        _state.update { it.copy(installed = list) }
        val text = encodeInstalled(list)
        Prefs.launchEdit { it[PrefKeys.extDictsInstalled] = text }
    }

    // MARK: 清单

    suspend fun refreshCatalog(): Boolean {
        _state.update { it.copy(catalogLoading = true) }
        val fresh = withContext(Dispatchers.IO) { fetchCatalog() }
        _state.update { it.copy(catalogLoading = false, catalog = fresh ?: it.catalog) }
        return fresh != null
    }

    /** 带上次的 ETag，没变时用缓存的那份。请求里只有地址和默认的头，不带设备、用户编号（05 合规条件 4）。 */
    private suspend fun fetchCatalog(): ExtDictCatalog? {
        val prefs = Prefs.snapshot
        // 没同意隐私政策前不联网（05：检测工具会在不同意的状态下把每一页点一遍），用上次的缓存。
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs)) return null
        return try {
            val conn = (URL(ExtDictCatalog.CATALOG_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                useCaches = false
                val etag = prefs[PrefKeys.extDictsCatalogETag]
                if (etag != null && prefs[PrefKeys.extDictsCatalog] != null) setRequestProperty("If-None-Match", etag)
            }
            when (conn.responseCode) {
                304 -> prefs[PrefKeys.extDictsCatalog]?.let(ExtDictCatalog::parse)
                200 -> {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    val catalog = ExtDictCatalog.parse(text) ?: return null
                    val etag = conn.getHeaderField("ETag")
                    Prefs.edit {
                        it[PrefKeys.extDictsCatalog] = text
                        if (etag != null) it[PrefKeys.extDictsCatalogETag] = etag else it.remove(PrefKeys.extDictsCatalogETag)
                    }
                    catalog
                }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "catalog: ${e.javaClass.simpleName}")
            null
        }
    }

    // MARK: 下载

    fun download(item: ExtDictCatalog.Item) {
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.allowsDictDownload()) return
        val url = ExtDictCatalog.resolve(item.url) ?: return
        if (jobs[item.id]?.isActive == true) return
        _state.update { it.copy(downloads = it.downloads + (item.id to 0f), error = null) }
        jobs[item.id] = scope.launch {
            val result = runCatching {
                val data = fetch(url) { done, total -> _state.update { s -> s.copy(downloads = s.downloads + (item.id to done.toFloat() / maxOf(total, item.size, 1))) } }
                install(item, data, keepOff = false)
            }
            _state.update { s -> s.copy(downloads = s.downloads - item.id, error = result.exceptionOrNull()?.let { ERROR_DOWNLOAD }) }
            if (result.isSuccess) redeploySoon()
        }
    }

    fun cancelDownload(id: String) {
        jobs.remove(id)?.cancel()
        _state.update { it.copy(downloads = it.downloads - id) }
    }

    /** 校验 sha256 和词库名，写进 ext_dicts/，更新记录。返回装之前和之后的词条数。 */
    fun install(item: ExtDictCatalog.Item, data: ByteArray, keepOff: Boolean): Pair<Int?, Int> {
        val text = verified(data, item.id, item.sha256)
        val target = file(item.id)
        target.parentFile?.mkdirs()
        writeAtomically(target, data)
        val old = _state.value.installed.firstOrNull { it.id == item.id }
        val entry = Installed(
            item.id, Kind.DOWNLOADED, item.name.zh, ExtDictFormat.entryCount(text), data.size.toLong(), item.version,
            item.license, null, old?.addedAt ?: System.currentTimeMillis(), item.sha256?.lowercase(),
        )
        saveInstalled(_state.value.installed.filter { it.id != item.id } + entry)
        if (!keepOff && item.id in _state.value.off) {
            val off = _state.value.off - item.id
            _state.update { it.copy(off = off) }
            Prefs.launchEdit { it[PrefKeys.extDictsOff] = off }
        }
        return old?.entries to entry.entries
    }

    fun installBuiltin(update: ExtDictCatalog.BuiltinUpdate, data: ByteArray): Pair<Int?, Int> {
        val text = verified(data, update.id, update.sha256)
        val target = builtinServerFile(update.id)
        target.parentFile?.mkdirs()
        writeAtomically(target, data)
        val s = _state.value
        val old = s.builtinServer[update.id]?.entries ?: s.builtins.firstOrNull { it.id == update.id }?.entries
        val entry = Installed(update.id, Kind.BUILTIN, update.id, ExtDictFormat.entryCount(text), data.size.toLong(), update.version, null, null, System.currentTimeMillis(), update.sha256?.lowercase())
        val server = s.builtinServer + (update.id to entry)
        _state.update { it.copy(builtinServer = server) }
        val encoded = encodeInstalled(server.values.toList())
        Prefs.launchEdit { it[PrefKeys.extDictsBuiltinServer] = encoded }
        return old to entry.entries
    }

    class CorruptException : Exception("corrupt")

    /** 清单里有 sha256 就校验；文件里的词库名要对得上。 */
    fun verified(data: ByteArray, id: String, sha256: String?): String {
        if (!sha256.isNullOrEmpty() && sha256Hex(data) != sha256.lowercase()) throw CorruptException()
        val text = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString() }.getOrNull()
        if (text == null || !text.contains("name: ext_$id")) throw CorruptException()
        return text
    }

    // MARK: 导入

    data class ImportDraft(val fileName: String, val scel: Boolean, val size: Long, val name: String, val entries: List<ExtDictFormat.Entry>)

    fun readImport(fileName: String, data: ByteArray): ImportDraft? {
        val parsed = runCatching { ExtDictFormat.parse(data, fileName) }.getOrNull() ?: return null
        var name = fileName
        for (suffix in listOf(".scel", ".dict.yaml", ".yaml", ".txt")) {
            if (name.lowercase().endsWith(suffix)) { name = name.dropLast(suffix.length); break }
        }
        return ImportDraft(fileName, fileName.lowercase().endsWith(".scel"), data.size.toLong(), parsed.title ?: name, parsed.entries)
    }

    fun commitImport(draft: ImportDraft, name: String) {
        val now = System.currentTimeMillis()
        val id = "imp" + now.toString(36)
        val version = java.time.Instant.ofEpochMilli(now).toString()
        val text = ExtDictFormat.rimeText(draft.entries, id, draft.fileName, version)
        val target = file(id)
        target.parentFile?.mkdirs()
        writeAtomically(target, text.toByteArray())
        val entry = Installed(id, Kind.IMPORTED, name.trim().ifEmpty { draft.fileName }, draft.entries.size, text.toByteArray().size.toLong(), version, null, draft.fileName, now, null)
        saveInstalled(_state.value.installed + entry)
        redeploySoon()
    }

    // MARK: 自动更新（iOS DictAutoUpdate 的简化版：App 打开时按 7 天检查一次，下了新版就重新部署）

    fun autoUpdateIfDue() {
        val prefs = Prefs.snapshot
        val agreed = cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs)
        if (!DictUpdatePolicy.isDue(System.currentTimeMillis(), prefs[PrefKeys.dictsLastCheck], prefs[PrefKeys.dictsLastFailure], Prefs.bool(PrefKeys.dictsAutoUpdate), agreed)) return
        scope.launch { checkUpdates() }
    }

    /** 拉清单，下载已装词库和内置词库的新版。返回更新了几个；拉不到清单返回 null。 */
    suspend fun checkUpdates(): Int? {
        val ok = refreshCatalog()
        val now = System.currentTimeMillis()
        if (!ok) {
            Prefs.edit { it[PrefKeys.dictsLastFailure] = now }
            return null
        }
        val s = _state.value
        var updated = 0
        for (item in s.catalog.dicts) {
            if (!s.update(item)) continue
            val url = ExtDictCatalog.resolve(item.url) ?: continue
            runCatching { install(item, fetch(url), keepOff = true) }.onSuccess { updated++ }
        }
        for (u in s.catalog.builtinUpdates) {
            val bundled = s.builtins.firstOrNull { it.id == u.id } ?: continue
            val local = s.builtinServer[u.id]
            val newer = if (local != null) DictUpdatePolicy.isNewer(u.sha256, u.version, local.sha256, local.version)
            else DictUpdatePolicy.usesServerCopy(u.version, bundled.version) && u.sha256?.lowercase() != bundled.sha256?.lowercase()
            if (!newer) continue
            val url = ExtDictCatalog.resolve(u.url) ?: continue
            runCatching { installBuiltin(u, fetch(url)) }.onSuccess { updated++ }
        }
        Prefs.edit { it[PrefKeys.dictsLastCheck] = now }
        if (updated > 0) redeploySoon()
        return updated
    }

    // MARK: 内部

    /** 改完一会儿再部署，连着开关几个只部署一次。 */
    private var deployJob: Job? = null
    var onRedeploy: (suspend () -> Unit)? = null

    fun redeploySoon() {
        deployJob?.cancel()
        deployJob = scope.launch {
            delay(800)
            onRedeploy?.invoke()
        }
    }

    const val ERROR_DOWNLOAD = "download"

    fun fetch(url: String, progress: (Long, Long) -> Unit = { _, _ -> }): ByteArray {
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed()) throw java.io.IOException("privacy not agreed")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        if (conn.responseCode !in 200..299) throw java.io.IOException("HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong
        val out = java.io.ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                // 下到一半撤回了同意、或选了「仅使用基础功能」：马上停，不再连网（iOS stopDownloadsWithoutConsent，bug #56）。
                if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed()) throw java.io.IOException("privacy not agreed")
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                done += n
                progress(done, total)
            }
        }
        return out.toByteArray()
    }

    private fun writeAtomically(target: File, data: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }

    fun sha256Hex(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun loadBuiltins(): List<Builtin> = try {
        val text = app.assets.open("$ASSET_DIR/builtin.json").bufferedReader().use { it.readText() }
        val root = Json.parseToJsonElement(text) as JsonObject
        (root["dicts"] as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            Builtin(
                id, (o["entries"] as? JsonPrimitive)?.intOrNull ?: 0, (o["version"] as? JsonPrimitive)?.contentOrNull ?: "",
                (o["size"] as? JsonPrimitive)?.longOrNull ?: 0, (o["sha256"] as? JsonPrimitive)?.contentOrNull,
            )
        }
    } catch (_: FileNotFoundException) {
        emptyList()
    }

    private fun encodeInstalled(list: List<Installed>): String = Json.encodeToString(
        JsonArray.serializer(),
        JsonArray(
            list.map {
                JsonObject(
                    buildMap {
                        put("id", JsonPrimitive(it.id)); put("kind", JsonPrimitive(it.kind.name.lowercase()))
                        put("name", JsonPrimitive(it.name)); put("entries", JsonPrimitive(it.entries))
                        put("size", JsonPrimitive(it.size)); put("version", JsonPrimitive(it.version))
                        it.license?.let { l -> put("license", JsonPrimitive(l.raw)) }
                        it.fileName?.let { f -> put("fileName", JsonPrimitive(f)) }
                        put("addedAt", JsonPrimitive(it.addedAt))
                        it.sha256?.let { h -> put("sha256", JsonPrimitive(h)) }
                    },
                )
            },
        ),
    )

    private fun decodeInstalled(text: String?): List<Installed> {
        if (text.isNullOrEmpty()) return emptyList()
        val array = runCatching { Json.parseToJsonElement(text) as JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { e ->
            runCatching {
                val o = e as JsonObject
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                Installed(
                    s("id")!!, Kind.valueOf(s("kind")!!.uppercase()), s("name")!!, (o["entries"] as JsonPrimitive).intOrNull ?: 0,
                    (o["size"] as JsonPrimitive).longOrNull ?: 0, s("version") ?: "", License.of(s("license")), s("fileName"),
                    (o["addedAt"] as? JsonPrimitive)?.longOrNull ?: 0, s("sha256"),
                )
            }.getOrNull()
        }
    }
}

package cn.enclavekb.enclave.dicts

import android.content.Context
import android.util.Log
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import kotlinx.coroutines.flow.collect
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
        val batch: BatchStatus? = null,
        val failedDownload: String? = null,
        val error: String? = null,
        /** 自动更新（或手动检查）刚换过的：热门词库页顶上的提示、「刚更新」，离开热门词库页时清掉（iOS DictAutoUpdate.recent）。 */
        val recent: RecentUpdate? = null,
        /** 看过的在线词库；null 是还没看过热门词库页（iOS DictAutoUpdate.seenIDs）。 */
        val seen: Set<String>? = null,
    ) {
        fun queued(id: String) = batch?.queued(id) == true
        fun batchCurrent(id: String) = batch?.let { it.active && it.current == id } == true
        fun remaining(family: String): List<ExtDictCatalog.Item> {
            val busy = downloads.keys + batch?.takeIf { it.active }?.ids.orEmpty()
            return DictionaryBatch.plan(catalog.dicts.filter { it.familyId == family },
                installed.map { it.id }.toSet(), busy, { it.id }) { item ->
                !item.url.isNullOrBlank() && runCatching { ExtDictCatalog.resolve(item.url) }.getOrNull() != null
            }
        }
        fun isOn(id: String) = id !in off
        fun builtinVisible(id: String) = id !in removedBuiltins
        fun isDownloaded(id: String) = installed.any { it.id == id }

        /** 下载只是文件到达，启用中的词库以实际切换后的版本为准。 */
        fun waitingForDeployment(item: Installed, deployed: String?): Boolean {
            if (item.kind != Kind.DOWNLOADED || !isOn(item.id)) return false
            val tag = "${item.id}@${item.version}@${item.addedAt / 1000}"
            return tag !in deployed.orEmpty().substringAfter("+ext:", "").split(',')
        }
        fun update(item: ExtDictCatalog.Item): Boolean {
            val local = installed.firstOrNull { it.id == item.id && it.kind == Kind.DOWNLOADED } ?: return false
            return DictUpdatePolicy.isNewer(item.sha256, item.version, local.sha256, local.version)
        }

        /** 这次自动更新换过（「刚更新」）。 */
        fun justUpdated(id: String) = recent?.items?.any { it.id == id } == true

        /** 服务器新加、在热门词库页还没看过、也没下过（「新」，iOS HotDictsView.fresh）。 */
        fun isFresh(id: String) = seen != null && id !in seen && !isDownloaded(id) && catalog.dicts.any { it.id == id }

        /**
         * 内置词库在服务器上的新版（iOS ExtDictStore.builtinUpdate）：删掉的不管；服务器那份要比 App 自带的新，
         * 又和现在用的那份（服务器副本比自带的新就是它，不然是自带的）不同。
         */
        fun builtinUpdate(id: String): ExtDictCatalog.BuiltinUpdate? {
            val u = catalog.builtinUpdates.firstOrNull { it.id == id } ?: return null
            val bundled = builtins.firstOrNull { it.id == u.id } ?: return null
            if (u.id in removedBuiltins || ExtDictCatalog.resolve(u.url) == null) return null
            if (!DictUpdatePolicy.usesServerCopy(u.version, bundled.version)) return null
            val server = builtinServer[u.id]?.takeIf { DictUpdatePolicy.usesServerCopy(it.version, bundled.version) }
            val newer = if (server != null) DictUpdatePolicy.isNewer(u.sha256, u.version, server.sha256, server.version)
            else DictUpdatePolicy.isNewer(u.sha256, u.version, bundled.sha256, bundled.version)
            return u.takeIf { newer }
        }
        /**
         * 要自动更新的（iOS ExtDictStore.pendingUpdates）：下载过的（关着的也更新文件，保持关着）和内置的。导入的没有服务器版本。
         * 内置的：删掉的不管；服务器那份要比 App 自带的新，又和现在用的那份（服务器副本比自带的新就是它，不然是自带的）不同才下。
         * 原来安卓删掉的内置也下，已有服务器副本时也不比 App 自带的版本，App 升级后自带的更新了还会白下旧的服务器副本。
         */
        fun pendingUpdates(): Pending {
            val dicts = catalog.dicts.filter { update(it) && ExtDictCatalog.resolve(it.url) != null }
            val updates = catalog.builtinUpdates.filter { u -> builtinUpdate(u.id) === u }
            return Pending(dicts, updates)
        }
        val activeCount: Int
            get() = installed.count { it.id !in off } + builtins.count { it.id !in off && it.id !in removedBuiltins }
        val activeEntries: Int
            get() = installed.filter { it.id !in off }.sumOf { it.entries } +
                builtins.filter { it.id !in off && it.id !in removedBuiltins }.sumOf { builtinServer[it.id]?.entries ?: it.entries }
    }

    data class Pending(val dicts: List<ExtDictCatalog.Item>, val builtins: List<ExtDictCatalog.BuiltinUpdate>) {
        val count: Int get() = dicts.size + builtins.size
    }

    /** 「上次检查」一行的样子（iOS DictAutoUpdate.Status，DU2 ⑤）：自动的、手动的都在这里，进页面就看得到。 */
    sealed interface UpdateStatus {
        data object Idle : UpdateStatus
        data object Checking : UpdateStatus
        /** 刚查过、没有新版：绿勾「刚刚 · 已是最新」，3 秒后回到 Idle。 */
        data object UpToDate : UpdateStatus
        /** 「发现 N 个更新，正在下载」，done 是下完了几个。 */
        data class Downloading(val count: Int, val done: Int) : UpdateStatus
        /** 「没连上服务器 / 明天再自动试」+「重试」。 */
        data object Failed : UpdateStatus
    }

    const val ASSET_DIR = "ext_dicts"
    private const val TAG = "EnclaveExtDicts"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private lateinit var app: Context
    private val jobs = HashMap<String, Job>()
    private val _updateStatus = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val updateStatus: StateFlow<UpdateStatus> = _updateStatus.asStateFlow()
    /** 同一时间只查一次（iOS SingleRun，bug #50）：原来自动的和手动「检查更新」会同时跑，下同一个词库、写同一个临时文件。 */
    private val runs = SingleRun<DictUpdatePolicy.Outcome>(scope)
    private var resetStatus: Job? = null

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        scope.launch {
            Prefs.data.collect { current ->
                synchronized(this@ExtDictStore) {
                    if (current === Prefs.snapshot && activeBatch != null &&
                        (!PrivacyConsent.isAgreed(current) || PrivacyConsent.agreedAt(current) != batchPolicy)) cancelBatch()
                }
            }
        }
        val prefs = Prefs.snapshot
        _state.value = State(
            installed = decodeInstalled(prefs[PrefKeys.extDictsInstalled]),
            builtins = loadBuiltins(),
            off = prefs[PrefKeys.extDictsOff].orEmpty(),
            removedBuiltins = prefs[PrefKeys.extDictsRemovedBuiltins].orEmpty(),
            builtinServer = decodeInstalled(prefs[PrefKeys.extDictsBuiltinServer]).associateBy { it.id },
            catalog = prefs[PrefKeys.extDictsCatalog]?.let(ExtDictCatalog::parse) ?: ExtDictCatalog.fallback,
            recent = RecentUpdate.decode(prefs[PrefKeys.dictsRecentUpdate]),
            seen = prefs[PrefKeys.dictsSeenCatalog],
        )
    }

    /**
     * 只给 debug 截图用（02 词库更新标签 HD1–HD3）：只在内存里放一条「自动更新了…」（常用组前两个内置 + 一个下载的），
     * 一个装着但有新版的（「已下载」「有更新」），两个常用组的和一个游戏的标「新」；不写进设置，截图脚本每张都重开 App。
     */
    fun seedDemoUpdates() {
        _state.update { s ->
            val now = System.currentTimeMillis()
            val builtins = s.builtins.filter { s.builtinVisible(it.id) && DictSection.ofBuiltin(it.id) == DictSection.COMMON }.take(2)
            val common = s.catalog.dicts.filter { it.section == DictSection.COMMON && it.familyId == null && !it.url.isNullOrEmpty() && !s.isDownloaded(it.id) }
            val updated = common.getOrNull(0)
            val stale = common.getOrNull(1)
            val fake = listOfNotNull(
                updated?.let { Installed(it.id, Kind.DOWNLOADED, it.name.zh, it.entries, it.size, it.version, it.license, null, now, it.sha256?.lowercase()) },
                stale?.let { Installed(it.id, Kind.DOWNLOADED, it.name.zh, it.entries, it.size, "2026-01-01", it.license, null, now, "demo") },
            )
            val items = builtins.mapIndexed { i, b -> RecentUpdate.Item(b.id, b.id, b.version, if (i == 0) 120 else 86, builtin = true) } +
                listOfNotNull(updated?.let { RecentUpdate.Item(it.id, it.name.zh, it.version, 1203, builtin = false) })
            val unseen = common.drop(2).take(2).map { it.id } + s.catalog.dicts.filter { it.familyId == "game" }.take(1).map { it.id }
            s.copy(
                installed = s.installed + fake,
                recent = RecentUpdate(now, items).takeIf { items.isNotEmpty() },
                seen = s.catalog.dicts.map { it.id }.toSet() - unseen.toSet(),
            )
        }
    }

    /**
     * 离开热门词库页（iOS DictAutoUpdate.pageLeft）：去掉顶上的提示和「刚更新」，把清单里的在线词库都记成看过（「新」去掉）。
     * 点进游戏词库这些二级页再回来不算离开。
     */
    fun pageLeft() {
        val seen = (_state.value.seen ?: emptySet()) + _state.value.catalog.dicts.map { it.id }
        _state.update { it.copy(recent = null, seen = seen) }
        Prefs.launchEdit {
            it.remove(PrefKeys.dictsRecentUpdate)
            it[PrefKeys.dictsSeenCatalog] = seen
        }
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
        clearOff(id)
        redeploySoon()
    }

    /** 恢复删掉的内置词库：恢复后是打开的（照 iOS ExtDictStore.restore，原来删之前关着的话恢复后还关着）。 */
    fun restoreBuiltin(id: String) {
        val removed = _state.value.removedBuiltins - id
        _state.update { it.copy(removedBuiltins = removed) }
        Prefs.launchEdit { it[PrefKeys.extDictsRemovedBuiltins] = removed }
        clearOff(id)
        redeploySoon()
    }

    /** 删掉、恢复时去掉「关着」的记录（照 iOS）。 */
    private fun clearOff(id: String) {
        if (id !in _state.value.off) return
        val off = _state.value.off - id
        _state.update { it.copy(off = off) }
        Prefs.launchEdit { it[PrefKeys.extDictsOff] = off }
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

    private fun canRefreshCatalog(onPageOpen: Boolean): Boolean {
        val prefs = Prefs.snapshot
        return DictUpdatePolicy.allowsCatalogRefresh(
            privacyAgreed = cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs),
            autoUpdate = prefs[PrefKeys.dictsAutoUpdate.key] ?: PrefKeys.dictsAutoUpdate.default,
            onPageOpen = onPageOpen,
        )
    }

    suspend fun refreshCatalog(onPageOpen: Boolean = false): Boolean {
        if (!canRefreshCatalog(onPageOpen)) return false
        _state.update { it.copy(catalogLoading = true) }
        val fresh = withContext(Dispatchers.IO) { fetchCatalog(onPageOpen) }
        _state.update { it.copy(catalogLoading = false, catalog = fresh ?: it.catalog) }
        return fresh != null
    }

    /** 带上次的 ETag，没变时用缓存的那份。请求里只有地址和默认的头，不带设备、用户编号（05 合规条件 4）。 */
    private suspend fun fetchCatalog(onPageOpen: Boolean): ExtDictCatalog? {
        // 切换到 IO 线程后再核对，排队期间关掉自动更新或撤回同意就继续用缓存。
        if (!canRefreshCatalog(onPageOpen)) return null
        val prefs = Prefs.snapshot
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

    @Volatile private var activeBatch: DictionaryBatch<ExtDictCatalog.Item>? = null
    private var batchPolicy: Long? = null

    @Synchronized
    fun downloadRemaining(family: String) {
        if (activeBatch != null || !PrivacyConsent.allowsDictDownload()) return
        val policy = PrivacyConsent.agreedAt() ?: return
        val items = state.value.remaining(family)
        if (items.size < 2) return
        val task = DictionaryBatch(items)
        val first = BatchStatus(family, items.map { it.id })
        activeBatch = task
        batchPolicy = policy
        _state.update { it.copy(batch = first, error = null, failedDownload = null) }
        scope.launch {
            val result = task.run({
                activeBatch === task && PrivacyConsent.isAgreed() && PrivacyConsent.agreedAt() == policy
            }) { item, index, valid ->
                if (state.value.isDownloaded(item.id)) return@run
                _state.update { s -> if (!valid()) s else s.copy(batch = first.copy(index = index),
                    downloads = (s.downloads - first.ids.toSet()) + (item.id to 0f)) }
                check(state.value.catalog.dicts.any { it == item })
                val url = checkNotNull(ExtDictCatalog.resolve(item.url))
                val bytes = fetch(url, valid) { done, total ->
                    _state.update { s -> if (!valid()) s else s.copy(downloads = s.downloads +
                        (item.id to (done.toFloat() / maxOf(total, item.size, 1)).coerceIn(0f, 1f))) }
                }
                check(valid())
                install(item, bytes, keepOff = false, valid = valid)
                redeploySoon()
            }
            finishBatch(task, result)
        }
    }

    @Synchronized
    private fun finishBatch(task: DictionaryBatch<ExtDictCatalog.Item>, result: DictionaryBatch.Result) {
        if (activeBatch !== task) return
        activeBatch = null
        batchPolicy = null
        _state.update { state ->
            val old = state.batch ?: return@update state
            val failed = result == DictionaryBatch.Result.FAILED
            state.copy(downloads = state.downloads - old.ids.toSet(),
                batch = if (result == DictionaryBatch.Result.DONE) null else old.copy(failed = failed, cancelled = !failed),
                failedDownload = if (failed) old.current else null,
                error = if (failed) ERROR_DOWNLOAD else state.error)
        }
    }

    @Synchronized
    fun cancelBatch() {
        val task = activeBatch ?: return
        task.cancel()
        finishBatch(task, DictionaryBatch.Result.CANCELLED)
    }

    @Synchronized
    fun download(item: ExtDictCatalog.Item) {
        if (state.value.queued(item.id) || state.value.batchCurrent(item.id)) return
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.allowsDictDownload()) return
        val url = ExtDictCatalog.resolve(item.url) ?: return
        if (jobs[item.id]?.isActive == true) return
        _state.update { it.copy(downloads = it.downloads + (item.id to 0f), error = null,
            batch = it.batch?.takeUnless { batch -> !batch.active && item.id in batch.ids },
            failedDownload = it.failedDownload?.takeUnless { failed -> failed == item.id }) }
        jobs[item.id] = scope.launch {
            val own = kotlinx.coroutines.currentCoroutineContext()[Job] ?: return@launch
            val result = runCatching {
                val data = fetch(url, { own.isActive }) { done, total ->
                    _state.update { s -> if (!own.isActive) s else s.copy(downloads = s.downloads +
                        (item.id to (done.toFloat() / maxOf(total, item.size, 1)).coerceIn(0f, 1f))) }
                }
                install(item, data, keepOff = false) { own.isActive && PrivacyConsent.isAgreed() }
            }
            if (!own.isActive) return@launch
            _state.update { s -> s.copy(downloads = s.downloads - item.id, error = result.exceptionOrNull()?.let { ERROR_DOWNLOAD }) }
            if (result.isSuccess) redeploySoon()
        }
    }

    @Synchronized
    fun cancelDownload(id: String) {
        if (state.value.batchCurrent(id) || state.value.queued(id)) return cancelBatch()
        jobs.remove(id)?.cancel()
        _state.update { it.copy(downloads = it.downloads - id) }
    }

    /** 校验 sha256 和词库名，写进 ext_dicts/，更新记录。返回装之前和之后的词条数。 */
    private val installLock = Any()

    fun install(item: ExtDictCatalog.Item, data: ByteArray, keepOff: Boolean,
                valid: () -> Boolean = { true }): Pair<Int?, Int> = synchronized(installLock) {
        val text = verified(data, item.id, item.sha256)
        val target = file(item.id)
        target.parentFile?.mkdirs()
        check(valid())
        writeAtomically(target, data, valid)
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
        old?.entries to entry.entries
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

    // MARK: 自动更新（iOS App/DictAutoUpdate.swift）

    /**
     * 打开 App、回到前台时调：同意了隐私政策、开着、到期了才查（DictUpdatePolicy.isDue）。
     * 安卓没有 iOS 的系统后台刷新，只在 App 打开时查。
     */
    fun autoUpdateIfDue() {
        val prefs = Prefs.snapshot
        val agreed = cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs)
        if (!DictUpdatePolicy.isDue(System.currentTimeMillis(), prefs[PrefKeys.dictsLastCheck], prefs[PrefKeys.dictsLastFailure], Prefs.bool(PrefKeys.dictsAutoUpdate), agreed)) return
        scope.launch { runUpdate(manual = false) }
    }

    /**
     * 「检查更新」「重试」：随时能点，开关关着也能点，流量节省模式下也照常下载。没同意隐私政策时不查：
     * 页面上的按钮先弹「先同意」（PrivacyConsent.allowsDictDownload），这里兜底。在 [scope] 里跑，离开页面也接着下完。
     */
    fun checkNow() {
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed()) return
        scope.launch { runUpdate(manual = true) }
    }

    /**
     * 查一次、有新版就下。返回 true 表示拉到了清单并且要下的都下好了（流量节省模式下自动的不下也算）。同时只跑一次（[SingleRun]）：
     * 手动的碰上在跑的自动检查，自动那次因为流量节省没下，就等它跑完再按手动跑一次（iOS bug #50）；下完了或者失败了就用它的结果。
     */
    suspend fun runUpdate(manual: Boolean): Boolean {
        val outcome = runs.run(manual, DictUpdatePolicy::rerunForManual) { perform(manual) }
        return outcome == DictUpdatePolicy.Outcome.DONE || outcome == DictUpdatePolicy.Outcome.DEFERRED
    }

    private suspend fun perform(manual: Boolean): DictUpdatePolicy.Outcome {
        resetStatus?.cancel()
        _updateStatus.value = UpdateStatus.Checking
        if (!refreshCatalog()) {
            fail()
            return DictUpdatePolicy.Outcome.FAILED
        }
        val pending = _state.value.pendingUpdates()
        if (pending.count == 0) {
            succeed()
            showFor3s(UpdateStatus.UpToDate)
            return DictUpdatePolicy.Outcome.DONE
        }
        // 流量节省：自动的不下，那几行照旧标「有新版本」，等用户手动点（iOS 低数据模式）。
        if (!manual && dataSaverOn()) {
            Prefs.edit { it[PrefKeys.dictsLastCheck] = System.currentTimeMillis() }
            _updateStatus.value = UpdateStatus.Idle
            return DictUpdatePolicy.Outcome.DEFERRED
        }
        _updateStatus.value = UpdateStatus.Downloading(pending.count, 0)
        var done = 0
        var failed = false
        // 下好的记进顶上的提示（iOS Recent.Item）：多了多少词是新的减旧的。
        val updated = ArrayList<RecentUpdate.Item>()
        // 自动的下到一半打开了流量节省：剩下的不下，按流量节省下自动的不下处理，排着的手动请求照样重跑。
        var deferred = false
        for (item in pending.dicts) {
            if (!manual && dataSaverOn()) { deferred = true; break }
            val url = ExtDictCatalog.resolve(item.url) ?: continue // pendingUpdates 已经挑掉了没地址的
            runCatching { install(item, withContext(Dispatchers.IO) { fetch(url) }, keepOff = true) }
                .onSuccess { (old, new) -> done++; updated += RecentUpdate.Item(item.id, item.name.zh, item.version, new - (old ?: new), builtin = false) }
                .onFailure { failed = true }
            _updateStatus.value = UpdateStatus.Downloading(pending.count, done)
        }
        for (update in pending.builtins) {
            if (deferred) break
            if (!manual && dataSaverOn()) { deferred = true; break }
            val url = ExtDictCatalog.resolve(update.url) ?: continue
            runCatching { installBuiltin(update, withContext(Dispatchers.IO) { fetch(url) }) }
                .onSuccess { (old, new) -> done++; updated += RecentUpdate.Item(update.id, update.id, update.version, new - (old ?: new), builtin = true) }
                .onFailure { failed = true }
            _updateStatus.value = UpdateStatus.Downloading(pending.count, done)
        }
        if (updated.isNotEmpty()) {
            // 同一天又更新了几个：并进同一条提示（iOS）。
            val recent = RecentUpdate.merge(_state.value.recent, updated, System.currentTimeMillis())
            _state.update { it.copy(recent = recent) }
            recent?.encode()?.let { text -> Prefs.edit { it[PrefKeys.dictsRecentUpdate] = text } }
        }
        if (done > 0) redeploySoon()
        val outcome = DictUpdatePolicy.outcome(failed = failed, deferred = deferred)
        when (outcome) {
            // 有一项没下成：记失败（有「重试」，1 天后再自动试）。原来记成检查成功，7 天后才再查，界面还写「已是最新」。
            DictUpdatePolicy.Outcome.FAILED, DictUpdatePolicy.Outcome.DEFERRED_AFTER_FAILURE -> fail()
            DictUpdatePolicy.Outcome.DEFERRED -> {
                Prefs.edit { it[PrefKeys.dictsLastCheck] = System.currentTimeMillis() }
                _updateStatus.value = UpdateStatus.Idle
            }
            // 下了新版的：顶上出提示（iOS 这时回到平常的样子，不再另写「更新了 N 个」）。
            DictUpdatePolicy.Outcome.DONE -> {
                succeed()
                _updateStatus.value = UpdateStatus.Idle
            }
        }
        return outcome
    }

    private suspend fun succeed() = Prefs.edit {
        it[PrefKeys.dictsLastCheck] = System.currentTimeMillis()
        it.remove(PrefKeys.dictsLastFailure)
    }

    private suspend fun fail() {
        Prefs.edit { it[PrefKeys.dictsLastFailure] = System.currentTimeMillis() }
        _updateStatus.value = UpdateStatus.Failed
    }

    private fun showFor3s(status: UpdateStatus) {
        _updateStatus.value = status
        resetStatus = scope.launch {
            delay(3_000)
            _updateStatus.compareAndSet(status, UpdateStatus.Idle)
        }
    }

    /**
     * 系统的「流量节省」开着、没把飞地加进「不受限制」（iOS 低数据模式）：自动更新只查不下。
     * 不看是不是按流量计费的网络：那要多申请一个网络状态权限，流量节省开着就当用户想省流量，手动「检查更新」照下。
     */
    private fun dataSaverOn(): Boolean {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        return cm.restrictBackgroundStatus == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }

    // MARK: 内部

    /** 改完一会儿再部署，连着开关几个只部署一次。 */
    private val nextRequest = java.util.concurrent.atomic.AtomicLong()
    private val scheduled = MutableStateFlow<Long?>(null)
    val pendingDeploy = scheduled.asStateFlow()
    var onRedeploy: (suspend () -> Unit)? = null

    fun redeploySoon() {
        // 合并尚未开始的请求，不能取消已开始的编译或切换。
        val request = nextRequest.incrementAndGet()
        scheduled.value = request
        scope.launch {
            try {
                delay(800)
                if (scheduled.value == request) onRedeploy?.invoke()
            } finally {
                scheduled.compareAndSet(request, null)
            }
        }
    }

    const val ERROR_DOWNLOAD = "download"

    fun fetch(url: String, valid: () -> Boolean = { true }, progress: (Long, Long) -> Unit = { _, _ -> }): ByteArray {
        check(valid())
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
                check(valid())
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                done += n
                progress(done, total)
            }
        }
        return out.toByteArray()
    }

    private fun writeAtomically(target: File, data: ByteArray, valid: () -> Boolean = { true }) {
        val tmp = File.createTempFile("dict-", ".tmp", target.parentFile)
        try {
            tmp.writeBytes(data)
            check(valid())
            if (!tmp.renameTo(target)) throw java.io.IOException("dictionary install")
        } finally {
            tmp.delete()
        }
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

package cn.enclavekb.enclave.rime

import android.content.Context
import android.os.SystemClock
import android.util.Log
import cn.enclavekb.enclave.dicts.ExtDictFormat
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.dicts.GrammarModel
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 词库部署：把 APK 里 assets/rime/ 的方案和词库拷到私有目录，再让引擎编译（部署）。
 * 主 App 首次启动时做；assets 里的 data_version.txt 变了（装了新版）、扩展词库或整句模型变了（[targetVersion]）就重新部署。
 * 键盘不部署，只看部署好了没有。
 */
class RimeDeployer(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "rime")
    val paths = RimePaths(shared = File(root, "shared"), user = File(root, "user"))
    private val stamp = File(root, "deployed_version.txt")
    private val timing = File(root, "deploy_ms.txt")

    sealed interface State {
        data object Idle : State
        data class Copying(val done: Int, val total: Int) : State
        data object Building : State
        data class Done(val version: String, val millis: Long) : State
        data class Failed(val message: String) : State
    }

    /** APK 里带的词库版本；07-1 还没把词库放进 assets 时是 "none"。 */
    val bundledVersion: String by lazy {
        try {
            app.assets.open("$ASSET_DIR/data_version.txt").bufferedReader().use { it.readText().trim() }
        } catch (_: FileNotFoundException) {
            "none"
        }
    }

    val deployedVersion: String? get() = stamp.takeIf { it.exists() }?.readText()?.trim()

    /**
     * 应该部署成的版本（iOS RimeDeployer.targetVersion）：APK 里的词库版本 + 有没有整句模型 + 打开的扩展词库。
     * 装、删、开关词库、下完整句模型都会变，变了就要重新部署，键盘也跟着重新加载。
     * 模糊拼音、双拼由 07-5 接进来（[schemaPatches]）。
     */
    val targetVersion: String
        get() = bundledVersion + schemaPatches.joinToString("") { it.versionTag() } +
            GrammarModel.versionTag(GrammarDownloader.inUse) + ExtDictStore.versionTag()

    val isDeployed: Boolean get() = deployedVersion == targetVersion

    /** 键盘能用：部署过 APK 里这一版词库（扩展词库、整句模型刚改、还没重新部署时照旧用上次部署的）。 */
    val isUsable: Boolean get() = deployedVersion?.startsWith(bundledVersion) == true

    /** 上次部署（拷贝 + 编译）用了多久。 */
    val lastDeployMillis: Long? get() = timing.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()

    suspend fun deployIfNeeded(): Boolean = if (isDeployed) true else deploy()

    suspend fun deploy(): Boolean = lock.withLock {
        val started = SystemClock.elapsedRealtime()
        val version = targetVersion
        val grammar = GrammarDownloader.inUse
        val ext = ExtDictStore.active()
        try {
            withContext(Dispatchers.IO) {
                stamp.delete()
                paths.shared.deleteRecursively()
                paths.shared.mkdirs()
                paths.user.mkdirs()
                val files = listAssets(ASSET_DIR)
                files.forEachIndexed { i, rel ->
                    _state.value = State.Copying(i, files.size)
                    val dest = File(paths.shared, rel)
                    dest.parentFile?.mkdirs()
                    try {
                        app.assets.open("$ASSET_DIR/$rel").use { input -> dest.outputStream().use { input.copyTo(it) } }
                    } catch (_: FileNotFoundException) {
                        dest.mkdirs() // 空目录
                    }
                }
                applyPatches(grammar, ext)
            }
            _state.value = State.Building
            val ok = withContext(RimeRuntime.dispatcher) {
                RimeRuntime.stop()
                RimeRuntime.engine.deploy(paths.shared.path, paths.user.path, null)
            }
            if (!ok) {
                _state.value = State.Failed("引擎部署失败")
                return@withLock false
            }
            val millis = SystemClock.elapsedRealtime() - started
            withContext(Dispatchers.IO) {
                stamp.writeText(version)
                timing.writeText(millis.toString())
            }
            Log.i(TAG, "deployed $version in $millis ms")
            _state.value = State.Done(version, millis)
            true
        } catch (e: Exception) {
            Log.e(TAG, "deploy failed", e)
            _state.value = State.Failed(e.message ?: e.toString())
            false
        }
    }

    /**
     * 对共享副本里的方案、词库做的改动（iOS RimeDeployer.run）：07-5 的模糊拼音、双拼，整句模型，扩展词库。
     * APK 里带的那份不动。
     */
    private fun applyPatches(grammar: Boolean, ext: List<ExtDictStore.Active>) {
        val schemas = listOf(RimeRuntime.SCHEMA_ID, NINE_KEY_SCHEMA_ID).map { File(paths.shared, "$it.schema.yaml") }.filter { it.isFile }
        for (patch in schemaPatches) {
            for (schema in schemas) schema.writeText(patch.patch(schema.nameWithoutExtension.removeSuffix(".schema"), schema.readText()))
        }
        // 下载了整句模型：两个方案都用上（模型文件在用户目录，引擎会在那里找）。
        if (grammar) for (schema in schemas) schema.writeText(GrammarModel.patchSchema(schema.readText()))
        // 扩展词库：去重以后写进共享副本的 ext_dicts/，加到 enclave.dict.yaml 的 import_tables 最后；百科排最后去重。
        if (ext.isNotEmpty()) {
            val folder = File(paths.shared, "ext_dicts").apply { mkdirs() }
            val order = ext.filter { it.id != "baike" } + ext.filter { it.id == "baike" }
            val readable = order.mapNotNull { dict -> runCatching { dict.id to dict.read() }.getOrNull() }
            val (deduped, _) = ExtDictFormat.deduplicate(readable.map { it.second })
            readable.zip(deduped).forEach { (dict, text) -> File(folder, "ext_${dict.first}.dict.yaml").writeText(text) }
            val dict = File(paths.shared, "${RimeRuntime.SCHEMA_ID}.dict.yaml")
            if (dict.isFile) dict.writeText(ExtDictFormat.patchImportTables(dict.readText(), readable.map { "ext_dicts/ext_${it.first}" }))
        }
    }

    /** assets 下 dir 里所有文件的相对路径。list() 对文件返回空数组，所以空的也当文件试着打开。 */
    private fun listAssets(dir: String, prefix: String = ""): List<String> {
        val names = app.assets.list(if (prefix.isEmpty()) dir else "$dir/$prefix") ?: return emptyList()
        return names.flatMap { name ->
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            val children = app.assets.list("$dir/$rel").orEmpty()
            if (children.isEmpty()) listOf(rel) else listAssets(dir, rel)
        }
    }

    /** 部署时对方案文件的改动（07-5 的模糊拼音、双拼在这里登记）。 */
    interface SchemaPatch {
        fun versionTag(): String
        /** schemaId：enclave 或 enclave_t9；返回改过的方案文本。 */
        fun patch(schemaId: String, text: String): String
    }

    companion object {
        const val NINE_KEY_SCHEMA_ID = "enclave_t9"
        val schemaPatches = mutableListOf<SchemaPatch>()
        const val ASSET_DIR = "rime"
        private const val TAG = "EnclaveDeploy"
        private val lock = Mutex()
        private val _state = MutableStateFlow<State>(State.Idle)
        val state: StateFlow<State> = _state.asStateFlow()
    }
}

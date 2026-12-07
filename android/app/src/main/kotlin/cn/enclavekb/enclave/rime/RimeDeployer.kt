package cn.enclavekb.enclave.rime

import android.content.Context
import android.os.SystemClock
import android.util.Log
import cn.enclavekb.enclave.ime.InputLogic
import cn.enclavekb.enclave.logic.pinyin.SchemaOptions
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
 * 主 App 首次启动时做；assets 里的 data_version.txt 变了（装了新版）就重新部署。键盘不部署，只看部署好了没有。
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

    /** 部署时对方案的改动（模糊拼音、双拼，07-5），按设置来。 */
    private val schemaOptions get() = InputLogic.get(app).settings.schemaOptions

    /** 应该部署成的版本：APK 里带的词库版本 + 模糊拼音、双拼的后缀（和 iOS 一样），设置变了就要重新部署。 */
    val targetVersion: String get() = bundledVersion + schemaOptions.versionTag

    val isDeployed: Boolean get() = deployedVersion == targetVersion

    /** 上次部署（拷贝 + 编译）用了多久。 */
    val lastDeployMillis: Long? get() = timing.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()

    suspend fun deployIfNeeded(): Boolean = if (isDeployed) true else deploy()

    suspend fun deploy(): Boolean = lock.withLock {
        val started = SystemClock.elapsedRealtime()
        val options = schemaOptions
        val version = bundledVersion + options.versionTag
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
                // 模糊拼音、双拼写进私有目录里的方案文件（APK 里的不动）：双拼只换全键盘，模糊拼音两个方案都插。
                for (name in listOf(SchemaOptions.QWERTY_SCHEMA_FILE, SchemaOptions.NINE_KEY_SCHEMA_FILE)) {
                    val file = File(paths.shared, name)
                    if (!file.isFile) continue
                    val text = file.readText()
                    val patched = options.patch(name, text)
                    if (patched != text) file.writeText(patched)
                }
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

    /** assets 下 dir 里所有文件的相对路径。list() 对文件返回空数组，所以空的也当文件试着打开。 */
    private fun listAssets(dir: String, prefix: String = ""): List<String> {
        val names = app.assets.list(if (prefix.isEmpty()) dir else "$dir/$prefix") ?: return emptyList()
        return names.flatMap { name ->
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            val children = app.assets.list("$dir/$rel").orEmpty()
            if (children.isEmpty()) listOf(rel) else listAssets(dir, rel)
        }
    }

    companion object {
        const val ASSET_DIR = "rime"
        private const val TAG = "EnclaveDeploy"
        private val lock = Mutex()
        private val _state = MutableStateFlow<State>(State.Idle)
        val state: StateFlow<State> = _state.asStateFlow()
    }
}

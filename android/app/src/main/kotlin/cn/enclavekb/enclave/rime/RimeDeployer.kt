package cn.enclavekb.enclave.rime

import android.content.Context
import android.os.SystemClock
import android.util.Log
import cn.enclavekb.enclave.dicts.ExtDictFormat
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.dicts.GrammarModel
import cn.enclavekb.enclave.ime.InputLogic
import cn.enclavekb.enclave.logic.pinyin.SchemaOptions
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
 *
 * 重新部署时键盘照常打字（07-6，和 iOS 一样）：拷贝、打补丁在临时目录里做，编译在单独的 `:deploy` 进程里做
 * （[DeployService]），都不碰正在用的词库和引擎；编好了在引擎线程上一下子换上（[DeployDirs.swapIn]），
 * 键盘下一个键自动用新词库重启引擎。编译失败、被取消、进程被杀，正在用的那份都不动。
 */
class RimeDeployer(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "rime")
    val dirs = DeployDirs(root)
    val paths = RimePaths(shared = dirs.shared, user = dirs.user)
    private val stamp = dirs.stamp
    private val unfinished = File(root, "deploy.pending")
    private val timing = File(root, "deploy_ms.txt")

    sealed interface State {
        data object Idle : State
        data class Copying(val done: Int, val total: Int) : State
        data object Building : State
        data class Done(val version: String, val millis: Long) : State
        /**
         * 部署失败（iOS RimeDeployer 的 .failed）：code 是 null 时词库编译失败（「词库编译失败。」）；
         * 不是 null 时拷贝、换上途中出错，带错误码（「部署出错了（错误 ENOSPC 28）。检查一下手机剩余空间，再部署一次。」）。
         * 原来把异常的原文（英文、跟系统走）直接显示出来。文字由界面按 App 语言取（[cn.enclavekb.enclave.ui.deployFailureText]）。
         */
        data class Failed(
            val code: String?,
            val stage: DeploymentProgress? = null,
            val stoppedAt: Long? = null,
            val retryable: Boolean = true,
        ) : State
    }

    /** APK 里带的词库版本；07-1 还没把词库放进 assets 时是 "none"。 */
    val bundledVersion: String by lazy {
        try {
            app.assets.open("$ASSET_DIR/data_version.txt").bufferedReader().use { it.readText().trim() }
        } catch (_: FileNotFoundException) {
            "none"
        }
    }

    // 部署正在重写这个文件时（例如 App 里部署、键盘同时弹出），exists 和 readText 之间可能被删掉：读不到就当没部署（07-8 截图测试撞到的崩溃）。
    val deployedVersion: String? get() = try {
        stamp.takeIf { it.exists() }?.readText()?.trim()
    } catch (_: java.io.IOException) {
        null
    }

    /** 部署时对方案的改动（模糊拼音、双拼，07-5），按设置来。 */
    private val schemaOptions get() = InputLogic.get(app).settings.schemaOptions

    /**
     * 应该部署成的版本（iOS RimeDeployer.targetVersion）：APK 里的词库版本 + 模糊拼音、双拼的后缀 + 有没有整句模型 + 打开的扩展词库。
     * 改模糊音、双拼，装、删、开关词库，下完整句模型都会变，变了就要重新部署，键盘也跟着重新加载。
     */
    val targetVersion: String
        get() = bundledVersion + schemaOptions.versionTag +
            modelTag() + ExtDictStore.versionTag()

    private fun modelTag(): String {
        val model = GrammarDownloader.state.value
        if (!model.installed || !model.enabled) return ""
        val file = GrammarDownloader.file()
        return DeploymentEvidence.modelTag(true, file.lastModified(), file.length(), model.downloadedAt)
    }

    val interrupted: Boolean get() = unfinished.isFile
    val isDeployed: Boolean get() = !interrupted && deployedVersion == targetVersion &&
        DeploymentEvidence.valid(File(paths.user, "build"), GrammarDownloader.inUse) &&
        (!GrammarDownloader.inUse || GrammarDownloader.isValid(GrammarDownloader.file()))

    /** 键盘能用：部署过 APK 里这一版词库（扩展词库、整句模型刚改、还没重新部署时照旧用上次部署的）。 */
    val isUsable: Boolean get() = deployedVersion?.startsWith(bundledVersion) == true

    /** 上次部署（拷贝 + 编译）用了多久。 */
    val lastDeployMillis: Long? get() = timing.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()

    /** 部署大概要多久，秒（iOS RimeDeployer.expectedSeconds）：按上次实际用的时间，没部署过按一分钟。 */
    val expectedSeconds: Double get() = maxOf(5.0, (lastDeployMillis ?: 60_000L) / 1000.0)

    /** 上次换上新词库的时间（版本文件最后写的时间，换上时最后写它），没部署过 null。词库页「12月8日 部署」。 */
    val deployedAt: Long? get() = stamp.lastModified().takeIf { it > 0 }

    /**
     * 词库占的空间，字节（iOS RimeDeployer.diskSize）：正在用的共享数据和编译结果。整句模型也放在 user 下，
     * 它有自己的一张卡，这里不算。读文件，在后台线程调用。
     */
    fun diskSize(): Long = listOf(dirs.shared, dirs.user).sumOf { dir ->
        dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".gram") }.sumOf { it.length() }
    }

    /** 和部署互斥地做一件事：导出、恢复学到的词（07-6）要用部署好的共享目录，别赶上部署正在重写它。 */
    suspend fun <T> exclusive(block: suspend () -> T): T = lock.withLock { block() }

    suspend fun deployIfNeeded(): Boolean = if (isDeployed) true else deploy(onlyIfNeeded = true)

    /**
     * 部署。onlyIfNeeded：拿到锁以后再看一次是不是已经是最新的，是就不部署（iOS 正在部署时再要求部署直接忽略，
     * 部署完版本变了才再部署一次）。原来排在锁后面的那次（转屏、换语言时 Activity 重建又调一次）等前一次部署完还会再部署一遍。
     */
    suspend fun deploy(onlyIfNeeded: Boolean = false, followUp: Boolean = false): Boolean = lock.withLock {
        // 服务超时不等于确认终止；同进程中的排队请求也必须停下，冷启动后按中断标记复核。
        if ((_state.value as? State.Failed)?.retryable == false) return@withLock false
        if (onlyIfNeeded && isDeployed) return@withLock true
        val started = SystemClock.elapsedRealtime()
        startedAt = started
        val options = schemaOptions
        val tag = modelTag()
        val grammar = tag.isNotEmpty()
        val ext = ExtDictStore.active()
        val version = bundledVersion + options.versionTag + tag + ExtDictStore.versionTag(ext)
        val reason = when {
            followUp -> DeploymentProgress.Reason.RECONFIGURE
            interrupted -> DeploymentProgress.Reason.RECOVER
            else -> DeploymentProgress.Reason.NORMAL
        }
        fun step(stage: DeploymentProgress.Stage) {
            _progress.value = DeploymentProgress(stage, started, SystemClock.elapsedRealtime(), reason)
        }
        step(DeploymentProgress.Stage.PREPARE)
        _state.value = State.Copying(0, 0)
        var run: DeployDirs.Run? = null
        try {
            val next = withContext(Dispatchers.IO) {
                // 上次换到一半、编到一半被杀留下的先收拾掉（换到一半的退回旧版）。
                dirs.recover()
                root.mkdirs()
                unfinished.writeText("pending")
                val next = dirs.newRun(started.toString())
                run = next
                val files = listAssets(ASSET_DIR)
                files.forEachIndexed { i, rel ->
                    _state.value = State.Copying(i, files.size)
                    val dest = File(next.shared, rel)
                    dest.parentFile?.mkdirs()
                    try {
                        app.assets.open("$ASSET_DIR/$rel").use { input -> dest.outputStream().use { input.copyTo(it) } }
                    } catch (_: FileNotFoundException) {
                        dest.mkdirs() // 空目录
                    }
                }
                // 模糊拼音、双拼写进私有目录里的方案文件（APK 里的不动）：双拼只换全键盘，模糊拼音两个方案都插。
                for (name in listOf(SchemaOptions.QWERTY_SCHEMA_FILE, SchemaOptions.NINE_KEY_SCHEMA_FILE)) {
                    val file = File(next.shared, name)
                    if (!file.isFile) continue
                    val text = file.readText()
                    val patched = options.patch(name, text)
                    if (patched != text) file.writeText(patched)
                }
                applyPatches(next.shared, grammar, ext)
                next
            }
            step(DeploymentProgress.Stage.BUILD)
            _state.value = State.Building
            val compiled = compile(next)
            if (!compiled) {
                _state.value = State.Failed(null, _progress.value, SystemClock.elapsedRealtime())
                return@withLock false
            }
            step(DeploymentProgress.Stage.CHECK)
            if (!next.built || !DeploymentEvidence.valid(next.build, grammar) ||
                (grammar && !GrammarDownloader.isValid(GrammarDownloader.file()))) {
                _state.value = State.Failed(null, _progress.value, SystemClock.elapsedRealtime())
                return@withLock false
            }
            // 期间设置已变，不切换过期目录。外层会按最新目标接着部署。
            if (version != targetVersion) {
                _state.value = State.Idle
                return@withLock true
            }
            step(DeploymentProgress.Stage.SWITCH)
            // 换上：引擎停一下（几毫秒），换完键盘下一个键按新版本重启引擎。换的途中不响应取消，免得换一半。
            withContext(NonCancellable + RimeRuntime.dispatcher) {
                RimeRuntime.stop()
                try {
                    dirs.swapIn(next, version)
                } catch (e: Exception) {
                    // 换的途中出错：换下来的挪回去，旧版本照用。
                    dirs.recover()
                    throw e
                }
            }
            val millis = SystemClock.elapsedRealtime() - started
            withContext(Dispatchers.IO) {
                check(unfinished.delete() || !unfinished.exists())
                runCatching { timing.writeText(millis.toString()) }
            }
            Log.i(TAG, "deployed $version in $millis ms")
            _state.value = State.Done(version, millis)
            true
        } catch (e: CancellationException) {
            // 部署途中又改了设置（重新排了一次部署）：这次作罢，正在用的那份不动。
            _state.value = State.Idle
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "deploy failed", e)
            _state.value = State.Failed(errorCode(e), _progress.value, SystemClock.elapsedRealtime(), retryable = e !is UnconfirmedStop)
            false
        } finally {
            try {
                withContext(NonCancellable + Dispatchers.IO) { dirs.cleanUp(run) }
            } finally {
                _progress.value = null
            }
        }
    }

    /** 错误码（iOS errorCode：「域 代码」）：系统调用出错（多半是空间不够）带 errno 的名字和号，比如「ENOSPC 28」；别的用异常类名。 */
    private fun errorCode(e: Throwable): String {
        generateSequence(e) { it.cause }.filterIsInstance<android.system.ErrnoException>().firstOrNull()?.let {
            return "${android.system.OsConstants.errnoName(it.errno) ?: "errno"} ${it.errno}"
        }
        return e.javaClass.simpleName
    }

    /**
     * 编译临时目录：放到 `:deploy` 进程里，本进程的引擎接着给键盘用。编到一半那个进程没了（多半是系统回收）再试一次；
     * 根本连不上服务时才在本进程里编（引擎要停到编完，这期间键盘只能打字母）。
     */
    private class UnconfirmedStop : Exception()

    private suspend fun compile(run: DeployDirs.Run): Boolean {
        repeat(2) { attempt ->
            when (val result = DeployClient.compile(app, run.shared, run.user)) {
                is DeployClient.Result.Compiled -> return result.ok
                DeployClient.Result.TimedOut -> throw UnconfirmedStop()
                DeployClient.Result.Died -> Log.w(TAG, "deploy process died (attempt ${attempt + 1})")
                DeployClient.Result.Unavailable -> {
                    Log.w(TAG, "deploy service unavailable, compiling in process")
                    return withContext(RimeRuntime.dispatcher) {
                        RimeRuntime.stop()
                        RimeRuntime.engine.deploy(run.shared.path, run.user.path, null)
                    }
                }
            }
        }
        return false
    }

    /**
     * 对共享副本里的方案、词库做的改动（iOS RimeDeployer.run）：07-5 的模糊拼音、双拼，整句模型，扩展词库。
     * APK 里带的那份不动。
     */
    private fun applyPatches(shared: File, grammar: Boolean, ext: List<ExtDictStore.Active>) {
        val schemas = listOf(RimeRuntime.SCHEMA_ID, NINE_KEY_SCHEMA_ID).map { File(shared, "$it.schema.yaml") }.filter { it.isFile }
        // 下载了整句模型：两个方案都用上（模型文件在用户目录，引擎会在那里找）。
        if (grammar) for (schema in schemas) schema.writeText(GrammarModel.patchSchema(schema.readText()))
        // 扩展词库：去重以后写进共享副本的 ext_dicts/，加到 enclave.dict.yaml 的 import_tables 最后；百科排最后去重。
        if (ext.isNotEmpty()) {
            val folder = File(shared, "ext_dicts").apply { mkdirs() }
            val order = ext.filter { it.id != "baike" } + ext.filter { it.id == "baike" }
            // 不能把没有读到的扩展写入“已部署”版本。
            val readable = order.map { dict -> dict.id to dict.read() }
            val (deduped, _) = ExtDictFormat.deduplicate(readable.map { it.second })
            readable.zip(deduped).forEach { (dict, text) -> File(folder, "ext_${dict.first}.dict.yaml").writeText(text) }
            val dict = File(shared, "${RimeRuntime.SCHEMA_ID}.dict.yaml")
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

    companion object {
        const val NINE_KEY_SCHEMA_ID = "enclave_t9"
        const val ASSET_DIR = "rime"
        private const val TAG = "EnclaveDeploy"
        private val lock = Mutex()
        private val _progress = MutableStateFlow<DeploymentProgress?>(null)
        val progress = _progress.asStateFlow()
        private val _state = MutableStateFlow<State>(State.Idle)
        val state: StateFlow<State> = _state.asStateFlow()

        /** 这次部署的起始时间（elapsedRealtime）。 */
        @Volatile
        var startedAt = 0L
            private set

        /** 正在拷贝或编译（键盘照旧用正在用的那份，不提示「拼音未就绪」）。 */
        val isRunning: Boolean get() = progress.value != null || state.value.let { it is State.Copying || it == State.Building }
    }
}

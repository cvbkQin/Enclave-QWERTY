package cn.enclavekb.enclave.rime

import cn.enclavekb.enclave.BuildConfig
import cn.enclavekb.enclave.engine.LibrimeEngine
import cn.enclavekb.enclave.engine.RimeEngine
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * 进程里唯一的拼音引擎和它的线程。主 App 部署和键盘打字在同一个进程里，共用这一个引擎，
 * 所有引擎调用都切到 [dispatcher]（单线程）上，librime 不是线程安全的。
 */
object RimeRuntime {
    const val SCHEMA_ID = "enclave"

    val dispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "rime-engine") }.asCoroutineDispatcher()

    /** librime（:engine 的 LibrimeEngine）；单元测试里可以换成 FakeRimeEngine。 */
    var engineFactory: () -> RimeEngine = { LibrimeEngine(BuildConfig.VERSION_NAME) }

    val engine: RimeEngine by lazy { engineFactory() }

    /** 现在引擎加载的是哪一版词库；null 是没启动。只在引擎线程上读写。 */
    var loadedVersion: String? = null
        private set

    /** 按需启动引擎：没启动、或词库重新部署过（版本变了）时（重新）启动。只在引擎线程上调用。 */
    fun ensureStarted(paths: RimePaths, version: String): Boolean {
        if (loadedVersion == version) return true
        if (loadedVersion != null) stop()
        if (!engine.start(paths.shared.path, paths.user.path, null)) return false
        loadedVersion = version
        return true
    }

    /** 停掉引擎（部署前）。已有的会话随之失效，键盘下次按键时重建。只在引擎线程上调用。 */
    fun stop() {
        if (loadedVersion == null) return
        engine.shutdown()
        loadedVersion = null
    }
}

data class RimePaths(val shared: File, val user: File)

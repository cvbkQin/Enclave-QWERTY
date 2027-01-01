package cn.enclavekb.enclave.rime

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import cn.enclavekb.enclave.BuildConfig
import cn.enclavekb.enclave.engine.LibrimeEngine
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * `:deploy` 进程里的词库编译（07-6）。librime 一个进程里只能有一个实例：主进程的那个一直给键盘打字用，
 * 编译放到这个进程里做，键盘在编译期间照常用旧词库。
 *
 * 只编译主进程准备好的临时目录（[DeployDirs.Run]）：shared 是拷好、打好补丁的方案和词库，user 是空的用户目录，
 * 编出来的在 user/build。不碰正在用的目录，也不碰学到的词（userdb 是 LevelDB，两个进程同时开会锁冲突）。
 * 用 Messenger 收发（和 07-7 的 :voice 一样）：COMPILE → STARTED（带本进程 pid，主进程取消时直接结束这个进程）→ DONE。
 */
class DeployService : Service() {
    // 一次只编一个：librime 是进程里的全局状态。
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "rime-deploy") }
    private val engine by lazy { LibrimeEngine(BuildConfig.VERSION_NAME) }

    private val incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == DeployProtocol.COMPILE) {
            val reply = msg.replyTo
            val id = msg.arg1
            val shared = msg.data?.getString(DeployProtocol.KEY_SHARED)
            val user = msg.data?.getString(DeployProtocol.KEY_USER)
            send(reply, Message.obtain(null, DeployProtocol.STARTED, id, Process.myPid()))
            worker.execute {
                val started = SystemClock.elapsedRealtime()
                val ok = shared != null && user != null &&
                    runCatching { engine.deploy(shared, user, null) }.onFailure { Log.e(TAG, "compile failed", it) }.getOrDefault(false)
                Log.i(TAG, "compiled ok=$ok in ${SystemClock.elapsedRealtime() - started} ms")
                send(reply, Message.obtain(null, DeployProtocol.DONE, id, if (ok) 1 else 0))
            }
        }
        true
    })

    private fun send(to: Messenger?, msg: Message) {
        try {
            to?.send(msg)
        } catch (e: RemoteException) {
            Log.w(TAG, "主进程不在了", e)
        }
    }

    override fun onBind(intent: Intent?): IBinder = incoming.binder

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EnclaveDeploy"
        const val PROCESS_SUFFIX = ":deploy"

        /** 本进程是不是 `:deploy`（Application.onCreate 里用它跳过主进程才要的初始化，不开 DataStore）。 */
        fun isDeployProcess(context: Context): Boolean {
            val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                android.app.Application.getProcessName()
            } else {
                runCatching { File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrNull()
            }
            return name != null && name == context.packageName + PROCESS_SUFFIX
        }
    }
}

internal object DeployProtocol {
    const val COMPILE = 1
    const val STARTED = 101
    const val DONE = 102
    const val KEY_SHARED = "shared"
    const val KEY_USER = "user"
}

/** 主进程这边：绑定 [DeployService]，让它编译一次，等结果。 */
internal object DeployClient {
    sealed interface Result {
        /** 编完了：ok 是 librime 说成没成。 */
        data class Compiled(val ok: Boolean) : Result

        /** 编到一半 `:deploy` 进程没了（被系统杀、崩溃）。 */
        data object Died : Result

        /** 编太久（十分钟）没回话：结束那个进程。 */
        data object TimedOut : Result

        /** 根本连不上服务（极少见）：调用方改在本进程里编。 */
        data object Unavailable : Result
    }

    private const val TAG = "EnclaveDeploy"
    private val nextId = AtomicInteger(1)

    suspend fun compile(context: Context, shared: File, user: File, timeoutMs: Long = 10 * 60_000L): Result {
        val app = context.applicationContext
        val id = nextId.getAndIncrement()
        // 主线程上收到 STARTED 时写，取消、超时时在别的线程上读。
        val pid = AtomicInteger(0)
        var connected = false
        var connection: ServiceConnection? = null
        try {
            val result = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Result> { cont ->
                    fun finish(result: Result) {
                        if (cont.isActive) cont.resume(result)
                    }
                    val incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
                        if (msg.arg1 == id) {
                            when (msg.what) {
                                DeployProtocol.STARTED -> pid.set(msg.arg2)
                                DeployProtocol.DONE -> finish(Result.Compiled(msg.arg2 == 1))
                            }
                        }
                        true
                    })
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
                            connected = true
                            val msg = Message.obtain(null, DeployProtocol.COMPILE, id, 0).apply {
                                replyTo = incoming
                                data = Bundle().apply {
                                    putString(DeployProtocol.KEY_SHARED, shared.path)
                                    putString(DeployProtocol.KEY_USER, user.path)
                                }
                            }
                            try {
                                Messenger(binder).send(msg)
                            } catch (e: RemoteException) {
                                Log.w(TAG, "deploy process gone before compile", e)
                                finish(Result.Died)
                            }
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            Log.w(TAG, "deploy process died")
                            finish(Result.Died)
                        }

                        override fun onBindingDied(name: ComponentName?) {
                            finish(if (connected) Result.Died else Result.Unavailable)
                        }

                        override fun onNullBinding(name: ComponentName?) {
                            finish(Result.Unavailable)
                        }
                    }
                    connection = conn
                    val bound = try {
                        app.bindService(Intent(app, DeployService::class.java), conn, Context.BIND_AUTO_CREATE)
                    } catch (e: SecurityException) {
                        Log.e(TAG, "bind deploy service failed", e)
                        false
                    }
                    if (!bound) finish(Result.Unavailable)
                }
            }
            if (result == null) {
                Log.w(TAG, "compile timed out")
                kill(pid.get())
                return Result.TimedOut
            }
            return result
        } catch (e: CancellationException) {
            // 部署被取消（编译途中又改了设置）：直接结束编译进程，别让它白编完再排下一次。
            kill(pid.get())
            throw e
        } finally {
            // bindService 返回 false 时也要 unbindService（文档要求）。
            connection?.let { runCatching { app.unbindService(it) } }
        }
    }

    private fun kill(pid: Int) {
        if (pid > 0 && pid != Process.myPid()) Process.killProcess(pid)
    }
}

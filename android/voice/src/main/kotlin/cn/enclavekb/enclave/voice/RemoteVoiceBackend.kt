package cn.enclavekb.enclave.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log

/**
 * 键盘这边连 `:voice` 进程里的 [VoiceService]（07-7）。按下麦克风键时绑定（进程没起来就拉起来，
 * 约几百毫秒，和加载模型一起藏在录音时间里），没连上之前的消息先排队；
 * 最后一次用完 [unbindAfterMillis] 后解绑，服务销毁、模型释放。
 *
 * `:voice` 进程中途被杀：正在进行的会话回调 [VoiceError.SERVICE_DIED]，下次按下时重新拉起。
 * 只在主线程调用；回调也在主线程。
 */
class RemoteVoiceBackend(
    context: Context,
    private val unbindAfterMillis: Long = LocalVoiceBackend.IDLE_RELEASE_MS,
) : VoiceBackend {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var service: Messenger? = null
    private var bound = false
    private val pending = ArrayList<Message>()
    private var listener: VoiceBackend.Listener? = null
    /** 正在进行（还没收到结果）的会话，0 表示没有。 */
    private var active = 0
    private val unbindTask = Runnable { unbind() }

    private val incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
        val l = listener ?: return@Handler true
        val id = msg.arg1
        val data = msg.data
        when (msg.what) {
            VoiceProtocol.READY -> l.onReady(id, data.getLong(VoiceProtocol.KEY_LOAD_MS))
            VoiceProtocol.PARTIAL -> l.onPartial(
                id,
                data.getString(VoiceProtocol.KEY_TEXT).orEmpty(),
                data.getString(VoiceProtocol.KEY_PREVIEW).orEmpty(),
            )
            VoiceProtocol.FINAL -> {
                if (id == active) active = 0
                l.onFinal(id, data.getString(VoiceProtocol.KEY_TEXT).orEmpty(), VoiceProtocol.getStats(data))
                scheduleUnbind()
            }
            VoiceProtocol.ERROR -> {
                if (id == active) active = 0
                l.onError(id, VoiceError.entries.getOrElse(data.getInt(VoiceProtocol.KEY_ERROR)) { VoiceError.RECOGNIZE })
                scheduleUnbind()
            }
        }
        true
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
            service = Messenger(binder)
            val queued = pending.toList()
            pending.clear()
            queued.forEach(::deliver)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // 进程被杀。绑定还在，系统会在需要时重新拉起服务；模型要重新加载。
            Log.w(TAG, "voice process died")
            service = null
            died()
        }

        override fun onBindingDied(name: ComponentName?) {
            unbind()
            died()
        }

        override fun onNullBinding(name: ComponentName?) {
            unbind()
            died()
        }
    }

    /** 能不能绑定服务；绑不上（极少见）时调用方改用 [LocalVoiceBackend]。 */
    fun bind(): Boolean {
        main.removeCallbacks(unbindTask)
        if (bound) return true
        bound = try {
            appContext.bindService(Intent(appContext, VoiceService::class.java), connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.e(TAG, "bind voice service failed", e)
            false
        }
        // bindService 返回 false 时也要 unbindService（文档要求），不然连接对象泄漏。
        if (!bound) runCatching { appContext.unbindService(connection) }
        return bound
    }

    override fun preload() {
        if (bind()) send(VoiceProtocol.PRELOAD, 0)
        scheduleUnbind()
    }

    override fun start(session: Int, listener: VoiceBackend.Listener) {
        this.listener = listener
        if (!bind()) {
            listener.onError(session, VoiceError.SERVICE_DIED)
            return
        }
        active = session
        send(VoiceProtocol.START, session)
    }

    override fun feed(session: Int, samples: FloatArray) {
        if (session != active) return
        send(VoiceProtocol.FEED, session) { putFloatArray(VoiceProtocol.KEY_SAMPLES, samples) }
    }

    override fun finish(session: Int) {
        if (session == active) send(VoiceProtocol.FINISH, session)
    }

    override fun cancel(session: Int) {
        if (session != active) return
        active = 0
        send(VoiceProtocol.CANCEL, session)
        scheduleUnbind()
    }

    override fun trim() {
        if (active != 0) return
        // 键盘收起后系统要内存：直接解绑，服务销毁、模型释放。
        unbind()
    }

    override fun close() {
        listener = null
        active = 0
        unbind()
    }

    private fun send(what: Int, session: Int, fill: (Bundle.() -> Unit)? = null) {
        val msg = Message.obtain(null, what, session, 0).apply {
            replyTo = incoming
            if (fill != null) data = Bundle().apply(fill)
        }
        if (service == null) pending.add(msg) else deliver(msg)
    }

    private fun deliver(msg: Message) {
        try {
            service?.send(msg) ?: pending.add(msg)
        } catch (e: RemoteException) {
            Log.w(TAG, "send to voice process failed", e)
            service = null
            died()
        }
    }

    private fun died() {
        pending.clear()
        val id = active
        active = 0
        if (id != 0) listener?.onError(id, VoiceError.SERVICE_DIED)
    }

    private fun scheduleUnbind() {
        main.removeCallbacks(unbindTask)
        if (active == 0) main.postDelayed(unbindTask, unbindAfterMillis)
    }

    private fun unbind() {
        main.removeCallbacks(unbindTask)
        if (!bound) return
        bound = false
        service = null
        pending.clear()
        try {
            appContext.unbindService(connection)
        } catch (_: IllegalArgumentException) {
        }
    }

    private companion object {
        const val TAG = "EnclaveVoice"
    }
}

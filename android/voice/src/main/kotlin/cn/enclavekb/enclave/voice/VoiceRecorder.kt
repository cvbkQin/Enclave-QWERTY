package cn.enclavekb.enclave.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/**
 * 按住说话的录音：16 kHz 单声道 16 位。每 0.1 秒把一段 -1..1 的 float 交给 [Listener.onChunk]（录音线程上），
 * 07-7 起边录边送去识别；[stop] 时交出整段（云端识别要用）。
 * 最长 [maxSeconds] 秒，到了自动停并回调 [Listener.onStopped]。麦克风权限要在主 App 里申请（输入法服务弹不了权限框）。
 */
class VoiceRecorder(private val maxSeconds: Int = 60) {
    enum class StopReason {
        /** 到了最长时长。 */
        LIMIT,

        /** 麦克风读不出数据（被系统收回、设备出错）。 */
        ERROR,
    }

    interface Listener {
        /** 录音线程上调用。rms 是这段的音量（0..1）。 */
        fun onChunk(samples: FloatArray, rms: Float)

        /** 录音自己停了（不是调用 [stop] 停的）。录音线程上调用。 */
        fun onStopped(reason: StopReason)
    }

    private var record: AudioRecord? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    private var buffer = ShortArray(SAMPLE_RATE * 10)
    private var length = 0
    private var audioManager: AudioManager? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    val isRecording: Boolean get() = running

    /**
     * 录音期间麦克风有没有被系统静音（Android 10 起，别的 App 在用麦克风、比如通话时，后来的录音只录到静音）。
     */
    @Volatile var silenced = false
        private set

    @SuppressLint("MissingPermission") // 调用方先用 hasPermission 查过
    fun start(context: Context, listener: Listener): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, SAMPLE_RATE / 5 * 2),
            )
        } catch (_: Exception) {
            return false
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            return false
        }
        try {
            r.startRecording()
        } catch (_: IllegalStateException) {
            r.release()
            return false
        }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            r.release()
            return false
        }
        record = r
        length = 0
        silenced = false
        running = true
        watchSilenced(context, r)
        worker = thread(name = "voice-record") {
            val chunk = ShortArray(SAMPLE_RATE / 10)
            val limit = SAMPLE_RATE * maxSeconds
            var errors = 0
            var reason: StopReason? = null
            while (running) {
                if (length >= limit) { reason = StopReason.LIMIT; break }
                val n = r.read(chunk, 0, minOf(chunk.size, limit - length))
                if (n <= 0) {
                    // ERROR_DEAD_OBJECT 等：麦克风被收回了。偶发的 0 再试几次。
                    if (n < 0 || ++errors > 20) { reason = StopReason.ERROR; break }
                    continue
                }
                errors = 0
                val floats = FloatArray(n)
                var sum = 0.0
                for (i in 0 until n) {
                    val f = chunk[i] / 32768f
                    floats[i] = f
                    sum += f * f
                }
                synchronized(this) {
                    if (length + n > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, length + n))
                    System.arraycopy(chunk, 0, buffer, length, n)
                    length += n
                }
                if (running) listener.onChunk(floats, kotlin.math.sqrt(sum / n).toFloat())
            }
            val stoppedByItself = running
            running = false
            if (stoppedByItself && reason != null) listener.onStopped(reason)
        }
        return true
    }

    /** 停止录音，返回录到的样本（-1..1）。 */
    fun stop(): FloatArray {
        running = false
        worker?.join(1000)
        worker = null
        record?.run {
            try { stop() } catch (_: IllegalStateException) {}
            release()
        }
        record = null
        recordingCallback?.let { audioManager?.unregisterAudioRecordingCallback(it) }
        recordingCallback = null
        return synchronized(this) { FloatArray(length) { buffer[it] / 32768f } }
    }

    /** 录到的秒数。 */
    val seconds: Float get() = synchronized(this) { length.toFloat() / SAMPLE_RATE }

    private fun watchSilenced(context: Context, r: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val session = r.audioSessionId
        fun check(configs: List<AudioRecordingConfiguration>) {
            if (configs.any { it.clientAudioSessionId == session && it.isClientSilenced }) silenced = true
        }
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                check(configs)
            }
        }
        am.registerAudioRecordingCallback(cb, Handler(Looper.getMainLooper()))
        check(am.activeRecordingConfigurations)
        audioManager = am
        recordingCallback = cb
    }

    companion object {
        const val SAMPLE_RATE = 16000

        fun hasPermission(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}

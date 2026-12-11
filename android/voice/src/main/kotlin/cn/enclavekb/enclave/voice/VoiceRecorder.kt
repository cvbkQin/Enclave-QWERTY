package cn.enclavekb.enclave.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

/**
 * 按住说话的录音：16 kHz 单声道 16 位，松开时交出 -1..1 的 float 数组。
 * 最长 [maxSeconds] 秒，到了自动停。麦克风权限要在主 App 里申请（输入法服务弹不了权限框）。
 */
class VoiceRecorder(private val maxSeconds: Int = 60) {
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    private var buffer = ShortArray(SAMPLE_RATE * 10)
    private var length = 0

    val isRecording: Boolean get() = running

    @SuppressLint("MissingPermission") // 调用方先用 hasPermission 查过
    fun start(): Boolean {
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
        record = r
        length = 0
        running = true
        r.startRecording()
        worker = thread(name = "voice-record") {
            val chunk = ShortArray(SAMPLE_RATE / 10)
            val limit = SAMPLE_RATE * maxSeconds
            while (running && length < limit) {
                val n = r.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                synchronized(this) {
                    if (length + n > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, length + n))
                    System.arraycopy(chunk, 0, buffer, length, n)
                    length += n
                }
            }
            running = false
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
        return synchronized(this) { FloatArray(length) { buffer[it] / 32768f } }
    }

    companion object {
        const val SAMPLE_RATE = 16000

        fun hasPermission(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}

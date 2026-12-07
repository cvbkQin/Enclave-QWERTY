package cn.enclavekb.enclave.ime

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 语音面板截图（07-7）：浅色、深色各几种状态。截图缩小后用 base64 打到 logcat 的 EnclaveShot 标签，
 * CI 解码成 PNG 上传（容器里下不了构建产物，从日志里也能还原）。
 */
@RunWith(AndroidJUnit4::class)
class VoicePanelScreenshotTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val levels = List(VoicePanelState.LEVEL_BARS) { i -> ((i * 37) % 100) / 100f * (i / VoicePanelState.LEVEL_BARS.toFloat()) }

    private val states = listOf(
        "listening" to VoicePanelState(loading = false, levels = levels, seconds = 4, text = "今天下午3点在会议室开会。", preview = "请大家带上电"),
        "loading" to VoicePanelState(loading = true, levels = levels.map { it * 0.6f }, seconds = 1),
        "cancel" to VoicePanelState(loading = false, cancelArmed = true, levels = levels, seconds = 6, text = "今天下午三点在会议室开会，"),
        "recognizing" to VoicePanelState(loading = false, recognizing = true, levels = levels, seconds = 8, text = "今天下午3点在会议室开会，"),
        "last10s" to VoicePanelState(loading = false, levels = levels, seconds = 53, text = "…一句很长的话还在继续说，面板上只显示最后几十个字，新出的字总在眼前。"),
    )

    @Test
    fun capturePanels() {
        ActivityScenario.launch(VoicePanelPreviewActivity::class.java).use { scenario ->
            for (dark in listOf(false, true)) {
                for ((name, state) in states) {
                    scenario.onActivity { it.dark = dark; it.panel = state; it.notice = null }
                    shot("${if (dark) "dark" else "light"}-$name")
                }
                scenario.onActivity {
                    it.dark = dark
                    it.panel = null
                    it.notice = VoiceNotice("还没下载语音模型：点这里打开飞地输入法 App 下载", opensApp = true)
                }
                shot("${if (dark) "dark" else "light"}-notice")
            }
        }
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        Thread.sleep(400)
        val full = instrumentation.uiAutomation.takeScreenshot() ?: return
        // 只要下半屏（键盘），缩到一半宽。
        val top = full.height * 11 / 20
        val crop = Bitmap.createBitmap(full, 0, top, full.width, full.height - top)
        val small = Bitmap.createScaledBitmap(crop, crop.width / 2, crop.height / 2, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.PNG, 100, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        b64.chunked(3000).forEachIndexed { i, part -> Log.i(TAG, "$name $i $part") }
        Log.i(TAG, "$name end")
    }

    private companion object {
        const val TAG = "EnclaveShot"
    }
}

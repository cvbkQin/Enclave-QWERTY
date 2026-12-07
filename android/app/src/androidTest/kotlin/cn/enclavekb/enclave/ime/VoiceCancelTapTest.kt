package cn.enclavekb.enclave.ime

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 松手后识别中，语音面板盖着按键区；识别卡住（云端慢、`:voice` 进程没起来）时，
 * 点「✕ 取消」要能马上收起面板，不能让键盘一直打不了字（07-7，12-07 检查）。录音中点它不算（那时靠滑过去松手取消）。
 */
@RunWith(AndroidJUnit4::class)
class VoiceCancelTapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun tapCancelWhileRecognizing() {
        ActivityScenario.launch(VoicePanelPreviewActivity::class.java).use { scenario ->
            scenario.onActivity { it.panel = VoicePanelState(loading = false, seconds = 3) }
            tapCancel(scenario)
            scenario.onActivity { assertEquals("录音中点胶囊不算取消", 0, it.cancelTaps) }

            scenario.onActivity { it.panel = VoicePanelState(loading = false, recognizing = true, seconds = 3, text = "今天下午") }
            tapCancel(scenario)
            scenario.onActivity { assertEquals("识别中点「✕ 取消」", 1, it.cancelTaps) }
        }
    }

    private fun tapCancel(scenario: ActivityScenario<VoicePanelPreviewActivity>) {
        instrumentation.waitForIdleSync()
        Thread.sleep(300)
        var x = 0f
        var y = 0f
        scenario.onActivity {
            val bounds = it.model.voiceCancelBounds
            assertNotNull("面板上有「✕ 取消」", bounds)
            val origin = IntArray(2)
            it.findViewById<View>(android.R.id.content).getLocationOnScreen(origin)
            x = origin[0] + bounds!!.center.x
            y = origin[1] + bounds.center.y
        }
        val t = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        instrumentation.sendPointerSync(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0))
        instrumentation.waitForIdleSync()
    }
}

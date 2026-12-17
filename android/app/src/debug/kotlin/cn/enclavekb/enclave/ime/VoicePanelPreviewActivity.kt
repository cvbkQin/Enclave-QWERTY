package cn.enclavekb.enclave.ime

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.enclavekb.enclave.ime.keyboard.AndroidKeyboardPlatform
import cn.enclavekb.enclave.ime.keyboard.EnclaveKeyboard
import cn.enclavekb.enclave.ime.keyboard.KeyboardModel
import cn.enclavekb.enclave.ime.keyboard.KeyboardOutput

/** 只在 debug 包里：把键盘（07-4）和语音面板（07-7）画在屏幕底部，仪器测试截图给 02 和用户看。 */
class VoicePanelPreviewActivity : ComponentActivity() {
    var panel by mutableStateOf<VoicePanelState?>(VoicePanelState())
    var notice by mutableStateOf<VoiceNotice?>(null)
    var dark by mutableStateOf(false)
    /** 识别中点了几次「✕ 取消」（仪器测试看点击有没有送到）。 */
    var cancelTaps = 0
        private set

    private val output = object : KeyboardOutput {
        override fun send(action: KeyAction) {}
        override fun commitText(text: String) {}
        override fun moveCursor(steps: Int) {}
        override fun switchInputMethod() {}
        override fun hideKeyboard() {}
        override fun mic(down: Boolean) {}
        override fun openApp() {}
        override fun voiceCancel() {
            cancelTaps++
        }
    }

    lateinit var model: KeyboardModel
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = KeyboardModel(AndroidKeyboardPlatform(this), output)
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                EnclaveKeyboard(
                    model,
                    notice?.text,
                    dark,
                    voicePanel = panel,
                    voiceStatusOpensApp = notice?.opensApp == true,
                )
            }
        }
    }
}

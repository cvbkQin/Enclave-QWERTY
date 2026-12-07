package cn.enclavekb.enclave.ime

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration

/** 只在 debug 包里：把键盘和语音面板（07-7）画在屏幕底部，仪器测试截图给 02 和用户看。 */
class VoicePanelPreviewActivity : ComponentActivity() {
    var panel by mutableStateOf<VoicePanelState?>(VoicePanelState())
    var notice by mutableStateOf<VoiceNotice?>(null)
    var dark by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val base = LocalConfiguration.current
            val config = Configuration(base).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
            CompositionLocalProvider(LocalConfiguration provides config) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    KeyboardView(
                        KeyboardUiState(candidates = listOf("你好", "拟好", "泥", "你")),
                        onAction = {},
                        voiceStatus = notice?.text,
                        voicePanel = panel,
                        voiceStatusOpensApp = notice?.opensApp == true,
                    )
                }
            }
        }
    }
}

package cn.enclavekb.enclave.ime.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ime.VoicePanel
import cn.enclavekb.enclave.ime.VoicePanelState

/**
 * 整个键盘（iOS KeyboardView 的按键部分）：拼音行 + 候选栏 + 按键区，竖屏 36 + 44 + 216 = 296 dp；
 * 横屏九宫格只有按键区（拼音和候选在中间那块）。键盘底色一直铺到全面屏导航条下面，按键在导航条上面。
 */
@Composable
fun EnclaveKeyboard(
    model: KeyboardModel,
    voiceStatus: String?,
    dark: Boolean,
    /** 语音面板（07-7）：按住说话时盖在按键区上。 */
    voicePanel: VoicePanelState? = null,
    /** 点工具栏上的语音提示打开主 App（去授权麦克风、下载模型）。 */
    voiceStatusOpensApp: Boolean = false,
) {
    val colors = if (dark) KeyboardColors.Dark else KeyboardColors.Light
    CompositionLocalProvider(LocalKeyboardColors provides colors) {
        val m = model.metrics
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.board)
                .navigationBarsPadding()
                .padding(top = m.boardTop.dp),
        ) {
            if (!model.landscapeSplit) {
                // 横屏全键盘不加拼音行，切法放在候选栏最前面（LN2 ⑥）。
                if (!model.landscape) PinyinRow(model, Modifier.height(m.pinyinRowHeight.dp))
                TopRow(model, voiceStatus, Modifier.height(m.topRow.dp), voiceStatusOpensApp)
            }
            Box {
                KeysArea(model, Modifier.padding(horizontal = m.sidePadding.dp))
                voicePanel?.let { VoicePanel(it, Modifier.matchParentSize(), onCancelBounds = { r -> model.voiceCancelBounds = r }) }
            }
        }
    }
}

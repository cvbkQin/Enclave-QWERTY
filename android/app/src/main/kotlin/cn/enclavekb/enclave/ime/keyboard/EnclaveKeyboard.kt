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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.ai.AiOverlays
import cn.enclavekb.enclave.ime.ai.AiPanelArea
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
    /** 07-8：键盘里的 AI。上面是回答卡 / 提示卡，候选栏那一行是 AI 栏，风格下拉框盖在按键上。 */
    ai: AiController? = null,
) {
    val colors = if (dark) KeyboardColors.Dark else KeyboardColors.Light
    androidx.compose.runtime.LaunchedEffect(voicePanel != null, ai?.target, ai?.gate) {
        model.voiceVisible = voicePanel != null
        if (model.voiceVisible || ai?.gate != null || model.parts?.target != ai?.target) model.leaveParts()
    }
    CompositionLocalProvider(LocalKeyboardColors provides colors) {
        val m = model.metrics
        var rootHeight by remember { mutableFloatStateOf(0f) }
        val density = LocalDensity.current
        Box(Modifier.onSizeChanged { rootHeight = with(density) { it.height.toDp().value } }) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.board)
                .navigationBarsPadding()
                .padding(top = m.boardTop.dp),
        ) {
            if (!model.landscapeSplit) {
                // 07-8 第三轮（02）：同意卡、没配接口卡显示时往下盖住拼音行和 AI 栏那一排，多出来的高度给说明文字；
                // 点「取消」卡片收起后 AI 栏再出来。按键区不动。
                val gateCovers = ai?.gate != null
                val covered = if (gateCovers) (if (!model.landscape) m.pinyinRowHeight else 0f) + m.topRow else 0f
                if (ai != null) AiPanelArea(ai, model, covered)
                if (!gateCovers) {
                    // 横屏全键盘不加拼音行，切法放在候选栏最前面（LN2 ⑥）。
                    if (!model.landscape) PinyinRow(model, Modifier.height(m.pinyinRowHeight.dp))
                    TopRow(model, voiceStatus, Modifier.height(m.topRow.dp), voiceStatusOpensApp, ai, voiceActive = voicePanel != null)
                }
            }
            Box {
                // 横屏九宫格：AI 栏、回答卡、提示卡都在按键中间那块里（LandscapeMiddle），上面什么都不加。
                KeysArea(model, Modifier.padding(horizontal = m.sidePadding.dp), ai)
                voicePanel?.let { VoicePanel(it, Modifier.matchParentSize(), onCancelBounds = { r -> model.voiceCancelBounds = r }, onCancelTap = model::voiceCancel) }
            }
        }
            if (ai != null) AiOverlays(ai, rootHeight, Modifier.matchParentSize())
            // 长按候选的小气泡（CL1–CL3）：往下盖在按键上，点气泡外面只关气泡。
            CandidateMenuOverlay(model, Modifier.matchParentSize())
        }
    }
}

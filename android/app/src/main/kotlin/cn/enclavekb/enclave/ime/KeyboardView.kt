package cn.enclavekb.enclave.ime

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 大小写：关、只大写下一个字母、锁定大写。 */
enum class ShiftState { OFF, ONCE, LOCKED }

/** 键盘界面要显示的全部状态。 */
data class KeyboardUiState(
    val chinese: Boolean = true,
    val shift: ShiftState = ShiftState.OFF,
    val preedit: String = "",
    val candidates: List<String> = emptyList(),
    val enterLabel: String = "换行",
    /** 词库还没在主 App 里部署：候选栏显示提示，字母原样上屏。 */
    val needsDeploy: Boolean = false,
)

/** 只属于界面的操作（不进引擎）。 */
sealed interface UiAction {
    data class Key(val action: KeyAction) : UiAction
    data object Shift : UiAction
    data object ToggleLanguage : UiAction
    data object OpenApp : UiAction
    /** 麦克风键按下、松开（07-3 按住说话）。 */
    data object MicDown : UiAction
    data object MicUp : UiAction
    /** 按着麦克风键时手指滑进（true）或滑出（false）上方的取消区（07-7）。 */
    data class MicSlide(val cancel: Boolean) : UiAction
}

private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val keyboardBackground = Color(0xFFD1D3D9)
private val functionKey = Color(0xFFADB1BA)

/**
 * P0 的 26 键全键盘和候选栏。样式是占位的，等 02 出图、用户确认后再做。
 * 语音键（07-3）放在最下面一行空格左边。
 */
@Composable
fun KeyboardView(
    state: KeyboardUiState,
    onAction: (UiAction) -> Unit,
    voiceStatus: String? = null,
    /** 语音面板（07-7），按住麦克风键时盖在字母键上。 */
    voicePanel: VoicePanelState? = null,
    /** 点候选栏上的语音提示打开主 App（去授权麦克风、下载模型）。 */
    voiceStatusOpensApp: Boolean = false,
) {
    val send: (KeyAction) -> Unit = { onAction(UiAction.Key(it)) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(keyboardBackground)
            .navigationBarsPadding()
            .padding(horizontal = 3.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CandidateBar(state, onAction, voiceStatus, voiceStatusOpensApp)
        // 字母键三行包一层 Box，语音面板（07-7）盖在上面；麦克风键在下面一行，按着的手指不受影响。
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEachIndexed { i, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        when (i) {
                            1 -> Spacer(Modifier.weight(0.5f))
                            2 -> {
                                val label = when (state.shift) {
                                    ShiftState.OFF -> "⇧"
                                    ShiftState.ONCE -> "⬆"
                                    ShiftState.LOCKED -> "⇪"
                                }
                                Key(label, Modifier.weight(1.4f), "大小写", functionKey) { onAction(UiAction.Shift) }
                            }
                        }
                        row.forEach { c ->
                            val ch = if (state.shift != ShiftState.OFF) c.uppercaseChar() else c
                            Key(ch.toString(), Modifier.weight(1f), "key_$c") { send(KeyAction.Letter(ch)) }
                        }
                        when (i) {
                            1 -> Spacer(Modifier.weight(0.5f))
                            2 -> Key("⌫", Modifier.weight(1.4f), "退格", functionKey, repeat = true) { send(KeyAction.Backspace) }
                        }
                    }
                }
            }
            voicePanel?.let { VoicePanel(it, Modifier.matchParentSize()) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Key(if (state.chinese) "中" else "英", Modifier.weight(1.4f), "中英切换", functionKey) {
                onAction(UiAction.ToggleLanguage)
            }
            Key(if (state.chinese) "，" else ",", Modifier.weight(1f), "逗号") { send(KeyAction.Punct("，", ",")) }
            MicKey(Modifier.weight(1f), onAction)
            Key(if (state.chinese) "空格" else "space", Modifier.weight(3.6f), "空格") { send(KeyAction.Space) }
            Key(if (state.chinese) "。" else ".", Modifier.weight(1f), "句号") { send(KeyAction.Punct("。", ".")) }
            Key(state.enterLabel, Modifier.weight(1.8f), "回车", functionKey) { send(KeyAction.Enter) }
        }
    }
}

@Composable
private fun CandidateBar(state: KeyboardUiState, onAction: (UiAction) -> Unit, voiceStatus: String?, voiceStatusOpensApp: Boolean = false) {
    Column(Modifier.fillMaxWidth().height(58.dp)) {
        Text(
            state.preedit,
            Modifier.fillMaxWidth().height(18.dp).padding(horizontal = 8.dp),
            fontSize = 13.sp,
            color = Color(0xFF555555),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        when {
            // 语音状态（正在听、识别中、提示）优先显示。
            voiceStatus != null -> Box(
                Modifier.fillMaxWidth().height(40.dp).clickable(enabled = voiceStatusOpensApp) { onAction(UiAction.OpenApp) },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    voiceStatus,
                    Modifier.padding(horizontal = 8.dp),
                    fontSize = 15.sp,
                    color = if (voiceStatusOpensApp) Color(0xFF8A4B00) else Color(0xFF333333),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.needsDeploy -> Box(
                Modifier.fillMaxWidth().height(40.dp).clickable { onAction(UiAction.OpenApp) },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("词库还没部署，点这里打开飞地输入法 App 部署", Modifier.padding(horizontal = 8.dp), fontSize = 15.sp, color = Color(0xFF8A4B00))
            }
            else -> LazyRow(
                Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = "候选栏" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(state.candidates) { index, text ->
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .clickable { onAction(UiAction.Key(KeyAction.Candidate(index))) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text, fontSize = 20.sp, color = if (index == 0) Color(0xFF0A60FF) else Color.Black)
                    }
                }
            }
        }
    }
}

/**
 * 一个键。按下就震动（系统「按键震动」关了就不震），抬起时触发；
 * repeat 的键（退格）按下就触发一次，按住 400 ms 后每 50 ms 连发。
 */
@Composable
private fun Key(
    label: String,
    modifier: Modifier,
    description: String,
    color: Color = Color.White,
    repeat: Boolean = false,
    onPress: () -> Unit,
) {
    val view = LocalView.current
    val currentOnPress by rememberUpdatedState(onPress)
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(46.dp)
            .background(if (pressed) Color(0xFF9EA3AD) else color, RoundedCornerShape(6.dp))
            .semantics { contentDescription = description }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    try {
                        if (repeat) {
                            currentOnPress()
                            // null：到时间还按着；true：抬起或取消了。
                            var ended = withTimeoutOrNull(400) { waitForUpOrCancellation(); true }
                            while (ended == null) {
                                currentOnPress()
                                ended = withTimeoutOrNull(50) { waitForUpOrCancellation(); true }
                            }
                        } else if (waitForUpOrCancellation() != null) {
                            currentOnPress()
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = if (label.length > 2) 15.sp else 20.sp, color = Color.Black, maxLines = 1)
    }
}

/**
 * 麦克风键（07-3，07-7 加上滑取消）：按住录音，松开识别；按着往上滑出键的上沿 [MIC_CANCEL_DP] 以上（滑到语音面板上）
 * 算取消，滑回来又恢复。手势被系统取消时也当松手处理。
 */
@Composable
private fun MicKey(modifier: Modifier, onAction: (UiAction) -> Unit) {
    val view = LocalView.current
    val currentOnAction by rememberUpdatedState(onAction)
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(46.dp)
            .background(if (pressed) Color(0xFF9EA3AD) else functionKey, RoundedCornerShape(6.dp))
            .semantics { contentDescription = "按住说话" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    currentOnAction(UiAction.MicDown)
                    val threshold = MIC_CANCEL_DP.dp.toPx()
                    var armed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val nowArmed = change.position.y < -threshold
                            if (nowArmed != armed) {
                                armed = nowArmed
                                if (armed) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                currentOnAction(UiAction.MicSlide(armed))
                            }
                            change.consume()
                        }
                    } finally {
                        pressed = false
                        currentOnAction(UiAction.MicUp)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("🎤", fontSize = 18.sp, maxLines = 1)
    }
}

/** 手指滑出麦克风键上沿多少 dp 算进了取消区。 */
private const val MIC_CANCEL_DP = 24

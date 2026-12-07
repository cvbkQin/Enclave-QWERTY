package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.ime.keyboard.desc
import cn.enclavekb.enclave.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.ime.keyboard.KeyboardColors
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors

/**
 * 语音面板的配色（07-7）：底色、卡片、文字跟键盘（07-4 的 [KeyboardColors]，取自 iOS 0.98）一致；
 * 主色是品牌紫，最后 10 秒用橙色，取消用系统红（02 12-07 定，design/android-voice/对照-07-7.md）。
 */
private class VoiceColors(k: KeyboardColors) {
    val background = k.board
    val card = k.key
    val text = k.text
    val hint = k.secondary
    /** 品牌紫（02 定：iOS 键盘里蓝色只给 AI 问答卡）：#5B4BE8 / #B4A9FF。 */
    val accent = k.purpleText
    /** 最后 10 秒的提醒：#FF9F0A。 */
    val warn = Color(0xFFFF9F0A)
    /** 「✕ 取消」胶囊的灰底。 */
    val capsule = k.board
    val cancel = if (k.dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    val cancelFill = if (k.dark) Color(0xFF4A2422) else Color(0xFFFFECEB)
}

/**
 * 按住「按住说话」时盖在按键区上的语音面板（07-7）：状态、边说边出的文字、音量条、取消提示。
 * 手指一直按在上面工具栏的「按住说话」上；滑到面板上算取消（面板变红），松手取消。
 */
@Composable
fun VoicePanel(
    state: VoicePanelState,
    modifier: Modifier = Modifier,
    /** 「✕ 取消」胶囊在根布局里的位置，按住说话的手势用它判断手指有没有滑到上面。 */
    onCancelBounds: (Rect) -> Unit = {},
    /** 松手后识别中点「✕ 取消」：不等了（云端慢、网络卡时不用干等，面板也不再挡着按键）。 */
    onCancelTap: () -> Unit = {},
) {
    val c = VoiceColors(LocalKeyboardColors.current)
    val tint = if (state.cancelArmed) c.cancel else c.accent
    val status = when {
        state.cancelArmed -> stringResource(R.string.ime_voice_cancel_armed)
        state.recognizing -> stringResource(R.string.ime_voice_recognizing)
        state.loading -> stringResource(R.string.ime_voice_loading)
        else -> stringResource(R.string.ime_voice_listening)
    }
    val remaining = state.maxSeconds - state.seconds
    val nearEnd = remaining <= 10 && !state.recognizing
    val hint = when {
        state.cancelArmed || state.recognizing -> ""
        remaining <= 10 -> stringResource(R.string.ime_voice_seconds_left, remaining)
        else -> stringResource(R.string.ime_voice_hint)
    }
    Box(
        modifier
            .background(c.background)
            // 面板下面是字母键：按着麦克风键时别的手指点到面板上不能打出字。
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
            .padding(horizontal = 3.dp, vertical = 2.dp),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(if (state.cancelArmed) c.cancelFill else c.card, RoundedCornerShape(8.5.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .desc(stringResource(R.string.ime_voice_panel)),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    status,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = tint,
                )
                Spacer(Modifier.weight(1f))
                Text("%d:%02d".format(state.seconds / 60, state.seconds % 60), fontSize = 13.sp, color = if (nearEnd) c.warn else c.hint)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                if (state.text.isEmpty() && state.preview.isEmpty()) {
                    Text(if (state.recognizing) "" else stringResource(R.string.ime_voice_speak), fontSize = 18.sp, color = c.hint)
                } else {
                    // 定稿的句子用正文色，正在说的这句（预览，还会变）用灰色。
                    // 长句只显示最后几十个字，新出的字总在眼前。
                    val total = state.text.length + state.preview.length
                    val cut = (total - 89).coerceAtLeast(0)
                    val done = state.text.drop(cut)
                    val pending = state.preview.drop((cut - state.text.length).coerceAtLeast(0))
                    val shown = buildAnnotatedString {
                        if (cut > 0) append("…")
                        append(done)
                        withStyle(SpanStyle(color = c.hint)) { append(pending) }
                    }
                    Text(shown, fontSize = 18.sp, color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            LevelBars(state.levels, if (state.recognizing) c.hint else tint, Modifier.fillMaxWidth().height(26.dp))
            if (hint.isNotEmpty()) {
                Text(hint, Modifier.fillMaxWidth(), fontSize = 12.sp, color = if (nearEnd) c.warn else c.hint, textAlign = TextAlign.Center)
            }
            // 「✕ 取消」胶囊：高 32、灰底；手指滑上来变红底白字（02 定）。
            // 松手后识别中也留着，点一下就取消（12-07 检查：识别卡住时面板会一直挡着按键）。
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(
                    Modifier
                        .height(32.dp)
                        .onGloballyPositioned { onCancelBounds(it.boundsInRoot()) }
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = state.recognizing, onClick = onCancelTap)
                        .background(if (state.cancelArmed) c.cancel else c.capsule, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp)
                        .desc(stringResource(R.string.ime_voice_cancel_desc)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.ime_voice_cancel), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (state.cancelArmed) Color.White else c.text)
                }
            }
        }
    }
}

/** 音量条：每 0.1 秒一根，最新的在右边，上下对称。 */
@Composable
private fun LevelBars(levels: List<Float>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (levels.isEmpty()) return@Canvas
        val slot = size.width / levels.size
        val barWidth = (slot * 0.55f).coerceAtMost(6.dp.toPx())
        val minHeight = 3.dp.toPx()
        levels.forEachIndexed { i, level ->
            val h = (minHeight + (size.height - minHeight) * level).coerceAtMost(size.height)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * slot + (slot - barWidth) / 2, (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

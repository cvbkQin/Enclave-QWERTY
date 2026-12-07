package cn.enclavekb.enclave.ime

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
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

/**
 * 语音面板的配色（07-7），取自 iOS 0.98 的 KeyStyle / Brand：
 * 键盘底 #E3E4E9 / #222223，卡片同字符键 白 / #474749，蓝色同 iOS 开关的 #2F7BF6 / #5EA0FF，取消用系统红。
 * 安卓版键盘整体配色由 07-4 统一，到时换成共用的颜色表。
 */
private class VoiceColors(dark: Boolean) {
    val background = if (dark) Color(0xFF222223) else Color(0xFFE3E4E9)
    val card = if (dark) Color(0xFF474749) else Color.White
    val text = if (dark) Color.White else Color(0xFF1C1C1E)
    val hint = if (dark) Color(0xFFAEAEB2) else Color(0xFF8E8E93)
    val accent = if (dark) Color(0xFF5EA0FF) else Color(0xFF2F7BF6)
    val cancel = if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    val cancelFill = if (dark) Color(0xFF4A2422) else Color(0xFFFFECEB)
}

/**
 * 按住麦克风键时盖在字母键上的语音面板（07-7）：状态、边说边出的文字、音量条、取消提示。
 * 手指一直按在下面一行的麦克风键上；往上滑到面板上算取消（面板变红），松手取消。
 */
@Composable
fun VoicePanel(state: VoicePanelState, modifier: Modifier = Modifier) {
    val c = VoiceColors(isSystemInDarkTheme())
    val tint = if (state.cancelArmed) c.cancel else c.accent
    val status = when {
        state.cancelArmed -> "松开手指，取消输入"
        state.recognizing -> "识别中…"
        state.loading -> "正在准备语音模型，可以先说"
        else -> "正在听…"
    }
    val remaining = state.maxSeconds - state.seconds
    val hint = when {
        state.cancelArmed || state.recognizing -> ""
        remaining <= 10 -> "还能说 $remaining 秒"
        else -> "松开识别 · 手指上滑到这里取消"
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
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { contentDescription = "语音输入面板" },
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                Text("%d:%02d".format(state.seconds / 60, state.seconds % 60), fontSize = 13.sp, color = c.hint)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                if (state.text.isEmpty() && state.preview.isEmpty()) {
                    Text(if (state.recognizing) "" else "请说话", fontSize = 18.sp, color = c.hint)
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
                Text(hint, Modifier.fillMaxWidth(), fontSize = 12.sp, color = c.hint, textAlign = TextAlign.Center)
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

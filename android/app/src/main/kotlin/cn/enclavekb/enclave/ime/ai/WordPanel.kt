package cn.enclavekb.enclave.ime.ai

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.WordToken
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.dpSp
import kotlin.math.abs

/** 借用按键区，不改变键盘总高。坐标保存在词区内，不保留原文到会话或剪贴板。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordPanel(ai: AiController, landscape: Boolean) {
    val tokens = ai.words ?: return
    val colors = LocalKeyboardColors.current
    val picked = ai.picked
    val enabled = picked.isNotEmpty() && !ai.pickingBusy
    val all = picked.size == tokens.size
    val scroll = rememberScrollState()
    val frames = remember(tokens) { arrayOfNulls<Rect>(tokens.size) }
    val auto = ai.settings.closeAfterPicking
    val closeText = L("插入/复制后关闭", "Close after use", "操作後に閉じる")
    Column(Modifier.fillMaxSize().background(if (colors.dark) Color(0xFF292735) else Color(0xFFF1F0FC))
        .border(1.dp, colors.purple.copy(alpha = 0.22f)).padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(if (landscape) 32.dp else 38.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (picked.isEmpty()) L("点选，横划连选，竖划滚动", "Tap or swipe sideways", "タップ・横なぞりで選択")
                else L("已选 ${picked.size} 个", "${picked.size} selected", "${picked.size} 個選択"),
                Modifier.weight(1f), fontSize = dpSp(12f), color = colors.secondary, maxLines = 1)
            Text(closeText, fontSize = dpSp(11.5f), color = colors.secondary, maxLines = 1)
            Switch(auto, { ai.toggleCloseAfterPicking() }, Modifier.padding(start = 4.dp).semantics { contentDescription = closeText },
                colors = SwitchDefaults.colors(checkedTrackColor = colors.purple))
        }
        Box(Modifier.fillMaxWidth().weight(1f).wordSweep(ai, frames, scroll).verticalScroll(scroll)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tokens.forEachIndexed { index, token ->
                    val on = index in picked
                    Box(Modifier.onGloballyPositioned { frames[index] = Rect(it.positionInParent(), it.size.toSize()) }
                        .clip(RoundedCornerShape(8.dp)).background(if (on) colors.purple else colors.key)
                        .semantics { selected = on }
                        .clickable(enabled = !ai.pickingBusy) {
                            ai.updatePicked(if (on) ai.picked - index else ai.picked + index)
                            ai.keyFeedback()
                        }.padding(horizontal = 8.dp, vertical = 5.dp)) {
                        Text(token.text, color = when {
                            on -> Color.White
                            token.punctuation -> colors.secondary
                            else -> colors.text
                        }, fontSize = dpSp(15f))
                    }
                }
            }
        }
        Row(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(if (landscape) 30.dp else 36.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            @Composable
            fun Button(label: String, weight: Float, on: Boolean, fill: Color?, action: () -> Unit) {
                Box(Modifier.weight(weight).fillMaxHeight().clip(RoundedCornerShape(9.dp))
                    .background(if (on) fill ?: colors.key else colors.key.copy(alpha = 0.55f))
                    .clickable(enabled = on, onClick = action), contentAlignment = Alignment.Center) {
                    Text(label, color = when {
                        !on -> colors.secondary
                        fill != null -> Color.White
                        else -> colors.text
                    }, fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Button(L("插入", "Insert", "挿入"), 1.5f, enabled, colors.purple) { ai.useWords(true) }
            Button(L("复制", "Copy", "コピー"), 1.5f, enabled, Color(0xFF078678)) { ai.useWords(false) }
            Button(if (all) L("全不选", "Clear", "解除") else L("全选", "All", "全選択"), 1f, !ai.pickingBusy, null) {
                ai.updatePicked(if (all) emptySet() else tokens.indices.toSet())
            }
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(colors.key)
                .clickable(onClick = ai::closeWords).semantics { contentDescription = L("关闭分词", "Close", "閉じる") },
                contentAlignment = Alignment.Center) {
                Text("×", color = colors.text, fontSize = dpSp(22f))
            }
        }
    }
}

/** 记录真实按下点，慢划或越过窄词也选中起点。纵向交给滚动；横划后允许折返、跨行和停在边缘滚动。 */
private fun Modifier.wordSweep(ai: AiController, frames: Array<Rect?>, scroll: ScrollState) = pointerInput(frames) {
    awaitEachGesture {
        val down = awaitFirstDown(false, PointerEventPass.Initial)
        val origin = down.position + Offset(0f, scroll.value.toFloat())
        val start = frames.indexOfFirst { it?.inflate(2.dp.toPx())?.contains(origin) == true }
        if (start < 0 || ai.pickingBusy) return@awaitEachGesture
        val base = ai.picked
        var sweeping = false
        var last = start
        var pos = down.position
        val edge = 32.dp.toPx()
        while (true) {
            val event = if (sweeping) withTimeoutOrNull(16L) { awaitPointerEvent(PointerEventPass.Initial) }
                else awaitPointerEvent(PointerEventPass.Initial)
            if (event != null) {
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                pos = change.position
                if (!sweeping) {
                    if (!change.pressed) break
                    val move = pos - down.position
                    if (move.getDistance() < minOf(10.dp.toPx(), viewConfiguration.touchSlop)) continue
                    if (abs(move.y) >= 0.6f * abs(move.x)) break
                    sweeping = true
                    ai.updatePicked(WordToken.sweep(base, start, start))
                }
                change.consume()
                if (!change.pressed) break
            } else {
                val speed = when {
                    pos.y < edge -> pos.y - edge
                    pos.y > size.height - edge -> pos.y - size.height + edge
                    else -> 0f
                }
                scroll.dispatchRawDelta(speed.coerceIn(-edge, edge) * 0.2f)
            }
            val point = pos + Offset(0f, scroll.value.toFloat())
            val row = frames[last] ?: continue
            val y = if (point.y in (row.top - 5.dp.toPx())..(row.bottom + 5.dp.toPx())) row.center.y else point.y
            var best = last
            var distance = Float.MAX_VALUE
            frames.forEachIndexed { index, rect ->
                if (rect != null && y in (rect.top - 3.dp.toPx())..(rect.bottom + 3.dp.toPx())) {
                    val gap = abs(point.x - point.x.coerceIn(rect.left, rect.right))
                    if (gap < distance) {
                        distance = gap
                        best = index
                    }
                }
            }
            if (last != best) {
                last = best
                ai.updatePicked(WordToken.sweep(base, start, last))
            }
        }
    }
}

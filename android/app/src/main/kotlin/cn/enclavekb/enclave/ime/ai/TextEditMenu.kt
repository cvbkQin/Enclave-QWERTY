package cn.enclavekb.enclave.ime.ai

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.dpSp

/** 竖滑先越过触摸阈值时由 ScrollState 接手，不能在松手时再触发长按或三击。 */
internal fun Modifier.textGestures(
    text: String,
    onLong: (Offset) -> Unit,
    onTap: (Offset, Int) -> Unit,
) = pointerInput(text) {
    var lastTime = 0L
    var lastPoint = Offset.Zero
    var count = 0
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val finished = withTimeoutOrNull(450L) {
            while (true) {
                val event = awaitPointerEvent()
                val up = event.changes.firstOrNull { it.id == down.id } ?: break
                if (up.isConsumed || (up.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    count = 0
                    break
                }
                if (up.pressed) continue
                up.consume()
                val near = (down.position - lastPoint).getDistance() < 32.dp.toPx()
                count = if (near && down.uptimeMillis - lastTime <= viewConfiguration.doubleTapTimeoutMillis) count + 1 else 1
                lastTime = up.uptimeMillis
                lastPoint = up.position
                onTap(up.position, count)
                break
            }
            true
        }
        if (finished == null) {
            count = 0
            onLong(down.position)
            do {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

internal fun Modifier.selectionHandles(
    ai: AiController,
    color: Color,
    scroll: ScrollState,
    layout: () -> TextLayoutResult?,
): Modifier = drawWithContent {
    drawContent()
    val result = layout() ?: return@drawWithContent
    if (!ai.cardSelected || result.layoutInput.text.text != ai.cardDraft) return@drawWithContent
    for (start in listOf(true, false)) {
        val box = result.getCursorRect(if (start) ai.cardStart else ai.cardCaret)
        drawLine(color, box.topCenter, box.bottomCenter, 2.dp.toPx())
        drawCircle(color, 5.dp.toPx(), if (start) box.topCenter else box.bottomCenter)
    }
}.pointerInput(ai.cardSelected) {
    if (!ai.cardSelected) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val result = layout() ?: return@awaitEachGesture
        if (!ai.cardSelected || result.layoutInput.text.text != ai.cardDraft) return@awaitEachGesture
        val from = result.getCursorRect(ai.cardStart).topCenter
        val to = result.getCursorRect(ai.cardCaret).bottomCenter
        val a = (down.position - from).getDistance()
        val b = (down.position - to).getDistance()
        if (minOf(a, b) > 18.dp.toPx()) return@awaitEachGesture
        val start = a <= b
        val delta = result.getCursorRect(if (start) ai.cardStart else ai.cardCaret).center - down.position
        down.consume()
        ai.dismissEditMenu()
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            if (!change.pressed) break
            val pos = change.position + delta
            val viewY = pos.y - scroll.value
            val edge = 12.dp.toPx()
            if (viewY < edge) scroll.dispatchRawDelta(-edge)
            else if (viewY > scroll.viewportSize - edge) scroll.dispatchRawDelta(edge)
            ai.dragCardHandle(start, result.getOffsetForPosition(pos))
        }
        ai.showEditMenu()
    }
}

/** 菜单放在键盘根视图上，不开新窗口，避免在 IME 抢走宿主焦点。 */
@Composable
internal fun EditMenuAnchor(ai: AiController, layout: TextLayoutResult?, origin: Offset, start: Int, end: Int) {
    val fallback = with(LocalDensity.current) { 25.dp.toPx() }
    LaunchedEffect(ai.editMenu, layout, origin, start, end) {
        if (!ai.editMenu) return@LaunchedEffect
        val last = layout?.getCursorRect(end.coerceIn(0, layout.layoutInput.text.length))
        val first = layout?.getCursorRect(start.coerceIn(0, layout.layoutInput.text.length))
        val x = when {
            last == null || first == null -> 0f
            first.top == last.top -> (first.left + last.left) / 2f
            else -> last.left / 2f
        }
        ai.menuX = origin.x + x
        ai.menuY = origin.y + (last?.bottom ?: fallback)
    }
}

@Composable
internal fun TextEditMenu(ai: AiController, modifier: Modifier) {
    val card = ai.target == AiController.Target.CARD
    val selected = if (card) ai.cardSelected else ai.askSelected
    val all = if (card) ai.cardStart == 0 && ai.cardCaret == ai.cardDraft.length else ai.askSelected
    val nonempty = (if (card) ai.cardDraft else ai.instruction).isNotEmpty()
    val actions = buildList<Pair<String, () -> Unit>> {
        if (selected) {
            add(L("剪切", "Cut", "カット") to { ai.copySelection(true) })
            add(L("复制", "Copy", "コピー") to { ai.copySelection(false) })
        } else if (card && nonempty) {
            add(L("选择", "Select", "選択") to { ai.selectWordInCard(ai.cardCaret) })
        }
        if (!card && !all && nonempty) add(L("全选", "Select all", "すべて選択") to ai::selectAllText)
        if (ai.canPaste) add(L("粘贴", "Paste", "ペースト") to ai::pasteSelection)
        if (card && !all && nonempty) add(L("全选", "Select all", "すべて選択") to ai::selectAllText)
    }
    if (actions.isEmpty()) return
    val colors = LocalKeyboardColors.current
    BoxWithConstraints(modifier) {
        val width = minOf((actions.size * 76).dp, maxWidth - 16.dp)
        val x = with(LocalDensity.current) { ai.menuX.toDp() }
        val y = with(LocalDensity.current) { ai.menuY.toDp() }
        val left = (x - width / 2).coerceIn(8.dp, maxOf(8.dp, maxWidth - width - 8.dp))
        val top = (y + 5.dp).coerceIn(4.dp, maxOf(4.dp, maxHeight - 40.dp))
        Box(Modifier.offset(left + (x - left - 4.dp).coerceIn(12.dp, maxOf(12.dp, width - 20.dp)), top - 4.dp)
            .size(8.dp).rotate(45f).background(colors.key))
        Row(Modifier.offset(left, top).width(width).height(36.dp)
            .shadow(4.dp, RoundedCornerShape(18.dp)).background(colors.key),
            verticalAlignment = Alignment.CenterVertically) {
            actions.forEachIndexed { index, (label, action) ->
                if (index > 0) Spacer(Modifier.width(1.dp).height(16.dp).background(aiColors().hair))
                Box(Modifier.weight(1f).fillMaxHeight().clickable(onClick = action), contentAlignment = Alignment.Center) {
                    Text(label, color = colors.text, fontSize = dpSp(13f), maxLines = 1)
                }
            }
        }
    }
}

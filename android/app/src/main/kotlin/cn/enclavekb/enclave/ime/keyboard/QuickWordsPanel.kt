package cn.enclavekb.enclave.ime.keyboard

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.clipboard.ClipItem
import cn.enclavekb.enclave.logic.common.PhraseDisplay
import cn.enclavekb.enclave.words.KeyboardPhrase

/** 「新」标记、竖条圆点的主色：浅色 #5B4BE8，深色 #8B7CF6（iOS ClipboardList.badgeFill）。 */
private fun badgeFill(colors: KeyboardColors) = if (colors.dark) Color(0xFF8B7CF6) else Color(0xFF5B4BE8)

private const val HEADER_HEIGHT = 36f
private const val DIVIDER_WIDTH = 14f
private const val MENU_WIDTH = 200f
private const val MENU_ROW = 40f

/**
 * 「常用 / 剪贴板」面板（iOS KeysPanels.swift 的 QuickWordsPanel，对齐清单第 62 条，CW2、CW3）：
 * 左「常用语 N」、右「剪贴板 N · 清空」，默认各 1/2。中间分割线按住左右拖：松手在 1/3、1/2、2/3 附近吸附；
 * 任一栏小于 1/6 收成竖条，点竖条恢复 1/2；比例记住。底排 返回、空格、⌫、回车，和九宫格底排对齐。
 */
@Composable
fun QuickWordsPanel(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val quick = model.quick
    val m = model.metrics
    // 两栏和底排的左右边缘对齐九宫格的键（iOS KeyboardWordsLayout.sideMargin 7 - sidePadding）。
    val sideInset = m.nineSideMargin - m.sidePadding
    var dragSplit by remember { mutableStateOf<Float?>(null) }
    // 每条记录和面板在屏幕上的位置（放长按菜单用）；只在弹菜单时读，不用 State，免得每次排版都重画。
    val rows = remember { HashMap<String, Rect>() }
    val panel = remember { arrayOf(Rect.Zero) }
    val density = LocalDensity.current.density
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.board)
            .onGloballyPositioned { panel[0] = it.boundsInRoot() },
    ) {
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = sideInset.dp)) {
                val inner = maxWidth.value
                val available = inner - DIVIDER_WIDTH
                val split = dragSplit ?: quick.split
                val (left, right) = QuickSplit.widths(dragSplit?.coerceIn(0.001f, 0.999f) ?: split, available)
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(left.dp).fillMaxHeight()) {
                        if (dragSplit == null && QuickSplit.collapsedSide(split) == QuickSplit.Side.PHRASES) {
                            Strip("常用语") { quick.changeSplit(QuickSplit.STANDARD) }
                        } else {
                            PhraseColumn(model, left / inner)
                        }
                    }
                    Divider(
                        dragging = dragSplit != null,
                        bubble = dragSplit?.let { "常用 ${QuickSplit.fraction(it)} · 剪贴板 ${QuickSplit.fraction(1 - it)}" },
                        onStart = { dragSplit = split.coerceIn(0f, 1f); quick.menu = null },
                        onDrag = { dx -> dragSplit = ((dragSplit ?: split) + dx / density / maxOf(available, 1f)).coerceIn(0f, 1f) },
                        onEnd = {
                            dragSplit?.let { raw ->
                                val (settled, _) = QuickSplit.settle(raw)
                                quick.changeSplit(settled)
                            }
                            dragSplit = null
                        },
                    )
                    Box(Modifier.width(right.dp).fillMaxHeight()) {
                        if (dragSplit == null && QuickSplit.collapsedSide(split) == QuickSplit.Side.CLIPBOARD) {
                            Strip("剪贴板", dot = quick.hasNew) {
                                quick.changeSplit(QuickSplit.STANDARD)
                            }
                        } else {
                            ClipboardColumn(model) { id, rect -> rows[id] = rect }
                        }
                    }
                }
            }
            BottomRow(model, sideInset)
        }
        // 长按剪贴板一条弹出的菜单：点菜单外面只收起菜单。
        val open = quick.menu?.let { id -> quick.clips.firstOrNull { it.id == id } }
        val rect = quick.menu?.let { rows[it] }
        if (open != null && rect != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { quick.menu = null } },
            )
            val panelBounds = panel[0]
            val panelW = panelBounds.width / density
            val panelH = panelBounds.height / density
            val rowLeft = (rect.left - panelBounds.left) / density
            val rowTop = (rect.top - panelBounds.top) / density
            val rowBottom = (rect.bottom - panelBounds.top) / density
            val height = MENU_ROW * 4 + 9 + 12
            val x = (rowLeft + 40).coerceIn(0f, maxOf(panelW - MENU_WIDTH, 0f))
            val below = rowBottom + 6
            val y = (if (below + height <= panelH) below else rowTop - height - 6).coerceIn(0f, maxOf(panelH - height, 0f))
            ClipMenu(model, open, Modifier.offset(x.dp, y.dp))
        }
    }
}

/** 收起那一栏：竖排写栏名；点一下两栏恢复各 1/2。剪贴板收起时有新复制的内容，右上角一个 7 dp 主色圆点。 */
@Composable
private fun Strip(title: String, dot: Boolean = false, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Box(
        Modifier
            .fillMaxSize()
            .padding(top = HEADER_HEIGHT.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.key.copy(alpha = 0.7f))
            .clickable(onClick = onTap)
            .semantics { contentDescription = "$title，点一下恢复两栏各一半" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            for (c in title) Text(c.toString(), fontSize = dpSp(13f), fontWeight = FontWeight.SemiBold, color = colors.secondary)
        }
        if (dot) {
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(7.dp).clip(CircleShape).background(badgeFill(colors)))
        }
    }
}

/** 1 dp 竖线 + 中间把手（6×34，次要色 55%）。拖动时竖线和把手变紫，把手 8×40，上面黑底小气泡写比例。 */
@Composable
private fun Divider(dragging: Boolean, bubble: String?, onStart: () -> Unit, onDrag: (Float) -> Unit, onEnd: () -> Unit) {
    val colors = LocalKeyboardColors.current
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier
            .zIndex(2f)
            .width(DIVIDER_WIDTH.dp)
            .fillMaxHeight()
            .semantics { contentDescription = "分割线" }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { onStart() },
                    onDragEnd = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onEnd() },
                    onDragCancel = onEnd,
                ) { change, dx ->
                    change.consume()
                    onDrag(dx)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 6.dp).background(if (dragging) colors.purple else colors.separator))
        Box(
            Modifier
                .size(if (dragging) 8.dp else 6.dp, if (dragging) 40.dp else 34.dp)
                .clip(CircleShape)
                .background(if (dragging) colors.purple else colors.secondary.copy(alpha = 0.55f)),
        )
        if (bubble != null) {
            Text(
                bubble,
                Modifier
                    .align(Alignment.TopCenter)
                    .wrapContentWidth(unbounded = true)
                    .offset(y = 4.dp)
                    .background(Color.Black.copy(alpha = 0.82f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                fontSize = dpSp(12f), fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, softWrap = false,
            )
        }
    }
}

private fun displayName(display: PhraseDisplay) = when (display) {
    PhraseDisplay.BOTH -> "标题和内容"
    PhraseDisplay.TITLE -> "标题"
    PhraseDisplay.CONTENT -> "内容"
}

private fun flattened(text: String) = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')

/**
 * 左栏：常用语。栏头「常用语 N」，右边切换钮「⇄ 标题和内容」：栏宽小于 45% 只留 ⇄，小于 20% 不显示。
 * 标题和内容：上行标题（紫色粗体）、下行内容（次要色一行）；没标题的只显示内容（最多两行）。标题：像标签一样一行排多个。内容：最多两行。
 * 点一条上屏并回到键盘。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhraseColumn(model: KeyboardModel, fraction: Float) {
    val colors = LocalKeyboardColors.current
    val quick = model.quick
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("常用语", fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1)
            if (quick.phrases.isNotEmpty()) {
                Text(" ${quick.phrases.size}", fontSize = dpSp(13f), color = colors.secondary, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            if (fraction >= 0.2f) {
                val iconOnly = fraction < 0.45f
                Row(
                    Modifier
                        .height(24.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(colors.returnSoft)
                        .clickable { quick.cycleDisplay() }
                        .padding(horizontal = if (iconOnly) 7.dp else 8.dp)
                        .semantics { contentDescription = "显示方式：${displayName(quick.display)}" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    KeyIcon(KeyIcons.swap, 11f, colors.deepPurple)
                    if (!iconOnly) Text(displayName(quick.display), fontSize = dpSp(12f), fontWeight = FontWeight.SemiBold, color = colors.deepPurple, maxLines = 1)
                }
            }
        }
        if (quick.phrases.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(bottom = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.key.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("还没有键盘常用语", fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text)
                Spacer(Modifier.height(5.dp))
                // 在「的」后面断行；窄屏第二行放不下就在「里添加」前面再断，免得最后一行只剩一个「加」。
                val hint = "键盘 › 键盘常用语 里添加"
                val measurer = rememberTextMeasurer()
                val hintSize = dpSp(12f)
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val width = constraints.maxWidth
                    val fits = remember(width, hintSize) {
                        measurer.measure(hint, TextStyle(fontSize = hintSize), maxLines = 1, softWrap = false).size.width <= width
                    }
                    Text(
                        "在飞地输入法 App 的\n" + if (fits) hint else "键盘 › 键盘常用语\n里添加",
                        fontSize = hintSize, color = colors.secondary, textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            FadingScroll(Modifier.weight(1f)) {
                if (quick.display == PhraseDisplay.TITLE) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (phrase in quick.phrases) PhraseChip(phrase) { model.pickPhrase(phrase.text) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (phrase in quick.phrases) PhraseCard(phrase, quick.display == PhraseDisplay.BOTH) { model.pickPhrase(phrase.text) }
                    }
                }
            }
        }
    }
}

/** 竖着滑的列表，底部 18 dp 渐隐（提示还能往下滑）。 */
@Composable
private fun FadingScroll(modifier: Modifier, content: @Composable () -> Unit) {
    val colors = LocalKeyboardColors.current
    Box(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 2.dp, bottom = 18.dp)) { content() }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(18.dp)
                .background(Brush.verticalGradient(listOf(colors.board.copy(alpha = 0f), colors.board))),
        )
    }
}

/** 一张常用语卡（iOS PhraseCard）：按键底色、圆角 9。 */
@Composable
private fun PhraseCard(phrase: KeyboardPhrase, showsTitle: Boolean, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(colors.key)
            .clickable(onClick = onTap)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        val title = phrase.displayTitle
        if (showsTitle && title != null) {
            Text(title, fontSize = dpSp(13f), fontWeight = FontWeight.Bold, color = colors.deepPurple, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(flattened(phrase.text), fontSize = dpSp(12.5f), color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text(phrase.text, fontSize = dpSp(13.5f), color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 「标题」方式的一个标签：标题紫色粗体；没标题的显示内容（次要色）。 */
@Composable
private fun PhraseChip(phrase: KeyboardPhrase, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    val title = phrase.displayTitle
    Box(
        Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.key)
            .clickable(onClick = onTap)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title ?: flattened(phrase.text), fontSize = dpSp(13f), fontWeight = if (title == null) FontWeight.Normal else FontWeight.Bold,
            color = if (title == null) colors.secondary else colors.deepPurple, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 右栏：剪贴板（iOS ClipboardList）。这一栏露出来时有新复制的文字就存成第一条（不粘贴），上次离开面板以后存进来的标「新」。
 * 最上面的虚线行只在像密码或验证码、记录关着、无痕输入框时出现。每条一张卡片，右上角时间；点一下插入、面板不关；长按弹菜单。
 */
@Composable
private fun ClipboardColumn(model: KeyboardModel, onRow: (String, Rect) -> Unit) {
    val colors = LocalKeyboardColors.current
    val quick = model.quick
    // 露出来以后才读剪贴板。
    LaunchedEffect(Unit) { quick.columnShown() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("剪贴板", fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1)
            if (quick.clips.isNotEmpty()) Text(" ${quick.clips.size}", fontSize = dpSp(13f), color = colors.secondary, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (quick.clips.isNotEmpty()) {
                Box(
                    Modifier.height(30.dp).clickable { quick.tapClear() }.padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (quick.clearArmed) "确认清空" else "清空",
                        fontSize = dpSp(13f),
                        fontWeight = if (quick.clearArmed) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (quick.clearArmed) Color(0xFFFF3B30) else colors.secondary,
                        maxLines = 1,
                    )
                }
            }
        }
        if (quick.clips.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(top = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (quick.showsPrompt) PromptRow(model)
                Spacer(Modifier.weight(1f))
                Text("还没有剪贴板记录", fontSize = dpSp(15f), fontWeight = FontWeight.SemiBold, color = colors.text, textAlign = TextAlign.Center)
                // 无痕输入框里不会存，「再点开这里就会存下来」不成立，藏掉（同 iOS）。
                if (!quick.privateField) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "在别的 App 复制文字，再点开这里就会存下来", fontSize = dpSp(12.5f), color = colors.secondary,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.weight(1f))
            }
        } else {
            FadingScroll(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (quick.showsPrompt) PromptRow(model)
                    for (item in quick.clips) ClipRow(model, item, onRow)
                }
            }
        }
        // 两栏后地方小了：只在记录关着时提示一句。
        if (!quick.historyEnabled) {
            Text(
                "剪贴板记录已关闭：粘贴后不保存（App › 键盘 里可以打开）",
                Modifier.padding(vertical = 2.dp),
                fontSize = dpSp(11f), color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 最上面那一行：浅紫底、1.5 dp 主色虚线框、圆角 9。像密码或验证码、无痕输入框：锁图标 + 两行「点一下粘贴」和原因，点了才读、上屏，不存。
 * 记录关着：一行「有新复制的内容，点一下粘贴」，点了只粘贴。
 */
@Composable
private fun PromptRow(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val quick = model.quick
    val reason = when {
        !quick.historyEnabled -> null
        quick.sensitive -> "密码或验证码，不存记录"
        quick.privateField -> "无痕输入框，不存记录"
        else -> null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.returnSoft)
            .drawBehind {
                val stroke = 1.5.dp.toPx()
                drawRoundRect(
                    colors.purple,
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(9.dp.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))),
                )
            }
            .clickable { model.pasteNewClipboard() }
            .padding(start = 12.dp, end = 12.dp)
            .semantics { contentDescription = "有新复制的内容，点一下粘贴" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KeyIcon(if (reason != null) KeyIcons.lock else KeyIcons.clipboard, 17f, colors.deepPurple)
        if (reason != null) {
            Column {
                Text("点一下粘贴", fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.deepPurple, maxLines = 1)
                ShrinkText(reason, maxSize = 11.5f, minSize = 8f, color = colors.deepPurple.copy(alpha = 0.8f))
            }
        } else {
            Text(
                "有新复制的内容，点一下粘贴", fontSize = dpSp(15f), fontWeight = FontWeight.SemiBold, color = colors.deepPurple,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 一条记录：按键底色卡片（「新」的浅紫底），右上角灰色时间；点一下插入，长按 0.45 秒左右弹菜单。 */
@Composable
private fun ClipRow(model: KeyboardModel, item: ClipItem, onRow: (String, Rect) -> Unit) {
    val colors = LocalKeyboardColors.current
    val quick = model.quick
    val haptic = LocalHapticFeedback.current
    val fresh = quick.isFresh(item)
    val menuOpen = quick.menu == item.id
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .onGloballyPositioned { onRow(item.id, it.boundsInRoot()) }
            .clip(RoundedCornerShape(9.dp))
            .background(if (fresh) colors.returnSoft else colors.key)
            .border(if (menuOpen) 1.5.dp else 0.dp, if (menuOpen) colors.purple else Color.Transparent, RoundedCornerShape(9.dp))
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { model.pasteClip(item) },
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        quick.menu = item.id
                    },
                )
            }
            .padding(horizontal = 11.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(item.text, Modifier.weight(1f), fontSize = dpSp(14.5f), color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (fresh) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(
                    Modifier
                        .widthIn(min = 16.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(badgeFill(colors))
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("新", fontSize = dpSp(10.5f), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                }
                Text(quick.age(item), fontSize = dpSp(11f), color = colors.deepPurple, maxLines = 1)
            }
        } else {
            Text(quick.age(item), Modifier.padding(top = 2.dp), fontSize = dpSp(11.5f), color = colors.secondary, maxLines = 1)
        }
    }
}

/** 长按菜单（iOS ClipMenu）：粘贴 / 加到常用语 ★ / 复制 / 删除（红）。帮回（AI）由 07-8 接。 */
@Composable
private fun ClipMenu(model: KeyboardModel, item: ClipItem, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    Column(
        modifier
            .width(MENU_WIDTH.dp)
            .shadow(12.dp, RoundedCornerShape(12.dp), ambientColor = Color(0x381E2850), spotColor = Color(0x381E2850))
            .clip(RoundedCornerShape(12.dp))
            .background(colors.menuFill)
            .padding(6.dp),
    ) {
        MenuOption("粘贴") { model.clipAction(QuickPanelState.ClipAction.PASTE, item) }
        MenuOption("加到常用语", star = true) { model.clipAction(QuickPanelState.ClipAction.ADD_TO_PHRASES, item) }
        MenuOption("复制") { model.clipAction(QuickPanelState.ClipAction.COPY, item) }
        Box(Modifier.padding(vertical = 4.dp, horizontal = 8.dp).fillMaxWidth().height(0.5.dp).background(colors.separator))
        MenuOption("删除", destructive = true) { model.clipAction(QuickPanelState.ClipAction.DELETE, item) }
    }
}

@Composable
private fun MenuOption(title: String, star: Boolean = false, destructive: Boolean = false, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    val color = when {
        destructive -> Color(0xFFFF3B30)
        star -> colors.deepPurple
        else -> colors.text
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(MENU_ROW.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (star) colors.returnSoft else Color.Transparent)
            .clickable(onClick = onTap)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontSize = dpSp(15f), fontWeight = if (star) FontWeight.SemiBold else FontWeight.Normal, color = color, maxLines = 1)
        if (star) Text("★", fontSize = dpSp(14f), color = color)
    }
}

/** 底排：返回、空格（两格宽）、⌫、回车，和九宫格底排对齐。 */
@Composable
private fun BottomRow(model: KeyboardModel, sideInset: Float) {
    val colors = LocalKeyboardColors.current
    val m = model.metrics
    val insetX = m.nineKeyInsetX
    val insetY = m.nineKeyInsetY
    val edge = m.nineSideMargin - m.sidePadding - insetX
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = m.nineTopOffset.dp)
            .height(m.nineRowPitch.dp)
            .padding(horizontal = edge.dp),
    ) {
        BarKey(Modifier.weight(1f), "返回", insetX, insetY, onTap = model::closePanel) {
            Text("返回", fontSize = dpSp(m.functionFont), color = colors.text)
        }
        BarKey(Modifier.weight(2f), "空格", insetX, insetY, onTap = { model.perform(KeyKind.Space) }) {
            Text("空格", fontSize = dpSp(m.functionFont), color = colors.text, letterSpacing = dpSp(3f))
        }
        Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = insetX.dp, vertical = insetY.dp)) {
            DeleteKey(Modifier.fillMaxSize(), onPress = model::deleteKey)
        }
        BarKey(Modifier.weight(1f), "回车", insetX, insetY, fill = colors.returnSoft, onTap = { model.perform(KeyKind.Return) }) {
            KeyIcon(KeyIcons.returnKey, m.iconSize, colors.deepPurple)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarKey(
    modifier: Modifier,
    label: String,
    insetX: Float,
    insetY: Float,
    fill: Color = LocalKeyboardColors.current.key,
    onTap: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    Box(modifier.fillMaxHeight().padding(horizontal = insetX.dp, vertical = insetY.dp)) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(KeyCorner))
                .background(if (pressed) colors.pressedKey else fill)
                .pointerInput(onTap) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onTap = { onTap() },
                    )
                }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

/** 一行字：放不下先缩字号（maxSize 到 minSize，每次 0.5），到 minSize 还放不下再省略（同 iOS minimumScaleFactor）。 */
@Composable
private fun ShrinkText(text: String, maxSize: Float, minSize: Float, color: Color) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints {
        val width = constraints.maxWidth
        val size = remember(text, width, density) {
            var s = maxSize
            while (s > minSize) {
                val style = TextStyle(fontSize = with(density) { s.dp.toSp() })
                if (measurer.measure(text, style, maxLines = 1, softWrap = false).size.width <= width) break
                s -= 0.5f
            }
            maxOf(s, minSize)
        }
        Text(text, fontSize = dpSp(size), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

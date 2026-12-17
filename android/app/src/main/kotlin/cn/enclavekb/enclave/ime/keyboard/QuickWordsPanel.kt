package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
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
private const val MENU_ROW_MIN = 34f
/** 菜单上下的内边距（6 + 6）和删除上面那条分隔线（4 + 0.5 + 4，算 9）。 */
private const val MENU_PADDING = 21f
private const val MENU_BOTTOM_GAP = 4f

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
                            Strip(stringResource(R.string.ime_phrases)) { quick.changeSplit(QuickSplit.STANDARD) }
                        } else {
                            PhraseColumn(model, left / inner)
                        }
                    }
                    Divider(
                        dragging = dragSplit != null,
                        bubble = dragSplit?.let { stringResource(R.string.ime_split_bubble, QuickSplit.fraction(it), QuickSplit.fraction(1 - it)) },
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
                            Strip(stringResource(R.string.ime_clipboard), dot = quick.dotShown) {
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
            val panelBounds = panel[0]
            val panelW = panelBounds.width / density
            val panelH = panelBounds.height / density
            val rowLeft = (rect.left - panelBounds.left) / density
            val rowTop = (rect.top - panelBounds.top) / density
            val rowBottom = (rect.bottom - panelBounds.top) / density
            val rows = if (model.showsHelpFor(open)) 5 else 4
            // 往上最多盖住 AI 栏（组头在面板里）；横屏九宫格分栏时没有 AI 栏这一排。不伸出键盘顶。
            val areaTop = maxOf(if (model.landscapeSplit) 0f else -model.metrics.topRow, -panelBounds.top / density)
            val place = ClipMenuPlace.of(rowTop, rowBottom, areaTop, areaBottom = panelH - MENU_BOTTOM_GAP, rows = rows)
            // 点菜单外面只收起菜单：挡住菜单能盖到的整块（组头、AI 栏、底排），不点到底下的东西。
            Box(
                Modifier
                    .offset(y = place.areaTop.dp)
                    .fillMaxWidth()
                    .height((panelH - place.areaTop).dp)
                    .pointerInput(Unit) { detectTapGestures { quick.menu = null } },
            )
            val x = (rowLeft + 40).coerceIn(0f, maxOf(panelW - MENU_WIDTH, 0f))
            ClipMenu(model, open, place.rowHeight, Modifier.offset(x.dp, place.y.dp))
        }
    }
}

/**
 * 长按菜单放哪儿（iOS QuickWordsPanel.menuY）。坐标都以面板顶为 0（dp）：
 * - 能放下就在这一条下面，放不下就在上面；往上最多盖住组头和 AI 栏（[areaTop]，是负数；iOS menuAreaTop = −(组头高 + AI 栏高)）。
 * - 底边离键盘底至少 [MENU_BOTTOM_GAP]。
 * - 往上挪到顶也放不下（更矮的屏、横屏）才压行高，最矮 [MENU_ROW_MIN]（02 复查 #211：15 号字放在 30 的行里太挤）。
 */
internal data class ClipMenuPlace(val y: Float, val rowHeight: Float, val areaTop: Float) {
    companion object {
        fun of(rowTop: Float, rowBottom: Float, areaTop: Float, areaBottom: Float, rows: Int): ClipMenuPlace {
            val room = areaBottom - areaTop
            val rowHeight = if (MENU_ROW * rows + MENU_PADDING <= room) MENU_ROW else ((room - MENU_PADDING) / rows).coerceAtLeast(MENU_ROW_MIN)
            val height = rowHeight * rows + MENU_PADDING
            val bottom = areaBottom - height
            val below = rowBottom + 6
            val preferred = if (below <= bottom) below else rowTop - height - 6
            return ClipMenuPlace(preferred.coerceIn(areaTop, maxOf(bottom, areaTop)), rowHeight, areaTop)
        }
    }
}

/**
 * 收起那一栏：竖排写栏名；点一下两栏恢复各 1/2。剪贴板收起时不读剪贴板，有新复制的内容（只看描述）右上角一个 7 dp 主色圆点，
 * 点开恢复后才读；开了自动保存不亮（iOS clipboardDotShown）。
 */
@Composable
private fun Strip(title: String, dot: Boolean = false, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    val restore = stringResource(R.string.ime_strip_restore, title)
    Box(
        Modifier
            .fillMaxSize()
            .padding(top = HEADER_HEIGHT.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.key.copy(alpha = 0.7f))
            .clickable(onClick = onTap)
            .semantics { contentDescription = restore },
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
            .desc(stringResource(R.string.ime_divider))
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

@Composable
private fun displayName(display: PhraseDisplay) = when (display) {
    PhraseDisplay.BOTH -> stringResource(R.string.ime_display_both)
    PhraseDisplay.TITLE -> stringResource(R.string.ime_display_title)
    PhraseDisplay.CONTENT -> stringResource(R.string.ime_display_content)
}

private fun flattened(text: String) = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')

/**
 * 左栏：常用语。栏头「常用语 N」，右边切换钮「⇄ 标题和内容」：「⇄ + 名字」放不下就只留 ⇄（日文名字长），栏宽小于 20% 不显示。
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
            Text(stringResource(R.string.ime_phrases), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1)
            if (quick.phrases.isNotEmpty()) {
                Text(" ${quick.phrases.size}", fontSize = dpSp(13f), color = colors.secondary, maxLines = 1)
            }
            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (fraction >= 0.2f) {
                    val name = displayName(quick.display)
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val nameSize = dpSp(12f)
                    val available = constraints.maxWidth
                    // ⇄ 11 + 间距 3 + 左右内边距 8×2，再留 6 和左边的标题隔开。
                    val iconOnly = remember(name, available, nameSize, density) {
                        val text = measurer.measure(name, TextStyle(fontSize = nameSize, fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false).size.width
                        text + with(density) { (11 + 3 + 16 + 6).dp.roundToPx() } > available
                    }
                    Row(
                        Modifier
                            .height(24.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(colors.returnSoft)
                            .clickable { quick.cycleDisplay() }
                            .padding(horizontal = if (iconOnly) 7.dp else 8.dp)
                            .desc(stringResource(R.string.ime_display_mode, displayName(quick.display))),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        KeyIcon(KeyIcons.swap, 11f, colors.deepPurple)
                        if (!iconOnly) Text(name, fontSize = nameSize, fontWeight = FontWeight.SemiBold, color = colors.deepPurple, maxLines = 1)
                    }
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
                Text(
                    stringResource(R.string.ime_no_phrases), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text,
                    textAlign = TextAlign.Center, style = emptyStateText(),
                )
                Spacer(Modifier.height(5.dp))
                // 均衡断行、按词组断行：最后一行不会只剩一个「加」，日文也不会把「追加」拆开。
                Text(
                    stringResource(R.string.ime_no_phrases_hint, systemAppNameInSentence()),
                    fontSize = dpSp(12f), color = colors.secondary, textAlign = TextAlign.Center, style = emptyStateText(),
                )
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
    // 露出来以后才读剪贴板：进界面（打开面板、点竖条恢复）和每次打开面板（关了马上又开时这一栏没离开过界面）各读一次。
    LaunchedEffect(quick.opened) { quick.columnShown() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ime_clipboard), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1)
            if (quick.clips.isNotEmpty()) Text(" ${quick.clips.size}", fontSize = dpSp(13f), color = colors.secondary, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (quick.clips.isNotEmpty()) {
                Box(
                    Modifier.height(30.dp).clickable { quick.tapClear() }.padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(if (quick.clearArmed) R.string.ime_clear_confirm else R.string.ime_clear),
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
                // 说明能整段放下才显示，放不下就不显示，不露半行（同无痕时的空列表）。
                TitleWithHint(Modifier.fillMaxWidth().weight(1f), gap = 6.dp) {
                    Text(
                        stringResource(R.string.ime_no_clips), fontSize = dpSp(15f), fontWeight = FontWeight.SemiBold, color = colors.text,
                        textAlign = TextAlign.Center, style = emptyStateText(),
                    )
                    // 无痕输入框里不会存，「再点开这里就会存下来」不成立，藏掉（同 iOS）。
                    if (!quick.privateField) {
                        Text(
                            stringResource(R.string.ime_no_clips_hint), fontSize = dpSp(12.5f), color = colors.secondary,
                            textAlign = TextAlign.Center, style = emptyStateText(),
                        )
                    }
                }
            }
        } else {
            FadingScroll(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (quick.showsPrompt) PromptRow(model)
                    // 打开面板以后新复制的一条加进来：0.25 秒 easeOut 撑开、淡入（C2，iOS withAnimation(.easeOut(0.25))）；打开时已有的不动。
                    val known = androidx.compose.runtime.remember { quick.clips.map { it.id }.toHashSet() }
                    for (item in quick.clips) androidx.compose.runtime.key(item.id) {
                        val state = androidx.compose.runtime.remember { androidx.compose.animation.core.MutableTransitionState(item.id in known).apply { targetState = true } }
                        androidx.compose.animation.AnimatedVisibility(
                            state,
                            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(250, easing = androidx.compose.animation.core.EaseOut)) +
                                androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(250, easing = androidx.compose.animation.core.EaseOut)),
                        ) { ClipRow(model, item, onRow) }
                    }
                }
            }
        }
        // 两栏后地方小了：只在记录关着时提示一句。
        if (!quick.historyEnabled) {
            Text(
                stringResource(R.string.ime_clips_off),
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
        quick.sensitive -> stringResource(R.string.ime_clip_sensitive)
        quick.privateField -> stringResource(R.string.ime_clip_private)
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
            .desc(stringResource(R.string.ime_clip_new)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KeyIcon(if (reason != null) KeyIcons.lock else KeyIcons.clipboard, 17f, colors.deepPurple)
        if (reason != null) {
            Column {
                ShrinkText(stringResource(R.string.ime_tap_to_paste), maxSize = 14f, minSize = 14f * 0.7f, color = colors.deepPurple, weight = FontWeight.SemiBold)
                ShrinkText(reason, maxSize = 11.5f, minSize = 8f, color = colors.deepPurple.copy(alpha = 0.8f))
            }
        } else {
            Text(
                stringResource(R.string.ime_clip_new), fontSize = dpSp(15f), fontWeight = FontWeight.SemiBold, color = colors.deepPurple,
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
                    Text(stringResource(R.string.ime_new_badge), fontSize = dpSp(10.5f), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                }
                Text(quick.age(item), fontSize = dpSp(11f), color = colors.deepPurple, maxLines = 1)
            }
        } else {
            Text(quick.age(item), Modifier.padding(top = 2.dp), fontSize = dpSp(11.5f), color = colors.secondary, maxLines = 1)
        }
    }
}

/** 长按菜单（iOS ClipMenu，CB2）：粘贴 / 帮回这条（绿，润色接口能用、这条适合帮回时才有）/ 加到常用语 ★ / 复制 / 删除（红）。 */
@Composable
private fun ClipMenu(model: KeyboardModel, item: ClipItem, rowHeight: Float, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    Column(
        modifier
            .width(MENU_WIDTH.dp)
            .shadow(12.dp, RoundedCornerShape(12.dp), ambientColor = Color(0x381E2850), spotColor = Color(0x381E2850))
            .clip(RoundedCornerShape(12.dp))
            .background(colors.menuFill)
            .padding(6.dp),
    ) {
        MenuOption(stringResource(R.string.ime_clip_paste), rowHeight) { model.clipAction(QuickPanelState.ClipAction.PASTE, item) }
        if (model.showsHelpFor(item)) HelpOption(rowHeight) { model.helpFromClip(item) }
        MenuOption(stringResource(R.string.ime_clip_add_phrase), rowHeight, star = true) { model.clipAction(QuickPanelState.ClipAction.ADD_TO_PHRASES, item) }
        MenuOption(stringResource(R.string.ime_clip_copy), rowHeight) { model.clipAction(QuickPanelState.ClipAction.COPY, item) }
        Box(Modifier.padding(vertical = 4.dp, horizontal = 8.dp).fillMaxWidth().height(0.5.dp).background(colors.separator))
        MenuOption(stringResource(R.string.ime_clip_delete), rowHeight, destructive = true) { model.clipAction(QuickPanelState.ClipAction.DELETE, item) }
    }
}

/** 「帮回这条」（iOS ClipMenu.helpOption）：深绿字半粗，右边彩色帮回图标（HelpIcon）；用当前润色风格回这条（本机存好的这条，不读剪贴板）。 */
@Composable
private fun HelpOption(rowHeight: Float, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    // iOS HelpStyle.softText：浅色 #047857，深色 #6EE7B7。
    val color = if (colors.dark) Color(0xFF6EE7B7) else Color(0xFF047857)
    Row(
        Modifier
            .fillMaxWidth()
            .height(rowHeight.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onTap)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ShrinkText(stringResource(R.string.ime_clip_help), maxSize = 15f, minSize = 12f, color = color, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        cn.enclavekb.enclave.ime.ai.HelpIcon(16.dp)
    }
}

@Composable
private fun MenuOption(title: String, rowHeight: Float, star: Boolean = false, destructive: Boolean = false, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    val color = when {
        destructive -> Color(0xFFFF3B30)
        star -> colors.deepPurple
        else -> colors.text
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(rowHeight.dp)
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
        BarKey(Modifier.weight(1f), stringResource(R.string.ime_key_back), insetX, insetY, onTap = model::closePanel) {
            Text("返回", fontSize = dpSp(m.functionFont), color = colors.text)
        }
        BarKey(Modifier.weight(2f), stringResource(R.string.ime_key_space), insetX, insetY, onTap = { model.perform(KeyKind.Space) }) {
            Text("空格", fontSize = dpSp(m.functionFont), color = colors.text, letterSpacing = dpSp(3f))
        }
        Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = insetX.dp, vertical = insetY.dp)) {
            DeleteKey(Modifier.fillMaxSize(), onPress = model::deleteKey)
        }
        BarKey(Modifier.weight(1f), stringResource(R.string.ime_key_return), insetX, insetY, fill = colors.returnSoft, onTap = { model.perform(KeyKind.Return) }) {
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
private fun ShrinkText(text: String, maxSize: Float, minSize: Float, color: Color, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val size = remember(text, width, density) {
            var s = maxSize
            while (s > minSize) {
                val style = TextStyle(fontSize = with(density) { s.dp.toSp() }, fontWeight = weight)
                if (measurer.measure(text, style, maxLines = 1, softWrap = false).size.width <= width) break
                s -= 0.5f
            }
            maxOf(s, minSize)
        }
        Text(text, fontSize = dpSp(size), fontWeight = weight, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 标题加一段可选的说明，整体竖着居中；说明整段放不下就不放（第二个子项）。 */
@Composable
private fun TitleWithHint(modifier: Modifier, gap: Dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        val title = measurables.firstOrNull()?.measure(loose)
        val hint = measurables.getOrNull(1)?.measure(loose)
        val gapPx = gap.roundToPx()
        val titleHeight = title?.height ?: 0
        val showHint = hint != null && titleHeight + gapPx + hint.height <= constraints.maxHeight
        val total = titleHeight + if (showHint) gapPx + hint!!.height else 0
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        layout(width, height) {
            var y = maxOf((height - total) / 2, 0)
            title?.let { it.placeRelative((width - it.width) / 2, y); y += it.height + gapPx }
            if (showHint) hint!!.placeRelative((width - hint.width) / 2, y)
        }
    }
}

/**
 * 空状态的标题和说明：均衡断行，按词组断（LineBreak.Heading；日文要安卓 13 起才按词组，之前退回普通断行）。
 * 按词组断要看文字的语言：系统是英文、App 语言选日文时，默认的语言列表是英文，日文就不按词组断了，所以带上键盘现在的语言。
 */
@Composable
private fun emptyStateText(): TextStyle {
    val tag = LocalContext.current.resources.configuration.locales[0].toLanguageTag()
    return remember(tag) { TextStyle(lineBreak = LineBreak.Heading, localeList = LocaleList(tag)) }
}

package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 表情 / 颜文字面板（iOS SymbolPanel，EP1、EP2）：盖住按键区，上面是分类的格子，每类一个小标题（滑动时顶在上面），
 * 底栏：返回（英文时 ABC）、分类（选中浅紫底紫色）、表情和颜文字切换、退格。最近用过的放在最前。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SymbolPanel(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val isEmoji = model.panel == KeysPanel.EMOJI
    val catalog by produceState(emptyList<EmojiData.Section>()) { value = withContext(Dispatchers.Default) { model.emojiCatalog() } }
    // 打开面板时的「最近」：用的时候不跟着变，免得格子跳。
    val recent = remember(model.panel) { if (isEmoji) model.recentEmoji() else model.recentKaomoji() }
    val sections = remember(catalog, recent, isEmoji) {
        if (isEmoji) EmojiData.sections(catalog, recent) else EmojiData.sections(EmojiData.kaomoji, recent)
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(model.panel) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(colors.board)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cell = if (isEmoji) 40f else 0f
            val columns = if (isEmoji) maxOf(1, ((maxWidth.value - 8) / cell).toInt()) else 4
            val cellWidth = (maxWidth.value - 8) / columns
            // 每类：小标题一项，再按行切开。
            val rows = remember(sections, columns) {
                sections.map { section -> section.id to section.emoji.chunked(columns) }
            }
            val headerIndex = remember(rows) {
                var index = 0
                rows.map { (id, chunks) -> (id to index).also { index += 1 + chunks.size } }.toMap()
            }
            val current by remember(rows) {
                derivedStateOf {
                    val first = list.firstVisibleItemIndex
                    headerIndex.entries.filter { it.value <= first }.maxByOrNull { it.value }?.key ?: rows.firstOrNull()?.first
                }
            }
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp), state = list) {
                    for ((id, chunks) in rows) {
                        stickyHeader(key = "h-$id") {
                            Text(
                                sectionTitle(id),
                                Modifier.fillMaxWidth().background(colors.board).padding(vertical = 3.dp, horizontal = 4.dp),
                                fontSize = dpSp(12f), fontWeight = FontWeight.Medium, color = colors.secondary,
                            )
                        }
                        items(chunks.size, key = { "r-$id-$it" }) { r ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = if (isEmoji) 1.dp else 3.dp),
                                horizontalArrangement = if (isEmoji) Arrangement.Start else Arrangement.spacedBy(6.dp),
                            ) {
                                for (item in chunks[r]) {
                                    if (isEmoji) EmojiCell(item, Modifier.width(cellWidth.dp)) { model.pickFromPanel(item) }
                                    else KaomojiCell(item, Modifier.weight(1f)) { model.pickFromPanel(item) }
                                }
                                if (!isEmoji) repeat(columns - chunks[r].size) { Box(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                PanelBottomBar(model, isEmoji, rows.map { it.first }, current) { id ->
                    headerIndex[id]?.let { scope.launch { list.animateScrollToItem(it) } }
                }
            }
        }
    }
}

/** 分类名跟 App 的语言走（id 是中文，也用来找图标）。 */
@Composable
fun sectionTitle(id: String): String = when (id) {
    "最近" -> stringResource(R.string.ime_emoji_recent)
    "笑脸" -> stringResource(R.string.ime_emoji_smileys)
    "手势" -> stringResource(R.string.ime_emoji_gestures)
    "动物" -> stringResource(R.string.ime_emoji_animals)
    "食物" -> stringResource(R.string.ime_emoji_food)
    "活动" -> stringResource(R.string.ime_emoji_activities)
    "出行" -> stringResource(R.string.ime_emoji_travel)
    "物品" -> stringResource(R.string.ime_emoji_objects)
    "符号" -> stringResource(R.string.ime_emoji_symbols)
    "旗帜" -> stringResource(R.string.ime_emoji_flags)
    "开心" -> stringResource(R.string.ime_kaomoji_happy)
    "难过" -> stringResource(R.string.ime_kaomoji_sad)
    "生气" -> stringResource(R.string.ime_kaomoji_angry)
    "害羞" -> stringResource(R.string.ime_kaomoji_shy)
    "无语" -> stringResource(R.string.ime_kaomoji_speechless)
    else -> id
}

@Composable
private fun EmojiCell(emoji: String, modifier: Modifier, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(40.dp)
            .background(if (pressed) colors.pressedFill else Color.Transparent, RoundedCornerShape(8.dp))
            .pointerInput(emoji) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    val up = waitForUpOrCancellation()
                    pressed = false
                    if (up != null) onTap()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(emoji, fontSize = dpSp(30f), maxLines = 1)
    }
}

/** 颜文字：一行 4 个，按键底色，太长的缩小字号。 */
@Composable
private fun KaomojiCell(text: String, modifier: Modifier, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Box(
        modifier
            .height(38.dp)
            .keyShadow(colors.keyShadow)
            .clip(RoundedCornerShape(KeyCorner))
            .background(colors.key)
            .clickable(onClick = onTap)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = dpSp(if (text.length > 9) 12f else 15f), color = colors.text, maxLines = 1)
    }
}

@Composable
private fun PanelBottomBar(model: KeyboardModel, isEmoji: Boolean, tabs: List<String>, current: String?, jump: (String) -> Unit) {
    val colors = LocalKeyboardColors.current
    val tabList = rememberLazyListState()
    LaunchedEffect(current) {
        val index = tabs.indexOf(current)
        if (index >= 0) tabList.animateScrollToItem(maxOf(index - 2, 0))
    }
    Row(
        Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PanelKey(60f, if (model.chinese) "返回" else "ABC", if (model.chinese) stringResource(R.string.ime_key_back) else "ABC") { model.closePanel() }
        // 两头 22 宽渐隐（iOS EP1）：日文分类名长，后面的被切时看得出还能滑。
        Box(Modifier.weight(1f).fillMaxHeight()) {
            LazyRow(Modifier.fillMaxSize(), state = tabList, verticalAlignment = Alignment.CenterVertically) {
                items(tabs) { id ->
                    val on = id == current
                    val title = sectionTitle(id)
                    Box(
                        Modifier
                            .padding(horizontal = 1.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (on) colors.softPurpleFill else Color.Transparent)
                            .clickable { jump(id) }
                            .semantics { contentDescription = title },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isEmoji) {
                            Box(Modifier.size(40.dp, 34.dp), contentAlignment = Alignment.Center) {
                                KeyIcon(KeyIcons.section(id), 22f, if (on) colors.purpleText else colors.secondary)
                            }
                        } else {
                            Text(
                                title, Modifier.height(32.dp).padding(horizontal = 12.dp, vertical = 5.dp),
                                fontSize = dpSp(15f), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (on) colors.purpleText else colors.secondary,
                            )
                        }
                    }
                }
            }
            if (tabList.canScrollBackward) {
                Box(
                    Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight()
                        .background(Brush.horizontalGradient(listOf(colors.board, colors.board.copy(alpha = 0f)))),
                )
            }
            if (tabList.canScrollForward) {
                Box(
                    Modifier.align(Alignment.CenterEnd).width(22.dp).fillMaxHeight()
                        .background(Brush.horizontalGradient(listOf(colors.board.copy(alpha = 0f), colors.board))),
                )
            }
        }
        PanelKey(44f, if (isEmoji) "^^" else "😀", stringResource(if (isEmoji) R.string.ime_key_emoticon else R.string.ime_key_emoji)) { model.openPanel(if (isEmoji) KeysPanel.KAOMOJI else KeysPanel.EMOJI) }
        DeleteKey(Modifier.size(60.dp, 40.dp), onPress = model::deleteKey)
    }
}

@Composable
private fun PanelKey(width: Float, label: String, description: String, onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Box(
        Modifier
            .size(width.dp, 40.dp)
            .keyShadow(colors.keyShadow)
            .clip(RoundedCornerShape(KeyCorner))
            .background(colors.functionKey)
            .clickable(onClick = onTap)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = dpSp(17f), color = colors.text)
    }
}

/** 按住连删的退格键：按下删一个，0.45 秒后开始连删，越删越快。 */
@Composable
fun DeleteKey(modifier: Modifier, onPress: () -> Unit) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .keyShadow(colors.keyShadow)
            .background(if (pressed) colors.key else colors.functionKey, RoundedCornerShape(KeyCorner))
            .desc(stringResource(R.string.ime_key_delete))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    try {
                        onPress()
                        var ended = withTimeoutOrNull(450) { waitForUpOrCancellation(); true }
                        var count = 0
                        while (ended == null) {
                            onPress()
                            count++
                            ended = withTimeoutOrNull(if (count > 20) 40L else if (count > 8) 70L else 100L) { waitForUpOrCancellation(); true }
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        KeyIcon(KeyIcons.delete, 24f, colors.text)
    }
}

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package cn.enclavekb.enclave.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.logic.common.PhraseDisplay
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.WordStore

/**
 * 键盘常用语（iOS KeyboardPhrasesView，CW4）：键盘「常用 / 剪贴板」左栏里点着输入的词句。
 * 组头「常用语 N」右边是显示方式切换钮（和键盘共用一个值），按住 ≡ 拖动排顺序，点一行编辑（编辑页里删除），下面「键盘里看起来」。
 * 填了简码的，打这个简码时内容排在候选第一（PhraseSync.priority）。[startEditing]：截图脚本直接打开第一条的编辑页（debug 包）。
 */
@Composable
fun PhrasesScreen(onBack: () -> Unit, startEditing: Boolean = false) {
    val phrases by WordStore.phrases.collectAsState()
    val prefs by Prefs.data.collectAsState()
    val display = PhraseDisplay.entries.firstOrNull { it.id == prefs[PrefKeys.phraseDisplay] } ?: PhraseDisplay.BOTH
    var editing by remember { mutableStateOf<KeyboardPhrase?>(null) }
    // 截图用：列表读到以后打开第一条的编辑页（只开一次）。
    var autoOpened by remember { mutableStateOf(!startEditing) }
    androidx.compose.runtime.LaunchedEffect(phrases) {
        if (!autoOpened && phrases.isNotEmpty()) { editing = phrases.first(); autoOpened = true }
    }
    var adding by remember { mutableStateOf(false) }

    // 添加和编辑：从下面升上来盖住列表（iOS sheet，T128），关掉后列表滚到哪还在哪。
    val sheet: PhraseSheet? = if (adding || editing != null) PhraseSheet(editing) else null
    SheetHost(sheet, base = {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
        val undoLabel = stringResource(R.string.list_undo)
        val deletedText = stringResource(R.string.list_deleted)
        /** 左滑删掉一条；「撤销」时放回原来的顺序。 */
        fun swipeDelete(phrase: KeyboardPhrase) {
            val index = WordStore.phrases.value.indexOfFirst { it.text == phrase.text }.takeIf { it >= 0 } ?: return
            WordStore.savePhrases(WordStore.phrases.value.filter { it.text != phrase.text })
            scope.offerUndo(snackbar, deletedText.format(deletedName(phrase.displayTitle ?: phrase.text)), undoLabel) {
                val now = WordStore.phrases.value
                if (now.none { it.text == phrase.text }) WordStore.savePhrases(now.toMutableList().apply { add(minOf(index, size), phrase) })
            }
        }

        Page(stringResource(R.string.phrases_title), onBack, actions = {
            IconButton(onClick = { adding = true }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.phrases_add)) }
        }, snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) }) {
            Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.phrases_header, phrases.size.toString()), Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (phrases.isNotEmpty()) DisplayToggle(display) { Prefs.launchEdit { p -> p[PrefKeys.phraseDisplay] = display.next.id } }
            }
            Group(footer = stringResource(R.string.phrases_footer)) {
                if (phrases.isEmpty()) CardText(stringResource(R.string.phrases_empty))
                ReorderableRows(phrases, display, onEdit = { editing = it }, onDelete = ::swipeDelete) { WordStore.savePhrases(it) }
                if (phrases.isNotEmpty()) RowDivider()
                ActionRow("＋ " + stringResource(R.string.phrases_add_short)) { adding = true }
            }
            if (phrases.isNotEmpty()) {
                Group(header = stringResource(R.string.phrases_preview_header)) {
                    KeyboardColumnPreview(phrases, display)
                }
            }
        }
    }) { shown ->
        val original = shown.original
        PhraseEditor(
            original,
            onClose = { adding = false; editing = null },
            onDelete = original?.let { o -> { WordStore.savePhrases(phrases.filter { it.text != o.text }) } },
        ) { phrase ->
            WordStore.savePhrases(if (original == null) PhraseOps.add(phrases, phrase) else PhraseOps.replace(phrases, original, phrase))
        }
    }
}

/** 盖在常用语列表上面的编辑页；[original] 是 null 时是添加。 */
private data class PhraseSheet(val original: KeyboardPhrase?)

/** 加、改常用语的规则（iOS KeyboardPhrasesModel）。 */
object PhraseOps {
    /** 新加的排在最后；内容已经有的那条，用新填的标题、简码更新它。 */
    fun add(list: List<KeyboardPhrase>, phrase: KeyboardPhrase): List<KeyboardPhrase> {
        val index = list.indexOfFirst { it.text == phrase.text }
        return if (index >= 0) list.toMutableList().apply { set(index, phrase) } else list + phrase
    }

    /** 改成内容已有的另一条时，两条并成一条（留原来这条的位置）。 */
    fun replace(list: List<KeyboardPhrase>, old: KeyboardPhrase, phrase: KeyboardPhrase): List<KeyboardPhrase> {
        val index = list.indexOfFirst { it.text == old.text }
        if (index < 0) return list
        val next = list.toMutableList()
        next[index] = phrase
        if (phrase.text != old.text) {
            val other = next.indices.firstOrNull { it != index && next[it].text == phrase.text }
            if (other != null) next.removeAt(other)
        }
        return KeyboardPhrase.merged(next)
    }

    fun move(list: List<KeyboardPhrase>, from: Int, to: Int): List<KeyboardPhrase> =
        if (from == to || from !in list.indices || to !in list.indices) list else list.toMutableList().apply { add(to, removeAt(from)) }
}

/** 分组头右边的切换钮：浅紫底、紫字、⇄ + 当前方式，点一下换下一种（标题和内容 → 标题 → 内容）。 */
@Composable
private fun DisplayToggle(display: PhraseDisplay, onClick: () -> Unit) {
    Text(
        "⇄ " + displayName(display),
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun displayName(display: PhraseDisplay) = stringResource(
    when (display) {
        PhraseDisplay.BOTH -> R.string.ime_display_both
        PhraseDisplay.TITLE -> R.string.ime_display_title
        PhraseDisplay.CONTENT -> R.string.ime_display_content
    },
)

/**
 * 常用语列表，按住右边 ≡ 上下拖排顺序：拖的那行跟着手指走，越过相邻一行的一半就换位置，松手才存。
 */
@Composable
private fun ReorderableRows(
    phrases: List<KeyboardPhrase>,
    display: PhraseDisplay,
    onEdit: (KeyboardPhrase) -> Unit,
    onDelete: (KeyboardPhrase) -> Unit,
    onMove: (List<KeyboardPhrase>) -> Unit,
) {
    var order by remember { mutableStateOf<List<KeyboardPhrase>?>(null) }
    val list = order ?: phrases
    val heights = remember { mutableStateMapOf<String, Int>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(list)
    // 松手后先照拖好的顺序显示，等存好的列表回来（DataStore 写是异步的）再换回去，免得闪一下旧顺序。
    LaunchedEffect(phrases) { if (dragging == null) order = null }
    list.forEachIndexed { i, phrase ->
        key(phrase.text) {
            val isDragging = dragging == phrase.text
            Column(
                Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragging) offset else 0f }
                    .then(if (isDragging) Modifier.shadow(6.dp).background(MaterialTheme.colorScheme.surfaceContainer) else Modifier)
                    .onSizeChanged { heights[phrase.text] = it.height },
            ) {
                if (i > 0) RowDivider()
                // 左滑删除（≡ 跟着整行走）；从 ≡ 上开始拖是排序，≡ 自己把手势吃掉，不算左滑。
                SwipeToDelete({ onDelete(phrase) }) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onEdit(phrase) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhraseRow(phrase, display, Modifier.weight(1f))
                    Text(
                        "≡",
                        Modifier
                            .padding(start = 8.dp)
                            .pointerInput(phrase.text) {
                                detectDragGestures(
                                    onDragStart = { dragging = phrase.text; offset = 0f; order = current },
                                    onDragEnd = { order?.let(onMove); dragging = null; offset = 0f },
                                    onDragCancel = { dragging = null; offset = 0f; order = null },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                    val items = order ?: return@detectDragGestures
                                    val at = items.indexOfFirst { it.text == phrase.text }
                                    val next = items.getOrNull(at + 1)
                                    val prev = items.getOrNull(at - 1)
                                    if (next != null && offset > (heights[next.text] ?: 0) / 2f) {
                                        offset -= heights[next.text] ?: 0
                                        order = PhraseOps.move(items, at, at + 1)
                                    } else if (prev != null && offset < -(heights[prev.text] ?: 0) / 2f) {
                                        offset += heights[prev.text] ?: 0
                                        order = PhraseOps.move(items, at, at - 1)
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        fontSize = 20.sp, color = Color(0xFFC7C7CC),
                    )
                }
                }
            }
        }
    }
}

/**
 * 列表里的一行：标题紫色粗体，下面内容灰字一行；没标题的只显示内容（最多两行）。填了简码的带「简码 xx」小标签。
 * 「标题」方式只列标题（没标题的显示内容，灰色）；「内容」方式只列内容。
 */
@Composable
private fun PhraseRow(phrase: KeyboardPhrase, display: PhraseDisplay, modifier: Modifier = Modifier) {
    val title = if (display == PhraseDisplay.CONTENT) null else phrase.displayTitle
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (title != null) {
                Text(title, Modifier.weight(1f, fill = false), fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(
                    if (display == PhraseDisplay.TITLE) flat(phrase.text) else phrase.text,
                    Modifier.weight(1f, fill = false),
                    fontSize = 16.sp,
                    color = if (display == PhraseDisplay.TITLE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = if (display == PhraseDisplay.TITLE) 1 else 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (phrase.shortcut.isNotEmpty()) ShortcutTag(phrase.shortcut)
        }
        if (title != null && display == PhraseDisplay.BOTH) {
            Text(flat(phrase.text), fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun flat(text: String) = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')

/** 「键盘里看起来」：按当前方式画出键盘左栏的样子（灰底），「标题」方式是一排排小块，另外两种是卡片，最多画几条。 */
@Composable
private fun KeyboardColumnPreview(phrases: List<KeyboardPhrase>, display: PhraseDisplay) {
    val dark = isSystemInDarkTheme()
    val bg = if (dark) Color(0xFF2E2E2E) else Color(0xFFDCDEE4)
    val card = if (dark) Color(0xFF4A4A4C) else Color.White
    Column(Modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(12.dp)).background(bg).padding(8.dp)) {
        if (display == PhraseDisplay.TITLE) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                phrases.take(12).forEach { p ->
                    val title = p.displayTitle
                    Text(
                        title ?: flat(p.text),
                        Modifier.clip(RoundedCornerShape(6.dp)).background(card).padding(horizontal = 9.dp, vertical = 6.dp),
                        fontSize = 13.sp, fontWeight = if (title == null) FontWeight.Normal else FontWeight.Bold,
                        color = if (title == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                phrases.take(3).forEach { p ->
                    val title = if (display == PhraseDisplay.BOTH) p.displayTitle else null
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(card).padding(horizontal = 10.dp, vertical = 7.dp)) {
                        if (title != null) Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                        Text(
                            flat(p.text), fontSize = if (title != null) 12.5.sp else 13.sp,
                            color = if (title != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = if (title != null) 1 else 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 添加 / 编辑一条常用语：标题（可不填，最多 10 个字，保存时截）、内容、简码（只收字母）；
 * 填了简码时下面「打简码时的样子」；编辑时最下面「删除这条常用语」。
 */
@Composable
private fun PhraseEditor(original: KeyboardPhrase?, onClose: () -> Unit, onDelete: (() -> Unit)?, onSave: (KeyboardPhrase) -> Unit) {
    BackHandler(onBack = onClose)
    var title by remember { mutableStateOf(original?.title.orEmpty()) }
    var text by remember { mutableStateOf(original?.text.orEmpty()) }
    var shortcut by remember { mutableStateOf(original?.shortcut.orEmpty()) }
    val draft = KeyboardPhrase(text = text.trim(), title = KeyboardPhrase.clipTitle(title), shortcut = CommonWord.normalizeCode(shortcut))
    Page(
        stringResource(if (original == null) R.string.phrases_add else R.string.phrases_edit), onClose,
        actions = { TextButton(enabled = draft.text.isNotEmpty(), onClick = { onSave(draft); onClose() }) { Text(stringResource(R.string.action_save)) } },
    ) {
        Group {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    title, { title = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.phrases_field_title)) },
                    placeholder = { Text(stringResource(R.string.phrases_title_placeholder)) },
                    supportingText = { FieldNote(stringResource(R.string.phrases_title_note)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.phrases_field_text)) },
                    placeholder = { Text(stringResource(R.string.phrases_text_placeholder)) },
                    supportingText = { FieldNote(stringResource(R.string.phrases_text_note)) },
                    minLines = 2, maxLines = 6,
                )
                OutlinedTextField(
                    shortcut, { shortcut = CommonWord.normalizeCode(it) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.words_shortcut)) },
                    placeholder = { Text(stringResource(R.string.phrases_shortcut_placeholder)) },
                    supportingText = { FieldNote(stringResource(R.string.phrases_shortcut_note)) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                )
            }
        }
        if (draft.shortcut.isNotEmpty()) {
            Group(header = stringResource(R.string.phrases_shortcut_preview), footer = stringResource(R.string.phrases_shortcut_preview_note)) {
                CandidatePreview(
                    hint = stringResource(R.string.phrases_type_shortcut, draft.shortcut),
                    first = if (draft.text.isEmpty()) stringResource(R.string.phrases_your_text) else flat(draft.text),
                    others = listOf("公司", "高速"),
                )
            }
        }
        if (onDelete != null) {
            Group { ActionRow(stringResource(R.string.phrases_delete), destructive = true) { onDelete(); onClose() } }
        }
    }
}

package cn.enclavekb.enclave.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.logic.common.CommonWords
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.ImportText
import cn.enclavekb.enclave.words.Pinyin
import cn.enclavekb.enclave.words.WordStore
import cn.enclavekb.enclave.words.WordUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 常用词（iOS CommonWordsView，W2 / W9）：打拼音或简码时排在候选第一的词。存法和 iOS 一样（commonWords.v2），备份互通。
 * 顶上搜索（词或拼音）和来源筛选，「本周上屏」卡，每行右边本周次数和来源标签；点一行编辑（W3，编辑页里删除）；从文件导入（W4）。
 * 系统「文本替换」安卓没有，通讯录这一轮不做，所以没有「自动加入」那一组。
 * [startEditing]：截图脚本直接打开第一个词的编辑页（debug 包）。
 */
@Composable
fun WordsScreen(onBack: () -> Unit, startEditing: Boolean = false, importDemo: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val words by WordStore.words.collectAsState()
    val prefs by Prefs.data.collectAsState()
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<CommonWord?>(null) }
    // 截图用：列表读到以后打开第一条的编辑页（只开一次）。
    var autoOpened by remember { mutableStateOf(!startEditing) }
    androidx.compose.runtime.LaunchedEffect(words) {
        if (!autoOpened && words.isNotEmpty()) { editing = words.first(); autoOpened = true }
    }
    var adding by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(if (importDemo) ImportPreview.demo() else null) }
    val unreadableFile = stringResource(R.string.words_import_unreadable)
    val notText = stringResource(R.string.words_import_not_text)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            preview = withContext(Dispatchers.IO) { ImportPreview.load(context, uri, unreadableFile, notText) }
        }
    }

    // 导入预览、添加和编辑：从下面升上来盖住列表（iOS sheet，T128），关掉后列表滚到哪还在哪。
    val sheet: WordsSheet? = preview?.let { WordsSheet.Import(it) } ?: if (adding || editing != null) WordsSheet.Edit(editing) else null
    SheetHost(sheet, base = {
        @Suppress("UNUSED_VARIABLE") val p = prefs
        val weekCounts = words.map { it.text }.distinct().associateWith { WordUsage.week(WordUsage.wordKey(it)) }
        val weekTotal = WordUsage.week(WordUsage.COMMIT)
        val text = search.trim().lowercase()
        val code = CommonWords.normalizeCode(text)
        val shown = words.filter { w ->
            (filter == null || w.source == filter) &&
                (text.isEmpty() || w.text.lowercase().contains(text) || (code.isNotEmpty() && w.codes.any { it.contains(code) }))
        }
        val sources = listOf<String?>(null, CommonWord.SOURCE_MANUAL, CommonWord.SOURCE_IMPORTED)
        val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
        val undoLabel = stringResource(R.string.list_undo)
        val deletedText = stringResource(R.string.list_deleted)
        /** 左滑删掉一个词；「撤销」时连同拼音、简码、来源放回原来的位置。 */
        fun swipeDelete(word: CommonWord) {
            val index = WordStore.words.value.indexOfFirst { it.id == word.id }.takeIf { it >= 0 } ?: return
            WordStore.saveWords(WordStore.words.value.filter { it.id != word.id })
            scope.offerUndo(snackbar, deletedText.format(deletedName(word.text)), undoLabel) {
                val now = WordStore.words.value
                if (now.none { it.id == word.id }) WordStore.saveWords(now.toMutableList().apply { add(minOf(index, size), word) })
            }
        }

        Page(
            stringResource(R.string.words_title), onBack,
            actions = { IconButton(onClick = { adding = true }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.words_add)) } },
            snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) },
            pinned = {
                OutlinedTextField(
                    search, { search = it },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    placeholder = { Text(stringResource(R.string.words_search)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                )
                Segmented(
                    sources, filter,
                    { s -> "${sourceTitle(s)} ${words.count { s == null || it.source == s }}" },
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                ) { filter = it }
            },
        ) {
            if (text.isEmpty()) WeekCard(weekCounts, weekTotal, words.size)
            Group(footer = stringResource(R.string.words_footer)) {
                if (shown.isEmpty()) {
                    CardText(stringResource(if (words.isEmpty()) R.string.words_empty else R.string.words_no_results))
                }
                shown.forEachIndexed { i, word ->
                    androidx.compose.runtime.key(word.id) {
                        if (i > 0) RowDivider()
                        SwipeToDelete({ swipeDelete(word) }) {
                            WordRow(word, weekCounts[word.text] ?: 0) { editing = word }
                        }
                    }
                }
            }
            Group {
                // 前面带导入图标，照 iOS 的 Label（02 复查 r2 第 2 条）。
                Row(
                    Modifier.fillMaxWidth().clickable { pick.launch(arrayOf("text/*", "application/octet-stream")) }.padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_import), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.words_import), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }) { shown ->
        when (shown) {
            is WordsSheet.Import -> ImportPreviewScreen(shown.preview, words, onClose = { preview = null }) { imported, overwrite ->
                val list = words.toMutableList()
                for (word in imported) {
                    val index = list.indexOfFirst { it.text == word.text }
                    if (index >= 0) {
                        if (overwrite) list[index] = list[index].copy(pinyin = word.pinyin)
                    } else {
                        list += word
                    }
                }
                WordStore.saveWords(list)
                preview = null
            }
            is WordsSheet.Edit -> {
                val original = shown.original
                WordEditor(
                    original,
                    onClose = { adding = false; editing = null },
                    onDelete = original?.let { w -> { WordStore.saveWords(words.filter { it.id != w.id }) } },
                ) { word ->
                    // 新加的排最前（iOS model.save 插在 0）。
                    WordStore.saveWords(if (original == null) listOf(word) + words else words.map { if (it.id == word.id) word else it })
                }
            }
        }
    }
}

@Composable
private fun sourceTitle(source: String?): String = stringResource(
    when (source) {
        null -> R.string.words_source_all
        CommonWord.SOURCE_IMPORTED -> R.string.words_source_imported
        else -> R.string.words_source_manual
    },
)

/** 本周上屏（PB5）：合计、用到了几个词，前 3 名带名次和次数。 */
@Composable
private fun WeekCard(counts: Map<String, Int>, total: Int, wordCount: Int) {
    val top = counts.filter { it.value > 0 }.toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    Group {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 卡头照 iOS DashCardHeader(color: DashColor.input)：图标和标题都是蓝 #007AFF，深浅色一样（02 复查 r12）。
            DashCardHeader(R.drawable.ic_book_text, stringResource(R.string.words_week_title), DashColors.input)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(countText(total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.words_week_unit, countText(wordCount), countText(top.size)),
                    Modifier.padding(start = 6.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (top.isEmpty()) {
                Text(stringResource(R.string.words_week_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                top.take(3).forEachIndexed { rank, (word, n) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${rank + 1}", Modifier.width(20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(word, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.words_times, n.toString()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** 列表里的一行：词，下面拼音（等宽灰字）和「简码 yx」小标签；右边本周次数、来源标签。 */
@Composable
private fun WordRow(word: CommonWord, weekCount: Int, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(word.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (word.pinyin.isNotEmpty()) {
                    // 拼音先缩（省略号），简码标签照自己的宽度画全（02 复查 07-11 第 1 条）。
                    Text(word.pinyin, Modifier.weight(1f, fill = false), fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF8E8E93), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (word.shortcut.isNotEmpty()) ShortcutTag(word.shortcut)
            }
        }
        if (weekCount > 0) {
            Text(
                stringResource(R.string.words_times, weekCount.toString()), Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SourceTag(word.source, Modifier.padding(start = 10.dp))
    }
}

/** 「简码 yx」：紫字、细紫框（iOS ShortcutTag）。常用语页也用。 */
@Composable
fun ShortcutTag(code: String) {
    Text(
        stringResource(R.string.words_shortcut_tag, code),
        Modifier
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false,
    )
}

/** 来源标签（iOS SourceTag）：手动紫、导入橙。深色时底色调暗。 */
@Composable
private fun SourceTag(source: String, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val (fg, bg) = when (source) {
        CommonWord.SOURCE_IMPORTED -> if (dark) Color(0xFFFFC069) to Color(0x33FFB020) else Color(0xFFA15C00) to Color(0xFFFFF1DC)
        else -> if (dark) Color(0xFFB9B0FF) to Color(0x338B7CF6) else Color(0xFF4A3BD6) to Color(0xFFECEAFD)
    }
    Text(
        sourceTitle(source),
        modifier.background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
        fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1,
    )
}

/** 盖在常用词列表上面的一页。 */
private sealed interface WordsSheet {
    data class Import(val preview: ImportPreview) : WordsSheet
    /** [original] 是 null 时是添加。 */
    data class Edit(val original: CommonWord?) : WordsSheet
}

// MARK: - 添加、编辑（W3）

/** 添加 / 编辑：词、拼音（按词自动生成，可改）、简码；下面「键盘里的样子」；编辑时最下面删除。 */
@Composable
private fun WordEditor(original: CommonWord?, onClose: () -> Unit, onDelete: (() -> Unit)?, onSave: (CommonWord) -> Unit) {
    BackHandler(onBack = onClose)
    var text by remember { mutableStateOf(original?.text.orEmpty()) }
    var pinyin by remember { mutableStateOf(original?.pinyin.orEmpty()) }
    var shortcut by remember { mutableStateOf(original?.shortcut.orEmpty()) }
    /** 自己改过拼音后，不再跟着词自动生成。 */
    var pinyinEdited by remember { mutableStateOf(original != null) }
    val draft = (original ?: CommonWord("", "")).copy(
        text = text.trim(),
        pinyin = pinyin.trim().lowercase(),
        shortcut = CommonWord.normalizeCode(shortcut),
    )
    val canSave = draft.text.isNotEmpty() && draft.codes.isNotEmpty()
    Page(
        stringResource(if (original == null) R.string.words_add else R.string.words_edit), onClose,
        actions = { TextButton(enabled = canSave, onClick = { onSave(draft); onClose() }) { Text(stringResource(R.string.action_save)) } },
    ) {
        Group {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    text, { value -> text = value; if (!pinyinEdited) pinyin = Pinyin.of(value) },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.words_word)) },
                    placeholder = { Text(stringResource(R.string.words_word_placeholder)) },
                )
                OutlinedTextField(
                    pinyin, { pinyin = it; pinyinEdited = true },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.words_pinyin)) },
                    placeholder = { Text(stringResource(R.string.words_pinyin_placeholder)) },
                    supportingText = { FieldNote(stringResource(R.string.words_pinyin_note)) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                )
                OutlinedTextField(
                    shortcut, { shortcut = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.words_shortcut)) },
                    placeholder = { Text(stringResource(R.string.words_optional)) },
                    supportingText = { FieldNote(stringResource(R.string.words_shortcut_note)) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                )
            }
        }
        Group(header = stringResource(R.string.words_preview_header)) {
            val hints = listOf(draft.shortcut, draft.pinyin).filter { it.isNotEmpty() }
            CandidatePreview(
                hint = when (hints.size) {
                    0 -> stringResource(R.string.words_preview_empty)
                    1 -> stringResource(R.string.words_preview_type, hints[0])
                    else -> stringResource(R.string.words_preview_type_both, hints[0], hints[1])
                },
                first = draft.text.ifEmpty { stringResource(R.string.words_preview_your_word) },
                others = listOf("一下", "有些"),
            )
        }
        if (onDelete != null) {
            Group { ActionRow(stringResource(R.string.words_delete), destructive = true) { onDelete(); onClose() } }
        }
    }
}

/** 输入框下面的说明：按词断行，最后不留一个字单独一行（02 复查第 3 条）。 */
@Composable
fun FieldNote(text: String) {
    Text(text, style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading))
}

/** 候选条预览：上面一行灰字「打 yx 或 you xiang」，下面候选第一位紫色带右上小紫点，后面两个普通候选（iOS CandidatePreview / ShortcutPreview）。 */
@Composable
fun CandidatePreview(hint: String, first: String, others: List<String>) {
    val dark = isSystemInDarkTheme()
    Column(
        Modifier.fillMaxWidth().background(if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(hint, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 候选都只占一行：后面的照自己的宽度画，第一位占剩下的地方（最宽 220），放不下就省略（02 复查第 2 条）。
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f, fill = false).widthIn(max = 220.dp)) {
                Text(
                    first, Modifier.padding(end = 7.dp), fontSize = 17.sp, color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.align(Alignment.TopEnd).padding(top = 2.dp).size(5.dp).background(Color(0xFF8B7CF6), CircleShape))
            }
            others.forEach { Text(it, fontSize = 17.sp, maxLines = 1, softWrap = false) }
        }
    }
}

// MARK: - 导入（W4）

/** 选好的文件和解析结果。 */
class ImportPreview(val fileName: String, val result: CommonWords.ImportResult?, val error: String?) {
    companion object {
        /** 截图用（debug 包）：一份搜狗格式的示例，含一个已有的词和一行读不出的。 */
        fun demo() = ImportPreview(
            "搜狗词库导出.txt",
            CommonWords.parseImport("'you'xian'gong'si 有限公司\n'shen'du'qiu'suo 深度求索\n'zhong'guan'cun 中关村\n'hai'dian 海淀\n'ke'ji'yuan 科技园\n12345\n", Pinyin::of),
            null,
        )

        fun load(context: android.content.Context, uri: Uri, unreadable: String, notText: String): ImportPreview {
            val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment.orEmpty()
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                ?: return ImportPreview(name, null, unreadable)
            val text = ImportText.decode(bytes) ?: return ImportPreview(name, null, notText)
            return ImportPreview(name, CommonWords.parseImport(text, Pinyin::of), null)
        }
    }
}

/** 导入预览：文件名和认出的格式、四个数字、前三条、已经有的词跳过或覆盖、「导入 N 个词」。 */
@Composable
private fun ImportPreviewScreen(preview: ImportPreview, existing: List<CommonWord>, onClose: () -> Unit, onImport: (List<CommonWord>, Boolean) -> Unit) {
    BackHandler(onBack = onClose)
    var overwrite by remember { mutableStateOf(false) }
    val words = preview.result?.words.orEmpty().map { CommonWord(it.text, it.pinyin, source = CommonWord.SOURCE_IMPORTED) }
    val texts = existing.map { it.text }.toSet()
    val fresh = words.filter { it.text !in texts }
    val duplicates = words.filter { it.text in texts }
    val importCount = fresh.size + if (overwrite) duplicates.size else 0
    Page(stringResource(R.string.words_import_title), onClose) {
        Group {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFFFFF1DC), modifier = Modifier.size(36.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_doc), null, tint = Color(0xFFA15C00), modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(preview.fileName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        preview.error ?: stringResource(R.string.words_import_detected, formatName(preview.result!!.format)),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (preview.error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
            preview.result?.let { r ->
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 12.dp)) {
                    Stat(r.lines, stringResource(R.string.words_import_in_file), MaterialTheme.colorScheme.onSurface)
                    Stat(fresh.size, stringResource(R.string.words_import_new), Color(0xFF1F7A45))
                    Stat(duplicates.size, stringResource(R.string.words_import_existing), MaterialTheme.colorScheme.onSurfaceVariant)
                    Stat(r.unreadable, stringResource(R.string.words_import_bad), Color(0xFFA15C00))
                }
            }
        }
        if (words.isNotEmpty()) {
            Group(header = stringResource(R.string.words_import_preview)) {
                words.take(3).forEachIndexed { i, w ->
                    if (i > 0) RowDivider()
                    WordRow(w, 0, null)
                }
                if (words.size > 3) {
                    RowDivider()
                    Text(
                        stringResource(R.string.words_import_more, countText(words.size - 3)),
                        Modifier.fillMaxWidth().padding(10.dp), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Group(footer = preview.result?.unreadable?.takeIf { it > 0 }?.let { stringResource(R.string.words_import_bad_note, countText(it)) }) {
                SegmentedRow(stringResource(R.string.words_import_existing_words)) {
                    Segmented(listOf(false, true), overwrite, { stringResource(if (it) R.string.words_import_replace else R.string.words_import_skip) }) { overwrite = it }
                }
            }
        }
        Group(footer = stringResource(R.string.words_import_formats)) {
            ActionRow(stringResource(R.string.words_import_action, countText(importCount)), enabled = importCount > 0) {
                onImport(fresh + if (overwrite) duplicates else emptyList(), overwrite)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Stat(value: Int, label: String, color: Color) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(countText(value), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun formatName(format: CommonWords.ImportFormat): String = stringResource(
    when (format) {
        CommonWords.ImportFormat.BAIDU -> R.string.words_format_baidu
        CommonWords.ImportFormat.SOGOU -> R.string.words_format_sogou
        CommonWords.ImportFormat.RIME -> R.string.words_format_rime
        CommonWords.ImportFormat.WORD_PER_LINE -> R.string.words_format_per_line
        CommonWords.ImportFormat.PINYIN_WORD -> R.string.words_format_pinyin_word
        CommonWords.ImportFormat.MIXED -> R.string.words_format_mixed
        CommonWords.ImportFormat.UNKNOWN -> R.string.words_format_unknown
    },
)

package cn.enclavekb.enclave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.WordStore

/**
 * 常用词（iOS CommonWordsView）：自己加的词，打拼音或简码时排在候选第一。存法和 iOS 一样（commonWords.v2），备份互通。
 * 键盘里出候选由 07-5 接（读 WordStore.words）。
 */
@Composable
fun WordsScreen(onBack: () -> Unit) {
    val words by WordStore.words.collectAsState()
    var editing by remember { mutableStateOf<CommonWord?>(null) }
    var adding by remember { mutableStateOf(false) }
    Page(stringResource(R.string.words_title), onBack, actions = {
        IconButton(onClick = { adding = true }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.words_add)) }
    }) {
        Note(stringResource(R.string.words_intro))
        if (words.isEmpty()) {
            Group { ActionRow(stringResource(R.string.words_add)) { adding = true } }
        } else {
            Group(footer = stringResource(R.string.words_count, words.size.toString())) {
                words.forEachIndexed { i, word ->
                    if (i > 0) RowDivider()
                    SettingRow(
                        word.text,
                        subtitle = listOf(word.pinyin, word.shortcut).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { editing = word },
                    )
                }
            }
        }
    }
    if (adding || editing != null) {
        WordDialog(editing, onDismiss = { adding = false; editing = null }, onDelete = editing?.let { w -> { WordStore.saveWords(words.filter { it.id != w.id }) } }) { text, pinyin, shortcut ->
            val old = editing
            WordStore.saveWords(
                if (old == null) words + CommonWord(text, pinyin, shortcut)
                else words.map { if (it.id == old.id) it.copy(text = text, pinyin = pinyin, shortcut = shortcut) else it },
            )
        }
    }
}

@Composable
private fun WordDialog(word: CommonWord?, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (String, String, String) -> Unit) {
    var text by remember { mutableStateOf(word?.text.orEmpty()) }
    var pinyin by remember { mutableStateOf(word?.pinyin.orEmpty()) }
    var shortcut by remember { mutableStateOf(word?.shortcut.orEmpty()) }
    val valid = text.isNotBlank() && CommonWord.normalizeCode(pinyin).isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (word == null) R.string.words_add else R.string.words_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.words_word)) }, singleLine = true)
                OutlinedTextField(pinyin, { pinyin = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.words_pinyin)) },
                    placeholder = { Text("you xiang") }, singleLine = true)
                OutlinedTextField(shortcut, { shortcut = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.words_shortcut)) },
                    placeholder = { Text("yx") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(text.trim(), pinyin.trim().lowercase(), shortcut.trim().lowercase())
                onDismiss()
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            if (onDelete != null) TextButton(onClick = { onDelete(); onDismiss() }) { Text(stringResource(R.string.action_delete)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** 键盘常用语（iOS KeyboardPhrasesView）：键盘「常用」面板里点着输入的词句，带标题和简码；可以上下挪。 */
@Composable
fun PhrasesScreen(onBack: () -> Unit) {
    val phrases by WordStore.phrases.collectAsState()
    var editing by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    Page(stringResource(R.string.phrases_title), onBack, actions = {
        IconButton(onClick = { adding = true }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.phrases_add)) }
    }) {
        Note(stringResource(R.string.phrases_intro))
        if (phrases.isEmpty()) {
            Group { ActionRow(stringResource(R.string.phrases_add)) { adding = true } }
        } else {
            Group {
                phrases.forEachIndexed { i, phrase ->
                    if (i > 0) RowDivider()
                    SettingRow(
                        phrase.displayTitle ?: phrase.text,
                        subtitle = listOfNotNull(phrase.displayTitle?.let { phrase.text }, phrase.shortcut.ifBlank { null }).joinToString(" · ").ifEmpty { null },
                        chevron = false,
                        onClick = { editing = i },
                    ) {
                        androidx.compose.foundation.layout.Row {
                            TextButton(enabled = i > 0, onClick = { WordStore.savePhrases(phrases.toMutableList().apply { add(i - 1, removeAt(i)) }) }) { Text("↑") }
                            TextButton(enabled = i < phrases.lastIndex, onClick = { WordStore.savePhrases(phrases.toMutableList().apply { add(i + 1, removeAt(i)) }) }) { Text("↓") }
                        }
                    }
                }
            }
        }
    }
    val index = editing
    if (adding || index != null) {
        val phrase = index?.let { phrases.getOrNull(it) }
        PhraseDialog(phrase, onDismiss = { adding = false; editing = null }, onDelete = index?.let { at -> { WordStore.savePhrases(phrases.filterIndexed { j, _ -> j != at }) } }) { new ->
            WordStore.savePhrases(if (index == null) phrases + new else phrases.mapIndexed { j, p -> if (j == index) new else p })
        }
    }
}

@Composable
private fun PhraseDialog(phrase: KeyboardPhrase?, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (KeyboardPhrase) -> Unit) {
    var title by remember { mutableStateOf(phrase?.title.orEmpty()) }
    var text by remember { mutableStateOf(phrase?.text.orEmpty()) }
    var shortcut by remember { mutableStateOf(phrase?.shortcut.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (phrase == null) R.string.phrases_add else R.string.phrases_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.phrases_field_title)) }, singleLine = true)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.phrases_field_text)) }, minLines = 2)
                OutlinedTextField(shortcut, { shortcut = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.words_shortcut)) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                onSave(KeyboardPhrase(text = text, title = title.trim(), shortcut = CommonWord.normalizeCode(shortcut)))
                onDismiss()
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            if (onDelete != null) TextButton(onClick = { onDelete(); onDismiss() }) { Text(stringResource(R.string.action_delete)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

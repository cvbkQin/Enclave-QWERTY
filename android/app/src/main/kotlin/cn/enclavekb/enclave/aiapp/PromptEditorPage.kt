package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.PromptEditor
import cn.enclavekb.enclave.ai.PromptOptimization
import cn.enclavekb.enclave.ai.StyleSuggestions
import cn.enclavekb.enclave.ui.ActionRow
import cn.enclavekb.enclave.ui.Group
import cn.enclavekb.enclave.ui.Page
import cn.enclavekb.enclave.ui.RowDivider

private const val ANSWER_OPTIMIZE_SEEN = "answerOptimizeSeen"

@Composable
internal fun PromptEditorPage(
    title: String,
    editor: PromptEditor,
    canDelete: Boolean,
    onFinish: (delete: Boolean) -> Unit,
) {
    val state by editor.state.collectAsState()
    val style = state.edited
    val answer = editor.answer
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun endEditing() {
        focus.clearFocus()
        keyboard?.hide()
    }
    fun finish(delete: Boolean) {
        endEditing()
        onFinish(delete)
    }

    Page(title, onBack = { finish(false) }) {
        Group(footer = if (answer) L("每次问答都会带上，比如「先给结论，一般不超过三句」。空着就按「简短直接，几句话说清楚」回答。只管问答，改写不受影响。", "Sent with every question, e.g. \"lead with the answer, three sentences at most\". Empty means brief and direct. Rewrites aren't affected.", "質問のたびに送られます（例：「結論から、3文以内で」）。空なら短く率直に答えます。書き換えには影響しません。") else L("写清楚场景和要求，什么都可以写，比如「翻成日语，发给客户，客气一点」。每次点 ✨ 都会带上。", "Describe the situation and what you want. Anything goes, like \"translate into Japanese for a client, keep it polite\". It's sent every time you tap ✨.", "場面と要望をはっきり書きます。何でも書けます（例：「日本語に訳して、お客様向けに丁寧に」）。✨ をタップするたびに送られます。")) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(style.name, editor::rename, Modifier.fillMaxWidth().testTag("prompt.name"),
                    enabled = !state.saving, label = { Text(L("名字", "Name", "名前")) }, singleLine = true)
                OutlinedTextField(
                    style.prompt, editor::edit, Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("prompt.original"),
                    enabled = !state.saving, label = { Text(if (answer) L("怎么回答", "How to answer", "答え方") else L("提示词内容", "Prompt", "プロンプトの内容")) },
                    placeholder = { Text(if (answer) L("简短直接，几句话说清楚", "Brief and direct, in a few sentences", "短く率直に、数文で") else L("比如：翻成日语，发给客户，客气一点", "e.g. Translate into Japanese for a client, keep it polite", "例：日本語に訳して、お客様向けに丁寧に")) },
                )
                OptimizationAction(editor, state) { endEditing() }
            }
        }
        val preset = cn.enclavekb.enclave.ai.StyleLibrary.preset(style.id, answer)
        if (preset != null && style.prompt != preset.prompt) {
            Group(footer = StyleCopy.resetNote) {
                ActionRow(StyleCopy.reset, enabled = !state.saving && !state.running &&
                    state.confirmation == null && state.draft == null) {
                    endEditing()
                    editor.edit(preset.prompt)
                }
            }
        }
        state.draft?.let { draft ->
            OptimizationDraft(editor, draft) { endEditing() }
        }
        if (!answer) {
            Group(header = L("建议", "Suggestions", "候補"), footer = if (StyleSuggestions.builtIn(style.name)) L("点一下加进提示词，再点一下拿掉。", "Tap to add to the prompt, tap again to remove.", "タップでプロンプトに追加、もう一度タップで外します。") else L("点一下加进提示词，再点一下拿掉。自己加的提示词显示通用建议。", "Tap to add to the prompt, tap again to remove. Prompts you added show general suggestions.", "タップでプロンプトに追加、もう一度タップで外します。追加したプロンプトには汎用の候補を表示します。")) {
                SuggestionChips(StyleSuggestions.tags(style.name), style.prompt, "original") { tag ->
                    endEditing()
                    editor.toggleSuggestion(tag)
                }
            }
        }
        Group {
            if (state.error == PromptEditor.Error.Storage) {
                Text(L("出错了", "Something went wrong", "エラーが発生しました"),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
            }
            ActionRow(L("保存", "Save", "保存"), enabled = !state.saving) { finish(false) }
            if (canDelete) {
                RowDivider()
                ActionRow(L("删除这条风格", "Delete Style", "このスタイルを削除"), destructive = true, enabled = !state.saving) { finish(true) }
            }
        }
    }
    state.confirmation?.let { confirmation ->
        OptimizationConsent(confirmation.endpoint) { editor.resolve(confirmation, it) }
    }
}

@Composable
private fun OptimizationAction(editor: PromptEditor, state: PromptEditor.State, endEditing: () -> Unit) {
    val answer = editor.answer
    var showNew by remember(editor) {
        mutableStateOf(answer && AiServices.store.getBoolean(ANSWER_OPTIMIZE_SEEN) != true)
    }
    val colors = MaterialTheme.colorScheme
    val tint = if (state.canOptimize) colors.primary else colors.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().testTag("prompt.optimize")
            .clickable(enabled = state.canOptimize, role = Role.Button) {
                endEditing()
                if (showNew) {
                    showNew = false
                    AiServices.store.putBoolean(ANSWER_OPTIMIZE_SEEN, true)
                }
                if (state.running) editor.cancel()
                else if (AiPrivacy.allows()) editor.optimize()
            }.heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (state.running) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        else Text("✦", Modifier.clearAndSetSemantics {}, color = tint, fontSize = 16.sp)
        Text(when {
            state.running -> L("AI 正在优化…点一下取消", "Optimizing… tap to cancel", "AI が最適化中…タップでキャンセル")
            answer -> L("AI 优化", "Improve with AI", "AI で改善")
            else -> L("AI 优化提示词", "Improve with AI", "AI で改善")
        }, Modifier.weight(1f, fill = false), color = tint, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        if (showNew && !state.running) {
            Text(L("新", "New", "新"), Modifier.background(Color(0xFFC85A00), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 1.dp),
                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
    val hint = when {
        state.showEmptyHint -> L("先写几个字，AI 再帮你改清楚", "Write a few words first, then AI can sharpen it", "数文字書いてから AI で整えられます")
        answer && !state.running && state.error == null -> L("让 AI 把这段要求改得更清楚，和润色提示词一样", "Let AI make these instructions clearer, just like polish prompts", "整えるプロンプトと同じく、AI がこの指示をわかりやすくします")
        else -> null
    }
    if (hint != null) Text(hint, Modifier.testTag("prompt.hint"), style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant)
    val message = when (val error = state.error) {
        PromptEditor.Error.NoConfiguration -> L("请先在「接口和提示词 › 接口」里配置润色接口。问答风格的优化也用它。", "Set up the Polish API under API & Prompts › API first. It also improves Q&A styles.", "「API とプロンプト › API」で「整える」API を設定してください。回答スタイルの改善にも使います。")
        PromptEditor.Error.Storage -> null
        PromptEditor.Error.Format -> L("模型没按格式回复，再试一次。", "The model's reply wasn't usable. Try again.", "モデルの応答を読み取れませんでした。もう一度試してください。")
        is PromptEditor.Error.Request -> error.failure.title("")
        null -> null
    }
    if (message != null) Text(message, Modifier.testTag("prompt.error"), style = MaterialTheme.typography.bodySmall,
        color = colors.error)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptimizationDraft(editor: PromptEditor, draft: PromptOptimization.Draft, endEditing: () -> Unit) {
    Group(header = L("AI 优化结果", "AI suggestion", "AI の提案"), footer = L("「用这一版」会换掉上面的内容；下面的建议点一下加进这一版。", "\"Use this\" replaces the text above. Tap a suggestion to add it to this version.", "「これを使う」で上の内容を置き換えます。下の候補はタップでこの案に追加します。")) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectionContainer {
                Text(draft.prompt, Modifier.fillMaxWidth().testTag("prompt.draft")
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), RoundedCornerShape(10.dp)).padding(10.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { endEditing(); editor.adopt(draft) }, enabled = draft.prompt.isNotBlank(),
                    modifier = Modifier.testTag("prompt.adopt")) { Text(L("用这一版", "Use this", "これを使う")) }
                TextButton(onClick = { endEditing(); editor.dismiss(draft) },
                    modifier = Modifier.testTag("prompt.dismiss")) { Text(L("不用了", "Dismiss", "使わない")) }
            }
            if (draft.suggestions.isNotEmpty()) {
                Text(L("还可以加上", "You could also add", "追加するなら"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (draft.suggestions.isNotEmpty()) {
            SuggestionChips(draft.suggestions, draft.prompt, "draft") { tag ->
                endEditing()
                editor.toggleDraft(draft, tag)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionChips(tags: List<String>, prompt: String, section: String, onToggle: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tags.forEachIndexed { index, tag ->
            val active = tag in prompt
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier.testTag("prompt.$section.$index").clip(shape)
                    .background(if (active) colors.primary.copy(alpha = 0.12f) else colors.surface)
                    .border(1.dp, if (active) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant, shape)
                    .toggleable(value = active, role = Role.Checkbox) { onToggle(tag) }
                    .semantics { selected = active }
                    .heightIn(min = 32.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(if (active) "✓" else "+", Modifier.clearAndSetSemantics {}, fontSize = 12.sp, color = colors.primary)
                Text(tag, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.primary)
            }
        }
    }
}

@Composable
private fun OptimizationConsent(endpoint: String, resolve: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { resolve(false) },
        title = { Text(L("同意发送到这个接口？", "Send text to this API?", "この API に送信しますか？")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(endpoint, Modifier.fillMaxWidth().testTag("prompt.endpoint"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text(L("优化会把风格名称和当前提示词发送到这个润色接口。问答风格也用这个接口。", "To improve a style, its name and current prompt are sent to this Polish API. This also applies to Q&A styles.", "改善のため、スタイル名と現在のプロンプトをこの「整える」API に送信します。回答スタイルでも同じ API を使います。"))
                Text(L("这次同意也适用于键盘上使用这个地址的 AI 功能。可在「设置 › 隐私」撤回。", "This also allows keyboard AI features to use this address. You can withdraw permission in Settings › Privacy.", "キーボードの AI 機能でもこのアドレスへの送信が許可されます。「設定 › プライバシー」で撤回できます。"))
            }
        },
        dismissButton = { TextButton(onClick = { resolve(false) }) { Text(L("取消", "Cancel", "キャンセル")) } },
        confirmButton = { TextButton(onClick = { resolve(true) }) { Text(L("同意并优化", "Agree and improve", "同意して改善")) } },
    )
}

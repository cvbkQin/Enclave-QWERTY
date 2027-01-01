package cn.enclavekb.enclave.aiapp

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ui.Navigator
import cn.enclavekb.enclave.ui.Route
import cn.enclavekb.enclave.ui.Tab

/** 仅在编辑路由存活时保存内存草稿，不把地址、API Key 或文字写到 Bundle。 */
internal class EditorDraft(
    val answer: Boolean, existing: SavedApi?, defaultTemperature: Double,
    automatic: String?, initialKey: String,
) {
    val id = existing?.id
    val template = mutableStateOf(existing?.template)
    val side = mutableStateOf(ProviderGuide.existing(existing?.template, existing?.baseURL.orEmpty()))
    val name = mutableStateOf(existing?.name.orEmpty())
    val autoName = mutableStateOf(automatic)
    val url = mutableStateOf(TextFieldValue(existing?.baseURL.orEmpty()))
    val key = mutableStateOf(initialKey)
    val model = mutableStateOf(existing?.model.orEmpty())
    val temperature = mutableStateOf((existing?.temperature ?: defaultTemperature).toString())
    val tokens = mutableStateOf((existing?.maxTokens ?: ConfigTemplate.detect(existing?.baseURL.orEmpty()).maxTokens).toString())
    var focus: String? = null
}

internal class EditorDraftOwner : ViewModel() {
    private val drafts = mutableMapOf<Pair<Boolean, String?>, EditorDraft>()
    var navigator: Navigator? = null
        private set

    fun obtain(answer: Boolean, id: String?, make: () -> EditorDraft): EditorDraft = drafts.getOrPut(answer to id, make)
    fun track(nav: Navigator, entries: List<AiRoute.Editor>) {
        val active = entries.map { it.answer to it.id }.toSet()
        drafts.keys.retainAll(active)
        navigator = nav.takeIf { active.isNotEmpty() }
    }

    override fun onCleared() { drafts.clear(); navigator = null }
}

@Composable
internal fun rememberEditorDraftOwner(): EditorDraftOwner {
    val host = LocalActivity.current as ComponentActivity
    return remember(host) { ViewModelProvider(host)[EditorDraftOwner::class.java] }
}

package cn.enclavekb.enclave.aiapp

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.PromptAccess
import cn.enclavekb.enclave.ai.PromptEditor
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.settings.SendAccess
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.ui.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 仅在风格页仍在栈中时保留导航及会话。旋转不重发，不把提示词、候选或凭据存进 Bundle。 */
internal class StyleEditorOwner(
    private val client: (PromptAccess) -> LLMClient = PromptAccess::client,
) : ViewModel() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var editor: PromptEditor? = null
    var navigator: Navigator? = null
        private set

    fun track(nav: Navigator, route: AiRoute.Style?) {
        navigator = if (route == null) null else nav
        val open = editor ?: return
        if (route == null || open.original.id != route.id || open.answer != route.answer) release()
    }

    fun open(style: StylePreset, answer: Boolean): PromptEditor {
        editor?.takeIf { it.answer == answer && it.original.id == style.id && (it.original == style || it.state.value.saving) }?.let { return it }
        release()
        val session = PromptEditor(
            style, answer, scope,
            access = { access(style, answer) },
            grant = { endpoint, valid ->
                val settings = AiServices.settings
                val key = AiServices.polishKey
                SendAccess.Ticket().grant(endpoint) {
                    valid() && ConsentStore.endpoint(settings.polish.baseURL) == endpoint && AiServices.settings.polish == settings.polish &&
                        key == AiServices.polishKey && AiServices.settings.findStyle(style.id, answer) == style
                }
            },
            record = { UsageStats.record(AiServices.store, it, answer = false) },
            client = client,
        )
        editor = session
        observer = scope.launch {
            launch { SendAccess.policy.state.collect { session.recheck() } }
            launch { SendAccess.ai.state.collect { session.recheck() } }
            Prefs.data.collect {
                if (!session.state.value.saving) {
                    if (AiServices.settings.findStyle(style.id, answer) != style) release()
                    else session.recheck()
                }
            }
        }
        return session
    }

    /** 使用和键盘相同的主接口、地址许可及本轮隐私同意。配置在读取途中变化时重新核对。 */
    private fun access(style: StylePreset, answer: Boolean): PromptAccess? {
        repeat(3) {
            val prefs = Prefs.snapshot
            if (!PrivacyConsent.isAgreed(prefs)) return null
            val settings = AiServices.settings
            if (settings.findStyle(style.id, answer) != style) return null
            val url = settings.polish.baseURL
            val permit = SendAccess.Ticket()
            val endpoint = ConsentStore.endpoint(url) ?: return null
            if (!permit.current(endpoint)) return null
            val snapshot = PromptAccess.read(settings, AiServices.store, PrivacyConsent.agreedAt(prefs),
                AiServices.polishKey, keyRequired = ConfigTemplate.detect(url).needsKey) { permit.current(endpoint) }
            if (prefs === Prefs.snapshot) return snapshot
        }
        return null
    }

    /** 系统返回完成才提交。手势退回或只收起输入法时不会经过这里。 */
    fun systemBack(route: AiRoute.Style, done: (Boolean) -> Unit) {
        val active = editor
        if (active == null || active.original.id != route.id || active.answer != route.answer) {
            done(true)
        } else if (active.state.value.saving) {
            done(false)
        } else finish(active, false, done)
    }

    /** 对最新设置做一次局部更新，保留同时发生的其他设置修改。 */
    fun finish(session: PromptEditor, delete: Boolean, done: (Boolean) -> Unit) {
        if (session !== editor) return
        val original = session.original
        val answer = session.answer
        session.finish(delete, persist = { edited ->
            var matched = false
            Prefs.updateSettings { saved ->
                val settings = AiSettings(saved.json)
                val list = if (answer) settings.answerStyles else settings.styles
                if (settings.findStyle(original.id, answer) != original || delete && list.size <= 1) return@updateSettings saved
                val updated = if (delete) list.filterNot { it.id == original.id } else list.map {
                    if (it.id == original.id) edited.copy(name = edited.name.trim().ifEmpty { it.name }) else it
                }
                val key = if (answer) "answerStyles" else "styles"
                val result = saved.with(key, AiSettings.stylesJson(updated))
                matched = true
                if (delete && original.id in settings.pinnedStyleIDs) {
                    result.with("pinnedStyleIDs", AiSettings.idsJson(settings.pinnedStyleIDs - original.id))
                } else result
            }
            matched
        }) { saved ->
            if (session === editor) {
                if (saved) release()
                done(saved)
            }
        }
    }

    private fun release() {
        observer?.cancel()
        observer = null
        editor?.close()
        editor = null
    }

    override fun onCleared() {
        release()
        navigator = null
        scope.cancel()
    }
}

private fun AiSettings.findStyle(id: String, answer: Boolean): StylePreset? =
    (if (answer) answerStyles else styles).firstOrNull { it.id == id }

@Composable
internal fun rememberStyleEditorOwner(): StyleEditorOwner {
    val activity = LocalActivity.current as ComponentActivity
    return remember(activity) { ViewModelProvider(activity)[StyleEditorOwner::class.java] }
}

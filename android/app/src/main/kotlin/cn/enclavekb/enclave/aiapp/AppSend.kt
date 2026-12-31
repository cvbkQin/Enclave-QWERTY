package cn.enclavekb.enclave.aiapp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.SendAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 主 App 一次主动操作。许可和回调都只属于本页本次点击，导航或旋转后不自动重放。 */
internal class AppSend(private val scope: CoroutineScope) {
    enum class Use { CONNECTION, SEARCH, MODELS, SAMPLE }
    class Action(
        val endpoint: String, val use: Use, val matches: () -> Boolean,
        val send: suspend (valid: () -> Boolean) -> Unit,
    ) {
        val permit = SendAccess.Ticket()
        fun current() = permit.current(endpoint) && matches()
    }
    var pending by mutableStateOf<Action?>(null)
        private set
    private var active: Action? = null
    private var job: Job? = null

    fun request(config: AiConfig, use: Use, matches: () -> Boolean, send: suspend (() -> Boolean) -> Unit) {
        if (active != null || !AiPrivacy.allows()) return
        val address = ConsentStore.endpoint(config.baseURL) ?: return
        val action = Action(address, use, matches, send)
        if (!action.current()) return
        active = action
        if (action.permit.approved(address)) start(action, false) else pending = action
    }

    fun resolve(action: Action, agree: Boolean) {
        if (pending !== action || active !== action) return
        pending = null
        if (agree && action.current()) start(action, true) else cancel()
    }

    private fun start(action: Action, grant: Boolean) {
        job = scope.launch {
            fun current() = active === action && action.current()
            fun valid() = current() && action.permit.approved(action.endpoint)
            try {
                if (grant && !action.permit.grant(action.endpoint, ::current)) return@launch
                if (valid()) action.send(::valid)
            } finally {
                if (active === action) active = null
            }
        }
    }

    fun recheck() {
        if (active?.current() == false) cancel()
    }

    fun cancel() {
        pending = null
        active = null
        job?.cancel()
    }

    fun test(config: AiConfig, key: String?, answer: Boolean) {
        request(config, Use.CONNECTION, { ApiTest.current(AiServices.settings, answer) == (config to key) }) {
            ApiTest.run(config, key, answer, it)
        }
    }
}

@Composable
internal fun rememberAppSend(): AppSend {
    val scope = rememberCoroutineScope()
    val sender = remember { AppSend(scope) }
    DisposableEffect(sender) { onDispose { sender.cancel() } }
    LaunchedEffect(sender) {
        launch { SendAccess.ai.state.collect { sender.recheck() } }
        launch { SendAccess.policy.state.collect { sender.recheck() } }
        Prefs.data.collect { sender.recheck() }
    }
    return sender
}

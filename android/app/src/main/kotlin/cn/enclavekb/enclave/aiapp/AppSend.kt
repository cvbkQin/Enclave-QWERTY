package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import cn.enclavekb.enclave.aiapp.WithdrawalCopy as W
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
        val endpoint: String, val use: Use, val hasKey: Boolean, val matches: () -> Boolean,
        val send: suspend (valid: () -> Boolean) -> Unit,
    ) {
        val permit = SendAccess.Ticket()
        fun current() = permit.current(endpoint) && matches()
    }
    var pending by mutableStateOf<Action?>(null)
        private set
    @Volatile private var active: Action? = null
    private var job: Job? = null

    fun request(config: AiConfig, use: Use, matches: () -> Boolean, hasKey: Boolean = false, send: suspend (() -> Boolean) -> Unit) {
        if (active != null || !AiPrivacy.allows()) return
        val address = ConsentStore.endpoint(config.baseURL) ?: return
        val action = Action(address, use, hasKey, matches, send)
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
        if (!config.isConfigured) return
        request(config, Use.CONNECTION, { ApiTest.current(AiServices.settings, answer) == (config to key) }, !key.isNullOrBlank()) {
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
    SideEffect { sender.recheck() }
    sender.pending?.let { action ->
        val close = { sender.resolve(action, false) }
        val title = when (action.use) {
            AppSend.Use.MODELS -> W.modelsTitle
            AppSend.Use.SAMPLE -> W.sampleTitle
            else -> W.testTitle
        }
        val detail = when (action.use) {
            AppSend.Use.CONNECTION -> if (action.hasKey) W.connectionWithKey else W.connection
            AppSend.Use.SEARCH -> W.search
            AppSend.Use.MODELS -> if (action.hasKey) W.modelsWithKey else W.models
            AppSend.Use.SAMPLE -> W.sample
        }
        val confirm = when (action.use) {
            AppSend.Use.MODELS -> W.fetch
            AppSend.Use.SAMPLE -> W.polish
            else -> W.test
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(action.endpoint, Modifier.testTag("send.address"), fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary)
                    Text(detail)
                    if (action.use == AppSend.Use.CONNECTION) Text(ApiTest.SAMPLE, fontFamily = FontFamily.Monospace)
                    Text(W.applies + " " + W.elsewhere)
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("send.confirm"), onClick = { sender.resolve(action, true) }) { Text(confirm) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.testTag("send.cancel"), onClick = close) { Text(W.cancel) }
            },
        )
    }
    return sender
}

package cn.enclavekb.enclave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.Withdrawal
import cn.enclavekb.enclave.ai.Withdrawal.Phase
import cn.enclavekb.enclave.ai.Withdrawal.Step
import cn.enclavekb.enclave.aiapp.WithdrawalCopy as W

internal fun withdrawalStatus(state: Withdrawal.State): String = when (state.step) {
    Step.IDLE -> ""
    Step.CHOOSE -> W.choose
    Step.RETRY_PAUSE -> W.pauseFailed
    Step.RETRY_RESTORE -> W.retryRestoreText
    Step.RETRY_WITHDRAW -> W.unfinished
    Step.CHECK -> W.unknown
    Step.SAVING -> when {
        state.checking -> W.checking
        state.record.phase == Phase.CHOOSING -> W.pausing
        state.record.phase == Phase.RESTORING || state.record.phase == Phase.RESTORED -> W.restoring
        else -> W.removing
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WithdrawalActions(
    flow: Withdrawal, state: Withdrawal.State, global: Boolean, enabled: Boolean, count: Int = 0,
    showRestore: Boolean = true, onWithdraw: (String) -> Unit,
) {
    // 页面重建或切回前台时，只能回到待处理行。不能自动确认、取消、重试或弹旧选择。
    var open by remember(flow, enabled) { mutableStateOf(false) }
    var restoring by remember(flow) { mutableStateOf<String?>(null) }
    val lifecycle = (LocalActivity.current as? ComponentActivity)?.lifecycle
    DisposableEffect(flow, lifecycle, enabled) {
        fun leave() {
            if (open) {
                open = false
                flow.expire(flow.state.value)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) leave()
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            leave()
        }
    }
    val action = if (global) W.policyEntry else W.allEntry
    val prefix = if (global) "withdraw.policy" else "withdraw.ai"
    LaunchedEffect(state) {
        if (state.step !in listOf(Step.CHOOSE, Step.SAVING)) open = false
    }
    Column(Modifier.fillMaxWidth().testTag(prefix).semantics { liveRegion = LiveRegionMode.Polite }) {
        when (state.step) {
            Step.IDLE -> {
                if (showRestore && state.record.phase == Phase.RESTORED && restoring == state.record.id) {
                    Note(W.cancelled)
                    Note(W.restored)
                }
                ActionRow(action, destructive = true, enabled = enabled) {
                    if (flow.state.value === state) {
                        restoring = null
                        open = true
                        flow.pause()
                    }
                }
            }
            Step.SAVING -> Note(withdrawalStatus(state))
            Step.CHOOSE -> {
                Note(W.paused)
                Note(if (global) W.choosePolicy else W.chooseAll)
                ActionRow(W.resume, enabled = enabled) {
                    if (flow.state.value === state) {
                        open = true
                        flow.recheck(state)
                    }
                }
            }
            Step.RETRY_PAUSE -> {
                Note(W.pauseFailed)
                Note(W.risk)
                ActionRow(W.retryPause, enabled = enabled) { open = true; flow.retry(state) }
            }
            Step.RETRY_WITHDRAW, Step.RETRY_RESTORE -> {
                val restore = state.step == Step.RETRY_RESTORE
                Note(W.paused)
                Note(if (restore) W.retryRestoreText else if (global) W.retryPolicyText else W.retryAllText)
                ActionRow(if (restore) W.retryRestore else W.retryWithdraw, enabled = enabled) {
                    if (restore) restoring = state.record.id else onWithdraw(state.record.id)
                    flow.retry(state)
                }
            }
            Step.CHECK -> {
                Note(when (state.uncertain) {
                    Phase.CHOOSING -> W.pauseUnknown
                    Phase.WITHDRAWING, Phase.WITHDRAWN -> W.withdrawUnknown
                    Phase.RESTORING, Phase.RESTORED -> W.restoreUnknown
                    null -> W.changed
                })
                Note(if (state.uncertain == Phase.WITHDRAWING || state.uncertain == Phase.WITHDRAWN) W.stopped else W.risk)
                ActionRow(W.recheck, enabled = enabled) { open = false; flow.recheck(state) }
            }
        }
    }
    if (!enabled || !open || state.step != Step.CHOOSE) return
    ModalBottomSheet(
        onDismissRequest = {
            open = false
            flow.expire(state)
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, bottom = 20.dp).testTag("$prefix.choice"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(W.paused, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(if (global) W.policyTitle else W.allTitle,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (global) W.policyScope else if (count > 0) W.allCount(count) else W.allScope,
                        fontWeight = FontWeight.SemiBold)
                    Text(if (global) W.policyEffect else W.allEffect, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(if (global) W.policyText else W.allText)
            Text(W.warning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(
                onClick = {
                    if (open && flow.state.value === state) {
                        open = false
                        onWithdraw(state.record.id)
                        flow.choose(state, true)
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("$prefix.confirm"),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text(if (global) W.withdraw else W.allEntry) }
            TextButton(
                onClick = {
                    if (open && flow.state.value === state) {
                        open = false
                        restoring = state.record.id
                        flow.choose(state, false)
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("$prefix.cancel"),
            ) { Text(if (global) W.cancelPolicy else W.cancelAll) }
        }
    }
}

package cn.enclavekb.enclave.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.voice.VoiceRecorder

/** 输入法在系统里的状态：启用了没有、是不是当前默认的。 */
data class ImeStatus(val enabled: Boolean, val isDefault: Boolean) {
    val stepsLeft: Int get() = (if (enabled) 0 else 1) + (if (isDefault) 0 else 1)

    companion object {
        fun of(context: Context): ImeStatus {
            val imm = context.getSystemService(InputMethodManager::class.java)
            val enabled = imm.enabledInputMethodList.any { it.packageName == context.packageName }
            val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
            return ImeStatus(enabled, current.startsWith(context.packageName + "/"))
        }

        @Composable
        fun current(): ImeStatus {
            val context = LocalContext.current
            @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
            return of(context)
        }
    }
}

/**
 * 启用引导（iOS 的「首次设置」WelcomeSetup，按安卓改）：
 * 1. 在系统设置里打开飞地输入法；2. 切成默认输入法；3. （可选）允许麦克风；4. 试打一下。
 * 每步做完自动打勾（回到 App 时重新读系统状态）。
 */
@Composable
fun SetupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status = ImeStatus.current()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    var mic by remember(tick) { mutableStateOf(VoiceRecorder.hasPermission(context)) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mic = it }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { Prefs.setBool(PrefKeys.setupSeen, true) }
    Page(stringResource(R.string.setup_title), onBack) {
        Note(stringResource(R.string.setup_intro))
        run {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StepCard(
                    number = 1,
                    title = stringResource(R.string.setup_step_enable),
                    detail = stringResource(R.string.setup_step_enable_detail, stringResource(R.string.ime_name)),
                    done = status.enabled,
                    doneText = stringResource(R.string.setup_done_enabled),
                    action = stringResource(R.string.setup_open_settings),
                ) { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                StepCard(
                    number = 2,
                    title = stringResource(R.string.setup_step_default),
                    detail = stringResource(R.string.setup_step_default_detail),
                    done = status.isDefault,
                    doneText = stringResource(R.string.setup_done_default),
                    action = stringResource(R.string.setup_pick_ime),
                    enabled = status.enabled,
                ) { context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
                StepCard(
                    number = 3,
                    title = stringResource(R.string.setup_step_mic),
                    detail = stringResource(R.string.voice_mic_purpose),
                    done = mic,
                    doneText = stringResource(R.string.setup_done_mic),
                    action = stringResource(R.string.voice_allow_mic),
                    optional = true,
                ) { askMic.launch(Manifest.permission.RECORD_AUDIO) }
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.setup_step_try), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.setup_step_try_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.setup_try_placeholder)) })
                    }
                }
            }
        }
        if (status.stepsLeft == 0) Note(stringResource(R.string.setup_all_done))
    }
}

@Composable
private fun StepCard(
    number: Int,
    title: String,
    detail: String,
    done: Boolean,
    doneText: String,
    action: String,
    enabled: Boolean = true,
    optional: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(26.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(shape = CircleShape, color = if (done) EnclaveColors.green else MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp)) {}
                    if (done) Icon(painterResource(R.drawable.ic_check), null, tint = Color.White, modifier = Modifier.size(18.dp))
                    else Text("$number", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text(title, Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleMedium)
                if (optional && !done) Text(stringResource(R.string.setup_optional), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (done) {
                Text(doneText, style = MaterialTheme.typography.bodyMedium, color = EnclaveColors.green)
            } else {
                Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(action) }
            }
        }
    }
}

/** 首页顶上的「还差几步」卡片。 */
@Composable
fun SetupBanner(status: ImeStatus, onOpen: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(stringResource(R.string.setup_steps_left, status.stepsLeft.toString()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            TextButton(onClick = onOpen, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(stringResource(R.string.setup_continue)) }
        }
    }
}

package cn.enclavekb.enclave.aiapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.StyleLibrary
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.Group
import cn.enclavekb.enclave.ui.RowDivider
import kotlinx.coroutines.launch

@Composable
internal fun OrderEditor(
    title: String, styles: List<StylePreset>, cancel: () -> Unit, answer: Boolean = false,
    persist: suspend (List<String>) -> Boolean,
) {
    var ids by rememberSaveable { mutableStateOf(styles.map { it.id }) }
    var changed by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val current = styles.associateBy { it.id }
    BackHandler { if (!saving) cancel() }
    Group(header = title, footer = if (error) StyleCopy.failed else null) {
        ids.forEachIndexed { index, id ->
            val item = current[id] ?: return@forEachIndexed
            key(id) {
                if (index > 0) RowDivider()
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val weekly = StyleCopy.week(StyleLibrary.weekly(AiServices.store, answer, id))
                    Column(Modifier.weight(1f).clearAndSetSemantics {
                        contentDescription = StyleCopy.position(item.displayName, index + 1, ids.size) + " · " + weekly
                        if (changed == id) liveRegion = LiveRegionMode.Polite
                    }) {
                        Text(item.displayName)
                        Text(weekly, style = MaterialTheme.typography.bodySmall)
                    }
                    for (delta in listOf(-1, 1)) {
                        TextButton(enabled = !saving && index + delta in ids.indices, onClick = {
                            ids = StyleLibrary.moved(ids, id, delta)
                            changed = id
                        }) { Text(if (delta < 0) StyleCopy.up else StyleCopy.down) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(enabled = !saving, onClick = cancel) { Text(L("取消", "Cancel", "キャンセル")) }
            TextButton(enabled = !saving, onClick = {
                saving = true
                scope.launch {
                    error = !runCatching { persist(ids) }.getOrDefault(false)
                    saving = false
                    if (!error) cancel()
                }
            }) { Text(StyleCopy.done) }
        }
    }
}

internal suspend fun saveOrder(answer: Boolean, ids: List<String>): Boolean {
    var applied = false
    Prefs.updateSettings { current ->
        val json = StyleLibrary.mergeOrder(AiSettings(current.json), answer, ids) ?: return@updateSettings current
        applied = true
        current.copy(json = json)
    }
    return applied
}

@Composable
internal fun DeletedStyles(settings: AiSettings) {
    val missing = listOf(false, true).flatMap { answer ->
        StyleLibrary.missing(settings, answer).map { it to answer }
    }
    if (missing.isEmpty()) return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Group(header = StyleCopy.missing, footer = StyleCopy.restoreNote) {
        for ((style, answer) in missing) key(style.id) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val label = if (answer) L("问答风格", "Answer Styles", "回答スタイル") else L("润色风格", "Polish Styles", "整えるスタイル")
                Text(label + " · " + style.displayName, Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        failed = runCatching {
                            Prefs.updateSettings { current ->
                                current.copy(json = StyleLibrary.restore(AiSettings(current.json), answer, style.id))
                            }
                        }.isFailure
                        busy = false
                    }
                }) { Text(StyleCopy.restore) }
            }
        }
        if (failed) Text(StyleCopy.restoreError, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
    }
}

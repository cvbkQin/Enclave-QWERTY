package cn.enclavekb.enclave.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.delay

@Composable
internal fun TourEntry() {
    var shown by rememberSaveable { mutableStateOf(false) }
    SettingRow(TourCopy.title, subtitle = TourCopy.intro, onClick = { shown = true })
    if (shown) {
        Dialog(onDismissRequest = { shown = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                OfflineTourScreen(Prefs.currentSettings().keyboardLayout == KeyboardLayout.NINE_KEY) { shown = false }
            }
        }
    }
}

private val tourSaver = listSaver<OfflineTour, Any>(
    save = { listOf(it.step, it.nine, it.preview) },
    restore = { OfflineTour(it[0] as Int, it[1] as Boolean, it[2] as Boolean) },
)

@Composable
internal fun OfflineTourScreen(nine: Boolean, exit: () -> Unit) {
    var tour by rememberSaveable(stateSaver = tourSaver) { mutableStateOf(OfflineTour(nine = nine)) }
    val lifecycle = (LocalActivity.current as? ComponentActivity)?.lifecycle
    var resumed by remember { mutableStateOf(lifecycle?.currentState == Lifecycle.State.RESUMED) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumed = true
            if (event == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val frame = tour
    val act = { if (resumed && tour === frame && !frame.preview) tour = frame.perform() }
    LaunchedEffect(frame, resumed) {
        if (resumed && frame.preview && !frame.complete) {
            delay(1150)
            if (tour === frame) tour = frame.advance()
        }
    }
    val title = when (frame.chapter) {
        1 -> stringResource(R.string.setup_polish)
        2 -> L("帮回", "Reply", "返信")
        3 -> TourCopy.revise
        4 -> stringResource(R.string.setup_answer)
        else -> TourCopy.style
    }
    val progress = TourCopy.progress(frame.step)
    val instruction = listOf(TourCopy.step1, TourCopy.step2, TourCopy.step3, TourCopy.step4, TourCopy.step5,
        TourCopy.step6, TourCopy.step7, TourCopy.step8, TourCopy.step9, TourCopy.step10, TourCopy.step11,
        TourCopy.step12, TourCopy.step13, TourCopy.step14)[frame.step - 1].replaceFirst(Regex("^[0-9]{2}　"), "")
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(TourCopy.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = exit) { Text(TourCopy.skip) }
        }
        Text(TourCopy.offline + " · " + title + "   " + frame.step + " / 14",
            Modifier.clearAndSetSemantics { contentDescription = "$title · $progress"; liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        LinearProgressIndicator({ frame.step / 14f }, Modifier.fillMaxWidth())
        val scroll = key(frame.step) { rememberScrollState() }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(instruction, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (layout in listOf(false, true)) FilterChip(selected = frame.nine == layout,
                    onClick = { tour = tour.copy(nine = layout) },
                    label = { Text(stringResource(if (layout) R.string.layout_nine_short else R.string.layout_qwerty_short)) })
            }
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(when {
                        frame.step == 10 -> TourCopy.simulated
                        frame.step == 3 && frame.preview || frame.step in 4..5 -> TourCopy.copied
                        else -> TourCopy.sample
                    }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    Text(frame.content(), Modifier.testTag("tour.preview").fillMaxWidth())
                }
            }
            DemoKeys(frame, act)
            Text(TourCopy.intro, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            TextButton(modifier = Modifier.weight(1f), enabled = frame.step > 1,
                onClick = { tour = tour.previous() }) { Text(TourCopy.previous) }
            TextButton(modifier = Modifier.weight(1f), onClick = { tour = if (frame.complete) tour.replay() else tour.restart() }) {
                Text(if (frame.complete) TourCopy.replay else TourCopy.restart)
            }
            Button(modifier = Modifier.weight(1f).testTag("tour.next"), enabled = !frame.preview || frame.complete,
                onClick = { if (frame.complete) exit() else act() }, contentPadding = PaddingValues(6.dp)) {
                Text(if (frame.complete) TourCopy.finish else TourCopy.next)
            }
        }
    }
}

private fun OfflineTour.content(): String = with(TourCopy) {
    val old = when (step) {
        1 -> original
        2 -> polished
        3, 4 -> question
        5 -> reply + "\n" + request
        6 -> original
        7 -> original + "\n" + reminder
        8 -> revised
        9 -> ask
        10, 11 -> ask + "\n" + answer
        12 -> revised
        13 -> short
        else -> styleName + "\n" + prompt
    }
    if (!preview) return@with old
    when (step) {
        1 -> polished
        2 -> original + "\n↷ " + polished
        3 -> question
        4 -> question + "\n" + reply
        5 -> detailed
        6 -> original + "\n" + reminder
        7 -> revised
        8, 12 -> short
        9 -> ask + "\n" + answer
        10 -> simulated + "\n" + answer
        11 -> answer
        13 -> styleName + "\n" + prompt
        else -> styleName + "\n" + detailed
    }
}

@Composable
private fun DemoKeys(frame: OfflineTour, act: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val action = when (frame.step) {
        2 -> "↶  ↷"
        3 -> stringResource(R.string.ime_clip_copy)
        4, 5 -> L("帮回", "Reply", "返信")
        6 -> TourCopy.revise
        9 -> stringResource(R.string.setup_answer)
        10 -> TourCopy.simulated
        11 -> L("插入", "Insert", "挿入")
        12 -> L("简短", "Concise", "簡潔に")
        13 -> TourCopy.style
        14 -> stringResource(R.string.ime_ai_pin)
        else -> stringResource(R.string.setup_polish)
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
        .padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier.fillMaxWidth()) {
            Text("☰", Modifier.clearAndSetSemantics {})
            Button(onClick = act, enabled = !frame.preview, modifier = Modifier.testTag("tour.highlight")) { Text(action) }
            Text(if (frame.complete) TourCopy.styleName else if (frame.step == 9) stringResource(R.string.setup_polish)
                else stringResource(R.string.setup_answer), Modifier.clearAndSetSemantics {})
        }
        val rows = if (frame.nine) listOf(listOf("，。?!","ABC","DEF"), listOf("GHI","JKL","MNO"),
            listOf("PQRS","TUV","WXYZ")) else listOf("qwertyuiop","asdfghjkl","zxcvbnm").map { it.map(Char::toString) }
        Column(Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (row in rows + listOf(listOf("123", stringResource(R.string.ime_key_space), "↵"))) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (label in row) Box(Modifier.weight(1f).heightIn(min = 36.dp)
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

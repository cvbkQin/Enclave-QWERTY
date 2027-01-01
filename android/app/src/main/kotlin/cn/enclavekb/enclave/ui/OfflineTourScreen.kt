package cn.enclavekb.enclave.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.ime.keyboard.KeyIcons
import cn.enclavekb.enclave.ime.ai.AiIcons
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.TextStyle
import cn.enclavekb.enclave.ime.keyboard.dpSp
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
    var inserted by rememberSaveable(frame.step) { mutableStateOf(false) }
    var selection by rememberSaveable(frame.step) { mutableStateOf(false) }
    var undone by rememberSaveable(frame.step) { mutableStateOf(false) }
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
            TextButton(onClick = exit, contentPadding = PaddingValues(2.dp)) { Text("←", fontSize = 22.sp) }
            Text(TourCopy.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = exit) { Text(TourCopy.skip) }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = TourCopy.offline + " · $title · $progress"
            liveRegion = LiveRegionMode.Polite
        }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(TourCopy.offline, Modifier.background(Color(0xffd4f4eb), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp), color = Color(0xff006855), fontWeight = FontWeight.Bold)
            Text(title + "   " + frame.step + " / 14", fontWeight = FontWeight.SemiBold)
        }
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
                    if (frame.step == 10 && !frame.preview) {
                        Button(onClick = act, modifier = Modifier.testTag("tour.web")
                            .border(2.dp, Color(0xffed8b14), CircleShape)) { Text(TourCopy.simulated) }
                    } else Text(when {
                        frame.step == 10 -> TourCopy.simulated
                        frame.step == 3 && frame.preview || frame.step in 4..5 -> TourCopy.copied
                        else -> TourCopy.sample
                    }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    val selectable = !frame.preview && frame.step in listOf(3, 11)
                    val display = when {
                        frame.step == 2 && undone && !frame.preview -> TourCopy.original
                        frame.step == 7 && inserted && frame.preview -> TourCopy.original + "\n" + TourCopy.revised
                        frame.step == 11 && selection -> TourCopy.answer
                        else -> frame.content()
                    }
                    Text(display, Modifier.testTag("tour.preview").fillMaxWidth()
                        .then(if (selectable && !selection) Modifier
                            .border(2.dp, Color(0xffed8b14), MaterialTheme.shapes.small).padding(8.dp) else Modifier)
                        .then(if (selectable) Modifier.combinedClickable(
                            onLongClick = { selection = true }, onClick = { selection = true }) else Modifier)
                        .background(if (selection && !frame.preview) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent))
                    if (selectable && selection) {
                        TextButton(onClick = act, modifier = Modifier.testTag("tour.selection")
                            .border(2.dp, Color(0xffed8b14), CircleShape)) {
                            Text(if (frame.step == 3) stringResource(R.string.ime_clip_copy) else L("插入", "Insert", "挿入"))
                        }
                    }
                    if (frame.step == 7 && !frame.preview) {
                        Text(TourCopy.revised, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(modifier = Modifier.testTag("tour.replace").pointerInput(frame) {
                                var distance = 0f
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { distance = 0f },
                                    onDragEnd = {
                                        if (distance < -16.dp.toPx()) { inserted = true; act() }
                                    },
                                ) { change, drag -> change.consume(); distance += drag.y }
                            }, onClick = act) { Text(L("替换", "Replace", "置換")) }
                            TextButton(onClick = { inserted = true; act() }, modifier = Modifier.testTag("tour.insert")) {
                                Text(L("插入", "Insert", "挿入"))
                            }
                        }
                    }
                }
            }
            DemoKeys(frame, undone) {
                when {
                    frame.step == 2 && !undone -> undone = true
                    else -> act()
                }
            }
            Text(TourCopy.intro, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            TextButton(modifier = Modifier.weight(1f), enabled = frame.step > 1,
                onClick = { tour = tour.previous() }) { Text(TourCopy.previous) }
            TextButton(modifier = Modifier.weight(1f), onClick = {
                selection = false
                undone = false
                inserted = false
                tour = if (frame.complete) tour.replay() else tour.restart()
            }) {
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

/** 键帽沿用键盘的字号单位。只允许标签自带的换行，窄屏按可用宽度缩放完整文字。 */
@Composable
internal fun TourKeyLabel(title: String, color: Color, toolbar: Boolean) {
    val twoLines = '\n' in title
    val maximum = when {
        twoLines -> 10f
        toolbar -> 12f
        else -> 13f
    }
    BasicText(
        title, modifier = Modifier.padding(horizontal = 2.dp),
        style = TextStyle(color = color, textAlign = TextAlign.Center,
            fontWeight = if (toolbar) FontWeight.SemiBold else FontWeight.Normal,
            lineHeight = dpSp(if (twoLines) 12f else 15f)),
        softWrap = false, maxLines = if (twoLines) 2 else 1,
        autoSize = TextAutoSize.StepBased(minFontSize = dpSp(6f), maxFontSize = dpSp(maximum), stepSize = dpSp(0.25f)),
    )
}

/** 所有键都是本地演示元素。只有本步的描边项提供操作。 */
@Composable
private fun DemoKeys(frame: OfflineTour, undone: Boolean, act: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val board = if (scheme.surface == Color.Black) Color(0xff353539) else Color(0xffd0d3da)
    val label = Color(0xff1d2230)
    val common = stringResource(R.string.ime_key_quick_words) + "\n" + stringResource(R.string.ime_clipboard)
    val enter = stringResource(R.string.ime_key_return)
    val space = stringResource(R.string.ime_key_space)
    val polish = L("润色", "Polish", "整える")
    val ask = L("问答", "Ask", "質問")
    val reply = L("帮回", "Reply", "返信")
    val help = frame.step in 4..5 || (frame.step == 3 && frame.preview)
    val action = when (frame.step) {
        2 -> if (undone) "redo" else "undo"
        3, 10, 11 -> null // 操作在上方消息或答案区域，键盘不代替复制、查询、选词。
        4, 5 -> "reply"
        9 -> "ask"
        14 -> "pin"
        else -> "polish"
    }
    @Composable
    fun RowScope.chip(id: String, name: String, weight: Float, color: Color = Color.White, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
        val active = action == id && !frame.preview
        val ink = if (color == Color.White) label else Color.White
        Box(Modifier.weight(weight).height(39.dp)
            .then(if (active) Modifier.border(2.dp, Color(0xffed8b14), CircleShape)
                .testTag("tour.highlight").clickable(onClick = act) else Modifier.clearAndSetSemantics {})
            .padding(3.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, if (active) name else null, Modifier.size(18.dp), tint = ink)
            else TourKeyLabel(name, ink, toolbar = true)
        }
    }
    @Composable
    fun cap(title: String, modifier: Modifier, special: Boolean = false) {
        Box(modifier.background(if (special) Color(0xffaeb3be) else Color.White, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center) {
            when (title) {
                "⌫" -> Icon(KeyIcons.delete, null, Modifier.size(17.dp), tint = label)
                "☺" -> Icon(KeyIcons.smile, null, Modifier.size(17.dp), tint = label)
                "⇧" -> Icon(KeyIcons.shift, null, Modifier.size(17.dp), tint = label)
                common, enter -> TourKeyLabel(title, label, toolbar = false)
                else -> Text(title, fontSize = 13.sp, color = label, lineHeight = 13.sp, maxLines = 2, textAlign = TextAlign.Center)
            }
        }
    }
    Column(Modifier.fillMaxWidth().background(board, RoundedCornerShape(12.dp)).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            chip("menu", "≡", .65f)
            chip("polish", polish + " ⌄", 1.45f, Color(0xff7441dc))
            chip("ask", ask + " ⌄", 1.35f, Color(0xff1378a6))
            if (help) chip("reply", reply, 1.32f, Color(0xff007d6e))
            chip("mic", "", .8f, icon = KeyIcons.mic)
            if (frame.step == 14) chip("pin", stringResource(R.string.ime_ai_pin), .9f, icon = AiIcons.pin)
            else if (!frame.nine && !help) chip("common", common, 1.86f)
            chip("undo", stringResource(R.string.ime_cand_undo), .78f, icon = AiIcons.undo)
            chip("redo", L("重做", "Redo", "やり直す"), .78f, icon = AiIcons.redo)
        }
        if (frame.complete) Text(TourCopy.styleName, color = label, fontWeight = FontWeight.Bold)
        Column(Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (frame.nine) {
                Row(Modifier.fillMaxWidth().height(152.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.weight(1.28f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (side in listOf("123", "#@¥", common, "☺")) cap(side, Modifier.weight(1f).fillMaxWidth(), true)
                    }
                    Column(Modifier.weight(3.2f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (row in listOf(listOf("，。?!", "ABC", "DEF"), listOf("GHI", "JKL", "MNO"),
                            listOf("PQRS", "TUV", "WXYZ"), listOf("中/英", space))) {
                            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (value in row) cap(value, Modifier.weight(if (value == space) 2f else 1f).fillMaxHeight(), value == "中/英")
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        cap("⌫", Modifier.weight(1f).fillMaxWidth(), true)
                        cap("^^", Modifier.weight(1f).fillMaxWidth(), true)
                        cap(enter, Modifier.weight(2f).fillMaxWidth())
                    }
                }
            } else {
                val rows = listOf("qwertyuiop", "asdfghjkl", "⇧zxcvbnm⌫").map { it.map(Char::toString) }
                for ((i, row) in (rows + listOf(listOf("123", "☺", "中/英", space, "，", enter))).withIndex()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = if (i == 1) 11.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (value in row) cap(value, Modifier.weight(when (value) { space -> 2f; enter -> 1.5f; else -> 1f }).height(34.dp),
                            value in listOf("123", "☺", "中/英", enter, "⇧", "⌫"))
                    }
                }
            }
        }
    }
}

package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.clearAndSetSemantics
import cn.enclavekb.enclave.ai.L
import androidx.compose.foundation.border
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinHintMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 拼音行（iOS PinyinRow，拼音在上方一行时）：一直占位，平时空着；打字时左边是整串拼音，后面一道竖线接拼音选项
 * （九宫格是第一个没定的字的读法，全键盘是几种切法），底下一条细线。
 */
@Composable
fun PinyinRow(model: KeyboardModel, modifier: Modifier = Modifier) {
    val colors = LocalKeyboardColors.current
    if (model.inParts) {
        model.parts?.let { PartSpelling(model, it, modifier) }
        return
    }
    val inline = model.parts?.takeIf { it.inline }
    Box(modifier.fillMaxWidth()) {
        if (!model.isComposing) return@Box
        val scheme = model.doublePinyin
        if (!model.showsNineKey && scheme != null) {
            DoublePinyinRow(model, scheme)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(colors.pinyinLine))
            return@Box
        }
        val nine = model.showsNineKey
        // 纠正读法（0.94 纠错显示规格）：九宫格放在最前、后面一道竖线；全键盘插在切法里（拼不成排第一，拼得成排第二）。
        val reading = model.correctedReading
        val options = when {
            nine && !model.pinyinSide -> model.pinyinOptions
            nine -> emptyList()
            else -> model.pinyinRowSegmentations
        }
        LazyRow(
            Modifier.fillMaxSize().padding(end = if (inline != null && !model.landscape) 72.dp else 0.dp)
                .desc(stringResource(R.string.ime_pinyin_row)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                Text(
                    // 九宫格只写按了的键，和回车上屏的一样（iOS bug #60）。
                    model.shownPinyin,
                    Modifier.padding(start = 10.dp, end = 10.dp),
                    fontSize = dpSp(17f),
                    color = colors.text,
                    maxLines = 1,
                )
            }
            if (nine && !model.pinyinSide && reading != null) {
                item { Box(Modifier.padding(horizontal = 2.dp).size(1.dp, 18.dp).background(colors.toggleInactive)) }
                item { PressableText(reading.text, reading.marked) { model.chooseCorrectedReading(reading.text) } }
            }
            if (options.isNotEmpty()) {
                item { Box(Modifier.padding(horizontal = 2.dp).size(1.dp, 18.dp).background(colors.toggleInactive)) }
            }
            items(options) { syllable ->
                when {
                    !nine && reading != null && syllable == reading.text ->
                        PressableText(syllable, reading.marked) { model.chooseCorrectedReading(syllable) }
                    nine -> PressableText(syllable) { model.choosePinyin(syllable) }
                    else -> PressableText(syllable) { model.chooseSegmentation(syllable) }
                }
            }
            item { Spacer(Modifier.width(36.dp)) }
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(colors.pinyinLine))
        if (inline != null && !model.landscape) Box(Modifier.align(Alignment.CenterEnd).padding(end = 5.dp)) {
            PartEntry(model, inline)
        }
    }
}

/**
 * 双拼的拼音行（iOS PinyinRow.doublePinyinBody，SP1、SP6）：整串拼音照旧显示全拼（ni hao），放在一颗浅键帽里，点了上屏全拼字母（nihao）；
 * 旁边灰色等宽小字是按的键（nihc），最右边写方案名。双拼没有别的切法。拼不成音节的两个键在全拼和按键里都标红
 * （键上提示关掉、或也认全拼时不标）。第一次在双拼下组字时，方案名的位置换成一句「点拼音，直接上屏字母 …」。
 */
@Composable
private fun DoublePinyinRow(model: KeyboardModel, scheme: DoublePinyin) {
    val colors = LocalKeyboardColors.current
    val raw = model.rawInput
    // 首选换成了纠正后的词（SP9）：全拼写纠正后的、改过的音节浅紫底；按键里换掉的键浅紫底，后面灰字「v 改成 c」。不再标红。
    val corrected = model.doublePinyinCorrection
    val reading = if (corrected != null) model.correctedReading else null
    val bad = if (reading != null) emptySet() else DoublePinyinMarks(model, scheme).bad
    val hint = Color(0xFF8E8E93)
    Row(
        Modifier.fillMaxSize().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val shape = RoundedCornerShape(8.dp)
        val foreground = if (pressed) colors.purpleText else colors.text
        Row(
            Modifier
                .height(28.dp)
                .clip(shape)
                .background(if (pressed) colors.softPurpleFill else colors.key)
                .then(if (pressed) Modifier.border(1.5.dp, colors.purpleText, shape) else Modifier)
                .clickable(source, indication = null, enabled = model.canCommitFullPinyin) { model.commitFullPinyin() }
                .desc(stringResource(R.string.ime_dp_commit_full))
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (reading != null) MarkedText(reading.text.replace('\'', ' '), reading.marked, 17f, foreground)
            else DoublePinyinReading(model, scheme, 17f, foreground)
            KeyIcon(KeyIcons.arrowUp, 11f, hint)
        }
        // 第一次的提示条显示时，按键小块先让位（02 对照 12-07：320 宽整句放得下）。
        if (raw.isNotEmpty() && !model.showsFullPinyinTip) {
            Text(
                if (corrected != null && reading != null) fixedKeys(raw, KeyboardModel.typedChangedKeys(corrected), colors) else markedKeys(raw, bad, colors.dark),
                Modifier
                    .background(colors.pressedKey.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                fontSize = dpSp(12f), fontFamily = FontFamily.Monospace, color = colors.secondary, maxLines = 1,
            )
            if (reading != null) {
                model.correctionNote?.let { note ->
                    val text = if (note is CorrectionNote.Typo) stringResource(R.string.ime_corr_dp_key, note.typed.toString(), note.fixed.toString())
                    else correctionNoteText(note)
                    Text(text, fontSize = dpSp(12f), color = hint, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (model.showsFullPinyinTip) {
            FullPinyinTip(stringResource(R.string.ime_dp_full_tip, model.fullPinyinText)) { model.showsFullPinyinTip = false }
        } else {
            Text(
                stringResource(if (scheme == DoublePinyin.ZIRANMA) R.string.ime_dp_ziranma else R.string.ime_dp_flypy),
                fontSize = dpSp(12f), color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 双拼按的键两两配对；拼不成音节的两个键的位置（SP6 ③），键上提示关掉、或也认全拼时不标。 */
private class DoublePinyinMarks(model: KeyboardModel, scheme: DoublePinyin) {
    val from = model.selections.lastOrNull()?.first ?: 0
    val groups = DoublePinyin.pairs(model.rawInput, from)
    val bad: Set<Int> = if (model.doublePinyinHintMode == DoublePinyinHintMode.OFF || model.doublePinyinMixFull) {
        emptySet()
    } else {
        groups.filter { it.keys.length == 2 && !scheme.isSyllableCode(it.keys) }.flatMap { it.start until it.end }.toSet()
    }
}

/**
 * 双拼的全拼（拼音行的浅键帽、横屏候选栏最左边的拼音键共用）：平时就是引擎的拼写；有拼不成的键对、又没分段选过时，
 * 按键对自己拼（拼得成的换成全拼，拼不成的照写按键标红：ni bz）。放不下末尾省略号。
 */
@Composable
private fun DoublePinyinReading(model: KeyboardModel, scheme: DoublePinyin, size: Float, color: Color) {
    val colors = LocalKeyboardColors.current
    val marks = DoublePinyinMarks(model, scheme)
    val text = if (marks.bad.isEmpty() || marks.from > 0) {
        AnnotatedString(model.composition)
    } else {
        buildAnnotatedString {
            marks.groups.forEachIndexed { i, group ->
                if (i > 0) append(' ')
                if (group.start in marks.bad) append(markedKeys(group.keys, group.keys.indices.toSet(), colors.dark))
                else append(scheme.readings[group.keys] ?: group.keys)
            }
        }
    }
    Text(text, fontSize = dpSp(size), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * 双拼第一次组字时的黑色提示条（SP6 ①）：放不下先缩字，最小 0.85（同 iOS minimumScaleFactor），
 * 再放不下末尾省略号，不硬切（02 对照 12-07）。
 */
@Composable
private fun FullPinyinTip(text: String, onTap: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints {
        val padding = 9.dp
        val available = constraints.maxWidth - with(density) { (padding * 2).roundToPx() }
        val size = remember(text, available, density) {
            val max = 12f
            val min = max * 0.85f
            var s = max
            while (s > min) {
                val style = TextStyle(fontSize = with(density) { s.dp.toSp() }, fontWeight = FontWeight.Medium)
                if (measurer.measure(text, style, maxLines = 1, softWrap = false).size.width <= available) break
                s -= 0.25f
            }
            maxOf(s, min)
        }
        Text(
            text,
            Modifier
                .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(50))
                .clickable(onClick = onTap)
                .padding(horizontal = padding, vertical = 5.dp),
            fontSize = dpSp(size), fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 纠正读法右边的灰字（iOS correctionNote）。 */
@Composable
private fun correctionNoteText(note: CorrectionNote): String = when (note) {
    is CorrectionNote.Typo -> stringResource(R.string.ime_corr_typo, note.typed.toString(), note.fixed.toString())
    CorrectionNote.Swapped -> stringResource(R.string.ime_corr_swapped)
    CorrectionNote.Missed -> stringResource(R.string.ime_corr_missed)
    CorrectionNote.Extra -> stringResource(R.string.ime_corr_extra)
    CorrectionNote.Other -> stringResource(R.string.ime_corr_other)
}

/** 一串按键，纠错换过的键主色字浅紫底（SP9）。 */
private fun fixedKeys(text: String, fixed: Set<Int>, colors: KeyboardColors): AnnotatedString = buildAnnotatedString {
    val style = SpanStyle(color = colors.purpleText, background = colors.softPurpleFill)
    text.forEachIndexed { index, char ->
        if (index in fixed) withStyle(style) { append(char) } else append(char)
    }
}

/** 一串按键，bad 里的位置红字浅红底（拼不成音节的键对，SP6 ③）。 */
private fun markedKeys(text: String, bad: Set<Int>, dark: Boolean): AnnotatedString = buildAnnotatedString {
    val style = SpanStyle(
        color = if (dark) Color(0xFFFF6B6B) else Color(0xFFE5484D),
        background = if (dark) Color(0xFFFF6B6B).copy(alpha = 0.16f) else Color(0xFFE5484D).copy(alpha = 0.12f),
    )
    text.forEachIndexed { index, char ->
        if (index in bad) withStyle(style) { append(char) } else append(char)
    }
}

/**
 * 拼音行的一项（iOS PinyinPressStyle）：左右 14、最窄 44；按下时字变淡（45%），后面一块浅色圆角底（四周各缩 8 / 4）。
 * 按下马上显示（bug #25）：clickable 在横滑的行里要等约 0.1 秒才算按下，快点一下就看不到按下的样子，这里和候选栏一样按下就变。
 */
@Composable
private fun PressableText(text: String, marked: Set<Int> = emptySet(), onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    val latestTap by rememberUpdatedState(onTap)
    Box(
        Modifier
            .fillMaxHeight()
            .widthIn(min = 44.dp)
            .pointerInput(text) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { latestTap() },
                )
            }
            .then(
                if (pressed) Modifier.padding(horizontal = 8.dp, vertical = 4.dp).background(colors.pressedFill, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 0.dp)
                else Modifier.padding(horizontal = 14.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        MarkedText(text, marked, 17f, colors.text, Modifier.alpha(if (pressed) 0.45f else 1f))
    }
}

/**
 * 纠正读法的字（iOS PinyinRow.label、SidePinyinLabel）：改过的字母连成几段，每段主色字、浅紫底（圆角 4，底往两边各出 1，字距不变）。
 * 没有改过的字母时就是一段普通的字。
 */
@Composable
private fun MarkedText(
    text: String,
    marked: Set<Int>,
    fontSize: Float,
    color: Color,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val colors = LocalKeyboardColors.current
    if (marked.isEmpty()) {
        Text(text, modifier, fontSize = dpSp(fontSize), fontWeight = weight, color = color, maxLines = 1, overflow = overflow)
        return
    }
    val runs = ArrayList<Pair<String, Boolean>>()
    text.forEachIndexed { offset, char ->
        val isMarked = offset in marked
        if (runs.isNotEmpty() && runs.last().second == isMarked) runs[runs.lastIndex] = (runs.last().first + char) to isMarked
        else runs += char.toString() to isMarked
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        for ((run, isMarked) in runs) {
            Text(
                run,
                if (isMarked) {
                    Modifier.drawBehind {
                        val out = 1.dp.toPx()
                        drawRoundRect(
                            colors.softPurpleFill,
                            topLeft = androidx.compose.ui.geometry.Offset(-out, 0f),
                            size = androidx.compose.ui.geometry.Size(size.width + out * 2, size.height),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                        )
                    }
                } else Modifier,
                fontSize = dpSp(fontSize), fontWeight = weight, color = if (isMarked) colors.purpleText else color, maxLines = 1,
            )
        }
    }
}

/**
 * 候选栏那一行（iOS 的 AI 栏位置）：打拼音时是横着滑的候选，右边一个箭头展开整页候选；
 * 平时是工具栏：左边按住说话（07-3 的语音），右边收起键盘。AI 栏（07-8）以后放在这一行。
 */
@Composable
fun TopRow(
    model: KeyboardModel,
    voiceStatus: String?,
    modifier: Modifier = Modifier,
    voiceStatusOpensApp: Boolean = false,
    /** 07-8：接上 AI 后工具栏换成 AI 栏（话筒在 AI 栏右边）。 */
    ai: cn.enclavekb.enclave.ime.ai.AiController? = null,
    /** AI 栏左右留多少、这一行多宽（横屏九宫格中间那块：0、那块的宽）；null 照竖屏和按键对齐、占满屏宽。 */
    aiInset: Float? = null,
    aiWidth: Float? = null,
    voiceActive: Boolean = false,
) {
    val colors = LocalKeyboardColors.current
    Box(modifier.fillMaxWidth()) {
        when {
            model.needsDeploy && model.chinese && !model.isComposing -> Box(
                Modifier.fillMaxSize().clickable { model.openApp() }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(stringResource(R.string.ime_needs_deploy, systemAppNameInSentence()), fontSize = dpSp(15f), color = Color(0xFFFF9F0A), maxLines = 1)
            }
            model.inParts -> model.parts?.let { frame ->
                if (model.landscape && !model.showsNineKey) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Text(frame.query.raw.ifEmpty { PartsCopy.title }, Modifier.partSpellingStatus(model).widthIn(max = 116.dp)
                            .horizontalScroll(rememberScrollState()).padding(horizontal = 7.dp),
                            fontSize = dpSp(14f), maxLines = 1, color = colors.deepPurple)
                        PartsBar(model, frame, Modifier.weight(1f))
                    }
                } else PartsBar(model, frame, Modifier.fillMaxSize())
            }
            model.isComposing -> CandidateBar(model)
            model.predictions.isNotEmpty() && !model.landscapeSplit -> PredictionBar(model)
            ai != null && ai.target == cn.enclavekb.enclave.ime.ai.AiController.Target.CARD -> cn.enclavekb.enclave.ime.ai.CardEditBar(ai, model, inset = aiInset, barWidth = aiWidth)
            ai != null -> cn.enclavekb.enclave.ime.ai.AiBar(ai, model, voiceStatus, voiceStatusOpensApp, mic = {
                cn.enclavekb.enclave.ime.ai.AiMicKey(model, cn.enclavekb.enclave.ime.ai.chipHeight(model.landscape), MIC_CANCEL_DP.toFloat())
            }, inset = aiInset, voiceActive = voiceActive)
            else -> Toolbar(model, voiceStatus, voiceStatusOpensApp)
        }
    }
}

/** 横屏全键盘候选栏最前面的切法键：「ni'hao ⌄」，按键底色；点开切法列表。双拼没有别的切法：点一下上屏全拼（iOS PinyinKey，双拼调研 P1）。 */
@Composable
private fun SegmentChip(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val canChoose = model.pinyinSegmentations.isNotEmpty() || model.correctedReading != null || model.parts?.inline == true
    Row(
        Modifier
            .padding(end = 6.dp)
            .height(28.dp)
            .keyShadow(colors.keyShadow, 14.dp)
            .background(colors.key, RoundedCornerShape(14.dp))
            .clickable(enabled = canChoose || model.canCommitFullPinyin) {
                if (canChoose) model.toggleSegmentMenu() else model.commitFullPinyin()
            }
            .desc(stringResource(R.string.ime_segmentation))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val scheme = model.doublePinyin
        if (scheme != null) {
            // 双拼：和竖屏拼音行一样写全拼，拼不成的两个键标红（02 对照 12-07）。
            DoublePinyinReading(model, scheme, 15f, colors.text)
        } else {
            Text(model.currentSegmentation, fontSize = dpSp(15f), color = colors.text, maxLines = 1)
        }
        if (canChoose) {
            Spacer(Modifier.width(3.dp))
            KeyIcon(if (model.segmentMenu) KeyIcons.chevronUp else KeyIcons.chevronDown, 12f, colors.secondary)
        }
    }
}

/** 切法列表：从切法键下面弹出，盖在按键上；点一种按这种切法重输。 */
@Composable
fun SegmentMenu(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val options = model.pinyinRowSegmentations
    if (options.isEmpty() && model.parts?.inline != true) return
    val reading = model.correctedReading
    val current = model.pinyinSegmentations.firstOrNull()
    Column(
        Modifier
            .padding(start = 3.dp, top = 2.dp)
            .widthIn(min = 120.dp)
            .shadow(6.dp, RoundedCornerShape(10.dp))
            .background(colors.menuFill, RoundedCornerShape(10.dp))
            .desc(stringResource(R.string.ime_segmentation_list)),
    ) {
        model.parts?.takeIf { it.inline }?.let { PartEntry(model, it) }
        options.forEachIndexed { i, option ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.sideDivider))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clickable { if (option == reading?.text) model.chooseCorrectedReading(option) else model.chooseSegmentation(option) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (option == reading?.text) {
                    // 纠正读法：改过的字母浅紫底，右边灰字写改了哪个字母（iOS PinyinKeyPopover「纠正」）。
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MarkedText(option, reading.marked, 16f, colors.text)
                        model.correctionNote?.let { Text(correctionNoteText(it), fontSize = dpSp(12f), color = colors.secondary, maxLines = 1) }
                    }
                } else {
                    Text(option, fontSize = dpSp(16f), color = if (option == current) colors.purpleText else colors.text, maxLines = 1)
                }
            }
        }
    }
}

/** 联想条（07-5 的联想词、英文补全）：横着滑，点了上屏；右边 × 收起，回到工具栏。 */
@Composable
private fun PredictionBar(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    val list = rememberLazyListState()
    val words = model.predictions
    val revision = model.predictionRevision
    LaunchedEffect(words) { list.scrollToItem(0) }
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(
            Modifier.weight(1f).fillMaxHeight().desc(stringResource(R.string.ime_predictions)),
            state = list,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item { Spacer(Modifier.width(3.dp)) }
            itemsIndexed(words, key = { i, _ -> "$revision:$i" }) { index, word ->
                CandidateCell(index, word, first = false, onTap = { model.selectPrediction(index, revision) })
            }
        }
        Box(Modifier.size(1.dp, 22.dp).background(colors.separator))
        Box(
            Modifier
                .width(54.dp)
                .fillMaxHeight()
                .clickable { model.dismissPredictions() }
                .desc(stringResource(R.string.ime_predictions_close)),
            contentAlignment = Alignment.Center,
        ) {
            KeyIcon(KeyIcons.close, 18f, colors.secondary)
        }
    }
}

@Composable
private fun Toolbar(model: KeyboardModel, voiceStatus: String?, voiceStatusOpensApp: Boolean = false) {
    val colors = LocalKeyboardColors.current
    Row(Modifier.fillMaxSize().padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        MicChip(model)
        Text(
            voiceStatus ?: "",
            // 要去 App 里处理的提示（没权限、没模型）点一下打开 App（07-7）。
            Modifier.weight(1f).clickable(enabled = voiceStatusOpensApp) { model.openApp() }.padding(horizontal = 10.dp),
            fontSize = dpSp(15f),
            color = if (voiceStatusOpensApp) Color(0xFFFF9F0A) else colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .size(44.dp, 34.dp)
                .clip(RoundedCornerShape(9.dp))
                .clickable { model.hideKeyboard() }
                .desc(stringResource(R.string.ime_hide_keyboard)),
            contentAlignment = Alignment.Center,
        ) {
            KeyIcon(KeyIcons.hideKeyboard, 22f, colors.secondary)
        }
    }
}

/**
 * 按住说话：按下开始录音，松开识别；手势被系统取消也当松手。
 * 07-7：按着滑到语音面板上的「✕ 取消」胶囊（四周放宽 [MIC_CANCEL_DP] dp）算取消，滑开恢复（02 定）。
 */
@Composable
private fun MicChip(model: KeyboardModel) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Row(
        Modifier
            .onGloballyPositioned { coords = it }
            .height(34.dp)
            .background(if (pressed) colors.pressedKey else colors.key, RoundedCornerShape(17.dp))
            .desc(stringResource(R.string.ime_hold_to_talk))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    model.mic(true)
                    val slop = MIC_CANCEL_DP.dp.toPx()
                    var armed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val target = model.voiceCancelBounds
                            val root = coords?.takeIf { it.isAttached }?.localToRoot(change.position)
                            val nowArmed = target != null && root != null &&
                                target.inflate(slop).contains(root)
                            if (nowArmed != armed) {
                                armed = nowArmed
                                model.micSlide(armed)
                            }
                            change.consume()
                        }
                    } finally {
                        pressed = false
                        model.mic(false)
                    }
                }
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyIcon(KeyIcons.mic, 18f, colors.text)
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.ime_hold_to_talk), fontSize = dpSp(14f), color = colors.text)
    }
}

/** 打拼音时的候选栏（iOS CandidateStrip + candidateBar）：第一个候选垫一块按键白的浅色块，按下立刻变淡；右边箭头 54 宽。 */
@Composable
fun CandidateBar(model: KeyboardModel, modifier: Modifier = Modifier, showArrow: Boolean = true) {
    val colors = LocalKeyboardColors.current
    val list = rememberLazyListState()
    val words = model.candidates
    val batch = model.candidateBatch
    // 换了一组候选（新的拼音）：从头显示。
    LaunchedEffect(words.firstOrNull(), model.rawInput) { list.scrollToItem(0) }
    // 滑到已经取到的最后几个附近：再往后取。
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (model.candidates.size in 1..last + 5 && model.candidates.size < 200) model.loadMore()
        }
    }
    Row(
        modifier.fillMaxSize().onGloballyPositioned { model.candidateBarBounds = it.boundsInRoot() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 删了候选后 3 秒内换成撤销条（CL4）；候选的滚动位置留着。
        val undo = model.candidateUndo
        val common = model.commonWordTexts
        val held = model.candidateMenu?.index
        if (undo != null) {
            CandidateUndoBar(undo, Modifier.weight(1f).fillMaxHeight(), model::undoCandidateDelete)
        } else LazyRow(
            Modifier.weight(1f).fillMaxHeight().desc(stringResource(R.string.ime_candidates)),
            state = list,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item { Spacer(Modifier.width(3.dp)) }
            // 横屏全键盘固定侧边拼音：切法放在最前面一颗键里（LN2 ⑥）。
            if (model.landscape && !model.showsNineKey) item { SegmentChip(model) }
            itemsIndexed(words, key = { index, _ -> "$batch:$index" }) { index, word ->
                CandidateCell(
                    index, word, first = index == 0, common = word in common, held = held == index,
                    label = model.candidateLabel(index, word), announce = !model.candidatesExpanded,
                    onTap = { model.selectCandidate(index, batch) },
                    onLongPress = { midX -> model.showCandidateMenu(index, midX, batch) },
                )
            }
            model.parts?.let { inlineParts(model, it, false) }
        }
        if (showArrow) {
            Box(Modifier.size(1.dp, 22.dp).background(colors.separator))
            Box(
                Modifier
                    .width(54.dp)
                    .fillMaxHeight()
                    .clickable { model.toggleCandidates() }
                    .desc(stringResource(R.string.ime_candidates_expand)),
                contentAlignment = Alignment.Center,
            ) {
                // 展开、收起是同一个箭头转半圈，不换图（iOS），和整页候选同一个弹簧。
                val turn by androidx.compose.animation.core.animateFloatAsState(
                    if (model.candidatesExpanded) 180f else 0f,
                    if (model.candidatesAnimated) cn.enclavekb.enclave.ime.ai.swiftSpring(0.26f, 0.92f) else androidx.compose.animation.core.snap(),
                    label = "chevron",
                )
                Box(Modifier.graphicsLayer { rotationZ = turn }) { KeyIcon(KeyIcons.chevronDown, 20f, colors.text) }
            }
        }
    }
}

/**
 * 候选栏里的一个词：按下马上变淡；按满 0.45 秒弹长按气泡（iOS CandidateStripView 的长按），松手不再算点。
 * common：常用词、填了简码的常用语，右上角一个橙色小圆点。held：气泡开着，这个词一直是按下的样子。
 */
internal fun KeyboardModel.candidateLabel(index: Int, word: String): String =
    if (isWholeWord(index)) L("英文单词，$word", "English word, $word", "英単語、$word") else word

private fun Modifier.wordSemantics(word: String, label: String, activate: () -> Unit) =
    clearAndSetSemantics {
        // T153 与系统自动化依赖真实文本；只有整词补充与原码不同的读屏名称。
        text = androidx.compose.ui.text.AnnotatedString(word)
        if (word != label) contentDescription = label
        onClick { activate(); true }
    }

private fun Modifier.wordAction(word: String, label: String, activate: () -> Unit) =
    wordSemantics(word, label, activate).clickable(onClick = activate)

@Composable
private fun CandidateCell(
    index: Int,
    word: String,
    first: Boolean,
    common: Boolean = false,
    held: Boolean = false,
    label: String = word,
    announce: Boolean = true,
    onTap: () -> Unit,
    onLongPress: (Float) -> Unit = {},
) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    var centerX by remember { mutableFloatStateOf(0f) }
    val latestTap by rememberUpdatedState(onTap)
    val latestLongPress by rememberUpdatedState(onLongPress)
    Box(
        Modifier
            .fillMaxHeight()
            .onGloballyPositioned { centerX = it.boundsInRoot().center.x }
            .then(when {
                !announce -> Modifier.clearAndSetSemantics {}
                label != word -> Modifier.wordSemantics(word, label, onTap)
                else -> Modifier
            })
            .pointerInput(index, word) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    var cancelled = false
                    val up = withTimeoutOrNull(KeyboardModel.CANDIDATE_LONG_PRESS_MS) {
                        waitForUpOrCancellation().also { if (it == null) cancelled = true }
                    }
                    when {
                        up != null -> {
                            up.consume()
                            pressed = false
                            latestTap()
                        }
                        cancelled -> pressed = false
                        else -> {
                            latestLongPress(centerX)
                            waitForUpOrCancellation()?.consume()
                            pressed = false
                        }
                    }
                }
            }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(8.dp)
        Box(
            Modifier
                .heightIn(min = 34.dp)
                .then(if (first) Modifier.shadow(0.5.dp, shape).background(colors.key, shape) else Modifier)
                .padding(horizontal = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box {
                Text(
                    word,
                    fontSize = dpSp(CandidateRows.FONT_SIZE),
                    color = colors.text.copy(alpha = if (pressed || held) 0.45f else 1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = (20 * 12 + 14).dp)
                        .then(if (announce && label == word) Modifier.semantics { onClick { onTap(); true } } else Modifier),
                )
                // 常用词的小圆点（iOS CandidateStripView）：5pt 橙点，左边贴着字的右边、顶比字高 2pt。
                if (common) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 5.5.dp, y = (-2).dp)
                            .size(5.dp)
                            .background(colors.warning, CircleShape),
                    )
                }
            }
        }
    }
}

/** 「✓ 已删除「xx」」+ 右边「撤销」胶囊（iOS candidateUndoBar，CL4）。 */
@Composable
private fun CandidateUndoBar(undo: cn.enclavekb.enclave.ime.DeletedCandidate, modifier: Modifier, onUndo: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Row(modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        KeyIcon(KeyIcons.checkmark, 13f, colors.success)
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(if (undo.restored) R.string.ime_cand_restored else R.string.ime_cand_deleted, undo.shown),
            Modifier.weight(1f),
            fontSize = dpSp(15f),
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        Spacer(Modifier.width(8.dp))
        var pressed by remember { mutableStateOf(false) }
        Box(
            Modifier
                .height(28.dp)
                .clip(CircleShape)
                .background(colors.returnSoft)
                .then(if (pressed) Modifier.background(colors.pressedFill) else Modifier)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onTap = { onUndo() },
                    )
                }
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.ime_cand_undo), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.deepPurple)
        }
    }
}

/**
 * 长按候选弹出的小气泡（iOS CandidateMenuBubble，CL1–CL3）：在候选栏下沿往下盖在按键上，尖角朝上指着被按的词；
 * 38 高、圆角 10，项之间 0.5 的分隔线；两边不出键盘（各留 6）。气泡外面点一下只关气泡，不打字。
 * 画在整个键盘最上面一层（EnclaveKeyboard），按键区画在候选栏后面，放在候选栏里会被按键盖住。
 */
@Composable
fun CandidateMenuOverlay(model: KeyboardModel, modifier: Modifier = Modifier) {
    val menu = model.candidateMenu ?: return
    val bar = model.candidateBarBounds ?: return
    val colors = LocalKeyboardColors.current
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { model.dismissCandidateMenu() } })
        val arrowW = with(density) { 12.dp.toPx() }
        val arrowH = with(density) { 6.dp.toPx() }
        val edge = with(density) { 6.dp.toPx() }
        val top = bar.bottom - origin.y - with(density) { 2.dp.toPx() }
        val midX = menu.midX - origin.x
        androidx.compose.ui.layout.Layout(
            content = {
                androidx.compose.foundation.Canvas(Modifier.size(12.dp, 6.dp)) {
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(size.width / 2, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(path, colors.candidateMenuFill)
                }
                Row(
                    Modifier
                        .shadow(4.dp, RoundedCornerShape(10.dp))
                        .background(colors.candidateMenuFill, RoundedCornerShape(10.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    menu.actions.forEachIndexed { i, action ->
                        if (i > 0) Box(Modifier.size(0.5.dp, 22.dp).background(colors.candidateMenuText.copy(alpha = 0.3f)))
                        CandidateMenuItem(
                            stringResource(
                                when (action) {
                                    CandidateMenuAction.DELETE -> R.string.ime_cand_delete
                                    CandidateMenuAction.PIN -> R.string.ime_cand_pin
                                    CandidateMenuAction.REMOVE_COMMON -> R.string.ime_cand_remove_common
                                },
                            ),
                            colors.candidateMenuText,
                        ) { model.performCandidateMenu(action) }
                    }
                }
            },
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val arrow = measurables[0].measure(loose)
            val bubble = measurables[1].measure(loose)
            layout(constraints.maxWidth, constraints.maxHeight) {
                val width = constraints.maxWidth.toFloat()
                val x = (midX - bubble.width / 2f).coerceAtMost(width - bubble.width - edge).coerceAtLeast(edge)
                bubble.place(x.toInt(), (top + arrowH).toInt())
                arrow.place((midX - arrowW / 2).toInt(), top.toInt())
            }
        }
    }
}

@Composable
private fun CandidateMenuItem(title: String, color: Color, onTap: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .height(38.dp)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onTap() },
                )
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, fontSize = dpSp(15f), fontWeight = FontWeight.Medium, color = color.copy(alpha = if (pressed) 0.6f else 1f))
    }
}

/**
 * 整页候选（iOS CandidateGrid）：铺满按键区，上下滑着挑；每格最小 64，长词占两三格。
 * 右边一列退格和重输，收起用候选栏右边的箭头。leading：九宫格侧边拼音列让出来的宽。
 */
@Composable
fun CandidateGrid(model: KeyboardModel, leading: Float = 0f) {
    val batch = model.candidateBatch
    val colors = LocalKeyboardColors.current
    val platformWidth = model::textWidth
    Row(Modifier.fillMaxSize().padding(start = leading.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val rows = remember(model.candidates, maxWidth) {
                CandidateRows.rows(model.candidates, maxWidth.value) { platformWidth(it) + CandidateRows.PADDING * 2 }
            }
            LazyColumn(Modifier.fillMaxSize().desc(stringResource(R.string.ime_candidates_page))) {
                items(rows, key = { "$batch:${it.id}" }) { row ->
                    Row(Modifier.fillMaxWidth().height(46.dp)) {
                        for (cell in row.cells) {
                            Box(
                                Modifier
                                    .width(cell.width.dp)
                                    .fillMaxHeight()
                                    .wordAction(cell.word, model.candidateLabel(cell.index, cell.word)) { model.selectCandidate(cell.index, batch) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(cell.word, Modifier.padding(horizontal = CandidateRows.PADDING.dp), fontSize = dpSp(CandidateRows.FONT_SIZE),
                                    color = colors.text, maxLines = 1)
                            }
                        }
                    }
                }
                model.parts?.let { inlineParts(model, it, true) }
            }
        }
        Column(Modifier.width(64.dp).fillMaxHeight()) {
            GridSideKey(Modifier.weight(1f), stringResource(R.string.ime_key_delete), repeat = true, onPress = model::deleteKey) { KeyIcon(KeyIcons.delete, 24f, colors.text) }
            GridSideKey(Modifier.weight(1f), stringResource(R.string.ime_clear_composition), onPress = model::clearComposition) {
                Text("重输", fontSize = dpSp(17f), color = colors.text)
            }
        }
    }
}

/** 整页候选右边那一列的键：按下变灰；repeat 的（退格）按住连删。 */
@Composable
private fun GridSideKey(modifier: Modifier, description: String, repeat: Boolean = false, onPress: () -> Unit, content: @Composable () -> Unit) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 3.dp, vertical = 5.dp)
            .background(if (pressed) colors.pressedKey else colors.key, RoundedCornerShape(KeyCorner))
            .semantics { contentDescription = description }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    try {
                        if (repeat) {
                            onPress()
                            var ended = withTimeoutOrNull(450) { waitForUpOrCancellation(); true }
                            var count = 0
                            while (ended == null) {
                                onPress()
                                count++
                                ended = withTimeoutOrNull(if (count > 20) 40L else if (count > 8) 70L else 100L) { waitForUpOrCancellation(); true }
                            }
                        } else if (waitForUpOrCancellation() != null) {
                            onPress()
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * 九宫格侧边拼音列（iOS SidePinyinColumn、sidePinyinItems）：分段选过的词（点了退回）、纠正读法、第一个没定的字的读法和单个字母，
 * 每项高 38；最前面那项（不是选过的词时）浅紫底主色字；选过的词、纠正读法下面各一道细线。
 */
@Composable
fun SidePinyinColumn(model: KeyboardModel, frame: KRect) {
    if (model.inParts) {
        val snapshot = model.parts ?: return
        Column(Modifier.offset(frame.x.dp, frame.y.dp).size(frame.width.dp, frame.height.dp)
            .background(LocalKeyboardColors.current.key, RoundedCornerShape(KeyCorner))
            .clickable { model.showPartsPanel(snapshot, 0) }.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(PartsCopy.mark, color = LocalKeyboardColors.current.deepPurple)
            Text(snapshot.query.raw, fontSize = dpSp(13f), color = LocalKeyboardColors.current.text)
        }
        return
    }
    val colors = LocalKeyboardColors.current
    val m = model.metrics
    val words = model.selectedWords
    val reading = model.correctedReading
    val options = model.pinyinOptions
    Box(
        Modifier
            .offset(frame.x.dp, frame.y.dp)
            .size(frame.width.dp, frame.height.dp)
            .padding(horizontal = m.nineKeyInsetX.dp, vertical = m.nineKeyInsetY.dp)
            .clip(RoundedCornerShape(KeyCorner))
            .background(colors.key)
            .desc(stringResource(R.string.ime_pinyin_column)),
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (words.isNotEmpty()) {
                item {
                    SideItem(words, m.pinyinCellHeight, emphasized = true, fill = Color.Transparent) { model.unselectLastWord() }
                    Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(1.dp).background(colors.sideDivider))
                }
            }
            if (reading != null) {
                item {
                    val first = words.isEmpty()
                    SideItem(reading.text, m.pinyinCellHeight, emphasized = first, fill = if (first) colors.softPurpleFill else Color.Transparent, marked = reading.marked) {
                        model.chooseCorrectedReading(reading.text)
                    }
                    Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(1.dp).background(colors.sideDivider))
                }
            }
            itemsIndexed(options) { index, syllable ->
                val first = index == 0 && words.isEmpty() && reading == null
                SideItem(syllable, m.pinyinCellHeight, emphasized = first, fill = if (first) colors.softPurpleFill else Color.Transparent) {
                    model.choosePinyin(syllable)
                }
            }
        }
    }
}

@Composable
private fun SideItem(text: String, height: Float, emphasized: Boolean, fill: Color, marked: Set<Int> = emptySet(), onTap: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .background(fill)
            .clickable(onClick = onTap)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        MarkedText(
            text, marked, 17f, if (emphasized) colors.purpleText else colors.text,
            weight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 九宫格数字键盘点「更多」后左列的运算符，上下滑，第一个浅紫高亮。 */
@Composable
fun OperatorColumn(model: KeyboardModel, frame: KRect) {
    val colors = LocalKeyboardColors.current
    val m = model.metrics
    Column(
        Modifier
            .offset(frame.x.dp, frame.y.dp)
            .size(frame.width.dp, frame.height.dp)
            .padding(horizontal = m.nineKeyInsetX.dp, vertical = m.nineKeyInsetY.dp)
            .clip(RoundedCornerShape(KeyCorner))
            .background(colors.key)
            .verticalScroll(rememberScrollState()),
    ) {
        KeyLayout.operators.forEachIndexed { index, symbol ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(m.pinyinCellHeight.dp)
                    .background(if (index == 0) colors.returnSoft else Color.Transparent)
                    .clickable { model.typeSymbol(symbol) },
                contentAlignment = Alignment.Center,
            ) {
                Text(symbol, fontSize = dpSp(20f), color = if (index == 0) colors.deepPurple else colors.text)
            }
        }
    }
}

/**
 * 横屏九宫格中间那块（iOS LandscapeNineMiddle，LN1）：打字中整块是候选；平时第一行是 AI 栏（没接 AI 时是工具栏），
 * 下面三行那么高的一块放联想；展开回答卡、出提示卡时放在联想的位置（07-8，照 iOS 0.98），键盘不变高、按键不动。
 */
@Composable
fun LandscapeMiddle(model: KeyboardModel, frame: KRect, ai: cn.enclavekb.enclave.ime.ai.AiController? = null) {
    val colors = LocalKeyboardColors.current
    val m = model.metrics
    Column(
        Modifier
            .offset(frame.x.dp, frame.y.dp)
            .size(frame.width.dp, frame.height.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        val parts = model.parts
        if (parts != null && !parts.inline) {
            if (model.partsPanel) PartsPanel(model, parts) else {
                PartSpelling(model, parts, Modifier.height(34.dp))
                PartsGrid(model, parts, Modifier.weight(1f))
            }
        } else if (model.isComposing) {
            // 打字中（LN1 ②）：整块都是候选，4 行、上下滑；拼音在左列（侧边拼音）。
            WordPanel(model, model.candidates, Modifier.weight(1f), candidates = true)
        } else {
            // 平时（LN1 ①③）：第一行 AI 栏，下面面板放联想，没有联想时空着；
            // 展开回答卡、出提示卡（LN1 ④）时下面这块换成卡片。
            TopRow(model, null, Modifier.height((m.nineRowPitch - m.nineKeyInsetY * 2).dp), ai = ai, aiInset = 0f, aiWidth = frame.width)
            Spacer(Modifier.height((m.nineKeyInsetY * 2).dp))
            if (ai != null && (ai.gate != null || ai.expanded)) {
                cn.enclavekb.enclave.ime.ai.LandscapeAiPanel(ai, model, Modifier.weight(1f).fillMaxWidth())
            } else {
                WordPanel(model, model.predictions, Modifier.weight(1f), candidates = false)
            }
        }
    }
}

/** 横屏九宫格中间的面板：按键底色、圆角 10，每行 36、行间细线，字 19；候选时第一个浅灰底。 */
@Composable
private fun WordPanel(model: KeyboardModel, words: List<String>, modifier: Modifier, candidates: Boolean) {
    val batch = model.candidateBatch
    val revision = model.predictionRevision
    val colors = LocalKeyboardColors.current
    val shape = RoundedCornerShape(10.dp)
    val platformWidth = model::textWidth
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .keyShadow(colors.keyShadow, 10.dp)
            .clip(shape)
            .background(colors.key),
    ) {
        val rows = remember(words, maxWidth) {
            CandidateRows.rows(words, maxWidth.value, minimumCell = 48f) { platformWidth(it) * 19f / CandidateRows.FONT_SIZE + 24f }
        }
        val list = rememberLazyListState()
        LaunchedEffect(words.firstOrNull(), model.rawInput) { list.scrollToItem(0) }
        if (candidates) {
            LaunchedEffect(list) {
                snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
                    if (last >= rows.size - 2 && model.candidates.size in 1..199) model.loadMore()
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize().desc(stringResource(if (candidates) R.string.ime_candidates else R.string.ime_predictions)), state = list) {
            itemsIndexed(rows, key = { _, row -> "${if (candidates) batch else revision}:${row.id}" }) { i, row ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.sideDivider))
                Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (cell in row.cells) {
                        val first = candidates && cell.index == 0
                        Box(
                            Modifier
                                .width(cell.width.dp)
                                .fillMaxHeight()
                                .padding(3.dp)
                                .then(if (first) Modifier.background(colors.pressedFill, RoundedCornerShape(7.dp)) else Modifier)
                                .wordAction(cell.word, if (candidates) model.candidateLabel(cell.index, cell.word) else cell.word) {
                                    if (candidates) model.selectCandidate(cell.index, batch) else model.selectPrediction(cell.index, revision)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(cell.word, fontSize = dpSp(19f), color = colors.text, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** 「✕ 取消」胶囊四周放宽多少 dp 也算滑到了上面（07-7），手指粗、胶囊小。 */
private const val MIC_CANCEL_DP = 12

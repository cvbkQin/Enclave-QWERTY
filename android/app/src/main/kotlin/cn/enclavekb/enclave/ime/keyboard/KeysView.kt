package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.R
import androidx.compose.ui.res.stringResource
import cn.enclavekb.enclave.ime.ShiftState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 按键区（iOS KeysView）：画出按键，上面盖一层触摸层（TouchTracker）处理手感；
 * 表情面板、整页候选打开时整块换掉；九宫格侧边拼音列、运算符列、横屏中间那块盖在对应位置上。
 */
@Composable
fun KeysArea(model: KeyboardModel, modifier: Modifier = Modifier, ai: cn.enclavekb.enclave.ime.ai.AiController? = null) {
    val m = model.metrics
    val keysDescription = stringResource(R.string.ime_keys_area)
    BoxWithConstraints(modifier.fillMaxWidth().height(m.keysHeight.dp)) {
        val width = maxWidth.value
        SideEffect { model.keysWidth = width }
        val state = model.layoutState
        val layout = remember(state, width) { KeyLayout.build(state, width) }
        // 整页候选展开、收起（C1，iOS spring(0.26, 0.92) + CandidateReveal）：从候选栏下面往下拉开（往下 18 落位、淡入、从上往下露出来），
        // 收起往上卷回；按键页同时淡出淡入。动画中途再点立刻反过来。只有点 ∨ 才动画，选了词自动收起时直接换。
        val expanded = model.candidatesExpanded && !model.landscapeSplit
        val reveal = androidx.compose.animation.core.animateFloatAsState(
            if (expanded) 1f else 0f,
            if (model.candidatesAnimated) cn.enclavekb.enclave.ime.ai.swiftSpring(0.26f, 0.92f) else androidx.compose.animation.core.snap(),
            label = "candidates",
        )
        val showsKeys by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { reveal.value < 1f } }
        val showsGrid by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { reveal.value > 0f } }
        val parts = model.parts
        when {
            parts != null && !parts.inline && !model.landscapeSplit && model.partsPanel -> PartsPanel(model, parts)
            parts != null && !parts.inline && expanded -> PartsGrid(model, parts)
            ai != null && ai.words != null -> cn.enclavekb.enclave.ime.ai.WordPanel(ai, model.landscape)
            model.panel == KeysPanel.QUICK -> QuickWordsPanel(model)
            model.panel != null -> SymbolPanel(model)
            else -> {
                // 拼音列不跟着卷：按键页那份和整页候选那份同一刻换掉，开收途中不会叠出两列。
                val gridColumn = if (model.pinyinSide && model.showsNineKey) layout.pinyinColumn else null
                // 触摸层位于键帽之上。把区域说明放在父级，避免 Compose 按遮挡剔除可操作的子键。
                if (showsKeys || !expanded) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - reveal.value }
                    .semantics { if (!expanded) contentDescription = keysDescription }) {
                    KeysPage(model, layout, width, ai, interactive = !expanded, showsColumn = !expanded)
                }
                if (showsGrid || expanded) {
                    Box(Modifier.fillMaxSize().candidateReveal { reveal.value }) {
                        CandidateGrid(model, leading = gridColumn?.maxX ?: 0f)
                    }
                }
                if (expanded) gridColumn?.let { SidePinyinColumn(model, it.copy(height = it.height / 3 * 4)) }
            }
        }
        model.toastOverlay()
    }
}

/** 从上往下露出来（iOS CandidateReveal）：往上偏 18×(1−p)、透明度 min(1, 1.6p)，只露出上面 h×p + 18×(1−p) 那么高。 */
private fun Modifier.candidateReveal(progress: () -> Float): Modifier =
    graphicsLayer {
        val p = progress()
        translationY = -18.dp.toPx() * (1 - p)
        alpha = minOf(1f, p * 1.6f)
    }.drawWithContent {
        val p = progress()
        val h = size.height * p + 18.dp.toPx() * (1 - p)
        clipRect(bottom = h) { this@drawWithContent.drawContent() }
    }

/** 按键页：键帽、触摸层、九宫格侧边列、横屏中间那块、气泡和长按弹出。interactive 为 false 时（整页候选正在拉开）不接触摸。 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.KeysPage(
    model: KeyboardModel, layout: KeyLayoutResult, width: Float,
    ai: cn.enclavekb.enclave.ime.ai.AiController?, interactive: Boolean, showsColumn: Boolean,
) {
            run {
                for (key in layout.keys) KeyCapCell(model, key)
                if (interactive) Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(model) {
                            awaitPointerEventScope {
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        for (change in event.changes) {
                                            val id = change.id.value
                                            val x = change.position.x / density
                                            val y = change.position.y / density
                                            val t = change.uptimeMillis
                                            when {
                                                change.pressed && !change.previousPressed -> model.touch.down(id, x, y, t)
                                                !change.pressed && change.previousPressed -> {
                                                    model.touch.move(id, x, y, t)
                                                    model.touch.up(id)
                                                }
                                                change.pressed && change.position != change.previousPosition -> model.touch.move(id, x, y, t)
                                            }
                                            change.consume()
                                        }
                                        if (event.type == PointerEventType.Exit && event.changes.none { it.pressed }) model.touch.cancelAll()
                                    }
                                } finally {
                                    model.touch.cancelAll()
                                }
                            }
                        },
                )
                if (showsColumn) layout.pinyinColumn?.let { SidePinyinColumn(model, it) }
                layout.operatorColumn?.let { OperatorColumn(model, it) }
                layout.middle?.let { LandscapeMiddle(model, it, ai) }
                if (model.showsKeyBubbles) KeyBubbles(model, layout, width)
                when (val popup = model.popup) {
                    is KeyPopup.Alternates -> AlternatesView(popup.popup)
                    is KeyPopup.Cross -> CrossView(popup.popup, model.landscape)
                    is KeyPopup.Menu -> LayoutMenuView(popup.popup)
                    null -> {}
                }
                model.enterCross?.let { cross -> ai?.enterAI?.let { cn.enclavekb.enclave.ime.ai.EnterCrossView(cross, it) } }
                if (model.segmentMenu) SegmentMenu(model)
            }
}

/** 键盘上的小提示（按键区上面居中）。 */
@Composable
private fun KeyboardModel.toastOverlay() {
        val model = this
        // 淡入 0.15 秒 easeOut、淡出 0.25 秒 easeIn（C2，iOS keysToast）。淡出时还写着刚才那句。
        val last = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Pair<String, String?>?>(null) }
        model.toast?.let { last.value = it to model.toastDetail }
        androidx.compose.animation.AnimatedVisibility(
            model.toast != null,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150, easing = androidx.compose.animation.core.EaseOut)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250, easing = androidx.compose.animation.core.EaseIn)),
        ) {
        val (shownText, detail) = last.value ?: return@AnimatedVisibility
        if (detail != null) {
            TwoLineToast(shownText, detail)
        } else shownText.let { text ->
            // 照 iOS KeysToast：高 32 的胶囊，左右内边距 14、外边距 12，13.5 半粗，一行放不下最小缩到 0.8；
            // 底色和字跟长按候选的气泡一样分深浅色（candidateMenuFill / Text）：浅色 #2C2C2E 底白字，深色 #F2F2F7 底 #1C1C1E 字。
            // 以前一律黑底白字，深色下压在深色按键上几乎看不出（02 复查 r2，C2）。
            val colors = LocalKeyboardColors.current
            Box(Modifier.fillMaxWidth().padding(top = 4.dp, start = 12.dp, end = 12.dp), contentAlignment = Alignment.TopCenter) {
                androidx.compose.foundation.text.BasicText(
                    text,
                    Modifier
                        .shadow(6.dp, androidx.compose.foundation.shape.CircleShape)
                        .background(colors.candidateMenuFill, androidx.compose.foundation.shape.CircleShape)
                        .height(32.dp)
                        .padding(horizontal = 14.dp)
                        .wrapContentHeight(),
                    style = androidx.compose.ui.text.TextStyle(color = colors.candidateMenuText, fontSize = dpSp(13.5f), fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                        minFontSize = dpSp(13.5f * 0.8f), maxFontSize = dpSp(13.5f), stepSize = dpSp(0.5f),
                    ),
                )
            }
        }
        }
}

/**
 * 两行提示条（07-7，02 定，样式同 iOS 粘贴权限提示条 design/paste-toast/说明.md）：上行原因 13.5 半粗，
 * 下行去哪里处理 12.5、同色 75%；圆角 16，内边距上下 7 左右 14，左右外边距 12；浅色 #2C2C2E 底白字，深色 #F2F2F7 底 #1C1C1E 字。
 */
@Composable
private fun TwoLineToast(title: String, detail: String) {
    val colors = LocalKeyboardColors.current
    val fill = colors.candidateMenuFill
    val ink = colors.candidateMenuText
    Box(Modifier.fillMaxWidth().padding(top = 4.dp, start = 12.dp, end = 12.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .shadow(6.dp, RoundedCornerShape(16.dp))
                .background(fill, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, color = ink, fontSize = dpSp(13.5f), fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(detail, color = ink.copy(alpha = 0.75f), fontSize = dpSp(12.5f), maxLines = 1)
        }
    }
}

/** 一个键：底色、圆角、字或图标。按下的样子只看自己那份状态，按别的键时不重画。 */
@Composable
private fun KeyCapCell(model: KeyboardModel, key: KeySpec) {
    val colors = LocalKeyboardColors.current
    val pressed = model.pressedState(key.id).value
    val kind = key.kind
    // 07-8：回答卡展开、焦点在识意框时回车键是「识意」。
    val enterAi = if (kind == KeyKind.Return) model.ai?.enterAI else null
    if (enterAi != null) {
        val enterAiDescription = stringResource(R.string.ime_key_enter_ai)
        cn.enclavekb.enclave.ime.ai.EnterAiFace(
            enterAi,
            Modifier
                .offset(key.visual.x.dp, key.visual.y.dp)
                .size(key.visual.width.dp, key.visual.height.dp)
                .padding(horizontal = key.insetX.dp, vertical = key.insetY.dp)
                .semantics { contentDescription = enterAiDescription },
            pressed = pressed,
        )
        return
    }
    val look = if (kind == KeyKind.Return) model.returnLook else null
    // 带气泡的键按下时键帽不变色，气泡代替反馈（九宫格没有气泡，按下变灰）。
    val showsBubble = kind.typesCharacter && model.showsKeyBubbles
    // 全键盘的功能键灰底，按下（和 shift 打开时）变成字母键的白（02 对照 12-07）；九宫格全是白键。
    val function = !model.nineGrid && isFunctionKey(kind)
    // 双拼「跟着按键变」拼不上的键：键底也退下去（iOS charKey.opacity(0.7)，SP7）。按键色 70% 叠在键盘底色上，
    // 不用半透明（阴影会透出来）：浅色约 #F1F2F4、深色约 #3F3F41（02 对照 12-07）。
    val unfit = kind is KeyKind.Letter && kind.letter.length == 1 &&
        model.keyHintScheme?.keyFits(kind.letter[0], model.keyHintPhase) == false
    val fill = when {
        look != null -> if (look.solid) colors.purple.copy(alpha = if (pressed) 0.75f else 1f) else colors.returnSoft.copy(alpha = if (pressed) 0.7f else 1f)
        function -> if (pressed || (kind == KeyKind.Shift && model.shift != ShiftState.OFF)) colors.key else colors.functionKey
        pressed && !showsBubble -> colors.pressedKey
        unfit -> lerp(colors.board, colors.key, 0.7f)
        else -> colors.key
    }
    val selectionDisabled = kind == KeyKind.Space && model.partsOnly
    val foreground = when {
        selectionDisabled -> colors.text.copy(alpha = 0.36f)
        look != null -> if (look.solid) Color.White else colors.deepPurple
        else -> colors.text
    }
    val raw = model.rawInput.takeIf { kind == KeyKind.Return && model.chinese && model.isComposing && !model.inParts &&
        !model.showsNineKey && it.isNotEmpty() }
    val batch = model.candidateBatch
    val epoch = model.partsGeneration
    val entry = model.canStartParts && ((model.showsNineKey && kind is KeyKind.Nine && kind.digit == "8") ||
        (!model.showsNineKey && kind is KeyKind.Letter && kind.letter == "u"))
    val special = if (model.inParts) partsKeyLabel(kind) else null
    val description = if (special != null) special else if (entry && kind is KeyKind.Nine) "8, T U V"
        else if (kind is KeyKind.Letter && kind.letter == "u" && model.touchDoublePinyin != null)
            (listOf("U") + model.touchDoublePinyin?.keyHints?.get('u').orEmpty()).joinToString(", ")
        else if (model.inParts && kind is KeyKind.Nine) kind.digit + ", " +
            KeyLayout.nineKeyLetters[kind.digit].orEmpty().uppercase().toList().joinToString(" ")
        else if (model.inParts && kind is KeyKind.Letter) kind.letter.uppercase()
        else if (raw == null) keyDescription(key)
        else cn.enclavekb.enclave.ai.L("输入原码 $raw", "Insert as typed, $raw", "入力した文字列を確定、$raw")
    Box(
        Modifier
            .offset(key.visual.x.dp, key.visual.y.dp)
            .size(key.visual.width.dp, key.visual.height.dp)
            .padding(horizontal = key.insetX.dp, vertical = key.insetY.dp)
            .keyShadow(colors.keyShadow)
            .background(fill, RoundedCornerShape(KeyCorner))
            .semantics {
                contentDescription = description
                if (selectionDisabled) {
                    disabled()
                    stateDescription = cn.enclavekb.enclave.ai.L("请直接选择要输入的字", "Choose a character to insert", "入力する漢字を選んでください")
                }
                if (entry) {
                    customActions = listOf(CustomAccessibilityAction(PartsCopy.action) { model.enterParts(epoch) })
                }
                if (raw != null) onClick { model.confirmSpelling(batch, raw) }
                else if (entry || model.inParts) onClick {
                    if (epoch != model.partsGeneration) false else { model.perform(kind); true }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (!model.trackpadActive) KeyLabel(model, key, foreground, look)
    }
}

private fun isFunctionKey(kind: KeyKind): Boolean = when (kind) {
    KeyKind.Shift, KeyKind.Delete, KeyKind.ToggleChinese, KeyKind.Globe, KeyKind.Emoticon, KeyKind.Emoji, is KeyKind.Layer -> true
    else -> false
}

/** 无障碍和仪器测试用的名字。字母键是「key_q」（和 P0 一样）；功能键跟 App 的语言走。 */
@Composable
private fun keyDescription(key: KeySpec): String = when (val kind = key.kind) {
    is KeyKind.Letter -> "key_${kind.letter}"
    is KeyKind.Symbol -> kind.symbol
    is KeyKind.Nine -> "nine_${kind.digit}"
    KeyKind.Shift -> stringResource(R.string.ime_key_shift)
    KeyKind.Delete -> stringResource(R.string.ime_key_delete)
    KeyKind.Space -> stringResource(R.string.ime_key_space)
    KeyKind.Return -> stringResource(R.string.ime_key_return)
    KeyKind.ToggleChinese -> stringResource(R.string.ime_key_toggle)
    KeyKind.Globe -> stringResource(R.string.ime_key_globe)
    KeyKind.Emoticon -> stringResource(R.string.ime_key_emoticon)
    KeyKind.Emoji -> stringResource(R.string.ime_key_emoji)
    KeyKind.QuickWords -> stringResource(R.string.ime_key_quick_words)
    is KeyKind.Layer -> "layer_${kind.target.name.lowercase()}"
    KeyKind.DigitPunct -> ".,:"
    KeyKind.DigitsMore -> stringResource(R.string.ime_key_more)
    is KeyKind.QuickPunct -> "，。"
}

private fun partsKeyLabel(kind: KeyKind): String? = when (kind) {
    KeyKind.Space -> PartsCopy.choose
    KeyKind.Return -> PartsCopy.exit
    KeyKind.Emoticon -> PartsCopy.reset
    is KeyKind.Nine -> if (kind.digit == "'") PartsCopy.split else null
    else -> null
}

@Composable
private fun KeyLabel(model: KeyboardModel, key: KeySpec, color: Color, look: ReturnLook?) {
    if (model.inParts) partsKeyLabel(key.kind)?.let {
        Text(it, color = color, textAlign = TextAlign.Center, fontSize = dpSp(14f), lineHeight = dpSp(16f), maxLines = 2)
        return
    }
    val m = model.metrics
    val colors = LocalKeyboardColors.current
    when (val kind = key.kind) {
        is KeyKind.Letter -> {
            val scheme = model.keyHintScheme
            if (scheme != null && kind.letter.length == 1) {
                // 开着双拼提示时所有字母键一个排法（字母贴下边），没有韵母小字的键上面空着（同 iOS）。
                val phase = model.keyHintPhase
                val letter = kind.letter[0]
                DoublePinyinKeyLabel(kind.letter, scheme.hints(phase)[letter].orEmpty(), !scheme.keyFits(letter, phase), m.landscape, color, model.keyHintWeak)
            } else {
                Text(
                    if (model.shift == cn.enclavekb.enclave.ime.ShiftState.OFF) kind.letter else kind.letter.uppercase(),
                    Modifier.offset(y = (-1).dp), fontSize = dpSp(m.letterFont), color = color,
                )
            }
        }
        is KeyKind.Symbol -> SymbolCap(kind.symbol, if (model.layer == KeyLayer.DIGITS) 24f else m.symbolFont, color)
        KeyKind.DigitPunct -> Text(".,:", fontSize = dpSp(m.nineKeyFont), letterSpacing = 1.sp, color = color)
        is KeyKind.QuickPunct -> Box(contentAlignment = Alignment.Center) {
            if (kind.chinese) ChinesePunctMark("，", color) else Text(",", fontSize = dpSp(m.symbolFont), color = color)
            Text(
                QuickPunct.up(kind.chinese),
                Modifier.offset(x = (-9).dp, y = (if (m.landscape) -8 else -11).dp),
                fontSize = dpSp(if (m.landscape) 10f else 11f), color = colors.secondary,
            )
        }
        KeyKind.DigitsMore -> if (model.digitsMore) {
            Text("返回", fontSize = dpSp(16f), fontWeight = FontWeight.SemiBold, color = colors.deepPurple)
        } else {
            Text("更多", fontSize = dpSp(m.nineKeyFont), color = color)
        }
        is KeyKind.Nine -> when {
            kind.digit == "'" && model.isComposing -> Text("分词", fontSize = dpSp(m.functionFont), color = color)
            kind.digit == "'" -> Text("，。?!", fontSize = dpSp(m.nineKeyFont), letterSpacing = 1.sp, color = color)
            else -> Text(KeyLayout.nineKeyLetters[kind.digit] ?: kind.digit, fontSize = dpSp(m.nineKeyFont), letterSpacing = 1.sp, color = color)
        }
        KeyKind.Shift -> KeyIcon(
            when (model.shift) {
                cn.enclavekb.enclave.ime.ShiftState.LOCKED -> KeyIcons.capsLock
                cn.enclavekb.enclave.ime.ShiftState.ONCE -> KeyIcons.shiftOn
                cn.enclavekb.enclave.ime.ShiftState.OFF -> KeyIcons.shift
            },
            m.iconSize + 4, color,
        )
        KeyKind.Delete -> KeyIcon(KeyIcons.delete, m.iconSize + 5, color)
        KeyKind.Space -> {
            val title = model.spaceTitle
            Text(
                title, fontSize = dpSp(m.functionFont), color = color, maxLines = 1,
                letterSpacing = if (title == "空格" && model.nineGrid) 3.sp else 0.sp,
            )
        }
        KeyKind.Return -> {
            val title = look?.title
            if (title != null) {
                Text(title, fontSize = dpSp(m.functionFont), fontWeight = if (look.bold) FontWeight.SemiBold else FontWeight.Normal, color = color, maxLines = 1)
            } else {
                KeyIcon(KeyIcons.returnKey, m.iconSize + 5, color)
            }
        }
        KeyKind.ToggleChinese -> ToggleLabel(model.showsNineKey || model.chinese, if (model.nineGrid) m.nineToggleFont else m.toggleFont, onGray = !model.nineGrid)
        KeyKind.Globe -> KeyIcon(KeyIcons.globe, m.iconSize + 4, color)
        KeyKind.Emoticon -> if (model.isComposing) {
            Text("重输", fontSize = dpSp(m.functionFont), color = color)
        } else {
            Text("^^", Modifier.offset(y = 3.dp), fontSize = dpSp(m.nineKeyFont), letterSpacing = 1.sp, color = color)
        }
        KeyKind.Emoji -> KeyIcon(KeyIcons.smile, m.iconSize + 4, color)
        // 横屏键矮（32）：两行都缩小字号放下。
        KeyKind.QuickWords -> {
            val font = if (model.landscape) 11.5f else 14.5f
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.width((font * 3).dp)) {
                    Text("常", fontSize = dpSp(font), color = color, lineHeight = dpSp(font + 1f))
                    Spacer(Modifier.weight(1f))
                    Text("用", fontSize = dpSp(font), color = color, lineHeight = dpSp(font + 1f))
                }
                Text("剪贴板", fontSize = dpSp(font), color = color, lineHeight = dpSp(font + 1.5f))
            }
        }
        is KeyKind.Layer -> {
            val title = when {
                key.id == "symbols" -> "#@¥"
                kind.target == KeyLayer.NUMBERS -> "123"
                kind.target == KeyLayer.SYMBOLS -> "#+="
                kind.target == KeyLayer.DIGITS -> "123"
                else -> if (model.chinese || model.showsNineKey) "拼音" else "ABC"
            }
            Text(
                title, fontSize = dpSp(if (model.nineGrid) m.nineKeyFont else m.functionFont), color = color,
                letterSpacing = if (model.nineGrid) 1.sp else 0.sp,
            )
        }
    }
}

@Composable
fun KeyIcon(icon: ImageVector, size: Float, color: Color) {
    Icon(icon, contentDescription = null, Modifier.size(size.dp), tint = color)
}

/** 「中/英」：当前语言那个字深色，另一个浅灰，斜杠更浅。 */
@Composable
private fun ToggleLabel(chinese: Boolean, size: Float, onGray: Boolean = false) {
    val colors = LocalKeyboardColors.current
    // 浅色灰底功能键上，原来的浅灰字看不见：换深一档。
    val inactive = if (onGray && !colors.dark) Color(0xFF6C6C70) else colors.toggleInactive
    val slash = if (onGray && !colors.dark) Color(0xFF8E8E93) else colors.toggleSlash
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("中", fontSize = dpSp(size), fontWeight = FontWeight.Medium, color = if (chinese) colors.toggleActive else inactive)
        Text("/", Modifier.offset(x = (-1).dp), fontSize = dpSp(size), fontWeight = FontWeight.Medium, color = slash)
        Text("英", Modifier.offset(x = (-0.5).dp), fontSize = dpSp(size), fontWeight = FontWeight.Medium, color = if (chinese) inactive else colors.toggleActive)
    }
}

/** 数字符号页的键帽：（）？！画成半角字形；，。、 画矢量图；：；往中间挪（全角字形偏在左下）。 */
@Composable
private fun SymbolCap(symbol: String, size: Float, color: Color) {
    when (symbol) {
        "，", "。", "、" -> ChinesePunctMark(symbol, color)
        "：", "；" -> Text(symbol, Modifier.offset(x = (size * 0.22f).dp), fontSize = dpSp(size - 2), color = color)
        else -> Text(HALF_WIDTH_CAPS[symbol] ?: symbol, fontSize = dpSp(size), color = color)
    }
}

private val HALF_WIDTH_CAPS = mapOf("（" to "(", "）" to ")", "？" to "?", "！" to "!")

/** 中文的 ，。、 照 iOS 设计稿（cn-comma / cn-period / cn-dun.svg）画在 24×24 的框里。 */
@Composable
fun ChinesePunctMark(mark: String, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val s = size.width / 24f
        when (mark) {
            "。" -> drawCircle(color, radius = 1.62f * s, center = Offset(12f * s, 17.05f * s), style = Stroke(width = 1.15f * s))
            "，" -> {
                drawCircle(color, radius = 1.3f * s, center = Offset(11.55f * s, 16.15f * s))
                val tail = Path().apply {
                    moveTo(12.8f * s, 16.3f * s)
                    cubicTo(12.9f * s, 17.55f * s, 12.35f * s, 18.45f * s, 11.05f * s, 19.05f * s)
                }
                drawPath(tail, color, style = Stroke(width = 1.2f * s, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            else -> {
                val stroke = Path().apply {
                    moveTo(10.95f * s, 15.6f * s)
                    cubicTo(11.85f * s, 16.2f * s, 12.55f * s, 17.1f * s, 13.05f * s, 18.5f * s)
                }
                drawPath(stroke, color, style = Stroke(width = 1.5f * s, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
        }
    }
}

/** 按下字符键时的放大气泡（iOS KeyPopup + PopupShape）：比键宽 22、高 54，下面接着键帽。 */
@Composable
private fun KeyBubbles(model: KeyboardModel, layout: KeyLayoutResult, width: Float) {
    val colors = LocalKeyboardColors.current
    val hidden = when (val p = model.popup) {
        is KeyPopup.Alternates -> p.popup.key.id
        is KeyPopup.Cross -> p.popup.key.id
        else -> null
    }
    for (id in model.bubbles) {
        if (id == hidden) continue
        val key = layout.keys.firstOrNull { it.id == id } ?: continue
        val cap = key.cap
        val bubbleWidth = cap.width + 22
        val bubbleX = (cap.midX - bubbleWidth / 2).coerceIn(0f, maxOf(width - bubbleWidth, 0f))
        val bubble = KRect(bubbleX, cap.y - 54 + 4, bubbleWidth, 54f)
        val text = when (val kind = key.kind) {
            is KeyKind.Letter -> if (model.shift == cn.enclavekb.enclave.ime.ShiftState.OFF) kind.letter else kind.letter.uppercase()
            is KeyKind.Symbol -> kind.symbol
            is KeyKind.QuickPunct -> QuickPunct.tap(kind.chinese)
            else -> ""
        }
        Canvas(Modifier.fillMaxSize()) {
            val path = bubblePath(bubble, cap, density)
            translate(top = 1.dp.toPx()) { drawPath(path, Color.Black.copy(alpha = 0.16f)) }
            drawPath(path, colors.key)
        }
        Box(
            Modifier.offset(bubble.x.dp, bubble.y.dp).size(bubble.width.dp, (bubble.height - 6).dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, fontSize = dpSp(34f), color = colors.text, maxLines = 1)
        }
    }
}

private fun bubblePath(bubble: KRect, cap: KRect, density: Float): Path {
    val r = 10f
    val capR = 8.5f
    val neckTop = bubble.maxY - 4
    val path = Path()
    var lastX = 0f
    var lastY = 0f
    fun move(x: Float, y: Float) { path.moveTo(x * density, y * density); lastX = x; lastY = y }
    fun line(x: Float, y: Float) { path.lineTo(x * density, y * density); lastX = x; lastY = y }
    fun cubic(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        path.cubicTo(x1 * density, y1 * density, x2 * density, y2 * density, x * density, y * density)
        lastX = x
        lastY = y
    }
    // 二次曲线换成等价的三次曲线（各版本的 Compose 都有 cubicTo）。
    fun quad(cx: Float, cy: Float, x: Float, y: Float) =
        cubic(lastX + (cx - lastX) * 2 / 3, lastY + (cy - lastY) * 2 / 3, x + (cx - x) * 2 / 3, y + (cy - y) * 2 / 3, x, y)
    move(cap.x + capR, cap.maxY)
    quad(cap.x, cap.maxY, cap.x, cap.maxY - capR)
    line(cap.x, cap.y + 6)
    cubic(cap.x, cap.y - 4, bubble.x, neckTop + 2, bubble.x, neckTop - 6)
    line(bubble.x, bubble.y + r)
    quad(bubble.x, bubble.y, bubble.x + r, bubble.y)
    line(bubble.maxX - r, bubble.y)
    quad(bubble.maxX, bubble.y, bubble.maxX, bubble.y + r)
    line(bubble.maxX, neckTop - 6)
    cubic(bubble.maxX, neckTop + 2, cap.maxX, cap.y - 4, cap.maxX, cap.y + 6)
    line(cap.maxX, cap.maxY - capR)
    quad(cap.maxX, cap.maxY, cap.maxX - capR, cap.maxY)
    path.close()
    return path
}

/** 长按弹出的备选条：一整块底板，格子之间细线，选中那格紫底白字。 */
@Composable
private fun AlternatesView(popup: AlternatesPopup) {
    val colors = LocalKeyboardColors.current
    val frame = popup.frame
    val cell = popup.cellWidth
    val side = 4f
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .offset((frame.x - side).dp, frame.y.dp)
            .size((frame.width + side * 2).dp, frame.height.dp)
            .shadow(10.dp, shape, ambientColor = colors.popupShadow, spotColor = colors.popupShadow)
            .background(colors.popupBoard, shape)
            .border(1.dp, colors.popupBoardStroke, shape),
    ) {
        val dividers = popup.options.indices.toList().dropLast(1).filter { it != popup.selected - 1 && it != popup.selected }
        for (index in dividers) {
            Box(
                Modifier
                    .offset((side + cell * (index + 1) - 0.5f).dp, 9.dp)
                    .size(1.dp, (frame.height - 18).dp)
                    .background(colors.popupDivider),
            )
        }
        Row(Modifier.offset(side.dp, 4.dp)) {
            popup.options.forEachIndexed { index, option ->
                val selected = index == popup.selected
                Box(
                    Modifier
                        .size(cell.dp, (AlternatesPopup.HEIGHT - 8).dp)
                        .background(if (selected) colors.purple else Color.Transparent, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(option, fontSize = dpSp(22f), color = if (selected) Color.White else colors.text, maxLines = 1)
                }
            }
        }
    }
}

/** 九宫格的十字：灰托盘、白色小按钮，选中变紫；中间写灰色的按键名（滑回来松手取消）。 */
@Composable
private fun CrossView(popup: CrossPopup, landscape: Boolean) {
    val colors = LocalKeyboardColors.current
    val center = popup.center
    val pad = CrossPopup.TRAY_PADDING
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        fun rr(x: Float, y: Float, w: Float, h: Float) =
            Path().apply { addRoundRect(RoundRect(x * d, y * d, (x + w) * d, (y + h) * d, CornerRadius(12f * d))) }
        val horizontal = rr(
            center.x - popup.reach(CrossDirection.LEFT) - pad, center.y - pad,
            center.width + popup.reach(CrossDirection.LEFT) + popup.reach(CrossDirection.RIGHT) + pad * 2, center.height + pad * 2,
        )
        val vertical = rr(
            center.x - pad, center.y - popup.reach(CrossDirection.UP) - pad,
            center.width + pad * 2, center.height + popup.reach(CrossDirection.UP) + popup.reach(CrossDirection.DOWN) + pad * 2,
        )
        val tray = Path.combine(PathOperation.Union, horizontal, vertical)
        translate(top = 4.dp.toPx()) { drawPath(tray, colors.popupShadow.copy(alpha = colors.popupShadow.alpha * 0.5f)) }
        drawPath(tray, colors.crossTray)
        drawPath(tray, colors.crossTrayStroke, style = Stroke(width = 1.dp.toPx()))
        for (direction in CrossDirection.entries) {
            if (popup.options[direction] == null) continue
            val f = popup.frame(direction)
            val selected = popup.selected == direction
            if (!selected) {
                drawRoundRect(colors.crossButtonEdge, Offset(f.x * d, (f.y + 1) * d), Size(f.width * d, f.height * d), CornerRadius(8f * d))
            }
            drawRoundRect(if (selected) colors.purple else colors.crossButton, Offset(f.x * d, f.y * d), Size(f.width * d, f.height * d), CornerRadius(8f * d))
        }
    }
    Box(Modifier.offset(center.x.dp, center.y.dp).size(center.width.dp, center.height.dp), contentAlignment = Alignment.Center) {
        val name = when (val kind = popup.key.kind) {
            KeyKind.DigitPunct -> ".,:"
            is KeyKind.QuickPunct -> if (kind.chinese) "，。" else ",."
            is KeyKind.Nine -> if (kind.digit == "'") "，。?!" else KeyLayout.nineKeyLetters[kind.digit] ?: kind.digit
            else -> ""
        }
        Text(name, fontSize = dpSp(13f), color = colors.crossCenterText, maxLines = 1)
    }
    for (direction in CrossDirection.entries) {
        val option = popup.options[direction] ?: continue
        val f = popup.frame(direction)
        Box(Modifier.offset(f.x.dp, f.y.dp).size(f.width.dp, f.height.dp), contentAlignment = Alignment.Center) {
            Text(option, fontSize = dpSp(if (landscape) 18f else 22f), color = if (popup.selected == direction) Color.White else colors.text)
        }
    }
}

/** 长按「中/英」的布局菜单：「中文布局」九宫格 / 全键盘，「拼音显示」上方一行 / 侧边。 */
@Composable
private fun LayoutMenuView(popup: LayoutMenuPopup) {
    val colors = LocalKeyboardColors.current
    val frame = popup.frame
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .offset(frame.x.dp, frame.y.dp)
            .size(frame.width.dp, frame.height.dp)
            .shadow(12.dp, shape, ambientColor = colors.popupShadow, spotColor = colors.popupShadow)
            .background(colors.menuFill, shape)
            .padding(LayoutMenuPopup.PADDING.dp),
    ) {
        Column {
            MenuTitle(stringResource(R.string.ime_menu_chinese_layout))
            MenuRow(stringResource(R.string.ime_menu_nine_key), popup.isChecked(0))
            MenuRow(stringResource(R.string.ime_menu_qwerty), popup.isChecked(1))
            Box(Modifier.fillMaxWidth().height(LayoutMenuPopup.DIVIDER.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.separator))
            }
            MenuTitle(stringResource(R.string.ime_menu_pinyin_display))
            MenuRow(stringResource(R.string.ime_menu_pinyin_row), popup.isChecked(2))
            MenuRow(stringResource(R.string.ime_menu_pinyin_side), popup.isChecked(3))
        }
    }
}

@Composable
private fun MenuTitle(text: String) {
    val colors = LocalKeyboardColors.current
    Box(Modifier.fillMaxWidth().height(LayoutMenuPopup.TITLE.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, fontSize = dpSp(12f), color = colors.secondary)
    }
}

@Composable
private fun MenuRow(text: String, checked: Boolean) {
    val colors = LocalKeyboardColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(LayoutMenuPopup.ROW.dp)
            .background(if (checked) colors.returnSoft else Color.Transparent, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), fontSize = dpSp(16f), color = if (checked) colors.deepPurple else colors.text,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
        if (checked) Text("✓", fontSize = dpSp(15f), color = colors.deepPurple, textAlign = TextAlign.End)
    }
}

/**
 * 双拼键上的提示（iOS DoublePinyinKeyLabel，SP2 样式 A）：韵母小字在键帽上方居中，最多两行（横屏一行）；
 * zh/ch/sh 主题紫、加粗，排第一行。有提示时字母缩小一点、贴下边。「跟着按键变」拼不上的键字母透明度 28%（SP7）。
 * 竖屏：一行小字 8（行高 8.6，离顶 3）、两行小一号 7.5（行高 8，离顶 2），字母 21 离底 2.5；横屏：一行 7（行高 7.5，离顶 1.5），字母 19 离底 1.5。
 */
@Composable
private fun DoublePinyinKeyLabel(letter: String, lines: List<String>, dimmed: Boolean, landscape: Boolean, color: Color, weak: Set<String> = emptySet()) {
    val colors = LocalKeyboardColors.current
    // 练习里老按错的（iOS weak）：排在前面，粗一点、用主文字色。
    val ordered = if (weak.isEmpty()) lines else lines.filter { it in weak } + lines.filter { it !in weak }
    val shown = ordered.take(if (landscape) 1 else 2)
    val hintSize = if (landscape) 7f else if (shown.size >= 2) 7.5f else 8f
    val hintLine = if (landscape) 7.5f else if (shown.size >= 2) 8f else 8.6f
    val top = if (landscape) 1.5f else if (shown.size >= 2) 2f else 3f
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = top.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            for (line in shown) {
                val initial = line == "zh" || line == "ch" || line == "sh"
                val isWeak = line in weak
                // 行高比字小（照 iOS 排得紧）：字按自己的高度量、在这一行里居中，不被行高裁掉（ing、ang 的 g）。
                Box(Modifier.height(hintLine.dp), contentAlignment = Alignment.Center) {
                    Text(
                        line,
                        Modifier.wrapContentHeight(unbounded = true),
                        fontSize = dpSp(hintSize),
                        fontWeight = if (initial || isWeak) FontWeight.Bold else FontWeight.Medium,
                        color = if (initial) colors.purpleText else if (isWeak) colors.text else colors.secondary,
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            letter,
            Modifier.align(Alignment.BottomCenter).padding(bottom = (if (landscape) 1.5f else 2.5f).dp).alpha(if (dimmed) 0.28f else 1f),
            fontSize = dpSp(if (landscape) 19f else 21f),
            color = color,
        )
    }
}

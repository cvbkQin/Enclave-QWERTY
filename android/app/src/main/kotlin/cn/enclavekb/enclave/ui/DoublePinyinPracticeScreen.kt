package cn.enclavekb.enclave.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ime.DoublePinyinPracticeLink
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeItem
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeLevel
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeRun
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeState
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeStore
import cn.enclavekb.enclave.settings.DataStoreKeyValueStore
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin as Scheme

/*
 * 键盘 › 双拼方案 › 双拼练习（07-4，iOS App/DoublePinyinPracticeView.swift，双拼调研 P3-11，设计稿 SP10）：首页、练习中、按错、一组练完。
 * 键盘就是用户自己的键盘：练习页有个看不见的输入框把它拉起来，飞地键盘认出练习框（DoublePinyinPracticeLink）后字母原样上屏，
 * 「跟着按键变」的提示照样按框里已经按对的键走。逻辑在 :logic（DoublePinyinPractice.kt），题库是 assets/practice/ 下三份
 * （从 iOS 的 DoublePinyinPracticeData.swift 抽的，scripts/practice/gen-android-practice.py）。
 */

/** 练习记录：App 写，键盘只读「老按错的」。 */
private val practiceStore = DoublePinyinPracticeStore(DataStoreKeyValueStore)

/** 题库和每级的进度（iOS DoublePinyinPracticePools）。 */
object DoublePinyinPracticePools {
    private val cache = HashMap<DoublePinyinPracticeLevel, List<DoublePinyinPracticeItem>>()

    fun pool(context: Context, level: DoublePinyinPracticeLevel): List<DoublePinyinPracticeItem> = synchronized(cache) {
        cache.getOrPut(level) {
            context.applicationContext.assets.open("practice/${level.id}.tsv").bufferedReader().use { DoublePinyinPracticeItem.parse(it.readText()) }
        }
    }

    /** 这一级练会了多少（0…1）。 */
    fun progress(context: Context, level: DoublePinyinPracticeLevel, state: DoublePinyinPracticeState): Float {
        val pool = pool(context, level)
        if (pool.isEmpty()) return 0f
        val texts = pool.mapTo(HashSet()) { it.text }
        return state.mastered[level].orEmpty().toSet().count { it in texts }.toFloat() / pool.size
    }

    /** 短句在词组练到 60% 后解锁。 */
    fun unlocked(context: Context, level: DoublePinyinPracticeLevel, state: DoublePinyinPracticeState): Boolean =
        level != DoublePinyinPracticeLevel.SENTENCES || progress(context, DoublePinyinPracticeLevel.WORDS, state) >= 0.6f

    fun next(context: Context, level: DoublePinyinPracticeLevel, state: DoublePinyinPracticeState): DoublePinyinPracticeLevel? = when (level) {
        DoublePinyinPracticeLevel.BASIC -> DoublePinyinPracticeLevel.WORDS
        DoublePinyinPracticeLevel.WORDS -> DoublePinyinPracticeLevel.SENTENCES.takeIf { unlocked(context, it, state) }
        DoublePinyinPracticeLevel.SENTENCES -> null
    }
}

@Composable
private fun DoublePinyinPracticeLevel.title(): String = stringResource(
    when (this) {
        DoublePinyinPracticeLevel.BASIC -> R.string.dp_practice_level_basic
        DoublePinyinPracticeLevel.WORDS -> R.string.dp_practice_words
        DoublePinyinPracticeLevel.SENTENCES -> R.string.dp_practice_sentences
    },
)

@Composable
private fun DoublePinyinPracticeLevel.shortTitle(): String = stringResource(
    when (this) {
        DoublePinyinPracticeLevel.BASIC -> R.string.dp_practice_short_basic
        DoublePinyinPracticeLevel.WORDS -> R.string.dp_practice_words
        DoublePinyinPracticeLevel.SENTENCES -> R.string.dp_practice_sentences
    },
)

/** 颜色照 iOS PracticeColor：按对绿，按错红（深色亮一点），主色紫。 */
private object PracticeColors {
    val green = Color(0xFF16A34A)
    fun red(dark: Boolean) = if (dark) Color(0xFFFF6B6B) else Color(0xFFE5484D)
    /** 进度条没填满的那段（02 复查：原来的浅紫几乎看不出来）：iOS 的 systemGray5。 */
    fun track(dark: Boolean) = if (dark) Color(0xFF3A3A3C) else Color(0xFFE5E5EA)
    /** 还没按的格子底色：iOS systemBackground，浅色白、深色黑（02 复查：浅色原来用了页面的浅灰）。 */
    fun emptyCell(dark: Boolean) = if (dark) Color.Black else Color.White
}

/** App 自己的深浅色（设置里可以和系统不一样，不能用 isSystemInDarkTheme）。 */
@Composable
internal fun appIsDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** 「双拼方案」页「练习」组里那一行（iOS SettingsView 双拼页）：右边是最近一次的正确率，没练过写「没练过」。07-6 放进双拼页。 */
@Composable
fun DoublePinyinPracticeRow(onClick: () -> Unit) {
    val prefs by Prefs.data.collectAsState()
    val accuracy = remember(prefs) { DoublePinyinPracticeStore.lastAccuracy(practiceStore.load()) }
    SettingRow(
        title = stringResource(R.string.dp_practice_title),
        subtitle = stringResource(R.string.dp_practice_row_sub),
        value = accuracy?.let { stringResource(R.string.dp_practice_summary, it.toString()) } ?: stringResource(R.string.dp_practice_never),
        onClick = onClick,
    )
}

// MARK: ① 练习首页

/** ① 练习首页：最近 7 天、老按错的、三级进度、继续练。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DoublePinyinPracticeScreen(onBack: () -> Unit, onPlay: (DoublePinyinPracticeLevel) -> Unit) {
    val context = LocalContext.current
    val prefs by Prefs.data.collectAsState()
    val state = remember(prefs) { practiceStore.load() }
    val continueLevel = if (DoublePinyinPracticePools.unlocked(context, state.lastLevel, state)) state.lastLevel else DoublePinyinPracticeLevel.WORDS
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val dark = appIsDark()
    Page(stringResource(R.string.dp_practice_title), onBack) {
        Group(header = stringResource(R.string.dp_practice_week)) {
            val week = remember(state) { DoublePinyinPracticeStore.week(state) }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Stat(week?.let { "${(it.accuracy * 100).roundToInt()}%" } ?: "–", stringResource(R.string.dp_practice_accuracy), Modifier.weight(1f))
                VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Stat(week?.let { "${it.perMinute.roundToInt()}" } ?: "–", stringResource(R.string.dp_practice_per_minute), Modifier.weight(1f))
                VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Stat(week?.let { "${it.minutes.roundToInt()}" } ?: "–", stringResource(R.string.dp_practice_minutes), Modifier.weight(1f))
            }
        }
        val mistakes = remember(state) { DoublePinyinPracticeStore.topMistakes(state) }
        if (mistakes.isNotEmpty()) {
            Group(header = stringResource(R.string.dp_practice_weak), footer = stringResource(R.string.dp_practice_weak_footer)) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (item in mistakes) {
                        Row(
                            Modifier
                                .background(if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PracticeKeycap(item.key, 12.sp)
                            Text(item.unit, style = MaterialTheme.typography.bodyMedium)
                            Text("×${item.times}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PracticeColors.red(dark))
                        }
                    }
                }
            }
        }
        Group(header = stringResource(R.string.dp_practice_levels)) {
            DoublePinyinPracticeLevel.entries.forEachIndexed { index, level ->
                if (index > 0) RowDivider()
                val open = DoublePinyinPracticePools.unlocked(context, level, state)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .then(if (open) Modifier.clickable { onPlay(level) } else Modifier)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        level.title(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                        color = if (open) MaterialTheme.colorScheme.onSurface else secondary,
                    )
                    if (open) {
                        val progress = remember(state, level) { DoublePinyinPracticePools.progress(context, level, state) }
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.width(80.dp), trackColor = PracticeColors.track(dark))
                        Icon(
                            painterResource(R.drawable.ic_chevron_right), contentDescription = null,
                            tint = secondary.copy(alpha = 0.6f), modifier = Modifier.padding(start = 4.dp).size(20.dp),
                        )
                    } else {
                        Text(stringResource(R.string.dp_practice_locked), style = MaterialTheme.typography.bodyMedium, color = secondary)
                    }
                }
            }
        }
        // 共用的主按钮：浅色、深色都是 #5B4BE8 底白字（02 复查 r2：深色主题的浅紫底配白字看不清）。
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            PrimaryButton(stringResource(R.string.dp_practice_continue, continueLevel.shortTitle())) { onPlay(continueLevel) }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 「去练下一级」：卡片底紫字（iOS secondarySystemGroupedBackground 底、AppColor.purple 字，高 50、圆角 12）。紫底白字的用共用的 PrimaryButton。 */
@Composable
private fun PracticeCardButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.primary),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    }
}

/** 小键帽（iOS MiniKeycap）：底色、细边、等宽粗体字母。 */
@Composable
private fun PracticeKeycap(letter: String, size: TextUnit) {
    Box(
        Modifier
            .widthIn(min = (size.value * 1.45f).dp)
            .heightIn(min = (size.value * 1.6f).dp)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(4.dp))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, fontSize = size, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
    }
}

// MARK: ②③④ 练一组

/** 一组练习的状态（iOS DoublePinyinPracticeSessionView 的 @State）。demo：debug 截图用，直接放一组练完的（不记）。 */
private class PracticeSession(private val context: Context, private val scheme: Scheme, level: DoublePinyinPracticeLevel, demo: Boolean) {
    var level by mutableStateOf(level)
    /** 练习记录：开始时读一次，记完换成记好的（DataStore 是异步写的，刚写完马上读可能还是旧的）。 */
    private var state = practiceStore.load()
    private var current by mutableStateOf(makeRun(level))
    /** run 里面变了（按了一下）就加一。 */
    private var version by mutableIntStateOf(0)
    /** 这一组。界面读它时连带读 version：按了一下，读过它的地方都重画（run 自己不是 Compose 的状态）。 */
    var run: DoublePinyinPracticeRun
        get() {
            version
            return current
        }
        private set(value) {
            current = value
        }
    var wrong by mutableStateOf<DoublePinyinPracticeRun.Wrong?>(null)
    var wrongKey by mutableStateOf<Char?>(null)
    var wrongToken by mutableIntStateOf(0)
    var finished by mutableStateOf(false)
    var finishedAt = 0L
    private var recorded = false

    init {
        if (demo) playDemo()
    }

    private fun makeRun(level: DoublePinyinPracticeLevel) = DoublePinyinPracticeRun(
        scheme, level,
        DoublePinyinPracticeItem.pick(
            DoublePinyinPracticePools.pool(context, level), state.missed[level].orEmpty(), state.mastered[level].orEmpty().toSet(),
        ),
    )

    val nextLevel: DoublePinyinPracticeLevel? get() = DoublePinyinPracticePools.next(context, level, state)

    /** 按了一个字母。返回 true 是按错了（震一下）。 */
    fun press(key: Char): Boolean {
        if (finished || key.lowercaseChar() !in 'a'..'z') return false
        wrong = null
        wrongKey = null
        val outcome = run.press(key)
        version++
        when (outcome) {
            DoublePinyinPracticeRun.Outcome.Right, DoublePinyinPracticeRun.Outcome.NextCharacter -> {}
            is DoublePinyinPracticeRun.Outcome.Mistake -> {
                wrong = outcome.wrong
                wrongKey = key.lowercaseChar()
                wrongToken++
                return true
            }
            DoublePinyinPracticeRun.Outcome.Finished -> finish()
        }
        return false
    }

    private fun finish() {
        saveIfNeeded()
        finishedAt = System.currentTimeMillis()
        finished = true
    }

    fun saveIfNeeded() {
        if (recorded || run.keys <= 0) return
        recorded = true
        state = run.record(practiceStore.load())
        practiceStore.save(state)
    }

    fun restart(next: DoublePinyinPracticeLevel) {
        level = next
        run = makeRun(next)
        wrong = null
        wrongKey = null
        recorded = false
        finished = false
        version++
    }

    /** debug 截图：10 个字按完，其中 3 个字各按错一下（不记进练习记录）。 */
    private fun playDemo() {
        val items = run.items.take(10)
        run = DoublePinyinPracticeRun(scheme, level, items, started = System.currentTimeMillis() - 95_000)
        var index = 0
        while (!run.isFinished) {
            val syllable = run.currentSyllable ?: break
            val code = scheme.code(syllable) ?: break
            if (run.typed.isEmpty() && index in setOf(1, 4, 7)) {
                val position = if (index == 4) 0 else 1
                if (position == 1) run.press(code[0])
                val codes = listOf(code) + scheme.codes.firstOrNull { it.syllable == syllable }?.alternates.orEmpty()
                val bad = "qwertyuiopasdfghjklzxcvbnm".first { c -> codes.none { it.startsWith(run.typed + c) } }
                run.press(bad)
                if (position == 0) run.press(code[0])
                run.press(code[1])
            } else {
                code.forEach { run.press(it) }
            }
            index++
        }
        recorded = true
        finishedAt = System.currentTimeMillis()
        finished = true
    }
}

/** ②③④ 练一组：上面出字，下面是用户自己的键盘；练完给结果（iOS fullScreenCover）。 */
@Composable
fun DoublePinyinPracticeSessionScreen(level: DoublePinyinPracticeLevel, onClose: () -> Unit, demo: Boolean = false) {
    val context = LocalContext.current
    val settings by Prefs.settings.collectAsState()
    val session = remember {
        PracticeSession(context, Scheme.fromId(settings.doublePinyin?.raw) ?: Scheme.FLYPY, level, demo)
    }
    val view = LocalView.current
    // 离开练习页（关掉、返回键）：按过的照样记一组（iOS onDisappear）。
    DisposableEffect(session) { onDispose { session.saveIfNeeded() } }
    // 按错的红格 1 秒后清空，只重按这一下（SP10 ③）。
    LaunchedEffect(session.wrongToken) {
        if (session.wrong != null) {
            delay(1_000)
            session.wrong = null
            session.wrongKey = null
        }
    }
    // 练完收起键盘；再来一组时练习框重新拉起键盘。
    LaunchedEffect(session.finished) {
        if (session.finished) view.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopBar(session, onClose)
            if (session.finished) Results(session) else Practice(session) { wrongPress ->
                if (wrongPress) {
                    view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.KEYBOARD_TAP)
                }
            }
        }
    }
}

@Composable
private fun TopBar(session: PracticeSession, onClose: () -> Unit) {
    val run = session.run
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                if (session.finished) stringResource(R.string.dp_practice_done, session.level.shortTitle())
                else "${session.level.shortTitle()} · ${run.doneCharacters} / ${run.totalCharacters}",
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            )
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.dp_practice_close), tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (!session.finished) {
            LinearProgressIndicator(
                progress = { run.doneCharacters.toFloat() / maxOf(run.totalCharacters, 1) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                trackColor = PracticeColors.track(appIsDark()),
            )
        }
    }
}

// MARK: ②③ 练习中、按错

/**
 * 练习卡片的尺寸。键盘弹出后剩下的高度不到 [NEEDED] 时用紧凑的一套（小屏手机，320×640 上照 iOS 的尺寸会把下面的提示语
 * 压到键盘底下，CI 截图看到的），再不够（横屏）就让卡片能上下滑。
 */
private class PracticeMetrics(
    val top: Dp, val padding: Dp, val spacing: Dp, val character: List<TextUnit>, val syllable: TextUnit,
    val cellWidth: Dp, val cellHeight: Dp, val cellText: TextUnit, val cellsTop: Dp,
) {
    companion object {
        val NEEDED = 290.dp
        val regular = PracticeMetrics(14.dp, 22.dp, 10.dp, listOf(64.sp, 52.sp, 30.sp), 22.sp, 52.dp, 58.dp, 26.sp, 4.dp)
        val compact = PracticeMetrics(8.dp, 12.dp, 6.dp, listOf(48.sp, 40.sp, 24.sp), 18.sp, 46.dp, 50.dp, 22.sp, 0.dp)
    }
}

@Composable
private fun Practice(session: PracticeSession, onPressed: (wrong: Boolean) -> Unit) {
    val run = session.run
    val dark = appIsDark()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val m = if (maxHeight < PracticeMetrics.NEEDED) PracticeMetrics.compact else PracticeMetrics.regular
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val item = run.currentItem
            val syllable = run.currentSyllable
            if (item != null && syllable != null) {
                Column(
                    Modifier
                        .padding(horizontal = 16.dp)
                        .padding(top = m.top)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp))
                        .padding(vertical = m.padding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(m.spacing),
                ) {
                    CharacterLine(item, run.characterIndex, m)
                    Text(syllable, fontSize = m.syllable, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.padding(top = m.cellsTop), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Cell(session, 0, dark, m)
                        Cell(session, 1, dark, m)
                    }
                    Box(Modifier.heightIn(min = 24.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Status(session, syllable, dark)
                    }
                }
            }
            // 把键盘拉起来的输入框：看不见，里面只放这个字已经按对的键（键盘的「跟着按键变」看得到）。
            PracticeKeyField(run.typed, Modifier.size(1.dp).alpha(0.02f).clearAndSetSemantics {}) { key -> onPressed(session.press(key)) }
        }
    }
}

/** 字大字显示；词组、短句里当前这个字是深的，别的字灰。 */
@Composable
private fun CharacterLine(item: DoublePinyinPracticeItem, current: Int, m: PracticeMetrics) {
    val characters = item.characters
    val size = when {
        characters.size == 1 -> m.character[0]
        characters.size <= 4 -> m.character[1]
        else -> m.character[2]
    }
    val primary = MaterialTheme.colorScheme.onSurface
    val faded = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val text = buildAnnotatedString {
        characters.forEachIndexed { index, character ->
            withStyle(SpanStyle(color = if (index == current || characters.size == 1) primary else faded)) { append(character) }
        }
    }
    Text(text, Modifier.padding(horizontal = 16.dp), fontSize = size, lineHeight = size * 1.2f, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
}

@Composable
private fun Cell(session: PracticeSession, index: Int, dark: Boolean, m: PracticeMetrics) {
    val typed = session.run.typed
    val isWrong = session.wrongKey != null && index == typed.length
    val letter = when {
        index < typed.length -> typed[index].toString()
        isWrong -> session.wrongKey.toString()
        else -> ""
    }
    val current = index == typed.length && !isWrong
    val red = PracticeColors.red(dark)
    val color = when {
        isWrong -> red
        index < typed.length -> PracticeColors.green
        current -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val fill = when {
        isWrong -> red.copy(alpha = 0.1f)
        index < typed.length -> PracticeColors.green.copy(alpha = 0.1f)
        else -> PracticeColors.emptyCell(dark)
    }
    Box(
        Modifier
            .size(m.cellWidth, m.cellHeight)
            .background(fill, RoundedCornerShape(10.dp))
            .border(BorderStroke(2.dp, color), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, fontSize = m.cellText, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = color)
    }
}

@Composable
private fun Status(session: PracticeSession, syllable: String, dark: Boolean) {
    val wrong = session.wrong
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    when {
        wrong != null -> {
            // 「按成了 ing，iang 在 [l]」：键帽嵌在句子里（日文键帽后面还有字）。
            val template = stringResource(R.string.dp_practice_wrong, wrong.got, wrong.unit, "\u0000")
            val text = buildAnnotatedString {
                append(template.substringBefore('\u0000'))
                appendInlineContent("key", wrong.key.toString())
                append(template.substringAfter('\u0000', ""))
            }
            val keycap = InlineTextContent(Placeholder(1.6.em, 1.5.em, PlaceholderVerticalAlign.Center)) {
                PracticeKeycap(wrong.key.toString(), 12.sp)
            }
            Text(text, fontSize = 15.sp, color = PracticeColors.red(dark), textAlign = TextAlign.Center, inlineContent = mapOf("key" to keycap))
        }
        session.run.typed.length == 1 -> {
            val (first, second) = DoublePinyinPracticeRun.units(syllable)
            Text(
                if (Scheme.split(syllable).first.isEmpty()) stringResource(R.string.dp_practice_first_ok, second)
                else stringResource(R.string.dp_practice_initial_ok, first, second),
                fontSize = 15.sp, color = secondary, textAlign = TextAlign.Center,
            )
        }
        else -> Text(stringResource(R.string.dp_practice_prompt), fontSize = 15.sp, color = secondary, textAlign = TextAlign.Center)
    }
}

/**
 * 把键盘拉起来的输入框（iOS PracticeKeyField）：普通文字框、回车「前往」、不要联想，EditorInfo 里带练习框的标记，飞地键盘认这个。
 * 框里只放这个字已经按对的键，键盘的「跟着按键变」看得到；键盘送来的字母都不真的写进去，交给 onKey。
 */
@SuppressLint("ViewConstructor")
private class PracticeEditText(context: Context) : EditText(context) {
    var onKey: (Char) -> Unit = {}

    private fun deliver(text: CharSequence) {
        for (c in text) if (c.lowercaseChar() in 'a'..'z') onKey(c)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.privateImeOptions = DoublePinyinPracticeLink.MARKER
        return object : InputConnectionWrapper(base, true) {
            /** 别的键盘先把字母放在「正在输入」里：只交新多出来的。 */
            private var composing = ""

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val t = text?.toString().orEmpty()
                deliver(if (composing.isNotEmpty() && t.startsWith(composing)) t.substring(composing.length) else t)
                composing = ""
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val t = text?.toString().orEmpty()
                deliver(if (t.startsWith(composing)) t.substring(composing.length) else t)
                composing = t
                return true
            }

            override fun finishComposingText(): Boolean {
                composing = ""
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) event.unicodeChar.takeIf { it > 0 }?.let { deliver(it.toChar().toString()) }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = true
            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) = true
            override fun performEditorAction(editorAction: Int) = true
        }
    }

    // 实体键盘的字母不走 InputConnection。
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val c = event.unicodeChar
        if (c > 0 && c.toChar().lowercaseChar() in 'a'..'z') {
            onKey(c.toChar())
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
private fun PracticeKeyField(typed: String, modifier: Modifier, onKey: (Char) -> Unit) {
    AndroidView(
        factory = { context ->
            PracticeEditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
                isCursorVisible = false
                background = null
                setTextColor(android.graphics.Color.TRANSPARENT)
                isFocusableInTouchMode = true
                post {
                    requestFocus()
                    context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
                }
            }
        },
        modifier = modifier,
        update = { field ->
            field.onKey = onKey
            val text = field.text
            if (text.toString() != typed) {
                text.replace(0, text.length, typed)
                field.setSelection(typed.length)
            }
            if (!field.hasFocus()) field.post { field.requestFocus() }
        },
    )
}

// MARK: ④ 一组练完

@Composable
private fun Results(session: PracticeSession) {
    val run = session.run
    val seconds = ((session.finishedAt - run.started) / 1000.0).roundToInt()
    val minutes = maxOf(seconds / 60.0, 1.0 / 60)
    val perMinute = (run.doneCharacters / minutes).roundToInt()
    val duration = if (seconds >= 60) stringResource(R.string.dp_practice_min_sec, (seconds / 60).toString(), (seconds % 60).toString())
    else stringResource(R.string.dp_practice_sec, seconds.toString())
    val card = MaterialTheme.colorScheme.surfaceContainer
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            Modifier.fillMaxWidth().background(card, RoundedCornerShape(16.dp)).padding(vertical = 22.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.dp_practice_this_set), fontSize = 15.sp, color = secondary)
            Text("${(run.accuracy * 100).roundToInt()}%", fontSize = 56.sp, lineHeight = 64.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.dp_practice_stats, perMinute.toString(), duration), fontSize = 15.sp, color = secondary, textAlign = TextAlign.Center)
        }
        if (run.missedCharacters.isNotEmpty()) {
            Text(stringResource(R.string.dp_practice_missed), Modifier.padding(start = 4.dp), fontSize = 13.sp, color = secondary)
            // iOS LazyVGrid(.adaptive(minimum: 140))：一行放得下几个放几个，每个一样宽。
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = maxOf(1, ((maxWidth.value + 8) / (140 + 8)).toInt())
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (row in run.missedCharacters.chunked(columns)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (entry in row) {
                                Row(
                                    Modifier.weight(1f).background(card, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${entry.character} ${entry.syllable}", Modifier.weight(1f), fontSize = 15.sp, maxLines = 1)
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        for (key in entry.code) PracticeKeycap(key.toString(), 11.sp)
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        PrimaryButton(stringResource(R.string.dp_practice_again)) { session.restart(session.level) }
        session.nextLevel?.let { next ->
            PracticeCardButton(stringResource(R.string.dp_practice_try, next.shortTitle())) { session.restart(next) }
        }
    }
}

/**
 * debug 截图：放一份假的练习记录（最近 7 天练过几组、老按错 l→iang 这几个）。wordsMastered：词组练会几个，
 * 默认 250（六成多，短句解锁）；给 100 看短句没解锁时那一行。
 */
fun seedDemoPractice(context: Context, wordsMastered: Int = 250) {
    val now = System.currentTimeMillis()
    val words = DoublePinyinPracticePools.pool(context, DoublePinyinPracticeLevel.WORDS)
    val basic = DoublePinyinPracticePools.pool(context, DoublePinyinPracticeLevel.BASIC)
    val state = DoublePinyinPracticeState(
        sessions = listOf(
            DoublePinyinPracticeState.Session(now - 3 * 86_400_000L, DoublePinyinPracticeLevel.BASIC, 30, 66, 6, 140.0),
            DoublePinyinPracticeState.Session(now - 86_400_000L, DoublePinyinPracticeLevel.WORDS, 30, 64, 4, 110.0),
            DoublePinyinPracticeState.Session(now - 3_600_000L, DoublePinyinPracticeLevel.WORDS, 31, 66, 3, 95.0),
        ),
        mistakes = mapOf("l|iang" to 5, "k|ing" to 3, "v|zh" to 2, "d|uang" to 1),
        mastered = mapOf(
            DoublePinyinPracticeLevel.BASIC to basic.take(640).map { it.text },
            DoublePinyinPracticeLevel.WORDS to words.take(wordsMastered).map { it.text },
        ),
        lastLevel = DoublePinyinPracticeLevel.WORDS,
    )
    practiceStore.save(state)
}

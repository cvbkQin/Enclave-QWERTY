package cn.enclavekb.enclave.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.aiapp.AiRoute
import cn.enclavekb.enclave.aiapp.rememberStyleEditorOwner
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs

/** 页面。底部五个标签（首页、接口和提示词、历史、键盘、设置，照 iOS），其他页从标签页推进去。 */
sealed interface Route {
    data object Setup : Route
    /** 第一次打开、看完隐私说明后进的首次设置：底部多「暂时跳过，只用打字」。 */
    data object SetupGuide : Route
    /** 设置 › 隐私（iOS PrivacyView）。 */
    data object Privacy : Route
    /** 隐私政策全文（离线）。 */
    data object PrivacyPolicy : Route
    /** 第一次打开时的隐私说明页（CI 截图用；平时由 AppRoot 在没看过时整页显示）。 */
    data object PrivacyWelcome : Route
    data object Dicts : Route
    /** 词库 › 热门词库、导入的词库（iOS HotDictsView、ImportedDictsView）。 */
    data object HotDicts : Route
    data object ImportedDicts : Route
    data object GameDicts : Route
    data class DictFamily(val family: String) : Route
    data object Words : Route
    data object Phrases : Route
    /** 常用词、常用语的编辑页，备份的导出面板（07-11）：只给 CI 截图直接打开。 */
    data object WordsEdit : Route
    data object PhrasesEdit : Route
    data object BackupExport : Route
    data object BackupExportKeys : Route
    data object BackupRestoreKeys : Route
    data object WordsImport : Route
    /** 剪贴板设置（07-9）：在「键盘」页签最下面一组，不是单独一页。打开它就是切到「键盘」页签、滚到那一组；consent：再弹自动保存的同意卡（CI 截图用）。 */
    data class Clipboard(val consent: Boolean = false) : Route
    data object Fuzzy : Route
    /** 键盘 → 双拼方案（iOS DoublePinyinView）。 */
    data object DoublePinyin : Route
    /** 键盘 › 按键判定（07-4，iOS TouchCalibrationView）。 */
    data object TouchCalibration : Route
    /** 双拼方案 › 双拼练习（07-4，iOS DoublePinyinPracticeView）。 */
    data object DoublePinyinPractice : Route
    /** 练一组（iOS fullScreenCover）。demo：debug 截图用，直接放一组练完的。 */
    data class DoublePinyinPracticeSession(
        val level: cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeLevel,
        val demo: Boolean = false,
    ) : Route
    data object Voice : Route
    data object Backup : Route
    data object Language : Route
    data object Diagnostics : Route
    data class DiagnosticDetail(val id: String) : Route
    data object Feedback : Route
    data object About : Route
    data object Licenses : Route
    data class LicenseText(val title: String, val asset: String?, val text: String?) : Route
    data object TestTools : Route
    /** AI 相关的二级页（07-8）。 */
    data class Ai(val route: cn.enclavekb.enclave.aiapp.AiRoute) : Route
}

/** 按名字找不带参数的页面（MainActivity 的 enclave.route，CI 截图直接打开某一页）。 */
fun routeNamed(name: String): Route? = when (name) {
    "Setup" -> Route.Setup
    "SetupGuide" -> Route.SetupGuide
    "Privacy" -> Route.Privacy
    "PrivacyPolicy" -> Route.PrivacyPolicy
    "PrivacyWelcome" -> Route.PrivacyWelcome
    "Dicts" -> Route.Dicts
    "HotDicts" -> Route.HotDicts
    "ImportedDicts" -> Route.ImportedDicts
    "GameDicts" -> Route.GameDicts
    "Words" -> Route.Words
    "Phrases" -> Route.Phrases
    "WordsEdit" -> Route.WordsEdit
    "PhrasesEdit" -> Route.PhrasesEdit
    "BackupExport" -> Route.BackupExport
    "BackupExportKeys" -> Route.BackupExportKeys
    "BackupRestoreKeys" -> Route.BackupRestoreKeys
    "WordsImport" -> Route.WordsImport
    "Clipboard" -> Route.Clipboard()
    "ClipboardConsent" -> Route.Clipboard(consent = true)
    "Fuzzy" -> Route.Fuzzy
    "DoublePinyin" -> Route.DoublePinyin
    "TouchCalibration" -> Route.TouchCalibration
    "DoublePinyinPractice" -> Route.DoublePinyinPractice
    "DoublePinyinPracticeSession" -> Route.DoublePinyinPracticeSession(cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeLevel.BASIC)
    "DoublePinyinPracticeResults" -> if (cn.enclavekb.enclave.BuildConfig.DEBUG) {
        Route.DoublePinyinPracticeSession(cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeLevel.BASIC, demo = true)
    } else null
    "Voice" -> Route.Voice
    "Backup" -> Route.Backup
    "Language" -> Route.Language
    "Diagnostics" -> Route.Diagnostics
    "Feedback" -> Route.Feedback
    "About" -> Route.About
    "Licenses" -> Route.Licenses
    "TestTools" -> Route.TestTools
    "AiApi" -> Route.Ai(cn.enclavekb.enclave.aiapp.AiRoute.Api(answer = false))
    "AiAnswerApi" -> Route.Ai(cn.enclavekb.enclave.aiapp.AiRoute.Api(answer = true))
    "AiRecent" -> Route.Ai(cn.enclavekb.enclave.aiapp.AiRoute.Recent(answer = false))
    "AiEditorNew" -> Route.Ai(cn.enclavekb.enclave.aiapp.AiRoute.Editor(answer = false, id = null))
    "AiCommonUrls" -> Route.Ai(cn.enclavekb.enclave.aiapp.AiRoute.Editor(answer = false, id = null, commonUrls = true))
    "AiHistorySettings" -> Route.Ai(cn.enclavekb.enclave.aiapp.AiRoute.HistorySettings)
    else -> null
}

enum class Tab(@StringRes val title: Int, @DrawableRes val icon: Int) {
    HOME(R.string.tab_home, R.drawable.ic_home),
    AI(R.string.tab_ai, R.drawable.ic_ai),
    HISTORY(R.string.tab_history, R.drawable.ic_history),
    KEYBOARD(R.string.tab_keyboard, R.drawable.ic_keyboard),
    SETTINGS(R.string.tab_settings, R.drawable.ic_tune),
}

/** 主 App 回到前台时加一：页面读它来刷新输入法是否启用、是不是默认这类系统状态。 */
object ResumeTick {
    var value by mutableIntStateOf(0)
}

/**
 * 每个标签各记各的页面（iOS 每个页签一个 NavigationStack）：在「设置 › 语言」时从键盘「去配置」跳到 AI › 润色接口，
 * 返回回到「接口和提示词」，再点「设置」还停在「语言」（02 复查 #207）。
 */
class Navigator(initial: Route?, initialTab: Tab = Tab.HOME) {
    private val stacks = Tab.entries.associateWith { mutableStateListOf<Route>() }
    var tab by mutableStateOf(initialTab)

    /** 现在这个标签的页面栈。 */
    val stack: androidx.compose.runtime.snapshots.SnapshotStateList<Route> get() = stacks.getValue(tab)

    /** 某个标签的页面栈。 */
    fun stackOf(tab: Tab): List<Route> = stacks.getValue(tab)

    init {
        initial?.let { stacks.getValue(initialTab).add(it) }
    }

    fun push(route: Route) { stack.add(route) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    /** 哪个标签的页面栈里还有这一页（热门词库页看自己是不是被关掉了：点进二级页、换标签都还在）。 */
    fun contains(route: Route) = stacks.values.any { route in it }
}

/**
 * App 已经开着时又收到的打开请求（键盘里「去配置」「添加风格」，07-8）：换到这个标签、这一页。
 * 和冷启动的 enclave.route、enclave.tab 一样；serial 每来一次加一，同一个请求再来也会再换一次。
 */
data class AppLink(val route: Route?, val tab: String?, val serial: Int)

/** 标签名：AI_PROMPTS 是「接口和提示词」标签的「提示词」那一栏。 */
private fun tabNamed(name: String?): Tab? = Tab.entries.firstOrNull { it.name == (if (name == "AI_PROMPTS") Tab.AI.name else name) }

/** 一屏：某个标签的首页（depth 0、route null），或这个标签页面栈里的第 depth 页。转场、留滚动位置都按它算。 */
private data class Screen(val tab: Tab, val depth: Int, val route: Route?) {
    val isRoot: Boolean get() = route == null

    /** 留滚动位置用的键：同一个标签、同一层、同一页。 */
    val key: String get() = if (route == null) "root/${tab.name}" else "page/${tab.name}/$depth/${route.javaClass.name}/${route.hashCode()}"
}

/** 整屏盖上来的页（iOS fullScreenCover）：从下面升上来，不是从右边滑进来。 */
private val Route.isSheet: Boolean get() = this is Route.DoublePinyinPracticeSession

/**
 * testTools：P0 的试打和按键耗时页（保留给测试用，从「设置」最下面进）。link：App 开着时又收到的打开请求。
 * welcome：没看过隐私说明时先整页显示它（iOS PrivacyWelcomeView），同意或选了基础功能以后，首次设置没做完的进首次设置。
 * 换页都有转场（[Motion]，T128）。
 */
@Composable
fun AppRoot(startRoute: Route?, initialTab: String? = null, welcome: Boolean = false, link: AppLink? = null, testTools: @Composable (onBack: () -> Unit) -> Unit) {
    // 07-9：剪贴板设置在「键盘」页签里，不进页面栈。
    val clipboardStart = startRoute as? Route.Clipboard
    val startTab = (if (clipboardStart != null) Tab.KEYBOARD else tabNamed(initialTab)) ?: Tab.HOME
    val editorOwner = rememberStyleEditorOwner()
    val draftOwner = cn.enclavekb.enclave.aiapp.rememberEditorDraftOwner()
    val nav = remember { editorOwner.navigator ?: draftOwner.navigator ?: Navigator(startRoute.takeUnless { it is Route.Clipboard }, startTab) }
    val style = nav.stackOf(Tab.AI).filterIsInstance<Route.Ai>().mapNotNull { it.route as? AiRoute.Style }.lastOrNull()
    val editors = Tab.entries.flatMap { tab ->
        nav.stackOf(tab).filterIsInstance<Route.Ai>().mapNotNull { it.route as? AiRoute.Editor }
    }
    SideEffect {
        editorOwner.track(nav, style)
        draftOwner.track(nav, editors)
    }
    var showsWelcome by rememberSaveable { mutableStateOf(welcome) }
    val slide = rememberSlide()
    // 隐私说明看完进 App（多半接着是首次设置）：和进下一页一样。
    // 最底下垫一层页面底色：转场里两页都半透明时露出来的是它。窗口主题是浅色（App 的深浅色可以和系统不一样，窗口跟不了），
    // 不垫的话深色下每次换页、换标签都闪一下白（12-13 深色录屏，约 0.1 秒）。
    AnimatedContent(
        showsWelcome,
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        transitionSpec = { Motion.forward(slide) },
        label = "welcome",
    ) { welcomeShown ->
        if (welcomeShown) WelcomeFlow(nav) { showsWelcome = false }
        else MainFlow(nav, startTab, initialTab, clipboardStart, link, testTools)
    }
}

/** 第一次打开的隐私说明（iOS PrivacyWelcomeView），可以点进隐私政策全文。 */
@Composable
private fun WelcomeFlow(nav: Navigator, onDone: () -> Unit) {
    val slide = rememberSlide()
    val policy = nav.stack.lastOrNull() == Route.PrivacyPolicy
    BackHandler(enabled = policy) { nav.pop() }
    AnimatedContent(
        policy,
        Modifier.fillMaxSize(),
        transitionSpec = { (if (targetState) Motion.forward(slide) else Motion.backward(slide)) },
        label = "welcome-policy",
    ) { showsPolicy ->
        if (showsPolicy) {
            PrivacyPolicyScreen { if (nav.stack.lastOrNull() == Route.PrivacyPolicy) nav.pop() }
        } else {
            PrivacyWelcomeScreen(
                onDone = onDone,
                // 同意了才接着进首次设置（iOS showSetupGuideIfNeeded）；选「仅使用基础功能」的直接到首页，首页自己会显示没做完的两步。
                onAgree = { if (SetupProgress.opensGuide(agreed = true, seen = Prefs.bool(PrefKeys.setupSeen), aiConfigured = aiConfigured())) nav.push(Route.SetupGuide) },
                openPolicy = { if (nav.stack.lastOrNull() != Route.PrivacyPolicy) nav.push(Route.PrivacyPolicy) },
            )
        }
    }
}

@Composable
private fun MainFlow(
    nav: Navigator,
    startTab: Tab,
    initialTab: String?,
    clipboardStart: Route.Clipboard?,
    link: AppLink?,
    testTools: @Composable (onBack: () -> Unit) -> Unit,
) {
    remember { if (initialTab == "AI_PROMPTS") cn.enclavekb.enclave.aiapp.aiTabStartSegment = 1 }
    remember { clipboardStart?.let { clipboardGroupStart = if (it.consent) ClipboardStart.CONSENT else ClipboardStart.SCROLL } }
    var tabName by rememberSaveable { mutableStateOf(startTab.name) }
    // 换标签：先改 nav.tab，紧接着 push 的页面进新标签的栈（首页小卡「去键盘页某一页」）。
    val selectTab: (Tab) -> Unit = { tab ->
        tabName = tab.name
        nav.tab = tab
    }
    LaunchedEffect(link) {
        val l = link ?: return@LaunchedEffect
        // 只清要去的那个标签的栈：别的标签停在哪一页还停在哪一页。
        tabNamed(l.tab)?.let(selectTab)
        nav.stack.clear()
        l.route?.let(nav::push)
    }
    nav.tab = Tab.valueOf(tabName)
    // 没同意隐私政策时点了下载在线词库（02，照 iOS）。
    val dictPrompt by cn.enclavekb.enclave.settings.PrivacyConsent.dictPrompt.collectAsState()
    if (dictPrompt) {
        val close = { cn.enclavekb.enclave.settings.PrivacyConsent.dictPrompt.value = false }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.dicts_privacy_alert_title)) },
            text = { Text(stringResource(R.string.dicts_privacy_alert_message)) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { close(); nav.push(Route.PrivacyWelcome) }) { Text(stringResource(R.string.privacy_read_agree)) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    // 没同意隐私政策时点了测试连接、拉取模型、联网测试（07-8，iOS needsPrivacy）：「阅读并同意」进隐私说明页，同意后返回原来那页。
    cn.enclavekb.enclave.aiapp.AiPrivacyAlert { nav.push(Route.PrivacyWelcome) }

    // 打开剪贴板设置：换到「键盘」页签、滚到那一组，它自己不是一页。
    val top = nav.stack.lastOrNull()
    if (top is Route.Clipboard) {
        LaunchedEffect(top) {
            clipboardGroupStart = if (top.consent) ClipboardStart.CONSENT else ClipboardStart.SCROLL
            nav.stack.clear()
            tabName = Tab.KEYBOARD.name
        }
    }
    val pages = nav.stack.filter { it !is Route.Clipboard }
    val screen = Screen(nav.tab, pages.size, pages.lastOrNull())
    /** 返回以后是哪一屏：标签首页上没有（交给系统，退出 App）。 */
    val below = if (pages.isEmpty()) null else Screen(nav.tab, pages.size - 1, pages.getOrNull(pages.size - 2))

    val editorOwner = rememberStyleEditorOwner()
    val current by rememberUpdatedState(screen)
    val belowNow by rememberUpdatedState(below)
    val seekable = remember { SeekableTransitionState(screen) }
    val transition = rememberTransition(seekable, label = "page")
    /** 这次返回是跟着手势走的（预测性返回）：转场用 [Motion.gestureBack]。 */
    var gesture by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(screen) {
        seekable.animateTo(screen)
        gesture = false
    }
    // 返回：返回键、返回手势都走这里（盖上来的编辑页自己的返回在它们自己里面，先收到）。
    // 安卓 14 起的返回手势一路报进度：页面跟着手指走，松手接着放完再出栈，手指退回去就放回去。
    PredictiveBackHandler(enabled = below != null) { events ->
        val from = current
        val to = belowNow
        // 进度一定要收完（PredictiveBackHandler 的要求），哪怕没有下面那屏。
        if (to == null) {
            events.collect {}
            return@PredictiveBackHandler
        }
        try {
            events.collect { event ->
                gesture = true
                seekable.seekTo(event.progress, targetState = to)
            }
            if (current == from) {
                val style = (from.route as? Route.Ai)?.route as? AiRoute.Style
                if (style == null) nav.pop() else editorOwner.systemBack(style) { saved ->
                    if (nav.stack.lastOrNull() == from.route) {
                        if (saved) nav.pop() else scope.launch {
                            seekable.animateTo(from)
                            gesture = false
                        }
                    }
                }
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            // 手指退回去了：放回原来那页。
            scope.launch {
                seekable.animateTo(from)
                if (seekable.currentState != current || seekable.targetState != current) seekable.snapTo(current)
                gesture = false
            }
            throw e
        }
    }

    // 页面的滚动位置、填了一半的字（rememberSaveable 的）：进下一页再回来、换标签再换回来都还在；出了栈的页丢掉。
    val holder = rememberSaveableStateHolder()
    val provided = remember { mutableSetOf<String>() }
    SideEffect {
        val live = Tab.entries.flatMapTo(mutableSetOf()) { t ->
            nav.stackOf(t).filter { it !is Route.Clipboard }.mapIndexed { i, r -> Screen(t, i + 1, r).key }
        }
        provided.removeAll { key -> (key.startsWith("page/") && key !in live).also { gone -> if (gone) holder.removeState(key) } }
    }
    val slide = rememberSlide()
    transition.AnimatedContent(
        Modifier.fillMaxSize(),
        transitionSpec = {
            val from = initialState
            val to = targetState
            when {
                from.tab != to.tab -> Motion.fadeThrough()
                to.depth > from.depth -> if (to.route?.isSheet == true) Motion.sheetUp() else Motion.forward(slide)
                to.depth < from.depth -> when {
                    from.route?.isSheet == true -> Motion.sheetDown()
                    gesture -> Motion.gestureBack(slide)
                    else -> Motion.backward(slide)
                }
                // 同一层换了一页（键盘里「去配置」直接换到另一页）。
                else -> Motion.fadeThrough()
            }
        },
        // 四个标签首页之间换是首页里面自己淡出淡入（页签栏不动），这里当成同一屏。
        contentKey = { if (it.isRoot) "root" else it.key },
    ) { shown ->
        // 正在退场、或返回手势里垫在底下的那屏不接受点按：连点两下不会推进去两页，退场途中点返回不会多退一页。
        val active = { shown == current }
        val back = { if (active()) nav.pop() }
        val push: (Route) -> Unit = { if (active()) nav.push(it) }
        if (shown.isRoot) {
            TabRoots(shown.tab, holder, link?.serial ?: 0, push, onSelectTab = { if (active()) selectTab(it) }) { tab, route ->
                // 首页的卡去别的标签（iOS router.openKeyboard(page) / openAI）：那个标签回到第一页，再推入要去的那页。
                if (active()) {
                    selectTab(tab)
                    nav.stack.clear()
                    route?.let(nav::push)
                }
            }
        } else {
            val key = shown.key
            provided += key
            holder.SaveableStateProvider(key) {
                PageContent(shown.route!!, back, push, { nav.contains(Route.HotDicts) }, testTools)
            }
        }
    }
}

/** 底部五个标签的首页：换标签时内容淡出淡入，页签栏一直在下面不动。 */
@Composable
private fun TabRoots(
    tab: Tab,
    holder: androidx.compose.runtime.saveable.SaveableStateHolder,
    linkSerial: Int,
    push: (Route) -> Unit,
    onSelectTab: (Tab) -> Unit,
    openTab: (Tab, Route?) -> Unit,
) {
    var barHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    // 标签页自己的 Scaffold 底下放一块和页签栏一样高的空位，真的页签栏盖在上面，换标签时不跟着淡出淡入。
    val barSpace = @Composable {
        Box(Modifier.heightIn(min = with(density) { barHeight.toDp() }).clearAndSetSemantics {}) {
            NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp) {}
        }
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            tab,
            Modifier.fillMaxSize(),
            transitionSpec = { Motion.fadeThrough() },
            label = "tab",
        ) { shown ->
            // 收到打开请求时标签页重新来过：「接口和提示词」照请求停在接口或提示词那一栏（aiTabStartSegment）。
            holder.SaveableStateProvider("root/${shown.name}/$linkSerial") {
                when (shown) {
                    Tab.HOME -> HomeScreen(push, openTab, barSpace)
                    Tab.AI -> cn.enclavekb.enclave.aiapp.AiTabScreen({ push(Route.Ai(it)) }, barSpace)
                    Tab.HISTORY -> cn.enclavekb.enclave.aiapp.HistoryTabScreen({ push(Route.Ai(it)) }, barSpace)
                    Tab.KEYBOARD -> KeyboardScreen(push, barSpace)
                    Tab.SETTINGS -> SettingsScreen(push, barSpace)
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = it.height }) {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { onSelectTab(item) },
                        icon = { Icon(painterResource(item.icon), contentDescription = null) },
                        // 「接口和提示词」不折行：放不下就缩字，最小 10（02 对照第 9 条）。
                        label = {
                            androidx.compose.foundation.text.BasicText(
                                stringResource(if (item == Tab.AI && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360) R.string.tab_ai_short else item.title), maxLines = 1, softWrap = false,
                                style = androidx.compose.material3.MaterialTheme.typography.labelMedium.copy(color = androidx.compose.material3.LocalContentColor.current),
                                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 12.sp),
                            )
                        },
                    )
                }
            }
        }
    }
}

/** 页面栈里的一页。 */
@Composable
private fun PageContent(
    route: Route,
    back: () -> Unit,
    push: (Route) -> Unit,
    hotDictsOpen: () -> Boolean,
    testTools: @Composable (onBack: () -> Unit) -> Unit,
) {
    when (route) {
        Route.Setup -> SetupScreen(guide = false, back, push)
        Route.SetupGuide -> SetupScreen(guide = true, back, push)
        Route.Privacy -> PrivacyScreen(back, push)
        Route.PrivacyPolicy -> PrivacyPolicyScreen(back)
        Route.PrivacyWelcome -> PrivacyWelcomeScreen(onDone = back, openPolicy = { push(Route.PrivacyPolicy) })
        Route.Dicts -> DictsScreen(back, push)
        Route.HotDicts -> HotDictsScreen(back, push, hotDictsOpen)
        Route.ImportedDicts -> ImportedDictsScreen(back)
        Route.GameDicts -> GameDictsScreen(back)
        is Route.DictFamily -> DictFamilyScreen(route.family, back)
        Route.Words -> WordsScreen(back)
        Route.Phrases -> PhrasesScreen(back)
        Route.WordsEdit -> WordsScreen(back, startEditing = true)
        Route.PhrasesEdit -> PhrasesScreen(back, startEditing = true)
        Route.BackupExport -> BackupScreen(back, BackupDemo.EXPORT)
        Route.BackupExportKeys -> BackupScreen(back, BackupDemo.EXPORT_KEYS)
        Route.BackupRestoreKeys -> BackupScreen(back, BackupDemo.RESTORE_KEYS)
        Route.WordsImport -> WordsScreen(back, importDemo = true)
        // 不进页面栈，MainFlow 换到「键盘」页签。
        is Route.Clipboard -> Unit
        Route.Fuzzy -> FuzzyScreen(back)
        Route.DoublePinyin -> DoublePinyinScreen(back, push)
        Route.TouchCalibration -> TouchCalibrationScreen(back)
        Route.DoublePinyinPractice -> DoublePinyinPracticeScreen(back) { push(Route.DoublePinyinPracticeSession(it)) }
        is Route.DoublePinyinPracticeSession -> DoublePinyinPracticeSessionScreen(route.level, back, route.demo)
        Route.Voice -> VoiceScreen(back)
        Route.Backup -> BackupScreen(back)
        Route.Language -> LanguageScreen(back)
        Route.Diagnostics -> DiagnosticsScreen(back, push)
        is Route.DiagnosticDetail -> DiagnosticDetailScreen(route.id, back, push)
        Route.Feedback -> FeedbackScreen(back, push)
        Route.About -> AboutScreen(back, push)
        Route.Licenses -> LicensesScreen(back, push)
        is Route.LicenseText -> LicenseTextScreen(route, back)
        Route.TestTools -> testTools(back)
        is Route.Ai -> AiPage(route.route, back) { push(Route.Ai(it)) }
    }
}

@Composable
private fun AiPage(route: cn.enclavekb.enclave.aiapp.AiRoute, back: () -> Unit, push: (cn.enclavekb.enclave.aiapp.AiRoute) -> Unit) {
    when (route) {
        is cn.enclavekb.enclave.aiapp.AiRoute.Api -> cn.enclavekb.enclave.aiapp.ApiPageScreen(route.answer, back, push)
        is cn.enclavekb.enclave.aiapp.AiRoute.Editor -> cn.enclavekb.enclave.aiapp.ConfigEditorScreen(route.answer, route.id, back, route.commonUrls)
        cn.enclavekb.enclave.aiapp.AiRoute.HistorySettings -> cn.enclavekb.enclave.aiapp.HistorySettingsScreen(back)
        is cn.enclavekb.enclave.aiapp.AiRoute.Recent -> cn.enclavekb.enclave.aiapp.RecentRequestsScreen(route.answer, back)
        is cn.enclavekb.enclave.aiapp.AiRoute.Style -> cn.enclavekb.enclave.aiapp.StyleEditorScreen(route.id, route.answer, back)
        is cn.enclavekb.enclave.aiapp.AiRoute.HistoryDetail -> cn.enclavekb.enclave.aiapp.HistoryDetailScreen(route.id, back)
    }
}

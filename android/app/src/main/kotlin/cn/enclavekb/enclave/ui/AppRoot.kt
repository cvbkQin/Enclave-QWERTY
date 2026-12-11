package cn.enclavekb.enclave.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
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

/**
 * testTools：P0 的试打和按键耗时页（保留给测试用，从「设置」最下面进）。link：App 开着时又收到的打开请求。
 * welcome：没看过隐私说明时先整页显示它（iOS PrivacyWelcomeView），同意或选了基础功能以后，首次设置没做完的进首次设置。
 */
@Composable
fun AppRoot(startRoute: Route?, initialTab: String? = null, welcome: Boolean = false, link: AppLink? = null, testTools: @Composable (onBack: () -> Unit) -> Unit) {
    // 07-9：剪贴板设置在「键盘」页签里，不进页面栈。
    val clipboardStart = startRoute as? Route.Clipboard
    val startTab = (if (clipboardStart != null) Tab.KEYBOARD else tabNamed(initialTab)) ?: Tab.HOME
    val nav = remember { Navigator(startRoute.takeUnless { it is Route.Clipboard }, startTab) }
    var showsWelcome by rememberSaveable { mutableStateOf(welcome) }
    if (showsWelcome) {
        val policy = nav.stack.lastOrNull() == Route.PrivacyPolicy
        if (policy) {
            BackHandler { nav.pop() }
            PrivacyPolicyScreen(nav::pop)
        } else {
            PrivacyWelcomeScreen(
                onDone = { showsWelcome = false },
                // 同意了才接着进首次设置（iOS showSetupGuideIfNeeded）；选「仅使用基础功能」的直接到首页，首页自己会显示没做完的两步。
                onAgree = { if (SetupProgress.opensGuide(agreed = true, seen = Prefs.bool(PrefKeys.setupSeen), aiConfigured = aiConfigured())) nav.push(Route.SetupGuide) },
                openPolicy = { nav.push(Route.PrivacyPolicy) },
            )
        }
        return
    }
    remember { if (initialTab == "AI_PROMPTS") cn.enclavekb.enclave.aiapp.aiTabStartSegment = 1 }
    remember { clipboardStart?.let { clipboardGroupStart = if (it.consent) ClipboardStart.CONSENT else ClipboardStart.SCROLL } }
    var tabName by rememberSaveable { mutableStateOf(startTab.name) }
    // 换标签：先改 nav.tab，紧接着 push 的页面进新标签的栈（首页小卡「去键盘页某一页」）。
    val selectTab: (Tab) -> Unit = { tab ->
        tabName = tab.name
        nav.tab = tab
    }
    androidx.compose.runtime.LaunchedEffect(link) {
        val l = link ?: return@LaunchedEffect
        // 只清要去的那个标签的栈：别的标签停在哪一页还停在哪一页。
        tabNamed(l.tab)?.let(selectTab)
        nav.stack.clear()
        l.route?.let(nav::push)
    }
    nav.tab = Tab.valueOf(tabName)
    BackHandler(enabled = nav.stack.isNotEmpty()) { nav.pop() }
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
    val top = nav.stack.lastOrNull()
    if (top != null) {
        val back = nav::pop
        when (top) {
            Route.Setup -> SetupScreen(guide = false, back, nav::push)
            Route.SetupGuide -> SetupScreen(guide = true, back, nav::push)
            Route.Privacy -> PrivacyScreen(back, nav::push)
            Route.PrivacyPolicy -> PrivacyPolicyScreen(back)
            Route.PrivacyWelcome -> PrivacyWelcomeScreen(onDone = back, openPolicy = { nav.push(Route.PrivacyPolicy) })
            Route.Dicts -> DictsScreen(back, nav::push)
            Route.HotDicts -> HotDictsScreen(back, nav::push) { nav.contains(Route.HotDicts) }
            Route.ImportedDicts -> ImportedDictsScreen(back)
            Route.GameDicts -> GameDictsScreen(back)
            is Route.DictFamily -> DictFamilyScreen(top.family, back)
            Route.Words -> WordsScreen(back)
            Route.Phrases -> PhrasesScreen(back)
            Route.WordsEdit -> WordsScreen(back, startEditing = true)
            Route.PhrasesEdit -> PhrasesScreen(back, startEditing = true)
            Route.BackupExport -> BackupScreen(back, BackupDemo.EXPORT)
            Route.BackupExportKeys -> BackupScreen(back, BackupDemo.EXPORT_KEYS)
            Route.BackupRestoreKeys -> BackupScreen(back, BackupDemo.RESTORE_KEYS)
            Route.WordsImport -> WordsScreen(back, importDemo = true)
            is Route.Clipboard -> LaunchedEffect(top) {
                clipboardGroupStart = if (top.consent) ClipboardStart.CONSENT else ClipboardStart.SCROLL
                nav.stack.clear()
                tabName = Tab.KEYBOARD.name
            }
            Route.Fuzzy -> FuzzyScreen(back)
            Route.DoublePinyin -> DoublePinyinScreen(back, nav::push)
            Route.TouchCalibration -> TouchCalibrationScreen(back)
            Route.DoublePinyinPractice -> DoublePinyinPracticeScreen(back) { nav.push(Route.DoublePinyinPracticeSession(it)) }
            is Route.DoublePinyinPracticeSession -> DoublePinyinPracticeSessionScreen(top.level, back, top.demo)
            Route.Voice -> VoiceScreen(back)
            Route.Backup -> BackupScreen(back)
            Route.Language -> LanguageScreen(back)
            Route.Diagnostics -> DiagnosticsScreen(back, nav::push)
            is Route.DiagnosticDetail -> DiagnosticDetailScreen(top.id, back, nav::push)
            Route.Feedback -> FeedbackScreen(back, nav::push)
            Route.About -> AboutScreen(back, nav::push)
            Route.Licenses -> LicensesScreen(back, nav::push)
            is Route.LicenseText -> LicenseTextScreen(top, back)
            Route.TestTools -> testTools(back)
            is Route.Ai -> AiPage(top.route, back) { nav.push(Route.Ai(it)) }
        }
        return
    }
    val bar = @Composable {
        NavigationBar {
            Tab.entries.forEach { tab ->
                NavigationBarItem(
                    selected = nav.tab == tab,
                    onClick = { selectTab(tab) },
                    icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                    // 「接口和提示词」不折行：放不下就缩字，最小 10（02 对照第 9 条）。
                    label = {
                        androidx.compose.foundation.text.BasicText(
                            stringResource(if (tab == Tab.AI && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360) R.string.tab_ai_short else tab.title), maxLines = 1, softWrap = false,
                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium.copy(color = androidx.compose.material3.LocalContentColor.current),
                            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 12.sp),
                        )
                    },
                )
            }
        }
    }
    // 收到打开请求时标签页重新来过：「接口和提示词」照请求停在接口或提示词那一栏（aiTabStartSegment）。
    androidx.compose.runtime.key(link?.serial ?: 0) {
        when (nav.tab) {
            // 首页的卡去别的标签（iOS router.openKeyboard(page) / openAI）：那个标签回到第一页，再推入要去的那页。
            Tab.HOME -> HomeScreen(nav::push, { tab, route -> selectTab(tab); nav.stack.clear(); route?.let(nav::push) }, bar)
            Tab.AI -> cn.enclavekb.enclave.aiapp.AiTabScreen({ nav.push(Route.Ai(it)) }, bar)
            Tab.HISTORY -> cn.enclavekb.enclave.aiapp.HistoryTabScreen({ nav.push(Route.Ai(it)) }, bar)
            Tab.KEYBOARD -> KeyboardScreen(nav::push, bar)
            Tab.SETTINGS -> SettingsScreen(nav::push, bar)
        }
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

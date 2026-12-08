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

/** 页面。底部五个标签（首页、接口和提示词、历史、键盘、设置，照 iOS），其他页从标签页推进去。 */
sealed interface Route {
    data object Setup : Route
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
<<<<<<< HEAD
    data object BackupExportKeys : Route
    data object BackupRestoreKeys : Route
    data object WordsImport : Route
    /** 剪贴板设置（07-9）；consent：一打开就弹自动保存的同意卡（CI 截图用）。 */
=======
    /** 剪贴板设置（07-9）：在「键盘」页签最下面一组，不是单独一页。打开它就是切到「键盘」页签、滚到那一组；consent：再弹自动保存的同意卡（CI 截图用）。 */
>>>>>>> afcb9c26c754973109e73249ccbdfaee57a649a7
    data class Clipboard(val consent: Boolean = false) : Route
    data object Fuzzy : Route
    /** 键盘 → 双拼方案（iOS DoublePinyinView）。 */
    data object DoublePinyin : Route
    /** 键盘 › 按键判定（07-4，iOS TouchCalibrationView）。 */
    data object TouchCalibration : Route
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

class Navigator(initial: Route?) {
    val stack = mutableStateListOf<Route>().apply { initial?.let(::add) }
    var tab by mutableStateOf(Tab.HOME)

    fun push(route: Route) { stack.add(route) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
}

/**
 * App 已经开着时又收到的打开请求（键盘里「去配置」「添加风格」，07-8）：换到这个标签、这一页。
 * 和冷启动的 enclave.route、enclave.tab 一样；serial 每来一次加一，同一个请求再来也会再换一次。
 */
data class AppLink(val route: Route?, val tab: String?, val serial: Int)

/** 标签名：AI_PROMPTS 是「接口和提示词」标签的「提示词」那一栏。 */
private fun tabNamed(name: String?): Tab? = Tab.entries.firstOrNull { it.name == (if (name == "AI_PROMPTS") Tab.AI.name else name) }

/** testTools：P0 的试打和按键耗时页（保留给测试用，从「设置」最下面进）。link：App 开着时又收到的打开请求。 */
@Composable
fun AppRoot(startRoute: Route?, initialTab: String? = null, link: AppLink? = null, testTools: @Composable (onBack: () -> Unit) -> Unit) {
    // 07-9：剪贴板设置在「键盘」页签里，不进页面栈。
    val clipboardStart = startRoute as? Route.Clipboard
    val nav = remember { Navigator(startRoute.takeUnless { it is Route.Clipboard }) }
    remember { if (initialTab == "AI_PROMPTS") cn.enclavekb.enclave.aiapp.aiTabStartSegment = 1 }
    remember { clipboardStart?.let { clipboardGroupStart = if (it.consent) ClipboardStart.CONSENT else ClipboardStart.SCROLL } }
    var tabName by rememberSaveable { mutableStateOf((if (clipboardStart != null) Tab.KEYBOARD else tabNamed(initialTab))?.name ?: Tab.HOME.name) }
    androidx.compose.runtime.LaunchedEffect(link) {
        val l = link ?: return@LaunchedEffect
        tabNamed(l.tab)?.let { tabName = it.name }
        nav.stack.clear()
        l.route?.let(nav::push)
    }
    nav.tab = Tab.valueOf(tabName)
    BackHandler(enabled = nav.stack.isNotEmpty()) { nav.pop() }
    val top = nav.stack.lastOrNull()
    if (top != null) {
        val back = nav::pop
        when (top) {
            Route.Setup -> SetupScreen(back)
            Route.Dicts -> DictsScreen(back, nav::push)
            Route.HotDicts -> HotDictsScreen(back, nav::push)
            Route.ImportedDicts -> ImportedDictsScreen(back)
            Route.GameDicts -> GameDictsScreen(back)
            is Route.DictFamily -> DictFamilyScreen(top.family, back)
            Route.Words -> WordsScreen(back)
            Route.Phrases -> PhrasesScreen(back)
            Route.WordsEdit -> WordsScreen(back, startEditing = true)
            Route.PhrasesEdit -> PhrasesScreen(back, startEditing = true)
<<<<<<< HEAD
            Route.BackupExport -> BackupScreen(back, BackupDemo.EXPORT)
            Route.BackupExportKeys -> BackupScreen(back, BackupDemo.EXPORT_KEYS)
            Route.BackupRestoreKeys -> BackupScreen(back, BackupDemo.RESTORE_KEYS)
            Route.WordsImport -> WordsScreen(back, importDemo = true)
            is Route.Clipboard -> ClipboardScreen(back, top.consent)
=======
            Route.BackupExport -> BackupScreen(back, startExport = true)
            is Route.Clipboard -> LaunchedEffect(top) {
                clipboardGroupStart = if (top.consent) ClipboardStart.CONSENT else ClipboardStart.SCROLL
                nav.stack.clear()
                tabName = Tab.KEYBOARD.name
            }
>>>>>>> afcb9c26c754973109e73249ccbdfaee57a649a7
            Route.Fuzzy -> FuzzyScreen(back)
            Route.DoublePinyin -> DoublePinyinScreen(back)
            Route.TouchCalibration -> TouchCalibrationScreen(back)
            Route.Voice -> VoiceScreen(back)
            Route.Backup -> BackupScreen(back)
            Route.Language -> LanguageScreen(back)
            Route.Diagnostics -> DiagnosticsScreen(back, nav::push)
            is Route.DiagnosticDetail -> DiagnosticDetailScreen(top.id, back, nav::push)
            Route.Feedback -> FeedbackScreen(back)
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
                    onClick = { tabName = tab.name },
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
            Tab.HOME -> HomeScreen(nav::push, { tabName = it.name }, bar)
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

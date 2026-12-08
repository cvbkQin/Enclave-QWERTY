package cn.enclavekb.enclave.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.InputLanguage
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.voice.SenseVoiceModel
import cn.enclavekb.enclave.voice.VoiceRecorder
import cn.enclavekb.enclave.words.WordStore

/** 首页（iOS HomeView 的打字部分；AI 的卡片 07-8 加）：没设置好时先提示启用，下面是键盘、词库、常用词的概况。 */
@Composable
fun HomeScreen(push: (Route) -> Unit, openTab: (Tab) -> Unit, bottomBar: @Composable () -> Unit) {
    val status = ImeStatus.current()
    val settings by Prefs.settings.collectAsState()
    val words by WordStore.words.collectAsState()
    val phrases by WordStore.phrases.collectAsState()
    Page(stringResource(R.string.app_name), onBack = null, caption = todayCaption(), bottomBar = bottomBar) {
        if (status.stepsLeft > 0) {
            run { Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { SetupBanner(status) { push(Route.Setup) } } }
        }
        Group(header = stringResource(R.string.tab_keyboard)) {
            val layout = when {
                settings.inputLanguage == InputLanguage.ENGLISH_ONLY -> stringResource(R.string.lang_english_only)
                settings.keyboardLayout == KeyboardLayout.NINE_KEY -> stringResource(R.string.layout_nine_short)
                else -> stringResource(R.string.layout_qwerty_short)
            }
            val fuzzy = if (settings.fuzzyPinyin.isEmpty()) stringResource(R.string.home_fuzzy_off)
            else stringResource(R.string.home_fuzzy_on, settings.fuzzyPinyin.size.toString())
            SettingRow(stringResource(R.string.tab_keyboard), subtitle = "$layout · $fuzzy", icon = R.drawable.ic_keyboard, onClick = { openTab(Tab.KEYBOARD) })
            RowDivider()
            DictionaryRow { push(Route.Dicts) }
            RowDivider()
            SettingRow(
                stringResource(R.string.words_title), icon = R.drawable.ic_book,
                value = if (words.isEmpty()) stringResource(R.string.home_none_yet) else countText(words.size),
                onClick = { push(Route.Words) },
            )
            RowDivider()
            SettingRow(
                stringResource(R.string.phrases_title), icon = R.drawable.ic_star, iconColor = Color(0xFFFF9F0A),
                value = if (phrases.isEmpty()) stringResource(R.string.home_none_yet) else countText(phrases.size),
                onClick = { push(Route.Phrases) },
            )
            RowDivider()
            VoiceRow { push(Route.Voice) }
        }
        Group {
            SettingRow(stringResource(R.string.home_try_typing), icon = R.drawable.ic_checklist, onClick = { push(Route.Setup) })
        }
    }
}

/** 「词库」一行：部署状态、扩展词库个数、有没有整句模型（iOS 首页的拼音行）。 */
@Composable
fun DictionaryRow(onClick: () -> Unit) {
    val deploy by RimeDeployer.state.collectAsState()
    val ext by ExtDictStore.state.collectAsState()
    val grammar by GrammarDownloader.state.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val text = when {
        deploy is RimeDeployer.State.Copying || deploy == RimeDeployer.State.Building -> stringResource(R.string.deploy_running)
        deploy is RimeDeployer.State.Failed -> stringResource(R.string.deploy_failed)
        !Deploy.deployer.isDeployed -> stringResource(R.string.deploy_needed)
        else -> stringResource(R.string.deploy_ready)
    }
    var detail = text
    if (ext.activeCount > 0) detail += " · " + stringResource(R.string.home_ext_count, ext.activeCount.toString())
    if (grammar.installed && grammar.enabled) detail += " · " + stringResource(R.string.home_with_grammar)
    SettingRow(stringResource(R.string.dicts_title), icon = R.drawable.ic_book, iconColor = MaterialTheme.colorScheme.tertiary, onClick = onClick, subtitle = detail)
}

@Composable
fun VoiceRow(onClick: () -> Unit) {
    val context = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val ready = SenseVoiceModel.isInstalled(context.filesDir) && VoiceRecorder.hasPermission(context)
    SettingRow(
        stringResource(R.string.voice_title), icon = R.drawable.ic_mic, iconColor = Color(0xFF34C759),
        value = stringResource(if (ready) R.string.voice_ready else R.string.voice_not_ready),
        onClick = onClick,
    )
}

/** 首页大标题上的日期（iOS：month().day().weekday(.wide)）：「12月8日 星期二」「Tuesday, December 8」。跟着 App 的语言。 */
@Composable
fun todayCaption(): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE")
    return java.text.SimpleDateFormat(pattern, locale).format(java.util.Date())
}

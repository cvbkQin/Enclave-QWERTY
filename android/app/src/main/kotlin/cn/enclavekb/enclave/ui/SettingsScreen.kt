package cn.enclavekb.enclave.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.BuildConfig
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.diag.Diagnostics
import cn.enclavekb.enclave.settings.Appearance
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.voice.SenseVoiceModel
import cn.enclavekb.enclave.VoiceSetupSection

const val PRIVACY_URL = "https://enclavekb.cn/privacy"

/** 设置（iOS SettingsView 的顺序：同步、通用、上手、反馈、隐私和关于；AI 卡 07-8 加）。 */
@Composable
fun SettingsScreen(push: (Route) -> Unit, bottomBar: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings by Prefs.settings.collectAsState()
    val prefs by Prefs.data.collectAsState()
    val diagnostics by Diagnostics.entries.collectAsState()
    val status = ImeStatus.current()
    val language = AppLanguage.of(prefs[PrefKeys.appLanguage])
    Page(stringResource(R.string.tab_settings), onBack = null, bottomBar = bottomBar) {
        Group(header = stringResource(R.string.settings_sync)) {
            SettingRow(stringResource(R.string.backup_title), subtitle = stringResource(R.string.backup_row_sub), icon = R.drawable.ic_backup, onClick = { push(Route.Backup) })
        }
        Group(header = stringResource(R.string.settings_general), footer = stringResource(R.string.settings_appearance_footer)) {
            SettingRow(stringResource(R.string.language_title), icon = R.drawable.ic_globe, value = languageName(language), onClick = { push(Route.Language) })
            RowDivider()
            SegmentedRow(stringResource(R.string.settings_appearance)) {
                Segmented(Appearance.entries, settings.appearance, {
                    stringResource(
                        when (it) {
                            Appearance.SYSTEM -> R.string.appearance_system
                            Appearance.LIGHT -> R.string.appearance_light
                            Appearance.DARK -> R.string.appearance_dark
                        },
                    )
                }) { Prefs.setSettings("appearance", it) }
            }
        }
        Group(header = stringResource(R.string.settings_getting_started)) {
            SettingRow(
                stringResource(R.string.setup_title), icon = R.drawable.ic_checklist,
                value = if (status.stepsLeft == 0) stringResource(R.string.state_done) else stringResource(R.string.setup_steps_left, status.stepsLeft.toString()),
                onClick = { push(Route.Setup) },
            )
        }
        Group(header = stringResource(R.string.settings_feedback), footer = stringResource(R.string.settings_feedback_footer)) {
            SettingRow(stringResource(R.string.feedback_title), icon = R.drawable.ic_mail, onClick = { push(Route.Feedback) })
            RowDivider()
            SettingRow(
                stringResource(R.string.diag_title), icon = R.drawable.ic_bug, iconColor = Color(0xFF8E8E93),
                value = if (diagnostics.isEmpty()) stringResource(R.string.diag_none) else countText(diagnostics.size),
                onClick = { push(Route.Diagnostics) },
            )
        }
        Group {
            SettingRow(stringResource(R.string.privacy_policy), icon = R.drawable.ic_lock, iconColor = Color(0xFF8E8E93), onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL)))
            })
            RowDivider()
            SettingRow(stringResource(R.string.about_title), icon = R.drawable.ic_info, iconColor = Color(0xFF8E8E93), value = BuildConfig.VERSION_NAME, onClick = { push(Route.About) })
        }
        Group(footer = stringResource(R.string.settings_test_tools_footer)) {
            SettingRow(stringResource(R.string.settings_test_tools), onClick = { push(Route.TestTools) })
        }
    }
}

@Composable
fun languageName(language: AppLanguage): String = when (language) {
    AppLanguage.SYSTEM -> stringResource(R.string.language_system)
    AppLanguage.ZH -> "简体中文"
    AppLanguage.EN -> "English"
    AppLanguage.JA -> "日本語"
}

/** 语言（iOS LanguageView）：选了马上换（重建界面）。 */
@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val prefs by Prefs.data.collectAsState()
    val context = LocalContext.current
    val current = AppLanguage.of(prefs[PrefKeys.appLanguage])
    Page(stringResource(R.string.language_title), onBack) {
        Group(footer = stringResource(R.string.language_footer)) {
            AppLanguage.entries.forEachIndexed { i, lang ->
                if (i > 0) RowDivider()
                CheckRow(languageName(lang), lang == current) {
                    if (lang == current) return@CheckRow
                    kotlinx.coroutines.runBlocking { Prefs.edit { it[PrefKeys.appLanguage] = lang.raw } }
                    (context as? Activity)?.recreate()
                }
            }
        }
    }
}

/** 语音输入：07-3 的麦克风权限和模型下载，加上 05 要求的模型署名。 */
@Composable
fun VoiceScreen(onBack: () -> Unit) {
    Page(stringResource(R.string.voice_title), onBack) {
        run {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) { VoiceSetupSection() }
        }
        // 07-8：本地还是云端（用户自己的 Key）。
        cn.enclavekb.enclave.aiapp.CloudVoiceSection()
        Group(header = stringResource(R.string.about_attribution)) {
            CardText(stringResource(R.string.attribution_sensevoice))
        }
        Note(stringResource(R.string.voice_model_name, SenseVoiceModel.NAME))
    }
}

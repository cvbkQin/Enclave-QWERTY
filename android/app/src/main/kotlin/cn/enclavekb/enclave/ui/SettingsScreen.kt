package cn.enclavekb.enclave.ui

import android.Manifest
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import cn.enclavekb.enclave.BuildConfig
import androidx.compose.runtime.rememberCoroutineScope
import cn.enclavekb.enclave.voice.ModelInstaller
import cn.enclavekb.enclave.voice.VoiceRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.diag.Diagnostics
import cn.enclavekb.enclave.settings.Appearance
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.voice.VoiceModel

const val PRIVACY_URL = "https://enclavekb.cn/privacy"

/** 设置（iOS SettingsView 的顺序：同步、通用、上手、反馈、隐私和关于；AI 卡 07-8 加）。 */
@Composable
fun SettingsScreen(push: (Route) -> Unit, bottomBar: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings by Prefs.settings.collectAsState()
    val prefs by Prefs.data.collectAsState()
    val diagnostics by Diagnostics.entries.collectAsState()
    val setup = SetupProgress.current()
    val language = AppLanguage.of(prefs[PrefKeys.appLanguage])
    Page(stringResource(R.string.tab_settings), onBack = null, caption = stringResource(R.string.app_name) + " " + cn.enclavekb.enclave.AppVersion.display, bottomBar = bottomBar) {
        Group(header = stringResource(R.string.settings_sync)) {
            SettingRow(stringResource(R.string.backup_title), subtitle = stringResource(R.string.backup_row_sub), icon = R.drawable.ic_backup, iconColor = Color(0xFF2BB673), onClick = { push(Route.Backup) })
        }
        // 「通用」：语言、日间 / 夜间（iOS 是一行加菜单，02 对照第 6 条；菜单用安卓的下拉菜单）。
        Group(header = stringResource(R.string.settings_general), footer = stringResource(R.string.settings_appearance_footer)) {
            SettingRow(stringResource(R.string.language_title), icon = R.drawable.ic_globe, iconColor = Color(0xFF007AFF), value = languageName(language), onClick = { push(Route.Language) })
            RowDivider()
            AppearanceRow(settings.appearance)
        }
        Group(header = stringResource(R.string.settings_getting_started)) {
            SettingRow(
                stringResource(R.string.setup_title), icon = R.drawable.ic_checklist, iconColor = EnclaveColors.purple,
                subtitle = stringResource(R.string.setup_row_subtitle),
                value = if (setup.allDone) stringResource(R.string.state_done)
                else stringResource(R.string.setup_steps_left, (setup.done.take(setup.stepCount).count { !it }).toString()),
                onClick = { push(Route.Setup) },
                // 还差几步用橙色，做完灰色（iOS）。
                valueColor = if (setup.allDone) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFD97706),
            )
            RowDivider()
            TourEntry()
        }
        Group(header = stringResource(R.string.settings_feedback), footer = stringResource(R.string.settings_feedback_footer)) {
            SettingRow(stringResource(R.string.feedback_title), icon = R.drawable.ic_mail, iconColor = EnclaveColors.purple, onClick = { push(Route.Feedback) })
            RowDivider()
            SettingRow(
                stringResource(R.string.diag_title), icon = R.drawable.ic_bug, iconColor = Color(0xFF8E8E93),
                value = if (diagnostics.isEmpty()) stringResource(R.string.diag_none) else countText(diagnostics.size),
                onClick = { push(Route.Diagnostics) },
            )
        }
        Group {
            SettingRow(
                stringResource(R.string.privacy_title), icon = R.drawable.ic_lock, iconColor = Color(0xFF8E8E93),
                value = stringResource(if (cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs)) R.string.privacy_agreed else R.string.privacy_not_agreed),
                onClick = { push(Route.Privacy) },
            )
            RowDivider()
            SettingRow(stringResource(R.string.about_title), icon = R.drawable.ic_info, iconColor = Color(0xFF8E8E93), value = cn.enclavekb.enclave.AppVersion.display, onClick = { push(Route.About) })
        }
        TestToolsGroup { push(Route.TestTools) }
    }
}

/** 「日间 / 夜间」一行：右边写现在的选项，点开下拉菜单选跟随系统、日间、夜间。 */
@Composable
private fun AppearanceRow(current: Appearance) {
    var open by remember { mutableStateOf(false) }
    val label = @Composable { a: Appearance ->
        stringResource(
            when (a) {
                Appearance.SYSTEM -> R.string.appearance_system
                Appearance.LIGHT -> R.string.appearance_light
                Appearance.DARK -> R.string.appearance_dark
            },
        )
    }
    androidx.compose.foundation.layout.Box {
        SettingRow(stringResource(R.string.settings_appearance), icon = R.drawable.ic_contrast, iconColor = Color(0xFF007AFF), value = label(current), onClick = { open = true })
        androidx.compose.material3.DropdownMenu(open, { open = false }, offset = androidx.compose.ui.unit.DpOffset(200.dp, 0.dp)) {
            Appearance.entries.forEach { a ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label(a)) },
                    onClick = { Prefs.setSettings("appearance", a); open = false },
                    trailingIcon = if (a == current) ({ androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_check), null) }) else null,
                )
            }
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
        LanguageChangesGroup()
    }
}

/**
 * 只给 debug 截图用（scripts/android-screenshots.sh 的 enclave.demoVoice=downloading）：进语音页时假装打勾的模型正下到这么多字节，
 * 拍「正在下载」那张（02 T130 图 B）。不真的下载。
 */
internal var demoVoiceDownloaded: Long? = null

/** 模型大小按 MB 四舍五入：「约 176 MB」和「正在下载：73 / 176 MB」用同一个数。 */
private fun megabytes(bytes: Long) = Math.round(bytes / 1e6).toString()

/** 只给 debug 截图用，见 MainActivity 的 enclave.demoVoice。占位文件是稀疏文件，不真占空间；键盘这时用不了本地语音，截完要 none。 */
internal fun seedDemoVoice(context: android.content.Context, mode: String) {
    val filesDir = context.filesDir
    VoiceModel.entries.forEach { it.dir(filesDir).deleteRecursively() }
    VoiceModel.choose(filesDir, VoiceModel.XASR)
    demoVoiceDownloaded = if (mode == "downloading") 73_000_000L else null
    val fake = when (mode) {
        "sensevoice" -> listOf(VoiceModel.SENSE_VOICE)
        "installed" -> VoiceModel.entries
        else -> emptyList()
    }
    for (m in fake) {
        m.dir(filesDir).mkdirs()
        m.files.forEach { f -> java.io.RandomAccessFile(m.file(filesDir, f.name), "rw").use { it.setLength(f.size) } }
    }
}

/**
 * 语音输入（02 意见改成分组列表）：麦克风一行；「识别模型」一组两行打勾（T130，02 12-13 定稿，design/android-对齐/识别模型/）；
 * 下面下载 / 导入（对打勾的那个），导入步骤写在按钮下面灰字。下载、导入、校验用 07-3 的 ModelInstaller。
 * 模型署名照 05 要求放在这一页（跟着打勾的模型，一行；全文在「关于」）。
 */
@Composable
fun VoiceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val filesDir = context.filesDir
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    var hasMic by remember(tick) { mutableStateOf(VoiceRecorder.hasPermission(context)) }
    // T130：打勾的模型（默认 X-ASR）存在 voice/model-choice.txt，键盘那边（:voice 进程）也读它；按钮、导入说明、删除都对打勾的那个。
    var chosen by remember { mutableStateOf(VoiceModel.chosen(filesDir)) }
    fun scanInstalled() = VoiceModel.entries.filter { it.isInstalled(filesDir) }.toSet()
    var installedModels by remember { mutableStateOf(scanInstalled()) }
    val installed = chosen in installedModels
    // 正在下的那个模型和进度（下的时候改勾，进度条还跟着原来那行）。
    var downloadingModel by remember { mutableStateOf<VoiceModel?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val installers = remember { VoiceModel.entries.associateWith { ModelInstaller(filesDir, it) } }
    DisposableEffect(Unit) { onDispose { installers.values.forEach { it.cancelled = true } } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMic = it }
    val importing = stringResource(R.string.voice_importing)
    val importDone = stringResource(R.string.voice_import_done)
    val importWrong = stringResource(R.string.voice_import_wrong)
    val importPartial = stringResource(R.string.voice_import_partial)
    val downloading = stringResource(R.string.voice_downloading)
    val downloadDone = stringResource(R.string.voice_download_done)
    val downloadFailed = stringResource(R.string.voice_download_failed)
    val downloadingMb = stringResource(R.string.voice_downloading_mb)
    val downloadPaused = stringResource(R.string.voice_download_paused)
    val noSpace = stringResource(R.string.voice_no_space)
    val separator = stringResource(R.string.dp_list_separator).let { if (it == ",") ", " else it }
    if (BuildConfig.DEBUG) {
        LaunchedEffect(Unit) {
            demoVoiceDownloaded?.let { done ->
                val total = chosen.totalSize
                downloadingModel = chosen
                progress = done.toFloat() / total
                status = downloadingMb.format((done / 1_000_000).toString(), megabytes(total))
            }
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val model = chosen
        val installer = installers.getValue(model)
        scope.launch {
            status = importing
            val names = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri -> runCatching { installer.import(uri.toString()) { context.contentResolver.openInputStream(uri)!! } }.getOrNull() }
            }
            installedModels = scanInstalled()
            status = when {
                model.isInstalled(filesDir) -> importDone
                names.isEmpty() -> importWrong
                else -> importPartial.format(
                    model.files.map { it.name }.filterNot { model.file(filesDir, it).isFile }.joinToString(separator),
                )
            }
        }
    }
    fun choose(m: VoiceModel) {
        if (m == chosen) return
        VoiceModel.choose(filesDir, m)
        chosen = m
        // 上一个模型的「下载完成」「导入完成」这类话不带到新勾的这个；正在下的照样显示。
        if (downloadingModel == null) status = null
    }
    // 打勾的没下、另一个下了：组脚点名键盘先用哪个（和 VoiceModel.active() 的规则一样）。
    val fallback = VoiceModel.entries.firstOrNull { it != chosen && it in installedModels }
        ?.takeIf { !installed }
        ?.let { stringResource(R.string.voice_model_fallback, chosen.title, it.title) }
    // 整页是安卓独有的：顶栏标题带大号的安卓独有角标，介绍下面一行说为什么；页里的各行不再一行行标（02 AB3）。
    Page(stringResource(R.string.voice_title), onBack, androidOnly = true) {
        Note(stringResource(R.string.voice_intro))
        AndroidOnlyNote(stringResource(R.string.android_only_voice))
        Group {
            SettingRow(
                stringResource(R.string.voice_mic),
                value = stringResource(if (hasMic) R.string.voice_mic_allowed else R.string.voice_mic_not_allowed),
                chevron = !hasMic,
                onClick = if (hasMic) null else ({ askMic.launch(Manifest.permission.RECORD_AUDIO) }),
            )
        }
        Group(header = stringResource(R.string.voice_model), footer = status ?: fallback) {
            VoiceModel.entries.forEachIndexed { i, m ->
                if (i > 0) RowDivider()
                val rowProgress = progress?.takeIf { downloadingModel == m }
                SettingRow(
                    m.title,
                    subtitle = stringResource(
                        when (m) {
                            VoiceModel.XASR -> R.string.voice_model_xasr_desc
                            VoiceModel.SENSE_VOICE -> R.string.voice_model_sensevoice_desc
                        },
                    ),
                    value = when {
                        rowProgress != null -> "${(rowProgress * 100).toInt()}%"
                        m in installedModels -> stringResource(R.string.voice_model_downloaded)
                        else -> stringResource(R.string.voice_model_size, megabytes(m.totalSize))
                    },
                    chevron = false,
                    onClick = { choose(m) },
                ) {
                    // 没勾的行也留 24dp 的勾位，两行的值右边对齐（02 图上第 3 条）。
                    Box(Modifier.size(24.dp)) {
                        if (m == chosen) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                rowProgress?.let { p ->
                    LinearProgressIndicator({ p }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
                }
            }
        }
        if (!installed) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = progress == null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val model = chosen
                        val installer = installers.getValue(model)
                        scope.launch {
                            downloadingModel = model
                            progress = 0f
                            status = downloading
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    installer.download { _, done, total ->
                                        if (total > 0) {
                                            progress = done.toFloat() / total
                                            status = downloadingMb.format((done / 1_000_000).toString(), megabytes(total))
                                        }
                                    }
                                }
                            }
                            progress = null
                            downloadingModel = null
                            installedModels = scanInstalled()
                            // 暂停、空间不够、别的错各给一句（照 07-7 原来测试工具页里的语音设置）。
                            status = result.fold({ downloadDone }, { e ->
                                when (e) {
                                    is ModelInstaller.CancelledException -> downloadPaused
                                    is ModelInstaller.NoSpaceException -> noSpace.format(e.message.orEmpty())
                                    else -> downloadFailed.format(e.message.orEmpty())
                                }
                            })
                        }
                    },
                ) { Text(stringResource(R.string.voice_download)) }
                OutlinedButton(enabled = progress == null, modifier = Modifier.weight(1f), onClick = { pickFiles.launch(arrayOf("*/*")) }) {
                    Text(stringResource(R.string.voice_import))
                }
            }
            Note(
                stringResource(
                    R.string.voice_import_steps,
                    chosen.repo,
                    chosen.files.joinToString(separator) { it.name },
                    chosen.files.size.toString(),
                ),
                small = true,
            )
        } else {
            Group {
                ActionRow(stringResource(R.string.voice_delete), destructive = true) {
                    installers.getValue(chosen).delete()
                    installedModels = scanInstalled()
                    status = null
                    // 删了打勾的、另一个下好了：自动改勾另一个，免得删完还要回来改（02 图上第 4 条）。
                    VoiceModel.entries.firstOrNull { it != chosen && it in installedModels }?.let { choose(it) }
                }
            }
        }
        // 07-8：本地还是云端（用户自己的 Key）。
        cn.enclavekb.enclave.aiapp.CloudVoiceSection()
        // 05 定的一行（12-07；X-ASR 的 12-13，05 审核意见第 12 节）：下载页留模型名和作者，完整署名和许可全文在「关于」。
        Note(
            stringResource(if (chosen == VoiceModel.XASR) R.string.voice_attribution_short_xasr else R.string.voice_attribution_short),
            small = true,
        )
    }
}

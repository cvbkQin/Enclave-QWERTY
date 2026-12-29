package cn.enclavekb.enclave.ui

import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.dicts.HotDictionary
import androidx.compose.runtime.saveable.rememberSaveable
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 词库页点进去的两页（iOS App/ExtDictViews.swift 的 HotDictsView、ImportedDictsView，design/ext-dict EX10、EX12、EX13，
 * design/dict-update DU2）：热门词库（自动更新一组，下面常用、明星和热梗、游戏、行业词库四组），导入的词库（列表 + 从文件导入）。
 * 部署提示统一放在最上面（用户 12-06）。
 */

// MARK: 热门词库

/**
 * 热门词库页。打开这页拉一次清单（自动更新关着也拉：用户自己打开的页面），这是除分组页外唯一拉清单的地方（05 隐私政策）。
 * stillOpen：这页离开组合时它还在不在页面栈里（点进游戏词库这些二级页、换标签、转屏不算离开）；不在了就是离开了这页，
 * 去掉顶上的自动更新提示、「刚更新」和「新」（iOS HotDictsView.onDisappear → DictAutoUpdate.pageLeft）。
 */
@Composable
fun HotDictsScreen(onBack: () -> Unit, push: (Route) -> Unit, stillOpen: () -> Boolean = { false }) {
    val lang = AppLanguage.code(LocalContext.current)
    val ext by ExtDictStore.state.collectAsState()
    val deploy by RimeDeployer.state.collectAsState()
    var menuFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { ExtDictStore.refreshCatalog(onPageOpen = true) }
    val open by rememberUpdatedState(stillOpen)
    DisposableEffect(Unit) { onDispose { if (!open()) ExtDictStore.pageLeft() } }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<HotDictionary.Category?>(null) }
    val back: () -> Unit = {
        when {
            query.isNotEmpty() -> query = ""
            category != null -> category = null
            else -> onBack()
        }
    }
    androidx.activity.compose.BackHandler(query.isNotEmpty() || category != null, back)
    Page(category?.let { hotTitle(it) } ?: stringResource(R.string.dicts_hot), back, pinned = {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text(L("搜索词库，如「医学」「原神」", "Search dictionaries, e.g. Medicine, Genshin", "辞書を検索（例：医学、原神）")) },
            singleLine = true,
            trailingIcon = { if (query.isNotEmpty()) TextButton({ query = "" }) { Text(stringResource(R.string.dict_clear)) } },
        )
    }) {
        if (isBusy(deploy)) DeployBannerGroup()
        // 自动更新（或手动检查）下了新版：顶上一条浅绿提示，点开看每个词库多了多少词（02 HD1–HD2）。
        ext.recent?.let { RecentUpdateBanner(it, ext, lang) }
        val prefs by Prefs.data.collectAsState()
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs)) Note(stringResource(R.string.dicts_need_privacy))
        HotDirectory(ext, lang, query, category, deploy, select = { category = it }, push = push) { menuFor = it }
        if (query.isBlank() && category == null) AutoUpdateGroup()
        Note(stringResource(R.string.dicts_license_note), small = true)
    }
    menuFor?.let { id -> DictMenu(id, ext, lang) { menuFor = null } }
}

/** 「自动更新」一组（DU2）：开关「自动更新词库」，「上次检查」一行。 */
@Composable
private fun AutoUpdateGroup() {
    val prefs by Prefs.data.collectAsState()
    val on = prefs[PrefKeys.dictsAutoUpdate.key] ?: PrefKeys.dictsAutoUpdate.default
    Group(
        header = stringResource(R.string.dicts_auto_update_header),
        footer = stringResource(if (on) R.string.dicts_auto_update_on_footer else R.string.dicts_auto_update_off_footer),
    ) {
        SwitchRow(stringResource(R.string.dicts_auto_update), on, subtitle = stringResource(R.string.dicts_auto_update_sub)) {
            Prefs.setBool(PrefKeys.dictsAutoUpdate, it)
        }
        RowDivider()
        LastCheckRow(prefs[PrefKeys.dictsLastCheck])
    }
}

/**
 * 「上次检查」一行（iOS LastCheckRow）：平时「3 天前」+「检查更新」；检查中转圈；「发现 N 个更新，正在下载」带进度圈；
 * 没有新版绿字「刚刚 · 已是最新」3 秒；没连上橙字两行 +「重试」。状态在 [ExtDictStore.updateStatus] 里，
 * 打开 App 时的自动检查在跑，进这页也看得到（原来只有手动点的才显示）。
 */
@Composable
private fun LastCheckRow(lastCheck: Long?) {
    val status by ExtDictStore.updateStatus.collectAsState()
    val check = {
        // 检查更新会顺带下载新版：没同意隐私政策时不做，弹提示框（07-10 的 allowsDictDownload）。
        if (cn.enclavekb.enclave.settings.PrivacyConsent.allowsDictDownload()) ExtDictStore.checkNow()
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.dicts_last_check), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        val secondary = MaterialTheme.colorScheme.onSurfaceVariant
        when (val s = status) {
            ExtDictStore.UpdateStatus.Idle -> {
                Text(lastCheck?.let { agoText(it) } ?: stringResource(R.string.dicts_never_checked), style = MaterialTheme.typography.bodyMedium, color = secondary)
                Spacer(Modifier.width(10.dp))
                PillButton(stringResource(R.string.dicts_check_button), check)
            }
            ExtDictStore.UpdateStatus.Checking -> {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.dicts_checking), style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
            is ExtDictStore.UpdateStatus.Downloading -> {
                val purple = MaterialTheme.colorScheme.primary
                Text(stringResource(R.string.dicts_downloading_n, s.count.toString()), style = MaterialTheme.typography.bodyMedium, color = purple)
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(
                    progress = { maxOf(0.08f, s.done.toFloat() / maxOf(s.count, 1)) }, modifier = Modifier.size(18.dp),
                    color = purple, strokeWidth = 2.5.dp, trackColor = purple.copy(alpha = 0.15f),
                )
            }
            ExtDictStore.UpdateStatus.UpToDate -> {
                Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = DashColors.greenText(), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.dicts_up_to_date), style = MaterialTheme.typography.bodyMedium, color = DashColors.greenText())
            }
            ExtDictStore.UpdateStatus.Failed -> {
                Column(horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.dicts_check_unreachable), style = MaterialTheme.typography.bodySmall, color = DashColors.orangeText())
                    Text(stringResource(R.string.dicts_check_tomorrow), style = MaterialTheme.typography.bodySmall, color = DashColors.orangeText())
                }
                Spacer(Modifier.width(10.dp))
                PillButton(stringResource(R.string.dicts_retry), check)
            }
        }
    }
}

/** 浅紫小胶囊按钮（「检查更新」「重试」），用安卓的按钮。 */
@Composable
private fun PillButton(title: String, onClick: () -> Unit) {
    val purple = MaterialTheme.colorScheme.primary
    FilledTonalButton(
        onClick, Modifier.heightIn(min = 32.dp), contentPadding = ButtonDefaults.TextButtonContentPadding,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = purple.copy(alpha = 0.12f), contentColor = purple),
    ) { Text(title, fontWeight = FontWeight.SemiBold) }
}

/** 「刚刚」「5 分钟前」「3 小时前」「3 天前」。 */
@Composable
private fun agoText(millis: Long): String {
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val seconds = maxOf(0L, (System.currentTimeMillis() - millis) / 1000)
    return when {
        seconds < 60 -> stringResource(R.string.ago_now)
        seconds < 3600 -> stringResource(R.string.ago_minutes, (seconds / 60).toString())
        seconds < 86400 -> stringResource(R.string.ago_hours, (seconds / 3600).toString())
        seconds / 86400 == 1L -> stringResource(R.string.ago_one_day)
        else -> stringResource(R.string.ago_days, (seconds / 86400).toString())
    }
}

/**
 * 部署进度（iOS ExtDictDeployBanner）：编译没有真实进度，按上次实际用的时间估（没部署过按一分钟），每秒走一下，最多走到 95%。
 * 部署时键盘照常打字（编译在单独的进程里），所以写「可以先用键盘打字」。
 */
@Composable
internal fun DeployBannerGroup() {
    val progress by RimeDeployer.progress.collectAsState()
    val now = elapsedClock(progress)
    Group {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val step = progress
            if (step != null) {
                Text(deployStage(step) + " · " + elapsedSeconds(step.stepElapsed(now)))
            } else Text(stringResource(R.string.ext_deploy_banner))
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SmallText(stringResource(R.string.ext_deploy_note))
        }
    }
}

// MARK: 导入的词库

/** 导入的词库页：上面已导入的列表（没导入过换成一段说明），下面「从文件导入」。文件选择、导入确认挂在这一页。 */
@Composable
fun ImportedDictsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lang = AppLanguage.code(context)
    val scope = rememberCoroutineScope()
    val ext by ExtDictStore.state.collectAsState()
    val deploy by RimeDeployer.state.collectAsState()
    var importDraft by remember { mutableStateOf<ExtDictStore.ImportDraft?>(null) }
    var importFailed by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val draft = withContext(Dispatchers.IO) {
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: "dict.txt"
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { ExtDictStore.readImport(name, it) }
            }
            if (draft == null) importFailed = true else importDraft = draft
        }
    }
    val rows = ext.installed.filter { it.kind == ExtDictStore.Kind.IMPORTED }
    Page(stringResource(R.string.dicts_imported), onBack) {
        if (isBusy(deploy)) DeployBannerGroup()
        if (rows.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 60.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.dicts_imported_empty), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(
                    stringResource(R.string.dicts_imported_empty_detail), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
        } else {
            Group(
                header = stringResource(R.string.dicts_imported_header, rows.size.toString(), wordsText(rows.sumOf { it.entries }, lang)),
                footer = stringResource(R.string.dicts_imported_footer),
            ) {
                rows.forEachIndexed { i, item ->
                    if (i > 0) RowDivider()
                    ImportedRow(item, ext.isOn(item.id), lang) { menuFor = item.id }
                }
            }
        }
        Group(footer = if (rows.isEmpty()) null else stringResource(R.string.dicts_import_more)) {
            Row(
                Modifier.fillMaxWidth().clickable { pick.launch(arrayOf("*/*")) }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TintIcon(R.drawable.ic_keyboard, MaterialTheme.colorScheme.primary, 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.dicts_import_file), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    SmallText(stringResource(R.string.dicts_import_file_sub))
                }
                Icon(
                    painterResource(R.drawable.ic_chevron_right), contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.padding(start = 4.dp).size(20.dp),
                )
            }
        }
    }

    importDraft?.let { draft ->
        var name by remember(draft) { mutableStateOf(draft.name) }
        AlertDialog(
            onDismissRequest = { importDraft = null },
            title = { Text(stringResource(R.string.dicts_import)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(if (draft.scel) R.string.dicts_format_scel else R.string.dicts_format_rime) + " · " +
                            stringResource(R.string.dicts_entries, countText(draft.entries.size)) + " · " + sizeText(draft.size),
                    )
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.dicts_name)) }, singleLine = true)
                }
            },
            confirmButton = { TextButton({ ExtDictStore.commitImport(draft, name); importDraft = null }) { Text(stringResource(R.string.dicts_add)) } },
            dismissButton = { TextButton({ importDraft = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (importFailed) {
        AlertDialog(
            onDismissRequest = { importFailed = false },
            title = { Text(stringResource(R.string.dicts_import_failed)) },
            text = { Text(stringResource(R.string.dicts_import_failed_detail)) },
            confirmButton = { TextButton({ importFailed = false }) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    menuFor?.let { id -> DictMenu(id, ext, lang) { menuFor = null } }
}

/** 导入的一行：名称 + 橙色「导入」小标签，「约 860 词 · 鬼灭之刃.scel」，右边开关；点一行看详情、改名、删除。 */
@Composable
private fun ImportedRow(item: ExtDictStore.Installed, on: Boolean, lang: String, onMenu: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onMenu).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                val orange = DashColors.orangeText()
                StatusBadge(stringResource(R.string.dict_badge_imported), orange, orange.copy(alpha = 0.14f), small = true)
            }
            SmallText(stringResource(R.string.dict_about, wordsText(item.entries, lang)) + (item.fileName?.let { " · $it" } ?: ""))
        }
        Spacer(Modifier.width(8.dp))
        Switch(on, { ExtDictStore.setEnabled(item.id, it) })
    }
}


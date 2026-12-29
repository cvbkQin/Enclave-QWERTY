package cn.enclavekb.enclave.ui

import androidx.annotation.DrawableRes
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.rime.DeploymentProgress
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.HotDictionary
import cn.enclavekb.enclave.dicts.HotDictionary.DetailAction
import cn.enclavekb.enclave.dicts.DictUpdatePolicy
import cn.enclavekb.enclave.dicts.ExtDictCatalog
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.dicts.License
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 键盘 › 词库（iOS SettingsView 的 PinyinView，design/ext-dict EX9）：上面三张卡（万象拼音、整句模型、英文词库），
 * 下面「扩展词库」两行概况，点进「热门词库」「导入的词库」两页（ExtDictPages.kt）管装、删、开关、导入。
 * 这页不拉在线清单：只有打开热门词库页和它的分组页才拉（05 隐私政策，和 iOS 一样）。
 */
@Composable
fun DictsScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val context = LocalContext.current
    val lang = AppLanguage.code(context)
    val ext by ExtDictStore.state.collectAsState()
    val deploy by RimeDeployer.state.collectAsState()
    Page(stringResource(R.string.dicts_title), onBack) {
        // 没同意隐私政策：不下载在线词库和整句模型，自带的和已下载的照常用（05，07-10）。
        val prefs by Prefs.data.collectAsState()
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(prefs)) {
            Group {
                CardText(stringResource(R.string.dicts_need_privacy))
                RowDivider()
                ActionRow(stringResource(R.string.privacy_read_agree)) { push(Route.Privacy) }
            }
        }
        DashCards {
            WanxiangCard(deploy) { push(Route.Feedback) }
            GrammarCard()
            EnglishCard()
        }
        ExtDictOverview(ext, deploy, lang, push)
    }
}

/** 正在拷贝或编译。拷贝时每个文件变一次状态，界面只关心是不是在部署，用这个当 remember 的键，别每个文件都重读一遍。 */
internal fun isBusy(state: RimeDeployer.State) = state is RimeDeployer.State.Copying || state == RimeDeployer.State.Building

/** 「12月8日」「Dec 8」（iOS Loc.monthDay），跟着 App 的语言。 */
@Composable
internal fun monthDay(millis: Long): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")
    return java.text.SimpleDateFormat(pattern, locale).format(java.util.Date(millis))
}

/** 「约 40 秒」「约 2 分钟」（iOS RimeDeployer.durationText）。 */
@Composable
internal fun durationText(seconds: Double): String =
    if (seconds < 90) stringResource(R.string.deploy_about_seconds, maxOf(5, Math.round(seconds / 5).toInt() * 5).toString())
    else stringResource(R.string.deploy_about_minutes, Math.round(seconds / 60).toString())

// MARK: 万象拼音

/** 万象拼音卡：状态（● 已就绪），说明，「12月8日 部署 · 约 85 MB · 模糊拼音 2 组」，「重新部署词库」。 */
@Composable
private fun WanxiangCard(deploy: RimeDeployer.State, feedback: () -> Unit) {
    val progress by RimeDeployer.progress.collectAsState()
    val pending by ExtDictStore.pendingDeploy.collectAsState()
    val running by Deploy.running.collectAsState()
    val model by GrammarDownloader.state.collectAsState()
    val busy = isBusy(deploy) || pending != null || running != 0 || progress != null
    var expanded by remember { mutableStateOf(false) }
    val now = elapsedClock(progress)
    val slow = progress?.slow(now) == true
    val settings by Prefs.settings.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    // 部署开始、结束，改了词库或设置时重读版本文件（拷贝时每个文件变一次状态，不跟着重读）。
    val ext by ExtDictStore.state.collectAsState()
    val deployed = remember(busy, ext, settings, tick, deploy, model.enabled, model.downloadedAt) {
        !busy && Deploy.deployer.isDeployed
    }
    val statusKind = DeploymentStatus.resolve(busy, (deploy as? RimeDeployer.State.Failed)?.retryable,
        Deploy.deployer.interrupted, deployed)
    val deployedAt = remember(busy, tick) { Deploy.deployer.deployedAt }
    var size by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(busy) { size = withContext(Dispatchers.IO) { Deploy.deployer.diskSize() } }
    val (status, color) = when {
        slow -> L("用时较长", "Taking longer", "時間がかかっています") to DashColors.orangeText()
        busy -> stringResource(R.string.dicts_status_deploying) to DashColors.orangeText()
        statusKind == DeploymentStatus.UNCONFIRMED -> L("状态待确认", "Status unknown", "状態を確認できません") to DashColors.orangeText()
        statusKind == DeploymentStatus.INTERRUPTED -> L("部署中断", "Interrupted", "適用中断") to DashColors.orangeText()
        deploy is RimeDeployer.State.Failed -> stringResource(R.string.deploy_failed) to DashColors.redText()
        !deployed -> stringResource(R.string.dicts_status_needed) to DashColors.orangeText()
        else -> stringResource(R.string.deploy_ready) to DashColors.greenText()
    }
    val parts = listOfNotNull(
        deployedAt?.takeIf { deployed }?.let { stringResource(R.string.dicts_deployed_on, monthDay(it)) },
        size?.takeIf { it > 0 }?.let { stringResource(R.string.dicts_about_size, sizeText(it)) },
        settings.fuzzyPinyin.size.takeIf { it > 0 }?.let { stringResource(R.string.dicts_fuzzy_count, it.toString()) },
    )
    DashCard {
        DashCardHeader(R.drawable.ic_book, stringResource(R.string.dicts_pinyin_dict), DashColors.input)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("● $status", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = color)
            if (progress != null) {
                val step = progress!!
                SmallText(deployStage(step))
                val time = elapsedSeconds(step.stepElapsed(now))
                SmallText(L("本步已用 $time", "This step has taken $time", "この段階で $time 経過"))
                if (expanded) {
                    StageList(step)
                    val total = elapsedSeconds(step.elapsed(now))
                    SmallText(L("本轮已用 $total", "Elapsed this run: $total", "今回の経過時間 $total"))
                    val copy = deploy as? RimeDeployer.State.Copying
                    if (copy != null && copy.total > 0) {
                        SmallText(L("准备文件", "Preparing files", "ファイルを準備中") + " ${copy.done} / ${copy.total}")
                    }
                }
                Text(if (expanded) L("收起详情", "Hide details", "詳細を閉じる") else L("查看详情", "View details", "詳細を見る"),
                    Modifier.clickable { expanded = !expanded }.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
            } else if (busy) {
                SmallText(L("正在应用最新设置", "Applying latest settings", "最新の設定を適用中"))
            } else if (deploy is RimeDeployer.State.Failed) {
                if (deploy.retryable) {
                    SmallText(deployFailureText(deploy), DashColors.redText())
                    SmallText(L("本次部署已结束，可以重试。", "Installation stopped. You can try again.", "適用は終了しました。再試行できます。"))
                } else {
                    SmallText(L("无法确认部署是否结束。", "Installation status is unknown.", "適用が終了したか確認できません。"), DashColors.redText())
                }
                deploy.stage?.let { step ->
                    if (expanded) {
                        StageList(step, failed = true)
                        deploy.stoppedAt?.let { SmallText(elapsedSeconds(step.elapsed(it))) }
                    }
                    Text(if (expanded) L("收起详情", "Hide details", "詳細を閉じる") else L("查看详情", "View details", "詳細を見る"),
                        Modifier.clickable { expanded = !expanded }.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
                }
            } else if (statusKind == DeploymentStatus.INTERRUPTED) {
                SmallText(L("上次部署已中断", "Installation interrupted", "前回の適用が中断されました"))
            } else {
                SmallText(stringResource(R.string.dicts_deploy_footer))
                SmallText(if (parts.isEmpty()) stringResource(R.string.dicts_wanxiang_license) else parts.joinToString(" · "))
            }
            if (slow || statusKind.canRetry || statusKind == DeploymentStatus.UNCONFIRMED) {
                Text(L("反馈问题", "Report a problem", "問題を報告"),
                    Modifier.clickable(onClick = feedback).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
            }
            if (!model.verifying && (statusKind.canRetry || statusKind == DeploymentStatus.READY)) {
                Text(if (statusKind.canRetry) L("重试部署", "Retry install", "再試行") else stringResource(R.string.dicts_redeploy),
                    Modifier.clickable { Deploy.retryWhenIdle(statusKind) }.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** 卡片里的灰色小字（iOS 13pt secondary）。 */
@Composable
internal fun SmallText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

// MARK: 英文词库

/** 英文词库卡：单词表和联想数据随 App 带着，不用下载；开关只在 键盘 › 英文 一处。 */
@Composable
private fun EnglishCard() {
    DashCard {
        DashCardHeader(R.drawable.ic_abc, stringResource(R.string.dicts_english), DashColors.input, note = stringResource(R.string.dicts_builtin_note))
        DashBigNumber(stringResource(R.string.dicts_english_count), stringResource(R.string.dicts_english_unit))
        Text(stringResource(R.string.dicts_english_where), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SmallText(stringResource(R.string.dicts_english_detail))
    }
}

// MARK: 扩展词库概况

/** 「扩展词库 · 已开 10 个，约 27 万词」一组：两行，点进热门词库、导入的词库（iOS ExtDictOverviewSection）。 */
@Composable
private fun ExtDictOverview(ext: ExtDictStore.State, deploy: RimeDeployer.State, lang: String, push: (Route) -> Unit) {
    val busy = isBusy(deploy)
    val hot = hotRows(ext)
    val imported = ext.installed.filter { it.kind == ExtDictStore.Kind.IMPORTED }
    val deploying = stringResource(R.string.dicts_deploying_short)
    Group(
        header = stringResource(R.string.dicts_ext_header, ext.activeCount.toString(), wordsText(ext.activeEntries, lang)),
        footer = stringResource(R.string.dicts_ext_footer),
    ) {
        OverviewRow(
            R.drawable.ic_ai, MaterialTheme.colorScheme.primary, stringResource(R.string.dicts_hot),
            subtitle = if (busy) deploying else stringResource(R.string.dicts_hot_sub, stringResource(R.string.dict_about, wordsText(hot.sumOf { it.entries }, lang))),
            value = stringResource(R.string.dicts_hot_on, hot.count { it.on }.toString()),
        ) { push(Route.HotDicts) }
        HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        OverviewRow(
            R.drawable.ic_keyboard, DashColors.orangeText(), stringResource(R.string.dicts_imported),
            subtitle = when {
                busy -> deploying
                imported.isEmpty() -> stringResource(R.string.dicts_imported_empty_sub)
                else -> stringResource(R.string.dicts_imported_sub, stringResource(R.string.dict_about, wordsText(imported.sumOf { it.entries }, lang)))
            },
            value = if (imported.isEmpty()) stringResource(R.string.dicts_imported_none) else stringResource(R.string.dict_n, imported.size.toString()),
        ) { push(Route.ImportedDicts) }
    }
}

/** 热门词库里装着的一个（内置没删的、下载的）：词数、开没开。 */
internal class HotRow(val entries: Int, val on: Boolean)

internal fun hotRows(ext: ExtDictStore.State): List<HotRow> =
    ext.builtins.filter { ext.builtinVisible(it.id) }.map { HotRow(ext.builtinServer[it.id]?.entries ?: it.entries, ext.isOn(it.id)) } +
        ext.installed.filter { it.kind != ExtDictStore.Kind.IMPORTED }.map { HotRow(it.entries, ext.isOn(it.id)) }

/** 概况的一行：36 的浅色图标方块、标题、灰字，右边数量和 ›。 */
@Composable
private fun OverviewRow(@DrawableRes icon: Int, color: Color, title: String, subtitle: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TintIcon(icon, color, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            value, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Visible,
        )
        Icon(
            painterResource(R.drawable.ic_chevron_right), contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.padding(start = 4.dp).size(20.dp),
        )
    }
}


@Composable
internal fun DictMenu(id: String, ext: ExtDictStore.State, lang: String, onDismiss: () -> Unit) {
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val builtin = ext.builtins.any { it.id == id }
    val installed = ext.installed.firstOrNull { it.id == id }
    val catalogItem = ext.catalog.dicts.firstOrNull { it.id == id }
    val action = HotDictionary.action(builtin, !ext.builtinVisible(id), installed != null, id in ext.downloads, catalogItem?.url)
    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(installed?.name.orEmpty()) }
    val title = when {
        builtin -> builtinName(id)
        catalogItem != null -> displayName(catalogItem, lang)
        else -> installed?.name ?: id
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val license = installed?.license ?: catalogItem?.license ?: if (builtin) builtinLicense(id) else null
                val original = ext.builtins.firstOrNull { it.id == id }
                val local = installed ?: ext.builtinServer[id]?.takeIf { original != null && DictUpdatePolicy.usesServerCopy(it.version, original.version) }
                val count = local?.entries ?: original?.entries ?: catalogItem?.entries
                val size = local?.size ?: original?.size ?: catalogItem?.size
                val version = local?.version ?: original?.version ?: catalogItem?.version
                Text(listOfNotNull(count?.let { wordsText(it, lang) }, size?.takeIf { it > 0 }?.let { sizeText(it) },
                    version?.takeIf { it.isNotEmpty() }?.let { editionText(it) }).joinToString(" · "))
                catalogItem?.summary?.value(lang)?.let { Text(it) }
                license?.let {
                    Text(L("来源和许可", "Source and license", "出典とライセンス"), fontWeight = FontWeight.SemiBold)
                    Text(licenseText(it))
                    Text(attribution(id, it, catalogItem?.section == cn.enclavekb.enclave.dicts.DictSection.GAME ||
                        id in cn.enclavekb.enclave.dicts.DictSection.BUILTIN_GAMES), style = MaterialTheme.typography.bodySmall)
                    if (installed?.kind != ExtDictStore.Kind.IMPORTED) licenseUrl(it)?.let { url ->
                        TextButton({ runCatching { links.openUri(url) } }) { Text(L("查看许可", "View license", "ライセンスを見る")) }
                    }
                }
                if (action == DetailAction.MANAGE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(L("启用", "Enable", "有効にする"), Modifier.weight(1f))
                        androidx.compose.material3.Switch(ext.isOn(id), { ExtDictStore.setEnabled(id, it) })
                    }
                }
                if (renaming) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true)
            }
        },
        confirmButton = {
            when {
                renaming -> TextButton({ ExtDictStore.rename(id, name); onDismiss() }) { Text(stringResource(R.string.action_save)) }
                action == DetailAction.CANCEL -> TextButton({ ExtDictStore.cancelDownload(id) }) {
                    Text(stringResource(R.string.action_cancel))
                }
                action == DetailAction.RESTORE -> TextButton({ ExtDictStore.restoreBuiltin(id); onDismiss() }) {
                    Text(stringResource(R.string.dicts_restore))
                }
                action == DetailAction.DOWNLOAD && catalogItem != null ->
                    TextButton({ ExtDictStore.download(catalogItem); onDismiss() }) { Text(stringResource(R.string.dicts_download)) }
                catalogItem != null && ext.update(catalogItem) -> TextButton({ ExtDictStore.download(catalogItem); onDismiss() }) { Text(stringResource(R.string.dicts_update)) }
                installed?.kind == ExtDictStore.Kind.IMPORTED -> TextButton({ renaming = true }) { Text(stringResource(R.string.dicts_rename)) }
                else -> TextButton(onDismiss) { Text(stringResource(R.string.action_ok)) }
            }
        },
        dismissButton = {
            if (!renaming && action == DetailAction.MANAGE) {
                TextButton({ ExtDictStore.remove(id); onDismiss() }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
    )
}

/** 大陆界面「百科词库」，其他地区「维基百科词库」（05 许可结论）。 */
@Composable
private fun displayName(item: ExtDictCatalog.Item, lang: String): String =
    if (item.license == License.WIKI) {
        stringResource(if (GrammarDownloader.isMainland()) R.string.dict_baike_cn else R.string.dict_baike_global)
    } else item.name.value(lang)

@Composable
fun builtinName(id: String): String = when (id) {
    "lol" -> stringResource(R.string.dict_lol)
    "wzry" -> stringResource(R.string.dict_wzry)
    "genshin" -> stringResource(R.string.dict_genshin)
    "dota2" -> "Dota 2"
    "hpjy" -> stringResource(R.string.dict_hpjy)
    "meme" -> stringResource(R.string.dict_meme)
    "chengyu" -> stringResource(R.string.dict_chengyu)
    "diming" -> stringResource(R.string.dict_diming)
    "it" -> "IT"
    "caijing" -> stringResource(R.string.dict_caijing)
    "lvyou" -> stringResource(R.string.dict_lvyou)
    else -> id
}

private fun builtinLicense(id: String): License = when (id) {
    "chengyu", "diming", "it", "caijing" -> License.THUOCL
    "lvyou" -> License.WIKIDATA
    else -> License.OWN
}

@Composable
fun licenseText(license: License): String = stringResource(
    when (license) {
        License.OWN -> R.string.license_own
        License.THUOCL -> R.string.license_thuocl
        License.WIKI -> R.string.license_wiki
        License.WIKIDATA -> R.string.license_wikidata
        License.OSM -> R.string.license_osm
        License.GOV -> R.string.license_gov
    },
)

/** 只读进程级时间戳，页面重建不重置，计时不触发无障碍的实时播报。 */
@Composable
internal fun elapsedClock(step: DeploymentProgress?): Long {
    var now by remember(step?.started) { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(step?.started) {
        if (step != null) while (true) {
            now = android.os.SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(1_000)
        }
    }
    return now
}

internal fun elapsedSeconds(seconds: Long) = L("${seconds} 秒", "${seconds}s", "${seconds} 秒")

internal fun deployStage(step: DeploymentProgress): String = when (step.stage) {
    DeploymentProgress.Stage.PREPARE -> when (step.reason) {
        DeploymentProgress.Reason.NORMAL -> L("正在准备文件", "Preparing files", "ファイルを準備中")
        DeploymentProgress.Reason.RECOVER -> L("正在恢复部署", "Resuming installation", "適用を再開中")
        DeploymentProgress.Reason.RECONFIGURE -> L("正在应用最新设置", "Applying latest settings", "最新の設定を適用中")
    }
    DeploymentProgress.Stage.BUILD -> L("正在本机生成词库", "Building dictionaries on device", "端末で辞書を作成中")
    DeploymentProgress.Stage.CHECK -> L("正在检查全键盘和九宫格方案", "Checking full and nine-key layouts", "フルキーとテンキーを確認中")
    DeploymentProgress.Stage.SWITCH -> L("正在切换词库", "Activating dictionaries", "辞書を切り替え中")
}


@Composable
private fun StageList(progress: DeploymentProgress, failed: Boolean = false) {
    RowDivider()
    for (stage in DeploymentProgress.Stage.entries) {
        val label = when {
            stage < progress.stage -> L("已完成", "Done", "完了")
            stage > progress.stage -> L("待开始", "Pending", "未開始")
            failed -> L("未完成", "Incomplete", "未完了")
            else -> L("进行中", "In progress", "処理中")
        }
        val title = when (stage) {
            DeploymentProgress.Stage.PREPARE -> L("准备文件", "Prepare files", "ファイルの準備")
            DeploymentProgress.Stage.BUILD -> L("生成词库", "Build dictionaries", "辞書の作成")
            DeploymentProgress.Stage.CHECK -> L("检查方案", "Verify layouts", "設定の確認")
            DeploymentProgress.Stage.SWITCH -> L("启用词库", "Activate dictionaries", "辞書の適用")
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = if (stage == progress.stage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            SmallText(label)
        }
    }
}

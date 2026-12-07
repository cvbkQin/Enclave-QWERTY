package cn.enclavekb.enclave.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.ExtDictCatalog
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.dicts.GrammarModel
import cn.enclavekb.enclave.dicts.License
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 词库（iOS SettingsView 的 PinyinView + ExtDictViews + GrammarCard）：部署状态、内置词库、在线词库、导入的词库、整句模型、自动更新。
 * 装、删、开关都会自动重新部署（一会儿以后，连着改几个只部署一次）。
 */
@Composable
fun DictsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext by ExtDictStore.state.collectAsState()
    val deploy by RimeDeployer.state.collectAsState()
    val prefs by Prefs.data.collectAsState()
    val lang = AppLanguage.code(context)
    var importDraft by remember { mutableStateOf<ExtDictStore.ImportDraft?>(null) }
    var importFailed by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var checkResult by remember { mutableStateOf<String?>(null) }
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
    LaunchedEffect(Unit) { ExtDictStore.refreshCatalog() }

    Page(stringResource(R.string.dicts_title), onBack) {
        // 部署状态
        Group(footer = stringResource(R.string.dicts_deploy_footer)) {
            val busy = deploy is RimeDeployer.State.Copying || deploy == RimeDeployer.State.Building
            @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
            SettingRow(
                stringResource(R.string.dicts_pinyin_dict),
                subtitle = when (val d = deploy) {
                    is RimeDeployer.State.Copying -> stringResource(R.string.deploy_copying, d.done.toString(), d.total.toString())
                    RimeDeployer.State.Building -> stringResource(R.string.deploy_running)
                    is RimeDeployer.State.Failed -> stringResource(R.string.deploy_failed) + "：" + d.message
                    else -> if (Deploy.deployer.isDeployed) stringResource(R.string.deploy_ready) else stringResource(R.string.deploy_needed)
                },
                value = Deploy.deployer.lastDeployMillis?.let { stringResource(R.string.deploy_took, (it / 1000.0).let { s -> "%.1f".format(s) }) },
            )
            if (busy) {
                val copying = deploy as? RimeDeployer.State.Copying
                if (copying != null) LinearProgressIndicator({ copying.done.toFloat() / copying.total.coerceAtLeast(1) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
            RowDivider()
            ActionRow(stringResource(R.string.dicts_redeploy), enabled = !busy) { Deploy.deployNow() }
        }

        // 内置词库
        val builtins = ext.builtins.filter { ext.builtinVisible(it.id) }
        if (builtins.isNotEmpty()) {
            Group(header = stringResource(R.string.dicts_builtin), footer = stringResource(R.string.dicts_builtin_footer)) {
                builtins.forEachIndexed { i, b ->
                    if (i > 0) RowDivider()
                    val server = ext.builtinServer[b.id]
                    val entries = if (server != null && cn.enclavekb.enclave.dicts.DictUpdatePolicy.usesServerCopy(server.version, b.version)) server.entries else b.entries
                    SettingRow(builtinName(b.id), subtitle = stringResource(R.string.dicts_entries, countText(entries)), chevron = false, onClick = { menuFor = b.id }) {
                        Switch(ext.isOn(b.id), { ExtDictStore.setEnabled(b.id, it) })
                    }
                }
            }
        }
        val removed = ext.builtins.filter { !ext.builtinVisible(it.id) }
        if (removed.isNotEmpty()) {
            Group(header = stringResource(R.string.dicts_removed_builtin)) {
                removed.forEachIndexed { i, b ->
                    if (i > 0) RowDivider()
                    SettingRow(builtinName(b.id), chevron = false, onClick = { ExtDictStore.restoreBuiltin(b.id) }) {
                        Text(stringResource(R.string.dicts_restore), color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // 在线词库
        Group(
            header = stringResource(R.string.dicts_online),
            footer = ext.error?.let { stringResource(R.string.dicts_download_failed) } ?: stringResource(R.string.dicts_online_footer),
        ) {
            if (ext.catalogLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            ext.catalog.dicts.forEachIndexed { i, item ->
                if (i > 0) RowDivider()
                OnlineRow(item, ext, lang, onMenu = { menuFor = item.id })
            }
        }

        // 导入的词库
        val imported = ext.installed.filter { it.kind == ExtDictStore.Kind.IMPORTED }
        Group(header = stringResource(R.string.dicts_imported), footer = stringResource(R.string.dicts_import_footer)) {
            imported.forEach { item ->
                SettingRow(
                    item.name, subtitle = stringResource(R.string.dicts_entries, countText(item.entries)) + (item.fileName?.let { " · $it" } ?: ""),
                    chevron = false, onClick = { menuFor = item.id },
                ) { Switch(ext.isOn(item.id), { ExtDictStore.setEnabled(item.id, it) }) }
                RowDivider()
            }
            ActionRow(stringResource(R.string.dicts_import)) { pick.launch(arrayOf("*/*")) }
        }

        GrammarGroup()

        Group(header = stringResource(R.string.dicts_auto_update), footer = checkResult ?: stringResource(R.string.dicts_auto_update_footer)) {
            SwitchRow(stringResource(R.string.dicts_auto_update), prefs[PrefKeys.dictsAutoUpdate.key] ?: true) { Prefs.setBool(PrefKeys.dictsAutoUpdate, it) }
            RowDivider()
            val checking = stringResource(R.string.dicts_checking)
            val none = stringResource(R.string.dicts_check_none)
            val failed = stringResource(R.string.dicts_check_failed)
            val updatedFmt = stringResource(R.string.dicts_check_updated)
            ActionRow(stringResource(R.string.dicts_check_now)) {
                checkResult = checking
                scope.launch {
                    val n = ExtDictStore.checkUpdates()
                    checkResult = when {
                        n == null -> failed
                        n == 0 -> none
                        else -> updatedFmt.format(n.toString())
                    }
                }
            }
        }
        Note(stringResource(R.string.dicts_license_note))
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

@Composable
private fun OnlineRow(item: ExtDictCatalog.Item, ext: ExtDictStore.State, lang: String, onMenu: () -> Unit) {
    val progress = ext.downloads[item.id]
    val name = displayName(item, lang)
    val summary = listOfNotNull(
        item.summary?.value(lang),
        stringResource(R.string.dicts_entries, countText(item.entries)),
        sizeText(item.size),
    ).joinToString(" · ")
    when {
        progress != null -> Column {
            SettingRow(name, subtitle = summary, chevron = false, onClick = { ExtDictStore.cancelDownload(item.id) }) {
                Text("${(progress * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        }
        ext.isDownloaded(item.id) -> SettingRow(
            name, subtitle = if (ext.update(item)) stringResource(R.string.dicts_has_update) else summary, chevron = false, onClick = onMenu,
        ) { Switch(ext.isOn(item.id), { ExtDictStore.setEnabled(item.id, it) }) }
        item.url.isNullOrEmpty() -> SettingRow(name, subtitle = summary, chevron = false) {
            Text(stringResource(R.string.dicts_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        else -> SettingRow(name, subtitle = summary, chevron = false, onClick = { ExtDictStore.download(item) }) {
            Text(stringResource(R.string.dicts_download), color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun DictMenu(id: String, ext: ExtDictStore.State, lang: String, onDismiss: () -> Unit) {
    val builtin = ext.builtins.any { it.id == id }
    val installed = ext.installed.firstOrNull { it.id == id }
    val catalogItem = ext.catalog.dicts.firstOrNull { it.id == id }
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val license = catalogItem?.license ?: installed?.license ?: if (builtin) builtinLicense(id) else null
                license?.let { Text(licenseText(it), style = MaterialTheme.typography.bodySmall) }
                installed?.let { Text(stringResource(R.string.dicts_entries, countText(it.entries)) + " · " + sizeText(it.size) + " · " + it.version.take(10)) }
                if (renaming) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true)
            }
        },
        confirmButton = {
            when {
                renaming -> TextButton({ ExtDictStore.rename(id, name); onDismiss() }) { Text(stringResource(R.string.action_save)) }
                catalogItem != null && ext.update(catalogItem) -> TextButton({ ExtDictStore.download(catalogItem); onDismiss() }) { Text(stringResource(R.string.dicts_update)) }
                installed?.kind == ExtDictStore.Kind.IMPORTED -> TextButton({ renaming = true }) { Text(stringResource(R.string.dicts_rename)) }
                else -> TextButton(onDismiss) { Text(stringResource(R.string.action_ok)) }
            }
        },
        dismissButton = {
            if (!renaming && (builtin || installed != null)) {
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

/** 整句模型卡片（iOS GrammarCard）：下载、暂停 / 继续、线路、开关、删除。 */
@Composable
private fun GrammarGroup() {
    val g by GrammarDownloader.state.collectAsState()
    Group(header = stringResource(R.string.grammar_title), footer = stringResource(R.string.grammar_footer)) {
        when {
            g.installed -> {
                SwitchRow(
                    stringResource(R.string.grammar_title), g.enabled,
                    subtitle = listOfNotNull(
                        g.installedSize?.let(::sizeText),
                        g.downloadedVersion,
                        g.downloadedAt?.let { java.text.DateFormat.getDateInstance().format(java.util.Date(it)) },
                    ).joinToString(" · "),
                ) { GrammarDownloader.setEnabled(it) }
                RowDivider()
                ActionRow(stringResource(R.string.grammar_delete), destructive = true) { GrammarDownloader.delete() }
            }
            g.downloading -> {
                SettingRow(stringResource(R.string.grammar_downloading), value = "${sizeText(g.received)} / ${sizeText(g.expected)}")
                LinearProgressIndicator({ g.fraction }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                ActionRow(stringResource(R.string.grammar_pause)) { GrammarDownloader.pause() }
            }
            else -> {
                CardText(stringResource(R.string.grammar_intro, sizeText(GrammarModel.APPROXIMATE_SIZE)))
                g.failure?.let {
                    CardText(
                        stringResource(if (it == GrammarDownloader.Failure.CORRUPT) R.string.grammar_corrupt else R.string.grammar_network),
                        MaterialTheme.colorScheme.error,
                    )
                }
                SegmentedRow(stringResource(R.string.grammar_line)) {
                    Segmented(listOf(GrammarModel.Line.CN, GrammarModel.Line.GLOBAL), g.line, {
                        stringResource(if (it == GrammarModel.Line.CN) R.string.grammar_line_cn else R.string.grammar_line_global)
                    }) { GrammarDownloader.setLine(it) }
                }
                RowDivider()
                ActionRow(
                    if (g.paused) stringResource(R.string.grammar_resume, sizeText(g.received), sizeText(g.expected))
                    else stringResource(R.string.grammar_download),
                ) { GrammarDownloader.download() }
            }
        }
    }
}

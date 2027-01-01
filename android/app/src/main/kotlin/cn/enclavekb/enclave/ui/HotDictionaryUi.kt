package cn.enclavekb.enclave.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.dicts.DictSection
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.HotDictionary
import cn.enclavekb.enclave.dicts.HotDictionary.Category
import cn.enclavekb.enclave.dicts.HotDictionary.Status
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.rime.RimeDeployer

internal fun hotTitle(group: Category) = when (group) {
    Category.INSTALLED -> L("已装", "Installed", "インストール済み")
    Category.COMMON -> L("常用", "Common", "よく使うもの")
    Category.POP -> L("明星和热梗", "Celebrities and memes", "有名人と流行語")
    Category.BRAND -> L("品牌和产品", "Brands and products", "ブランドと製品")
    Category.GAME -> L("游戏", "Games", "ゲーム")
    Category.INDUSTRY -> L("行业", "Industries", "業界")
}

@Composable
internal fun HotDirectory(
    ext: ExtDictStore.State, lang: String, query: String, category: Category?, deploy: RimeDeployer.State,
    select: (Category) -> Unit, push: (Route) -> Unit, details: (String) -> Unit,
) {
    val version = remember(isBusy(deploy), ext.installed, ResumeTick.value) { cn.enclavekb.enclave.Deploy.deployer.deployedVersion }
    val rows = mutableListOf<HotDictionary>()
    for (b in ext.builtins) {
        val item = ext.catalog.effectiveItems.find { it.id == b.id }
        val status = if (ext.builtinVisible(b.id)) Status.INSTALLED else Status.REMOVED
        rows += HotDictionary(b.id, builtinName(b.id), HotDictionary.category(DictSection.ofBuiltin(b.id), item?.group),
            status, builtinInfo(ext, b).first, item?.summary?.value(lang),
            DictSection.BUILTIN_ALIASES[b.id].orEmpty() + item?.aliases.orEmpty(), true)
    }
    for (item in ext.catalog.effectiveItems) {
        if (ext.builtins.any { it.id == item.id }) continue
        val local = ext.installed.firstOrNull { it.id == item.id }
        val status = when {
            local == null -> Status.AVAILABLE
            ext.waitingForDeployment(local, version) -> Status.WAITING
            else -> Status.INSTALLED
        }
        rows += HotDictionary(item.id, catalogName(item, lang), HotDictionary.category(item.section, item.group), status,
            local?.entries ?: item.entries, item.summary?.value(lang),
            item.aliases + listOfNotNull(item.name.zh, item.name.en, item.name.ja, item.summary?.zh, item.summary?.en, item.summary?.ja),
            false, item)
    }
    // 服务器移除了某项或暂时只有内置目录，仍让用户能查看、关闭和删除本机已有词库。
    for (local in ext.installed) {
        if (local.kind != ExtDictStore.Kind.DOWNLOADED || rows.any { it.id == local.id }) continue
        val status = if (ext.waitingForDeployment(local, version)) Status.WAITING else Status.INSTALLED
        rows += HotDictionary(local.id, local.name, Category.COMMON, status, local.entries, null, emptyList(), false)
    }
    if (ext.catalogLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    if (ext.error != null) Note(stringResource(R.string.dicts_download_failed))
    if (category == null && query.isBlank()) {
        HotTiles(rows, ext, lang) { if (it == Category.GAME) push(Route.GameDicts) else select(it) }
        return
    }
    val matches = HotDictionary.results(rows, query, category)
    if (matches.isEmpty()) Note(L("没有找到", "No results", "見つかりませんでした"))
    for (group in Category.entries) {
        val found = matches[group] ?: continue
        Group(header = hotTitle(group), headerDetail = stringResource(R.string.dict_n, found.size.toString())) {
            val families = mutableSetOf<String>()
            var first = true
            for (row in found) {
                val family = row.item?.familyId?.takeIf { query.isBlank() && category != Category.INSTALLED }
                if (family != null && !families.add(family)) continue
                if (!first) RowDivider()
                first = false
                if (family != null) FamilyRow(family, ext, lang) { push(Route.DictFamily(family)) }
                else HotRow(row, query, ext, lang, deploy) { details(row.id) }
            }
        }
    }
}

@Composable
private fun HotTiles(rows: List<HotDictionary>, ext: ExtDictStore.State, lang: String, select: (Category) -> Unit) {
    val groups = Category.entries.mapNotNull { group ->
        val items = rows.filter { if (group == Category.INSTALLED) it.state == Status.INSTALLED else it.category == group }
        if (items.isEmpty()) null else group to items
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        val count = HotDictionary.columns(maxWidth.value, LocalDensity.current.fontScale)
        Column(Modifier.widthIn(max = 840.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(L("分类", "Categories", "分類"), style = MaterialTheme.typography.titleMedium)
            for (line in groups.chunked(count)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for ((group, items) in line) {
                        val installed = items.count { it.state == Status.INSTALLED }
                        val enabled = items.count { it.state == Status.INSTALLED && ext.isOn(it.id) }
                        val n = items.size
                        Surface(onClick = { select(group) }, modifier = Modifier.weight(1f).heightIn(min = 84.dp),
                            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(hotTitle(group), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                    if (items.any { ext.isFresh(it.id) }) NewBadge()
                                    Text(" ›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val detail = when {
                                    group == Category.INSTALLED -> {
                                        val words = wordsText(items.filter { ext.isOn(it.id) }.sumOf { it.entries }, lang)
                                        L("开着 $enabled 个 · 约 $words", "$enabled enabled · $words", "$enabled 件有効・$words")
                                    }
                                    installed == 0 -> L("$n 个 · 还没装", "$n total · None installed", "全 $n 件・未導入")
                                    else -> L("$n 个 · 已装 $installed", "$n total · $installed installed", "全 $n 件・$installed 件導入済み")
                                }
                                Text(detail, style = MaterialTheme.typography.bodySmall,
                                    color = if (group == Category.INSTALLED) DashColors.greenText() else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    repeat(count - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun HotRow(row: HotDictionary, query: String, ext: ExtDictStore.State, lang: String, deploy: RimeDeployer.State, details: () -> Unit) {
    val item = row.item
    val progress = ext.downloads[row.id]
    val name = row.name
    val highlight = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = L("来源和许可", "Source and license", "出典とライセンス"), onClick = details)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(buildAnnotatedString {
                append(name)
                for (index in row.highlighted(query)) addStyle(SpanStyle(color = highlight, fontWeight = FontWeight.Bold), index, index + 1)
            }, style = MaterialTheme.typography.bodyLarge)
            val version = ext.installed.firstOrNull { it.id == row.id }?.version ?: item?.version
            val detail = listOfNotNull(wordsText(row.entries, lang), version?.takeIf { it.isNotEmpty() }?.let { editionText(it) },
                row.summary).joinToString(" · ")
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (row.state == Status.INSTALLED) InstalledBadges(row.builtin, ext.justUpdated(row.id),
                    item?.let { ext.update(it) } ?: (ext.builtinUpdate(row.id) != null))
                else if (ext.isFresh(row.id)) NewBadge()
            }
        }
        when {
            ext.queued(row.id) -> Text(BatchCopy.queued)
            ext.batchCurrent(row.id) -> TextButton(onClick = ExtDictStore::cancelBatch) { Text(BatchCopy.cancel) }
            progress != null -> TextButton({ ExtDictStore.cancelDownload(row.id) }) {
                Text(stringResource(R.string.action_cancel) + " " + (progress * 100).toInt() + "%")
            }
            row.state == Status.WAITING -> Text(deploymentLabel(deploy), style = MaterialTheme.typography.bodySmall)
            row.state == Status.INSTALLED -> Switch(ext.isOn(row.id), { ExtDictStore.setEnabled(row.id, it) },
                modifier = Modifier.semantics { contentDescription = name })
            row.state == Status.REMOVED -> CapsuleButton(stringResource(R.string.dicts_restore)) { ExtDictStore.restoreBuiltin(row.id) }
            item == null || item.url.isNullOrEmpty() -> Text(stringResource(R.string.dicts_unavailable))
            else -> CapsuleButton(stringResource(R.string.dicts_download)) { ExtDictStore.download(item) }
        }
    }
}

@Composable
internal fun deploymentLabel(deploy: RimeDeployer.State): String {
    return when (val status = currentDeploymentStatus(deploy)) {
        DeploymentStatus.INITIAL, DeploymentStatus.READY -> L("等待部署", "Waiting for installation", "適用待ち")
        else -> status.label()
    }
}

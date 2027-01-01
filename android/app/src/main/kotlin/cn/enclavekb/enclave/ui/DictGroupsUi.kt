package cn.enclavekb.enclave.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.DictGroupText
import cn.enclavekb.enclave.dicts.DictSection
import cn.enclavekb.enclave.dicts.DictUpdatePolicy
import cn.enclavekb.enclave.dicts.ExtDictCatalog
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GameDictEntry
import cn.enclavekb.enclave.dicts.GameDictLayout
import cn.enclavekb.enclave.dicts.GamePlatform

/*
 * T109：热门词库按分类分组（design/dict-groups/说明.md，照 iOS App/ExtDictGroupViews.swift）。
 * 词库页四组：常用、明星和热梗、游戏、行业词库；每组先装着的、再删掉的内置（恢复）、再没下的。
 * 游戏收进「游戏词库」一行（二级页按平台分组、能搜索），工业品收进「工业品」一行。
 */

/** 「937 词」「4.5 万词」/「45k words」/「4.5 万語」。 */
fun wordsText(count: Int, lang: String): String {
    val n = DictGroupText.countText(count, zh = lang != "en")
    return when (lang) {
        "en" -> "$n words"
        "ja" -> n + if (n.endsWith("万")) "語" else " 語"
        else -> n + if (n.endsWith("万")) "词" else " 词"
    }
}

/** 「10月31日版」/「Oct 31 edition」：版本是 2026-10-31 这样的日期，不是日期就原样。 */
@Composable
fun editionText(version: String): String {
    val date = runCatching { java.time.LocalDate.parse(version.take(10)) }.getOrNull() ?: return version
    val locale = LocalContext.current.resources.configuration.locales[0]
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")
    val text = stringResource(R.string.dict_edition, java.time.format.DateTimeFormatter.ofPattern(pattern, locale).format(date))
    return unbreakable(text)
}

/** 整段不在中间换行（「10月31日版」窄屏时整段换到下一行，02 r3）：空格换成不断行空格，字之间插 U+2060。 */
fun unbreakable(text: String): String = text.replace(' ', '\u00A0').toList().joinToString("\u2060")

/** 一个内置词库当前的词数和版本（服务器有新版时用新版的）。 */
internal fun builtinInfo(ext: ExtDictStore.State, b: ExtDictStore.Builtin): Pair<Int, String> {
    val server = ext.builtinServer[b.id]
    return if (server != null && DictUpdatePolicy.usesServerCopy(server.version, b.version)) server.entries to server.version else b.entries to b.version
}

/** 一组里开着的词库数和词数（组头灰字只算开着的；二级页的也算进来）。 */
private fun sectionStats(ext: ExtDictStore.State, section: DictSection): Triple<Int, Int, Int> {
    var installed = 0
    var enabled = 0
    var words = 0
    for (b in ext.builtins) {
        if (DictSection.ofBuiltin(b.id) != section || !ext.builtinVisible(b.id)) continue
        installed++
        if (ext.isOn(b.id)) { enabled++; words += builtinInfo(ext, b).first }
    }
    for (item in ext.catalog.effectiveItems) {
        if (item.section != section || !ext.isDownloaded(item.id)) continue
        installed++
        if (ext.isOn(item.id)) { enabled++; words += ext.installed.first { it.id == item.id }.entries }
    }
    return Triple(installed, enabled, words)
}

@Composable
private fun sectionTitle(section: DictSection) = stringResource(
    when (section) {
        DictSection.COMMON -> R.string.dict_section_common
        DictSection.POP -> R.string.dict_section_pop
        DictSection.GAME -> R.string.dict_section_game
        DictSection.INDUSTRY -> R.string.dict_section_industry
    },
)

@Composable
private fun installedSummary(installed: Int, enabled: Int, words: Int, lang: String) =
    if (installed == 0) stringResource(R.string.dict_none_installed)
    else stringResource(R.string.dict_section_summary, enabled.toString(), wordsText(words, lang))

/** 词库页的四组。 */
@Composable
fun DictSectionGroups(ext: ExtDictStore.State, lang: String, push: (Route) -> Unit, onMenu: (String) -> Unit) {
    DictSection.entries.forEach { section ->
        val (installed, enabled, words) = sectionStats(ext, section)
        val footer = if (section == DictSection.INDUSTRY) {
            when {
                ext.downloads.isNotEmpty() -> stringResource(R.string.dict_groups_downloading)
                ext.error != null -> stringResource(R.string.dicts_download_failed)
                else -> stringResource(R.string.dict_groups_footer)
            }
        } else null
        Group(header = sectionTitle(section), headerDetail = installedSummary(installed, enabled, words, lang), footer = footer) {
            if (section == DictSection.COMMON && ext.catalogLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val rows = mutableListOf<@Composable () -> Unit>()
            val builtins = ext.builtins.filter { DictSection.ofBuiltin(it.id) == section && it.id !in DictSection.BUILTIN_GAMES }
            val items = ext.catalog.effectiveItems.filter { it.section == section && it.familyId == null }
            // 装着的
            builtins.filter { ext.builtinVisible(it.id) }.forEach { b -> rows += { BuiltinRow(b, ext, lang) { onMenu(b.id) } } }
            items.filter { ext.isDownloaded(it.id) }.forEach { item -> rows += { CatalogRow(item, ext, lang) { onMenu(item.id) } } }
            // 收进二级页的：一行
            if (section == DictSection.GAME) rows += { GameFamilyRow(ext, lang) { push(Route.GameDicts) } }
            ext.catalog.effectiveItems.filter { it.section == section && it.familyId != null && it.familyId != "game" }
                .map { it.familyId!! }.distinct().forEach { family -> rows += { FamilyRow(family, ext, lang) { push(Route.DictFamily(family)) } } }
            // 删掉的内置、没下的
            builtins.filter { !ext.builtinVisible(it.id) }.forEach { b -> rows += { RemovedRow(builtinName(b.id), { onMenu(b.id) }) { ExtDictStore.restoreBuiltin(b.id) } } }
            items.filter { !ext.isDownloaded(it.id) }.forEach { item -> rows += { CatalogRow(item, ext, lang) { onMenu(item.id) } } }
            rows.forEachIndexed { i, row ->
                if (i > 0) RowDivider()
                row()
            }
        }
    }
}

@Composable
private fun BuiltinRow(b: ExtDictStore.Builtin, ext: ExtDictStore.State, lang: String, prefix: String? = null, onMenu: () -> Unit) {
    val (entries, version) = builtinInfo(ext, b)
    SettingRow(
        builtinName(b.id),
        subtitle = listOfNotNull(prefix, stringResource(R.string.dict_about, wordsText(entries, lang)), editionText(version)).joinToString(" · "),
        chevron = false, onClick = onMenu,
        badges = { InstalledBadges(builtin = true, justUpdated = ext.justUpdated(b.id), hasUpdate = ext.builtinUpdate(b.id) != null) },
    ) { Switch(ext.isOn(b.id), { ExtDictStore.setEnabled(b.id, it) }) }
}

/** 装着的词库名后面（iOS ExtDictRow）：「内置」或「已下载」一直有；再跟「刚更新」或者「有更新」（两个不会同时出现）。 */
@Composable
internal fun InstalledBadges(builtin: Boolean, justUpdated: Boolean, hasUpdate: Boolean) {
    KindBadge(builtin)
    if (justUpdated) JustUpdatedBadge() else if (hasUpdate) HasUpdateBadge()
}

@Composable
private fun RemovedRow(name: String, onMenu: () -> Unit, onRestore: () -> Unit) {
    SettingRow(name, subtitle = stringResource(R.string.dict_builtin_restorable), chevron = false, onClick = onMenu) {
        CapsuleButton(stringResource(R.string.dicts_restore), onClick = onRestore)
    }
}

/** 在线清单里的一项：下载中（进度）、下好的（开关）、拿不到地址、没下（下载）。 */
@Composable
private fun CatalogRow(
    item: ExtDictCatalog.Item,
    ext: ExtDictStore.State,
    lang: String,
    prefix: String? = null,
    name: String = catalogName(item, lang),
    onMenu: () -> Unit,
) {
    val deploy by cn.enclavekb.enclave.rime.RimeDeployer.state.collectAsState()
    val version = remember(isBusy(deploy), ext.installed, ResumeTick.value) { cn.enclavekb.enclave.Deploy.deployer.deployedVersion }
    val progress = ext.downloads[item.id]
    val installed = ext.installed.firstOrNull { it.id == item.id }
    when {
        ext.queued(item.id) -> SettingRow(name, subtitle = BatchCopy.queued, chevron = false, onClick = onMenu)
        progress != null -> Column {
            val percent = " " + (progress * 100).toInt() + "%"
            if (ext.batchCurrent(item.id)) {
                SettingRow(name, subtitle = availableSubtitle(item, lang, prefix), chevron = false, onClick = onMenu)
                Text(percent, Modifier.padding(horizontal = 16.dp))
                BatchCancel(ExtDictStore::cancelBatch)
            } else {
                SettingRow(name, subtitle = availableSubtitle(item, lang, prefix), chevron = false, onClick = onMenu) {
                    TextButton({ ExtDictStore.cancelDownload(item.id) }) { Text(stringResource(R.string.action_cancel) + percent) }
                }
            }
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        }
        // 「有更新」改成标签，副标题照旧写词数和版本（02 HD3，原来副标题换成「有新版本」）。
        installed != null && ext.waitingForDeployment(installed, version) -> SettingRow(
            name, subtitle = deploymentLabel(deploy), chevron = false, onClick = onMenu,
        )
        installed != null -> SettingRow(
            name,
            subtitle = listOfNotNull(prefix, stringResource(R.string.dict_about, wordsText(installed.entries, lang)), editionText(installed.version)).joinToString(" · "),
            chevron = false, onClick = onMenu,
            badges = { InstalledBadges(builtin = false, justUpdated = ext.justUpdated(item.id), hasUpdate = ext.update(item)) },
        ) { Switch(ext.isOn(item.id), { ExtDictStore.setEnabled(item.id, it) }) }
        item.url.isNullOrEmpty() -> SettingRow(name, subtitle = availableSubtitle(item, lang, prefix), chevron = false, onClick = onMenu, badges = newBadge(ext, item.id)) {
            Text(stringResource(R.string.dicts_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // 「下载」浅紫胶囊（iOS CapsuleButton，02 HD3）；服务器新加、还没看过的标「新」。
        else -> SettingRow(
            name, subtitle = if (ext.failedDownload == item.id) stringResource(R.string.grammar_badge_failed)
                else availableSubtitle(item, lang, prefix), chevron = false, onClick = onMenu,
            badges = newBadge(ext, item.id),
        ) {
            CapsuleButton(stringResource(R.string.dicts_download)) { ExtDictStore.download(item) }
        }
    }
}

/** 没下的词库：服务器新加、在热门词库页还没看过的标「新」（iOS OnlineRow isNew）。 */
private fun newBadge(ext: ExtDictStore.State, id: String): (@Composable RowScope.() -> Unit)? =
    if (ext.isFresh(id)) ({ NewBadge() }) else null

@Composable
private fun availableSubtitle(item: ExtDictCatalog.Item, lang: String, prefix: String? = null) = listOfNotNull(
    prefix,
    stringResource(R.string.dict_about, wordsText(item.entries, lang)),
    sizeText(item.size),
    item.summary?.value(lang),
).joinToString(" · ")

@Composable
fun catalogName(item: ExtDictCatalog.Item, lang: String): String =
    if (item.license == cn.enclavekb.enclave.dicts.License.WIKI) {
        stringResource(if (cn.enclavekb.enclave.dicts.GrammarDownloader.isMainland()) R.string.dict_baike_cn else R.string.dict_baike_global)
    } else item.name.value(lang)

/** 游戏词库页的所有项：内置游戏（热门）+ 清单里 family 是 game 的。 */
@Composable
private fun gameEntries(ext: ExtDictStore.State, lang: String): List<GameDictEntry> {
    val builtins = ext.builtins.filter { it.id in DictSection.BUILTIN_GAMES }.mapIndexed { i, b ->
        GameDictEntry(
            b.id, builtinName(b.id), GamePlatform.HOT, DictSection.BUILTIN_ALIASES[b.id].orEmpty(),
            if (ext.builtinVisible(b.id)) GameDictEntry.State.INSTALLED else GameDictEntry.State.REMOVED, i,
            DictSection.BUILTIN_PLATFORMS[b.id].orEmpty(),
        )
    }
    val online = ext.catalog.effectiveItems.filter { it.familyId == "game" }.mapIndexed { i, item ->
        GameDictEntry(
            item.id, catalogName(item, lang), GamePlatform.of(item.platform), item.aliases,
            if (ext.isDownloaded(item.id)) GameDictEntry.State.INSTALLED else GameDictEntry.State.AVAILABLE, 100 + i,
            item.platforms.mapNotNull { raw -> GamePlatform.entries.firstOrNull { it.raw == raw } },
        )
    }
    return builtins + online
}

@Composable
private fun GameFamilyRow(ext: ExtDictStore.State, lang: String, onClick: () -> Unit) {
    val entries = gameEntries(ext, lang)
    val installed = entries.count { it.state == GameDictEntry.State.INSTALLED }
    val names = entries.filter { it.platform == GamePlatform.HOT }.map { it.name }
    val sample = names.take(4).joinToString(if (lang == "en") ", " else "、") + if (names.size > 4) (if (lang == "en") " " else "") + stringResource(R.string.dict_and_more) else ""
    SettingRow(
        stringResource(R.string.dict_game_family),
        subtitle = stringResource(R.string.dict_family_dicts, entries.size.toString()) + " · " + installedCount(installed) + "\n" + sample,
        onClick = onClick,
        // 里面有「新」的，入口这一行也标「新」（02 HD3 ⑥，iOS familyRow）。
        badges = if (entries.any { ext.isFresh(it.id) }) ({ NewBadge() }) else null,
    )
}

@Composable
private fun installedCount(n: Int) = if (n == 0) stringResource(R.string.dict_none_installed) else stringResource(R.string.dict_installed_count, n.toString())

@Composable
private fun familyName(family: String, ext: ExtDictStore.State, lang: String): String =
    ext.catalog.families[family]?.name?.value(lang) ?: if (family == "gongye") stringResource(R.string.dict_family_gongye) else family

@Composable
internal fun FamilyRow(family: String, ext: ExtDictStore.State, lang: String, onClick: () -> Unit) {
    val items = ext.catalog.effectiveItems.filter { it.familyId == family }
    val on = items.filter { ext.isDownloaded(it.id) }
    val words = on.filter { ext.isOn(it.id) }.sumOf { i -> ext.installed.first { it.id == i.id }.entries }
    val second = listOfNotNull(
        stringResource(R.string.dict_family_categories, items.size.toString()),
        installedCount(on.size),
        if (words > 0) stringResource(R.string.dict_about, wordsText(words, lang)) else null,
    ).joinToString(" · ")
    val third = if (family == "gongye") "\n" + stringResource(R.string.dict_gongye_source_short) else ""
    SettingRow(familyName(family, ext, lang), subtitle = second + third, onClick = onClick, badges = if (items.any { ext.isFresh(it.id) }) ({ NewBadge() }) else null)
}

/** 「游戏名」词库：收了没有单独词库的游戏的名字。 */
private const val GAME_NAMES_ID = "gamenames"

/** 游戏词库页打开时先填好的搜索词（CI 截图用，MainActivity 的 enclave.query）；用一次就清掉。 */
var gameDictsStartQuery: String = ""

/** 游戏词库页：搜索 + 一排分类；「全部」按平台分组，平台组超过 4 个只露前 3 个。 */
@Composable
fun GameDictsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lang = AppLanguage.code(context)
    val ext by ExtDictStore.state.collectAsState()
    var query by remember { mutableStateOf(gameDictsStartQuery.also { gameDictsStartQuery = "" }) }
    var only by remember { mutableStateOf<GamePlatform?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { ExtDictStore.refreshCatalog(onPageOpen = true) }
    val entries = gameEntries(ext, lang)
    // 搜索框和分类一排停在顶上，不跟着列表滚（iOS 的顶栏）；开始搜索时分类收起，只留搜索框。
    val pinned: @Composable ColumnScope.() -> Unit = {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text(stringResource(R.string.dict_game_search)) }, singleLine = true,
            trailingIcon = { if (query.isNotEmpty()) TextButton({ query = "" }) { Text(stringResource(R.string.dict_clear)) } },
        )
        if (query.isBlank()) {
            val counts = GameDictLayout.counts(entries)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(only == null, { only = null }, label = { Text(stringResource(R.string.dict_all) + " " + entries.size) })
                GamePlatform.entries.filter { (counts[it] ?: 0) > 0 }.forEach { p ->
                    FilterChip(only == p, { only = p }, label = { Text(platformTitle(p) + " " + counts[p]) })
                }
            }
        }
    }
    Page(stringResource(R.string.dict_game_family), onBack, pinned = pinned) {
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(cn.enclavekb.enclave.settings.Prefs.data.collectAsState().value)) {
            Note(stringResource(R.string.dicts_need_privacy))
        }
        if (query.isBlank()) {
            GameDictLayout.groups(entries, only).forEach { group ->
                Group(header = platformTitle(group.platform), headerDetail = platformSummary(group, lang, ext)) {
                    group.rows.forEachIndexed { i, e ->
                        if (i > 0) RowDivider()
                        GameRow(e, ext, lang, label = if (group.platform == GamePlatform.HOT) hotLabel(e, lang) else null) { menuFor = it }
                    }
                    if (group.folded) {
                        RowDivider()
                        ActionRow(stringResource(R.string.dict_all_n, group.total.toString())) { only = group.platform }
                    }
                }
            }
        } else {
            // 照 iOS searchSections：「有词库」「只收了游戏名」两组，匹配规则一样（游戏名、常用简称）。
            val found = GameDictLayout.search(query, entries)
            val titles = ext.catalog.gameTitles.filter { GameDictLayout.matches(query, it.name) }
            val names = entries.firstOrNull { it.id == GAME_NAMES_ID }
            if (found.isEmpty() && titles.isEmpty()) Note(stringResource(R.string.dict_game_not_found))
            if (found.isNotEmpty()) {
                Group(header = stringResource(R.string.dict_game_with_dict), headerDetail = stringResource(R.string.dict_n, found.size.toString())) {
                    found.forEachIndexed { i, e ->
                        if (i > 0) RowDivider()
                        GameRow(e, ext, lang, label = hotLabel(e, lang) ?: platformTitle(e.platform)) { menuFor = it }
                    }
                }
            }
            if (titles.isNotEmpty()) {
                // 「游戏名」词库放第一行（已经在「有词库」里的不重复），下面每个游戏一行，同一张卡片。
                val first = names?.takeIf { n -> found.none { it.id == n.id } }
                val dictName = names?.name ?: stringResource(R.string.dict_gamenames)
                Group(header = stringResource(R.string.dict_game_name_only), headerDetail = stringResource(R.string.dict_n, titles.size.toString())) {
                    first?.let { GameRow(it, ext, lang, label = null) { id -> menuFor = id } }
                    titles.forEachIndexed { i, t ->
                        if (i > 0 || first != null) RowDivider()
                        val platform = GamePlatform.entries.firstOrNull { it.raw == t.platform }?.let { platformTitle(it) }
                        SettingRow(
                            t.name,
                            subtitle = listOfNotNull(platform, stringResource(R.string.dict_game_title_hint, dictName)).joinToString(" · "),
                            chevron = false,
                        )
                    }
                }
            }
        }
        Note(stringResource(R.string.dict_game_footer))
    }
    menuFor?.let { id -> DictMenu(id, ext, lang) { menuFor = null } }
}

@Composable
private fun GameRow(e: GameDictEntry, ext: ExtDictStore.State, lang: String, label: String?, onMenu: (String) -> Unit) {
    val builtin = ext.builtins.firstOrNull { it.id == e.id }
    val item = ext.catalog.effectiveItems.firstOrNull { it.id == e.id }
    when {
        e.state == GameDictEntry.State.REMOVED -> RemovedRow(e.name, { onMenu(e.id) }) { ExtDictStore.restoreBuiltin(e.id) }
        builtin != null -> BuiltinRow(builtin, ext, lang, label) { onMenu(e.id) }
        item != null -> CatalogRow(item, ext, lang, label) { onMenu(e.id) }
    }
}

/** 热门里第二行先写的平台（「手机、电脑」，照 iOS hotLabel）；没写平台的为 null。 */
@Composable
private fun hotLabel(e: GameDictEntry, lang: String): String? =
    if (e.platforms.isEmpty()) null else e.platforms.map { platformTitle(it) }.joinToString(if (lang == "en") ", " else "、")

@Composable
private fun platformTitle(p: GamePlatform) = stringResource(
    when (p) {
        GamePlatform.HOT -> R.string.game_hot
        GamePlatform.GENERAL -> R.string.game_general
        GamePlatform.MOBILE -> R.string.game_mobile
        GamePlatform.PC -> R.string.game_pc
        GamePlatform.STEAM -> R.string.game_steam
        GamePlatform.CONSOLE -> R.string.game_console
        GamePlatform.RETRO -> R.string.game_retro
    },
)

@Composable
private fun platformSummary(group: GameDictLayout.Group, lang: String, ext: ExtDictStore.State): String {
    if (group.platform == GamePlatform.HOT) {
        // 热门照首页组头：「已装 5 个，约 7,700 词」。
        val on = group.rows.filter { it.state == GameDictEntry.State.INSTALLED && ext.isOn(it.id) }
        val words = on.sumOf { e ->
            ext.builtins.firstOrNull { it.id == e.id }?.let { builtinInfo(ext, it).first }
                ?: ext.installed.firstOrNull { it.id == e.id }?.entries ?: 0
        }
        return installedSummary(group.installed, on.size, words, lang)
    }
    if (group.platform == GamePlatform.GENERAL) return stringResource(R.string.game_general_detail)
    var text = stringResource(R.string.dict_n, group.total.toString())
    if (group.platform == GamePlatform.CONSOLE) text = stringResource(R.string.game_console_detail) + " · " + text
    if (group.installed > 0) text += " · " + stringResource(R.string.dict_installed_count, group.installed.toString())
    return text
}

/** 工业品这类二级页：已装（开关）、可以下载；最下面「下载其余 N 个」。 */
@Composable
fun DictFamilyScreen(family: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val lang = AppLanguage.code(context)
    val ext by ExtDictStore.state.collectAsState()
    var menuFor by remember { mutableStateOf<String?>(null) }
    val items = ext.catalog.effectiveItems.filter { it.familyId == family }.distinctBy { it.id }
    val installed = items.filter { ext.isDownloaded(it.id) }
    val rest = ext.remaining(family)
    val batch = ext.batch?.takeIf { it.family == family }
    val note = ext.catalog.families[family]?.note?.value(lang) ?: if (family == "gongye") stringResource(R.string.dict_gongye_source) else null
    // 打开分组页按同意状态和自动更新开关决定是否刷新。
    LaunchedEffect(Unit) { ExtDictStore.refreshCatalog(onPageOpen = true) }
    Page(familyName(family, ext, lang), onBack) {
        if (!cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(cn.enclavekb.enclave.settings.Prefs.data.collectAsState().value)) {
            Note(stringResource(R.string.dicts_need_privacy))
        }
        if (installed.isNotEmpty()) {
            val words = installed.filter { ext.isOn(it.id) }.sumOf { i -> ext.installed.first { it.id == i.id }.entries }
            Group(header = stringResource(R.string.dict_family_installed, installed.size.toString(), wordsText(words, lang))) {
                installed.forEachIndexed { i, item ->
                    if (i > 0) RowDivider()
                    CatalogRow(item, ext, lang, name = DictGroupText.stripFamilyPrefix(catalogName(item, lang))) { menuFor = item.id }
                }
            }
        }
        val available = items.filter { !ext.isDownloaded(it.id) }
        if (available.isNotEmpty()) {
            Group(header = stringResource(R.string.dict_available), footer = note) {
                available.forEachIndexed { i, item ->
                    if (i > 0) RowDivider()
                    CatalogRow(item, ext, lang, name = DictGroupText.stripFamilyPrefix(catalogName(item, lang))) { menuFor = item.id }
                }
            }
        } else if (note != null) Note(note)
        if (batch != null) BatchActions(batch)
        if (rest.size > 1 && ext.batch?.active != true) {
            Group(footer = stringResource(R.string.dict_download_rest_note)) {
                ActionRow(stringResource(R.string.dict_download_rest, rest.size.toString(), sizeText(rest.sumOf { it.size }))) {
                    ExtDictStore.downloadRemaining(family)
                }
            }
        }
    }
    menuFor?.let { id -> DictMenu(id, ext, lang) { menuFor = null } }
}

@Composable
internal fun BatchCancel(cancel: () -> Unit) {
    TextButton(onClick = cancel) { Text(BatchCopy.cancel) }
}

@Composable
internal fun BatchActions(batch: cn.enclavekb.enclave.dicts.BatchStatus) {
    when {
        batch.failed -> Note(BatchCopy.failed)
        batch.cancelled -> Note(BatchCopy.cancelled)
        else -> Group(footer = BatchCopy.warning) {
            Note(BatchCopy.progress(batch.index + 1, batch.ids.size))
        }
    }
}

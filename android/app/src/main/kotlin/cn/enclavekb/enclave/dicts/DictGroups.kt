package cn.enclavekb.enclave.dicts

/**
 * T109：热门词库按分类分组（iOS Shared/DictGroups.swift，design/dict-groups/说明.md）。
 * 词库页四组：常用、明星和热梗、游戏、行业词库；游戏、工业品收进二级页。游戏词库页按平台分组、能搜索。纯 Kotlin。
 */
enum class DictSection(val raw: String) {
    COMMON("common"), POP("pop"), GAME("game"), INDUSTRY("industry");

    companion object {
        /** 清单里的 group 没写或不认识的算常用。 */
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: COMMON

        /** 内置词库的分组（照 iOS ExtDict.builtins）。 */
        fun ofBuiltin(id: String) = when (id) {
            "meme" -> POP
            "it", "caijing" -> INDUSTRY
            in BUILTIN_GAMES -> GAME
            else -> COMMON
        }

        val BUILTIN_GAMES = setOf("lol", "wzry", "genshin", "dota2", "hpjy")

        /** 内置游戏的搜索简称（照 iOS）。 */
        val BUILTIN_ALIASES = mapOf(
            "lol" to listOf("LOL", "英雄联盟手游"),
            "wzry" to listOf("王者"),
            "genshin" to listOf("Genshin"),
            "dota2" to listOf("Dota", "刀塔", "DOTA2"),
            "hpjy" to listOf("吃鸡", "和平"),
        )

        /** 内置游戏在哪些平台上玩：游戏词库页「热门」里第二行先写（照 iOS ExtDict.builtins 的 platforms）。 */
        val BUILTIN_PLATFORMS = mapOf(
            "lol" to listOf(GamePlatform.PC),
            "wzry" to listOf(GamePlatform.MOBILE),
            "genshin" to listOf(GamePlatform.MOBILE, GamePlatform.PC),
            "dota2" to listOf(GamePlatform.STEAM),
            "hpjy" to listOf(GamePlatform.MOBILE),
        )
    }
}

/** 游戏词库页的分类，顺序就是「全部」里各组的顺序。 */
enum class GamePlatform(val raw: String) {
    HOT("hot"), GENERAL("general"), MOBILE("mobile"), PC("pc"), STEAM("steam"), CONSOLE("console"), RETRO("retro");

    /** 热门、通用整组都露；平台组超过 4 个只露前 3 个。 */
    val alwaysExpanded get() = this == HOT || this == GENERAL

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: GENERAL
    }
}

/** 游戏词库页的一项。 */
data class GameDictEntry(
    val id: String,
    val name: String,
    val platform: GamePlatform,
    val aliases: List<String> = emptyList(),
    val state: State,
    /** 热度顺序（越小越靠前）。 */
    val heat: Int,
    /** 在哪些平台上玩（「热门」和搜索结果第二行先写）；没写的为空。 */
    val platforms: List<GamePlatform> = emptyList(),
) {
    /** 装着的（开关）、删掉的内置（恢复）、没下的（下载），排序也按这个。 */
    enum class State { INSTALLED, REMOVED, AVAILABLE }
}

object GameDictLayout {
    const val FOLDED_COUNT = 3

    data class Group(val platform: GamePlatform, val rows: List<GameDictEntry>, val total: Int, val installed: Int) {
        val folded get() = rows.size < total
    }

    fun sorted(entries: List<GameDictEntry>) = entries.sortedWith(compareBy({ it.state.ordinal }, { it.heat }))

    /** only 为 null 是「全部」：七组按顺序，空组不显示，平台组超过 4 个只露前 3 个；选了一类只有那一组，全列出。 */
    fun groups(entries: List<GameDictEntry>, only: GamePlatform? = null): List<Group> =
        (only?.let(::listOf) ?: GamePlatform.entries).mapNotNull { platform ->
            val rows = sorted(entries.filter { it.platform == platform })
            if (rows.isEmpty()) return@mapNotNull null
            val fold = only == null && !platform.alwaysExpanded && rows.size > FOLDED_COUNT + 1
            Group(platform, if (fold) rows.take(FOLDED_COUNT) else rows, rows.size, rows.count { it.state == GameDictEntry.State.INSTALLED })
        }

    fun counts(entries: List<GameDictEntry>): Map<GamePlatform, Int> = entries.groupingBy { it.platform }.eachCount()

    /** 搜索用：不分大小写，去掉空格和「：」「·」这些分隔号。 */
    fun normalized(text: String) = text.lowercase().filter { !it.isWhitespace() && it !in "：:·・-—_" }

    fun matches(query: String, name: String, aliases: List<String> = emptyList()): Boolean {
        val q = normalized(query)
        if (q.isEmpty()) return false
        return (listOf(name) + aliases).any { normalized(it).contains(q) }
    }

    fun search(query: String, entries: List<GameDictEntry>) = sorted(entries.filter { matches(query, it.name, it.aliases) })
}

object DictGroupText {
    /** 「8,500」「4.5 万」/「45k」（照 iOS DictGroupText.countText）。zh 为 true 用「万」。 */
    fun countText(count: Int, zh: Boolean): String {
        val rounded = if (count >= 1000) (count + 50) / 100 * 100 else count
        if (count >= 10_000) {
            return if (zh) {
                val w = rounded / 10_000.0
                (if (w >= 10) Math.round(w).toString() else "%.1f".format(java.util.Locale.ROOT, w)).removeSuffix(".0") + " 万"
            } else {
                val k = rounded / 1000.0
                (if (k >= 100) Math.round(k).toString() else "%.1f".format(java.util.Locale.ROOT, k)).removeSuffix(".0") + "k"
            }
        }
        return "%,d".format(java.util.Locale.ROOT, rounded)
    }

    /** 工业品二级页里的名字去掉「工业品·」前缀。 */
    fun stripFamilyPrefix(name: String): String {
        val i = name.indexOfFirst { it == '·' || it == '・' }
        if (i < 0) return name
        return name.substring(i + 1).trim().ifEmpty { name }
    }
}

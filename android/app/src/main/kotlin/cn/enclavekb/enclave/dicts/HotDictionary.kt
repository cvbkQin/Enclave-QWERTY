package cn.enclavekb.enclave.dicts

/** 只索引当前缓存，筛选、打开说明都不触发联网。 */
internal data class HotDictionary(
    val id: String,
    val name: String,
    val category: Category,
    val state: Status,
    val entries: Int,
    val summary: String?,
    val aliases: List<String>,
    val builtin: Boolean,
    val item: ExtDictCatalog.Item? = null,
) {
    enum class Category { INSTALLED, COMMON, POP, BRAND, GAME, INDUSTRY }
    enum class DetailAction { CANCEL, RESTORE, DOWNLOAD, MANAGE, VIEW }

    enum class Status { INSTALLED, REMOVED, AVAILABLE, WAITING }

    fun matches(query: String) = GameDictLayout.matches(query, name, aliases + listOfNotNull(summary))

    /** 搜索忽略大小写和名称中的分隔符。只高亮名称中实际匹配到的字。 */
    fun highlighted(query: String): List<Int> {
        val needle = GameDictLayout.normalized(query)
        if (needle.isBlank()) return emptyList()
        val indices = name.indices.filter { GameDictLayout.normalized(name[it].toString()).isNotEmpty() }
        val start = GameDictLayout.normalized(name).indexOf(needle)
        if (start < 0 || start + needle.length > indices.size) return emptyList()
        return indices.subList(start, start + needle.length)
    }

    companion object {
        fun category(section: DictSection, group: String?) = when {
            group == "brand" -> Category.BRAND
            section == DictSection.GAME -> Category.GAME
            section == DictSection.INDUSTRY -> Category.INDUSTRY
            section == DictSection.POP -> Category.POP
            else -> Category.COMMON
        }

        fun action(builtin: Boolean, removed: Boolean, installed: Boolean, downloading: Boolean, url: String?) = when {
            downloading -> DetailAction.CANCEL
            builtin && removed -> DetailAction.RESTORE
            installed || builtin -> DetailAction.MANAGE
            !url.isNullOrBlank() -> DetailAction.DOWNLOAD
            else -> DetailAction.VIEW
        }

        fun columns(width: Float, fontScale: Float) = when {
            width < 300f || fontScale >= 1.4f -> 1
            width >= 600f -> 3
            else -> 2
        }

        fun results(rows: List<HotDictionary>, query: String, selected: Category?) =
            rows.filter { row ->
                when {
                    query.isNotBlank() -> row.matches(query)
                    selected == Category.INSTALLED -> row.state == Status.INSTALLED
                    else -> row.category == selected
                }
            }.sortedBy { it.state.ordinal }.groupBy { it.category }
    }
}

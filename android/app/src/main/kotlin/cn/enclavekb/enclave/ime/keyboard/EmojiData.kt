package cn.enclavekb.enclave.ime.keyboard

/**
 * 表情面板的数据（iOS KeysPanelData.swift 的 EmojiCatalog、EmojiPanelSection、Kaomoji）。
 * 表情来自仓库里和 iOS 同一份 Keyboard/Emoji/emoji_panel.tsv（编译时拷进 APK 的 assets/keyboard/）。
 */
object EmojiData {
    data class Section(val id: String, val emoji: List<String>)

    /**
     * 「# 分类」一行开一个分类；其余每行「emoji<Tab>版本<Tab>肤色变体」。
     * supported：这台手机能不能画出这个 emoji（安卓上用字体判断，画不出来的不放，免得出方框）。
     * 「笑脸与人物」从 👋 起拆成笑脸、手势两类，别的照文件里的分类，改成短名。
     */
    fun parse(text: String, supported: (String) -> Boolean): List<Section> {
        val categories = ArrayList<Pair<String, MutableList<String>>>()
        for (line in text.lineSequence()) {
            if (line.isEmpty()) continue
            if (line.startsWith("# ")) {
                categories += line.removePrefix("# ") to ArrayList()
                continue
            }
            val emoji = line.substringBefore('\t')
            if (emoji.isNotEmpty() && supported(emoji)) categories.lastOrNull()?.second?.add(emoji)
        }
        val names = mapOf("笑脸与人物" to "笑脸", "动物与自然" to "动物", "食物与饮料" to "食物", "旅行与地点" to "出行")
        val result = ArrayList<Section>()
        for ((name, list) in categories) {
            if (list.isEmpty()) continue
            val split = list.indexOf("👋")
            if (name == "笑脸与人物" && split > 0) {
                result += Section("笑脸", list.subList(0, split).toList())
                result += Section("手势", list.subList(split, list.size).toList())
            } else {
                result += Section(names[name] ?: name, list)
            }
        }
        return result
    }

    fun sections(catalog: List<Section>, recent: List<String>): List<Section> =
        (if (recent.isEmpty()) emptyList() else listOf(Section("最近", recent))) + catalog

    /** 常用颜文字（EP2）：开心、难过、生气、害羞、无语五组。 */
    val kaomoji: List<Section> = listOf(
        Section("开心", listOf(
            "^_^", "^^", "(^_^)", "(≧▽≦)", "(｡•̀ᴗ-)✧", "(๑•̀ㅂ•́)و✧", "(*^▽^*)", "(～￣▽￣)～", "(＾▽＾)",
            "o(*￣▽￣*)o", "(´▽`ʃ♡ƪ)", "(づ｡◕‿‿◕｡)づ", "(｡･ω･｡)", "(・∀・)", "(￣▽￣)~*", "ヾ(≧▽≦*)o", "(ﾉ´ヮ`)ﾉ*: ･ﾟ",
            "♪(^∇^*)", "(ง •_•)ง",
        )),
        Section("难过", listOf("(；′⌒`)", "(T_T)", "(╥﹏╥)", "QAQ", "(´；ω；`)", "(￣﹏￣；)", "(｡>﹏<｡)", "orz")),
        Section("生气", listOf("(╯°□°）╯︵ ┻━┻", "┬─┬ノ( º _ ºノ)", "(￣^￣)", "(｀へ´)", "(＃｀Д´)", "(；一_一)")),
        Section("害羞", listOf("(*/ω＼*)", "(⁄ ⁄•⁄ω⁄•⁄ ⁄)")),
        Section("无语", listOf("(⊙_⊙)?", "(°ー°〃)", "Σ(っ °Д °;)っ", "¯\\_(ツ)_/¯", "(-_-)zzz")),
    )

    /** 用过的放最前，去重，最多 limit 个（表情 30、颜文字 8）。 */
    fun pushRecent(list: List<String>, item: String, limit: Int): List<String> = (listOf(item) + list.filter { it != item }).take(limit)
}

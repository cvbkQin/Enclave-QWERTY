package cn.enclavekb.enclave.logic.predict

/**
 * 打字出 emoji 候选，对应 iOS 的 Keyboard/EmojiTable.swift 和 Shared/EmojiSuggestions.swift：
 * 第一屏前几个候选里第一个是词表里的词（开心、猫、生日）的，在它后面紧挨着放一个 emoji，整屏最多一个，不抢首选。
 * 词表和 iOS 同一份 Keyboard/Emoji/zh_emoji.tsv；每个词最多 3 个 emoji，取系统能显示的第一个（supported 判断）。
 */
class EmojiTable(text: String, supported: (String) -> Boolean = { true }) {
    private val table: Map<String, String>

    /** 「emoji 候选」开关（设置 · 拼音），键盘弹出时读一次。 */
    @Volatile var enabled = true

    init {
        val result = HashMap<String, String>()
        for (line in text.split('\n')) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val first = line.substring(tab + 1).split(' ').firstOrNull { it.isNotEmpty() && supported(it) } ?: continue
            result[line.substring(0, tab)] = first
        }
        table = result
    }

    val size: Int get() = table.size

    fun emoji(word: String): String? = if (enabled) table[word] else null

    companion object {
        /** 看前几个候选找词表里的词。 */
        const val LOOKAHEAD = 3
        /** 开关存的键名（和 iOS 一样）。 */
        const val ENABLED_KEY = "emojiSuggestions.enabled"
    }
}

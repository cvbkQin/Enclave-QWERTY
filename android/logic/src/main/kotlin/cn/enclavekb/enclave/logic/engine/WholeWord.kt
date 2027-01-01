package cn.enclavekb.enclave.logic.engine

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.PinyinTable

/** 中文状态的完整英文拼写。原始码用于会话偏好，索引码只用于只读查询。 */
object WholeWord {
    data class Code(val layout: String, val input: String)
    class Query private constructor(val code: Code, val lookup: String, val nine: Boolean) {
        fun matches(word: String): Boolean {
            val letters = spelling(word)
            return letters.length == code.input.length && letters.indices.all { i ->
                val c = code.input[i]
                c == letters[i] || nine && PinyinTable.digitOfLetter[letters[i]] == c
            }
        }

        companion object {
            fun parse(raw: String, nine: Boolean, scheme: DoublePinyin?): Query? {
                if (raw.length !in 2..40) return null
                if (!nine) {
                    if (!raw.all { it in 'a'..'z' }) return null
                    return Query(Code(scheme?.id ?: "full", raw), raw, false)
                }
                val groups = raw.split('\'')
                if (groups.any { part -> part.isEmpty() || part.zipWithNext().any { it.first.isLetter() && it.second.isLetter() } }) return null
                val input = groups.joinToString("")
                if (input.length < 2 || groups.size > 1 && input.none { it.isLetter() }) return null
                val digits = StringBuilder()
                for (key in input) digits.append(if (key in '2'..'9') key else PinyinTable.digitOfLetter[key] ?: return null)
                return Query(Code("t9", input), digits.toString(), true)
            }

            fun spelling(word: String) = word.lowercase().filter { it in 'a'..'z' }
        }
    }

    data class Score(val word: String, val count: Int)
    data class Choice(val code: Code, val word: String?, val text: String)
    class Undo internal constructor(internal val code: Code, internal val old: Score?, internal val revision: Long)

    /** 仅当前输入框，不接入英文键盘的长期学习。主线程确认写入，引擎线程读排序。 */
    class Memory {
        private val scores = linkedMapOf<Code, Score>()
        private var revision = 0L
        @Synchronized operator fun get(code: Code) = scores[code]

        @Synchronized fun record(choice: Choice): Undo? {
            val old = scores.remove(choice.code)
            val word = choice.word
            when {
                word != null -> scores[choice.code] = Score(word, if (old?.word == word) 2 else 1)
                old == null -> return null
                old.count == 2 -> scores[choice.code] = old.copy(count = 1)
            }
            if (scores.size > 64) scores.remove(scores.keys.first())
            return Undo(choice.code, old, ++revision)
        }

        @Synchronized fun rollback(undo: Undo) {
            if (revision != undo.revision) return
            revision++
            if (undo.old == null) scores.remove(undo.code) else scores[undo.code] = undo.old
        }

        @Synchronized fun clear() {
            revision++
            scores.clear()
        }
    }

    class Menu(val code: Code, val words: List<String>, val original: List<Int?>) {
        fun choice(index: Int, extras: Set<Int>): Choice? {
            val text = words.getOrNull(index) ?: return null
            val source = original[index]
            if (source == null) return Choice(code, text, text)
            if (source in extras || text.all { it.code < 128 }) return null
            return Choice(code, null, text)
        }
    }

    fun protectChinese(raw: String, composition: String, nine: Boolean, scheme: DoublePinyin?, first: String): Boolean {
        if (first.all { it.code < 128 }) return false
        val parts = composition.split(' ', '\'').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        if (!nine && scheme != null && raw.length % 2 == 0 && raw.chunked(2).all(scheme::isSyllableCode)) return true
        if (parts.any { it !in syllables }) return false
        val joined = parts.joinToString("")
        return if (nine) NineKeyContext.digits(joined) == raw else joined == raw
    }

    private val syllables by lazy { PinyinTable.syllables.toHashSet() }

    /** null 下标只代表英文整词，其他项（包括重复文字和表情）保留原菜单的下标。 */
    fun mix(query: Query, source: List<String>, hits: List<String>, score: Score?,
            protectFirst: Boolean, attached: Set<Int>): Menu? {
        val english = hits.filter(query::matches).distinct().toMutableList()
        if (english.isEmpty()) return null
        val preferred = score?.takeIf { it.word in english }
        val oldFirst = source.firstOrNull()?.takeIf { it in english }
        for (word in listOfNotNull(preferred?.word, oldFirst)) {
            english.remove(word)
            english.add(0, word)
        }
        val keep = source.indices.filter { source[it] !in english }
        val words = keep.map { source[it] }.toMutableList()
        val original = mutableListOf<Int?>().apply { addAll(keep) }
        for ((offset, word) in english.withIndex()) {
            val rank = when {
                word == oldFirst -> 0
                preferred?.word == word -> if (preferred.count == 2 && !protectFirst && oldFirst == null) 0 else 1
                offset < (if (query.lookup.length >= 4) 3 else 1) -> 3 + offset
                else -> 7 + offset
            }
            var at = maxOf(offset, rank).coerceAtMost(words.size)
            val previous = source.indexOf(word)
            if (previous in 1 until at) at = maxOf(offset, previous)
            if (original.getOrNull(at)?.let { it in attached } == true) at++
            words.add(at, word)
            original.add(at, null)
        }
        return Menu(query.code, words, original)
    }
}

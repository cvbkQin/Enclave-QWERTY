package cn.enclavekb.enclave.logic.pinyin

import cn.enclavekb.enclave.logic.store.KeyValueStore
import kotlin.random.Random

/*
 * App 里的双拼练习（iOS Shared/DoublePinyinPractice.swift，双拼调研 P3-11，设计稿 SP10）：三级、挑一组、判对错、练习记录。
 * 纯逻辑，界面在 App（ui/DoublePinyinPracticeScreen.kt），键盘读「老按错的」把这几个韵母在提示里排前、写深。
 */

/** 练习的三级（SP10 ①）。标题在 App 的字符串里。 */
enum class DoublePinyinPracticeLevel(val id: String) {
    BASIC("basic"), WORDS("words"), SENTENCES("sentences");

    companion object {
        fun fromId(id: String?): DoublePinyinPracticeLevel? = entries.firstOrNull { it.id == id }
    }
}

/** 练习记录：每组的成绩、老按错的、每级练会了哪些。 */
data class DoublePinyinPracticeState(
    val sessions: List<Session> = emptyList(),
    /** 按错的次数，键是「键|该按的声母或韵母」（l|iang）。 */
    val mistakes: Map<String, Int> = emptyMap(),
    /** 每级第一次就按对的字词（练会了），算进度条。 */
    val mastered: Map<DoublePinyinPracticeLevel, List<String>> = emptyMap(),
    /** 上一组按错过的字词，下一组先出。 */
    val missed: Map<DoublePinyinPracticeLevel, List<String>> = emptyMap(),
    /** 最近练的哪一级，「继续练」用。 */
    val lastLevel: DoublePinyinPracticeLevel = DoublePinyinPracticeLevel.BASIC,
) {
    /** 一组：什么时候（毫秒）、哪一级、练了几个字、按了几下键、按错几下、用了几秒。 */
    data class Session(
        val date: Long,
        val level: DoublePinyinPracticeLevel,
        val characters: Int,
        val keys: Int,
        val wrong: Int,
        val seconds: Double,
    )

    /**
     * 存成一行一项（安卓自己的格式，不进备份，和 iOS 的 JSON 不通）：
     * 「last<TAB>级」「s<TAB>毫秒<TAB>级<TAB>字<TAB>键<TAB>错<TAB>秒」「m<TAB>键|单元<TAB>次数」「k<TAB>级<TAB>字词」（练会了）「x<TAB>级<TAB>字词」（按错过）。
     */
    fun encode(): String = buildList {
        add("last\t${lastLevel.id}")
        sessions.forEach { add("s\t${it.date}\t${it.level.id}\t${it.characters}\t${it.keys}\t${it.wrong}\t${it.seconds}") }
        mistakes.forEach { (key, times) -> add("m\t$key\t$times") }
        mastered.forEach { (level, texts) -> texts.forEach { add("k\t${level.id}\t$it") } }
        missed.forEach { (level, texts) -> texts.forEach { add("x\t${level.id}\t$it") } }
    }.joinToString("\n")

    companion object {
        fun decode(text: String?): DoublePinyinPracticeState {
            if (text.isNullOrEmpty()) return DoublePinyinPracticeState()
            var last = DoublePinyinPracticeLevel.BASIC
            val sessions = mutableListOf<Session>()
            val mistakes = linkedMapOf<String, Int>()
            val mastered = linkedMapOf<DoublePinyinPracticeLevel, MutableList<String>>()
            val missed = linkedMapOf<DoublePinyinPracticeLevel, MutableList<String>>()
            for (line in text.split('\n')) {
                val parts = line.split('\t')
                when (parts[0]) {
                    "last" -> DoublePinyinPracticeLevel.fromId(parts.getOrNull(1))?.let { last = it }
                    "s" -> if (parts.size == 7) {
                        val level = DoublePinyinPracticeLevel.fromId(parts[2]) ?: continue
                        sessions += Session(
                            parts[1].toLongOrNull() ?: continue, level, parts[3].toIntOrNull() ?: continue,
                            parts[4].toIntOrNull() ?: continue, parts[5].toIntOrNull() ?: continue, parts[6].toDoubleOrNull() ?: continue,
                        )
                    }
                    "m" -> if (parts.size == 3) parts[2].toIntOrNull()?.let { mistakes[parts[1]] = it }
                    "k", "x" -> if (parts.size == 3) {
                        val level = DoublePinyinPracticeLevel.fromId(parts[1]) ?: continue
                        (if (parts[0] == "k") mastered else missed).getOrPut(level) { mutableListOf() } += parts[2]
                    }
                }
            }
            return DoublePinyinPracticeState(sessions, mistakes, mastered, missed, last)
        }
    }
}

/** 练习记录存在哪儿、怎么看（iOS DoublePinyinPracticeStore）。App 写，键盘只读「老按错的」。 */
class DoublePinyinPracticeStore(private val store: KeyValueStore) {
    fun load(): DoublePinyinPracticeState = DoublePinyinPracticeState.decode(store.getString(KEY))

    fun save(state: DoublePinyinPracticeState) {
        val trimmed = if (state.sessions.size > MAX_SESSIONS) state.copy(sessions = state.sessions.takeLast(MAX_SESSIONS)) else state
        store.putString(KEY, trimmed.encode())
    }

    /** 键盘提示里排前、写深的韵母（和 zh / ch / sh）：老按错的前三个。 */
    val weakUnits: Set<String> get() = topMistakes(load()).map { it.unit }.toSet()

    data class Week(val accuracy: Double, val perMinute: Double, val minutes: Double)

    data class Mistake(val key: String, val unit: String, val times: Int)

    companion object {
        const val KEY = "doublePinyin.practice.v1"
        private const val MAX_SESSIONS = 300
        private const val WEEK_MILLIS = 7L * 86_400_000

        /** 最近 7 天：正确率（按键）、字 / 分、分钟。没练过时 null。 */
        fun week(state: DoublePinyinPracticeState, now: Long = System.currentTimeMillis()): Week? {
            val recent = state.sessions.filter { now - it.date < WEEK_MILLIS }
            val keys = recent.sumOf { it.keys }
            if (keys <= 0) return null
            val wrong = recent.sumOf { it.wrong }
            val seconds = recent.sumOf { it.seconds }
            val characters = recent.sumOf { it.characters }
            return Week((keys - wrong).toDouble() / keys, if (seconds > 0) characters / (seconds / 60) else 0.0, seconds / 60)
        }

        /** 「双拼方案」页练习那一行右边：最近一次的正确率（百分数），没练过是 null（写「没练过」）。 */
        fun lastAccuracy(state: DoublePinyinPracticeState): Int? {
            val last = state.sessions.lastOrNull()?.takeIf { it.keys > 0 } ?: return null
            return Math.round((last.keys - last.wrong).toDouble() / last.keys * 100).toInt()
        }

        /** 最常按错的几个：次数多的在前，一样多按键名排。 */
        fun topMistakes(state: DoublePinyinPracticeState, count: Int = 3): List<Mistake> =
            state.mistakes.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(count).mapNotNull { entry ->
                    val parts = entry.key.split('|', limit = 2)
                    if (parts.size == 2) Mistake(parts[0], parts[1], entry.value) else null
                }
    }
}

/** 一条练习：字词和每个字的全拼（ü 写 v）。 */
data class DoublePinyinPracticeItem(val text: String, val syllables: List<String>) {
    /** 按「字」算（码点），短句里不会有代理对以外的东西，但照样按码点数。 */
    val characters: List<String> get() = text.codePoints().toArray().map { String(Character.toChars(it)) }

    companion object {
        /** 读「字词<TAB>空格分开的全拼」，字数和音节数对不上的丢掉。 */
        fun parse(data: String): List<DoublePinyinPracticeItem> = data.split('\n').mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val text = parts[0]
            val syllables = parts[1].split(' ').filter { it.isNotEmpty() }
            if (syllables.isEmpty() || text.codePointCount(0, text.length) != syllables.size) return@mapNotNull null
            DoublePinyinPracticeItem(text, syllables)
        }

        /** 挑一组：先出上次按错的，再按常用程度出还没练会的，都练会了就随机复习；凑够 count 个字为止。 */
        fun pick(
            pool: List<DoublePinyinPracticeItem>,
            missed: List<String>,
            mastered: Set<String>,
            count: Int = 30,
            random: Random = Random.Default,
        ): List<DoublePinyinPracticeItem> {
            val byText = LinkedHashMap<String, DoublePinyinPracticeItem>()
            pool.forEach { byText.putIfAbsent(it.text, it) }
            val picked = mutableListOf<DoublePinyinPracticeItem>()
            val used = HashSet<String>()
            var characters = 0
            fun add(item: DoublePinyinPracticeItem) {
                if (characters >= count || item.text in used) return
                picked += item
                used += item.text
                characters += item.syllables.size
            }
            missed.mapNotNull { byText[it] }.forEach(::add)
            pool.filter { it.text !in mastered }.forEach(::add)
            pool.shuffled(random).forEach(::add)
            return picked
        }
    }
}

/** 一组练习进行中（iOS DoublePinyinPracticeRun）：每个字按两下，按对的留下，按错的那一下 1 秒后清掉重按（SP10 ②③）。 */
class DoublePinyinPracticeRun(
    val scheme: DoublePinyin,
    val level: DoublePinyinPracticeLevel,
    val items: List<DoublePinyinPracticeItem>,
    val started: Long = System.currentTimeMillis(),
) {
    /** 按成了什么（能拼上的写韵母 ing，拼不上写键 k），该按的声母或韵母（零声母写整个音节）和它在哪个键。 */
    data class Wrong(val got: String, val unit: String, val key: Char)

    sealed interface Outcome {
        data object Right : Outcome
        data object NextCharacter : Outcome
        data class Mistake(val wrong: Wrong) : Outcome
        data object Finished : Outcome
    }

    /** 这组按错过的字：字、全拼、主按法。 */
    data class MissedCharacter(val character: String, val syllable: String, val code: String)

    var itemIndex = 0
        private set
    var characterIndex = 0
        private set
    /** 这个字已经按对的键（0 或 1 个）。 */
    var typed = ""
        private set
    var keys = 0
        private set
    var wrong = 0
        private set
    val missedItems = mutableListOf<String>()
    val missedCharacters = mutableListOf<MissedCharacter>()
    /** 键|单元 → 次数。 */
    val mistakes = linkedMapOf<String, Int>()
    /** 没按错一下就打完的字词。 */
    val cleanItems = mutableListOf<String>()
    private var itemHadError = false
    private var characterHadError = false

    val totalCharacters: Int get() = items.sumOf { it.syllables.size }
    val doneCharacters: Int get() = items.take(itemIndex).sumOf { it.syllables.size } + characterIndex
    val isFinished: Boolean get() = itemIndex >= items.size
    val currentItem: DoublePinyinPracticeItem? get() = items.getOrNull(itemIndex)
    val currentSyllable: String? get() = currentItem?.syllables?.getOrNull(characterIndex)
    /** 这个字要按的两个键（主按法）。 */
    val currentCode: String? get() = currentSyllable?.let(scheme::code)

    /** 这个音节所有能按的：主按法加另一种（ad＝ai、xv＝xu）。 */
    private fun accepted(syllable: String): List<String> {
        val main = scheme.code(syllable) ?: return emptyList()
        return listOf(main) + (scheme.codes.firstOrNull { it.syllable == syllable }?.alternates ?: emptyList())
    }

    fun press(input: Char): Outcome {
        val item = currentItem ?: return Outcome.Finished
        val syllable = currentSyllable ?: return Outcome.Finished
        val main = scheme.code(syllable) ?: return Outcome.Finished
        val key = input.lowercaseChar()
        keys++
        val codes = accepted(syllable)
        val attempt = typed + key
        if (codes.any { it.startsWith(attempt) }) {
            typed = attempt
            if (typed.length < 2) return Outcome.Right
            finishCharacter(item, syllable, main)
            return if (isFinished) Outcome.Finished else Outcome.NextCharacter
        }
        wrong++
        itemHadError = true
        characterHadError = true
        val (first, second) = units(syllable)
        val position = typed.length
        val expectedCode = codes.firstOrNull { it.startsWith(typed) } ?: main
        val expectedKey = expectedCode[position]
        val unit = if (position == 0) first else second
        mistakes["$expectedKey|$unit"] = (mistakes["$expectedKey|$unit"] ?: 0) + 1
        var got = key.toString()
        val reading = scheme.readings[attempt]
        if (position == 1 && reading != null) {
            got = units(reading).second
        } else if (position == 0) {
            DoublePinyin.retroflexKeys.entries.firstOrNull { it.value == key }?.let { got = it.key }
        }
        return Outcome.Mistake(Wrong(got, unit, expectedKey))
    }

    private fun finishCharacter(item: DoublePinyinPracticeItem, syllable: String, code: String) {
        if (characterHadError) missedCharacters += MissedCharacter(item.characters[characterIndex], syllable, code)
        characterHadError = false
        typed = ""
        characterIndex++
        if (characterIndex < item.syllables.size) return
        if (itemHadError) missedItems += item.text else cleanItems += item.text
        itemHadError = false
        characterIndex = 0
        itemIndex++
    }

    /** 这组的成绩：按键正确率。 */
    val accuracy: Double get() = if (keys > 0) (keys - wrong).toDouble() / keys else 0.0

    /** 练完记进练习记录。 */
    fun record(state: DoublePinyinPracticeState, now: Long = System.currentTimeMillis()): DoublePinyinPracticeState {
        val session = DoublePinyinPracticeState.Session(now, level, doneCharacters, keys, wrong, maxOf((now - started) / 1000.0, 1.0))
        val allMistakes = LinkedHashMap(state.mistakes)
        mistakes.forEach { (key, times) -> allMistakes[key] = (allMistakes[key] ?: 0) + times }
        val known = state.mastered[level].orEmpty()
        val knownSet = known.toHashSet()
        return state.copy(
            sessions = state.sessions + session,
            mistakes = allMistakes,
            mastered = state.mastered + (level to known + cleanItems.filter { it !in knownSet }),
            missed = state.missed + (level to missedItems.toList()),
            lastLevel = level,
        )
    }

    companion object {
        /** 第一下、第二下各是什么单元：声母（sh）和韵母（iang）；零声母两下都算这个音节。 */
        fun units(syllable: String): Pair<String, String> {
            val (initial, final) = DoublePinyin.split(syllable)
            return if (initial.isEmpty()) syllable to syllable else initial to final
        }
    }
}

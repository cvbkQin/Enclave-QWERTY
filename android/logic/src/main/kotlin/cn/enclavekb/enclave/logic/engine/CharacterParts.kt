package cn.enclavekb.enclave.logic.engine

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import java.util.UUID

/** T146。按数字键二分，命中才解码对应的几行，不构造整张表的对象图。 */
class CharacterPartsTable(private val data: ByteArray) {
    data class Hit(
        val word: String, val pronunciation: String, val sounds: List<String>, val forms: List<String>,
        val keys: List<String>, val weight: Int, val scripts: Int,
    )

    private fun rows(digits: String, keys: List<String>? = null): List<Hit> {
        val needle = (digits + "\t").toByteArray()
        fun compare(offset: Int): Int {
            for (i in needle.indices) {
                if (offset + i >= data.size) return -1
                val diff = data[offset + i].toInt() - needle[i].toInt()
                if (diff != 0) return diff
            }
            return 0
        }
        fun next(start: Int): Int {
            var p = start
            while (p < data.size && data[p].toInt() != 10) p++
            return if (p < data.size) p + 1 else p
        }
        var low = 0
        var high = data.size
        while (low < high) {
            var mid = (low + high) ushr 1
            while (mid > low && data[mid - 1].toInt() != 10) mid--
            if (compare(mid) < 0) low = next(mid) else high = mid
        }
        return buildList {
            while (low < data.size && compare(low) == 0) {
                val start = low
                low = next(start)
                val fields = data.decodeToString(start, low).trimEnd('\r', '\n').split('\t')
                if (fields.size != 7 || fields[1].codePointCount(0, fields[1].length) != 1) continue
                val weight = fields[5].toIntOrNull() ?: continue
                val mask = fields[6].toIntOrNull() ?: continue
                val sounds = fields[3].split(' ')
                val forms = fields[4].split(' ')
                if (mask !in 1..3 || sounds.size < 2 || forms.size != sounds.size ||
                    keys != null && keys.size != sounds.size || forms.any(String::isBlank)) continue
                val parts = sounds.map(NineKeyContext::digits)
                if (parts.any(String::isEmpty) || parts.joinToString("") != digits) continue
                add(Hit(fields[1], fields[2], sounds, forms, keys ?: parts, weight, mask))
            }
        }
    }

    fun lookup(raw: String, nine: Boolean, scheme: DoublePinyin? = null, traditional: Boolean = false): List<Hit> {
        if (raw.length !in 2..64) return emptyList()
        val script = if (traditional) 2 else 1
        val order = compareByDescending<Hit> { it.scripts and script }.thenByDescending { it.weight }
        if (nine) return if (raw.all { it in '2'..'9' }) rows(raw).sortedWith(order) else emptyList()
        if (!raw.all { it in 'a'..'z' }) return emptyList()
        val matches = mutableListOf<Hit>()
        if (scheme != null && raw.length % 2 == 0) {
            val pairs = raw.chunked(2)
            var paths = listOf(emptyList<String>())
            for (pair in pairs) {
                val options = codes.getValue(scheme)[pair].orEmpty()
                if (options.isEmpty() || paths.size * options.size > 128) {
                    paths = emptyList()
                    break
                }
                paths = paths.flatMap { path -> options.map { path + it } }
            }
            for (path in paths) {
                matches += rows(NineKeyContext.digits(path.joinToString("")), pairs).filter { it.sounds == path }
            }
            matches.sortWith(order)
        }
        matches += rows(NineKeyContext.digits(raw)).filter { it.sounds.joinToString("") == raw }
            .sortedWith(order).map { it.copy(keys = it.sounds) }
        return matches
    }

    companion object {
        private val codes by lazy {
            DoublePinyin.entries.associateWith { scheme ->
                scheme.codes.flatMap { row ->
                    (listOf(row.code) + row.alternates).map { it to row.syllable }
                }.groupBy({ it.first }, { it.second })
            }
        }
    }
}

/** 筛选保留一字多拆，呈现时才按字形去重。每次变化都会换掉点选凭证。 */
class CharacterParts(
    private val table: CharacterPartsTable,
    val nine: Boolean,
    val scheme: DoublePinyin? = null,
    val traditional: Boolean = false,
) {
    data class Choice(val sound: String, val form: String?)
    private data class Filter(val splits: Set<Int> = emptySet(), val choices: Map<Int, Choice> = emptyMap())
    private var filter = Filter()
    private val history = ArrayDeque<Filter>()
    var raw = ""
        private set
    var revision = UUID.randomUUID()
        private set
    var editing: Int? = null
        private set
    var visible: List<CharacterPartsTable.Hit> = emptyList()
        private set
    private var hits = emptyList<CharacterPartsTable.Hit>()
    val filtered get() = filter.choices.isNotEmpty() || filter.splits.isNotEmpty()
    val undoChoice: String? get() {
        val prior = history.lastOrNull() ?: return null
        val i = filter.choices.keys.sorted().firstOrNull { filter.choices[it] != prior.choices[it] } ?: return null
        return filter.choices[i]?.let { it.form ?: it.sound }
    }
    val canSplit get() = nine && raw.isNotEmpty() && raw.length !in filter.splits
    fun choice(index: Int) = filter.choices[index]

    val displayKeys: List<String> get() {
        val hit = visible.firstOrNull()
        if (hit != null) return hit.keys.mapIndexed { i, code -> choice(i)?.form ?: code }
        var start = 0
        return (filter.splits + raw.length).sorted().mapNotNull { end ->
            raw.substring(start, end).also { start = end }.ifEmpty { null }
        }
    }

    private fun matches(hit: CharacterPartsTable.Hit, before: Int? = null): Boolean {
        var end = 0
        var splits = 0
        for ((index, key) in hit.keys.withIndex()) {
            end += key.length
            if (end in filter.splits) splits++
            if (before != null && index >= before) continue
            val picked = choice(index) ?: continue
            if (hit.sounds[index] != picked.sound || picked.form != null && hit.forms[index] != picked.form) return false
        }
        return splits == filter.splits.size && (before != null || filter.choices.keys.all { it in hit.forms.indices })
    }

    fun options(index: Int, sound: String? = null) = hits.asSequence()
        .filter { index in it.forms.indices && matches(it, index) && (sound == null || it.sounds[index] == sound) }
        .map { if (sound == null) it.sounds[index] else it.forms[index] }.distinct().toList()

    private fun refresh(reload: Boolean = false) {
        if (reload) hits = table.lookup(raw, nine, scheme, traditional)
        visible = hits.filter { matches(it) }.distinctBy { it.word }
        revision = UUID.randomUUID()
    }

    fun type(keys: String) {
        if (keys.isEmpty() || raw.length + keys.length > 64 ||
            !keys.all { if (nine) it in '2'..'9' else it in 'a'..'z' }) return
        raw += keys
        editing = null
        refresh(true)
    }

    fun split() {
        if (!canSplit) return
        history.addLast(filter)
        filter = filter.copy(splits = filter.splits + raw.length)
        refresh()
    }

    fun edit(index: Int?) {
        if (index != null && visible.firstOrNull()?.keys?.indices?.contains(index) != true && !(index == 0 && filtered)) return
        editing = index
        revision = UUID.randomUUID()
    }

    fun choose(sound: String, form: String? = null) {
        val index = editing ?: return
        if (sound !in options(index) || form != null && form !in options(index, sound)) return
        history.addLast(filter)
        filter = filter.copy(choices = filter.choices.filterKeys { it < index } + (index to Choice(sound, form)))
        refresh()
        if (form != null) editing = (index + 1).takeIf { it < visible.first().keys.size }
    }

    fun clearChoices() {
        history.clear()
        filter = Filter()
        editing = null
        refresh()
    }

    /** 空态退格由调用者退出专用模式，不能传到宿主。 */
    fun delete(): Boolean {
        editing = null
        if (history.isNotEmpty()) {
            filter = history.removeLast()
            refresh()
        } else {
            if (raw.isEmpty()) return false
            raw = raw.dropLast(1)
            refresh(true)
        }
        return true
    }

    fun selected(hit: CharacterPartsTable.Hit, token: UUID): String? =
        hit.word.takeIf { revision == token && hit in visible }
}

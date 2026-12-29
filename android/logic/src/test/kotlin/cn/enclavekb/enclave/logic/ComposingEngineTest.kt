package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.correction.CorrectionMemory
import cn.enclavekb.enclave.logic.correction.Corrector
import cn.enclavekb.enclave.logic.correction.KeyLM
import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.engine.EngineSession
import cn.enclavekb.enclave.logic.predict.EmojiTable
import cn.enclavekb.enclave.logic.store.MemoryStore
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 假的 Rime 会话：按词表分段选词，像 librime 一样选了开头一段后剩下的接着组词，全部选完才上屏。
 * 词表按「拼音 → 词」排，候选 = 剩下的输入能接上的词，长的在前。
 */
class FakeSession(private val words: List<Pair<String, String>>) : EngineSession {
    private val raw = StringBuilder()
    private var consumed = 0
    private val chosen = StringBuilder()
    private var pending: String? = null
    override var isAlive = true

    private fun rest() = raw.substring(consumed)

    private fun all(): List<Pair<String, String>> {
        val r = rest()
        if (r.isEmpty()) return emptyList()
        val hits = words.filter { r.startsWith(it.first) }.sortedByDescending { it.first.length }
        return hits.ifEmpty { listOf(r to r) }
    }

    override fun processKey(keycode: Int): Boolean = when {
        keycode == EngineSession.BACKSPACE && raw.isNotEmpty() -> {
            if (chosen.isNotEmpty()) { chosen.clear(); consumed = 0 } else raw.deleteCharAt(raw.length - 1)
            true
        }
        keycode in 'a'.code..'z'.code || keycode in '0'.code..'9'.code -> { raw.append(keycode.toChar()); true }
        else -> false
    }

    override fun commit(): String? = pending.also { pending = null }
    override fun preedit(): String? = if (raw.isEmpty()) null else chosen.toString() + rest()
    override fun input(): String? = raw.toString().ifEmpty { null }
    override fun candidates(start: Int, limit: Int) = all().map { it.second }.drop(start).take(limit)
    override fun completePreedit(index: Int) = all().getOrNull(index)?.first?.takeIf { it == raw.toString() }
    override fun selectCandidate(index: Int): Boolean {
        val hit = all().getOrNull(index) ?: return false
        chosen.append(hit.second)
        consumed += hit.first.length
        if (consumed >= raw.length) {
            pending = chosen.toString()
            clear()
        }
        return true
    }
    override fun deleteCandidate(index: Int) = false
    override fun clear() { raw.clear(); chosen.clear(); consumed = 0 }
    override fun property(name: String): String? = null
    override fun destroy() { isAlive = false }
}

class ComposingEngineTest {
    private val words = listOf(
        "tiandaochouqin" to "天道酬勤", "tiandao" to "天道", "tian" to "天", "chouqin" to "酬勤", "chou" to "酬",
        "qin" to "勤", "nihao" to "你好", "ni" to "你", "hao" to "好", "kaixin" to "开心", "kai" to "开",
        "tushuguan" to "图书馆", "tushu" to "图书", "gun" to "滚",
    )

    private fun engine(config: ComposingEngine.Config = ComposingEngine.Config()): ComposingEngine {
        val session = FakeSession(words)
        return ComposingEngine({ session }, { FakeSession(words) }, config)
    }

    private fun ComposingEngine.type(text: String): String? {
        var out: String? = null
        for (c in text) out = input(c.toString())
        return out
    }

    /** 选了首选整句的开头一段（「天道酬勤」里选「天道」）：整句剩下的「酬勤」排第一个，选它照原来的整句上屏。 */
    @Test
    fun remainderGoesFirstAfterSegmentPick() {
        val noPhrase = words.filter { it.first != "chouqin" }
        val session = FakeSession(noPhrase)
        val e = ComposingEngine({ session })
        e.type("tiandaochouqin")
        assertEquals(listOf("天道酬勤", "天道", "天"), e.candidates)
        assertNull(e.select(1))
        assertEquals(listOf("酬勤", "酬"), e.candidates)
        assertEquals("天道酬勤", e.select(0))
        assertFalse(e.isComposing)
    }

    /** 引擎自己的首选就是剩下的那段时不重复插；选别的照常往下选。 */
    @Test
    fun remainderNotDuplicated() {
        val e = engine()
        e.type("tiandaochouqin")
        assertNull(e.select(1))
        assertEquals(listOf("酬勤", "酬"), e.candidates)
        assertNull(e.select(1))
        assertEquals("勤", e.candidates[0])
        assertEquals("天道酬勤", e.select(0))
    }

    @Test
    fun emojiAndDatesAreInserted() {
        val emoji = EmojiTable("开心\t😄\n")
        val e = engine(ComposingEngine.Config(emoji = emoji, now = { LocalDateTime.of(2026, 12, 7, 9, 5) }))
        e.type("kaixin")
        assertEquals(listOf("开心", "😄"), e.candidates.take(2))
        // 选 emoji = 选它前面的词，上屏 emoji。
        assertEquals("😄", e.select(1))
        e.type("rq")
        assertEquals(listOf("rq", "2026年12月7日", "2026-12-07", "12月7日"), e.candidates)
        assertEquals("2026-12-07", e.select(2))
        assertFalse(e.isComposing)
    }

    @Test
    fun vDigitsGiveChineseAmounts() {
        val e = engine()
        e.type("v")
        assertTrue(e.acceptsNumberKey("1"))
        e.inputNumberKey("1")
        e.inputNumberKey("2")
        assertEquals("v12", e.composition)
        assertEquals("壹拾贰元整", e.candidates[0])
        assertTrue(e.backspace())
        assertEquals("v1", e.composition)
        assertEquals("壹元整", e.select(0))
        assertFalse(e.isComposing)
    }

    @Test
    fun enterCommitsRaw() {
        val e = engine()
        e.type("nihao")
        assertEquals("nihao", e.commitComposition())
        assertFalse(e.isComposing)
    }

    /** 纠错：打错一个键（nihoa），用第二个会话试打 nihao，「你好」插到首选；选它上屏，记下可以撤回。 */
    @Test
    fun correctionIsInsertedAndSelectable() {
        val lm = KeyLM.open(TestData.requireKeyLM(KeyLM.QWERTY_FILE))!!
        val memory = CorrectionMemory(MemoryStore())
        val e = engine(ComposingEngine.Config(qwertyCorrector = Corrector(lm, false), memory = memory))
        e.type("nihoa")
        assertEquals("你好", e.candidates[0])
        assertEquals("nihao", e.pendingCorrection?.corrected)
        assertEquals("你好", e.select(0))
        assertEquals("nihoa", e.lastCorrection?.typed)
        assertEquals(-1.0, memory.bias("nihoa"), 0.0)
        // 撤回过的输入不再纠。
        memory.reject("nihoa")
        e.type("nihoa")
        assertTrue(e.candidates[0] != "你好")
        e.reset()
        // 关掉开关不纠。
        val off = engine(ComposingEngine.Config(qwertyCorrector = Corrector(lm, false), correctsQwerty = false))
        off.type("nihoa")
        assertNull(off.pendingCorrection)
    }

    @Test
    fun sessionChangeDropsState() {
        var session: EngineSession = FakeSession(words)
        val e = ComposingEngine({ session })
        e.type("ni")
        assertTrue(e.isComposing)
        session = FakeSession(words)
        assertNull(e.input("h"))
        assertEquals("h", e.rawInput)
    }

    @Test
    fun noSessionPassesLettersThrough() {
        val e = ComposingEngine({ null })
        assertEquals("a", e.input("a"))
        assertFalse(e.backspace())
    }
}

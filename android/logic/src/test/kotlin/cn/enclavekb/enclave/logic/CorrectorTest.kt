package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.correction.CorrectionMemory
import cn.enclavekb.enclave.logic.correction.CorrectionMerge
import cn.enclavekb.enclave.logic.correction.Corrector
import cn.enclavekb.enclave.logic.correction.KeyLM
import cn.enclavekb.enclave.logic.correction.TouchTrail
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.store.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纠错层和 Python 参考实现对拍（同 iOS 的 Tests/CorrectorTests.swift）：Tests/Correction/golden.json 由
 * scripts/correction/corrector_ref.py golden 生成，用的是同一份 KeyLM 表。
 */
class CorrectorTest {
    private fun corrector(nineKey: Boolean): Corrector =
        Corrector(KeyLM.open(TestData.requireKeyLM(KeyLM.fileName(nineKey)))!!, nineKey)

    @Test
    fun examples() {
        val qwerty = corrector(false)
        assertEquals(Corrector.Guess("nihao", 1), qwerty.guess("nihoa"))
        assertEquals(Corrector.Guess("wozaimenkou", 1), qwerty.guess("wozaimmenkou"))
        assertEquals(Corrector.Guess("tushuguan", 2), qwerty.guess("tushuguna"))
        assertNull(qwerty.guess("xianzai"))
        assertNull(qwerty.guess("zhon"))
        assertNull(qwerty.guess("bj"))
        assertNull(qwerty.guess("xi'an"))
    }

    @Test
    fun matchesReference() {
        val golden = MiniJson.parse(TestData.file("Tests/Correction/golden.json").readText()) as Map<*, *>
        var total = 0
        for ((layout, nineKey) in listOf("qw" to false, "t9" to true)) {
            val c = corrector(nineKey)
            val mismatches = mutableListOf<String>()
            val cases = golden[layout] as Map<*, *>
            for ((input, expected) in cases) {
                val want = (expected as? List<*>)?.let { Corrector.Guess(it[0] as String, (it[1] as Number).toInt()) }
                val got = c.guess(input as String)
                if (got != want) mismatches.add("$input: $got ≠ $want")
                total++
            }
            assertTrue("$layout 有 ${mismatches.size} 个对不上：${mismatches.take(10)}", mismatches.isEmpty())
        }
        assertTrue("golden 条数不对：$total", total > 7000)
    }

    /** 触点解码：按在正中间改成邻键罚得重，在两键中线上不变，偏向邻键罚得轻；九宫格同理。 */
    @Test
    fun touchAdjustment() {
        val qwerty = corrector(false)
        assertEquals(Corrector.TOUCH_MAX_EXTRA, qwerty.touchAdjustment('o', 'i', TouchTrail.Offset(0.0, 0.0)), 1e-9)
        assertEquals(0.0, qwerty.touchAdjustment('o', 'i', TouchTrail.Offset(-0.5, 0.0)), 1e-9)
        assertTrue(qwerty.touchAdjustment('o', 'i', TouchTrail.Offset(-0.7, 0.0)) < -0.5)
        assertTrue(qwerty.touchAdjustment('o', 'i', TouchTrail.Offset(0.4, 0.0)) > 1.5)
        val nine = corrector(true)
        assertEquals(0.0, nine.touchAdjustment('5', '6', TouchTrail.Offset(0.5, 0.0)), 1e-9)
    }

    /** 落点只影响「按到邻键」那种改法；没有落点时和参考实现一样。 */
    @Test
    fun touchesKeepOtherEdits() {
        val qwerty = corrector(false)
        val centered = List(5) { TouchTrail.Offset(0.0, 0.0) }
        assertEquals(qwerty.guess("nihoa"), qwerty.guess("nihoa", touches = centered))
        assertEquals(qwerty.guess("nihoa"), qwerty.guess("nihoa", touches = listOf(TouchTrail.Offset(0.0, 0.0))))
    }

    @Test
    fun trailAlignment() {
        val trail = TouchTrail()
        for (c in "nihao") trail.record(c, TouchTrail.Offset(0.1, 0.0))
        assertEquals(5, trail.offsets("nihao")?.size)
        assertEquals(3, trail.offsets("hao")?.size)
        assertNull(trail.offsets("nihai"))
        trail.dropLast()
        assertEquals(4, trail.offsets("niha")?.size)
        trail.clear()
        assertNull(trail.offsets("niha"))
    }

    /** 查过的串只记有限条：查再多不同的串也不超过上限，清空后照样查得对。 */
    @Test
    fun memoStaysBounded() {
        val lm = KeyLM.open(TestData.requireKeyLM(KeyLM.NINE_KEY_FILE))!!
        val digits = "23456789".toByteArray()
        val probe = "94426".toByteArray()
        val expected = lm.lookup(probe)
        var seed = 1L
        repeat(KeyLM.MEMO_LIMIT * 2 + 10) {
            val key = ByteArray(8) {
                seed = seed * 6364136223846793005L + 1442695040888963407L
                digits[((seed ushr 33) % digits.size).toInt()]
            }
            lm.lookup(key)
            assertTrue(lm.memoCount <= KeyLM.MEMO_LIMIT)
        }
        assertEquals(expected, lm.lookup(probe))
    }

    @Test
    fun mergePlacesCorrection() {
        assertEquals(
            CorrectionMerge.Result(listOf("你好", "你好啊", "你", "泥"), 0, null),
            CorrectionMerge.merge(listOf("你好啊", "你", "泥"), "nihoa", Corrector.Guess("nihao", 1), "你好"),
        )
        assertEquals(
            CorrectionMerge.Result(listOf("图书滚啊", "图书馆", "图书"), 1, 1),
            CorrectionMerge.merge(listOf("图书滚啊", "图书馆", "图书"), "tushuguna", Corrector.Guess("tushuguan", 2), "图书馆"),
        )
        assertNull(CorrectionMerge.merge(listOf("WiFi", "我"), "wifi", Corrector.Guess("woxi", 1), "我希"))
        assertNull(CorrectionMerge.merge(listOf("你好"), "nihoa", Corrector.Guess("nihao", 1), "你好"))
    }

    /** 双拼纠错（SP9）：键对换成全拼、拼得成的前缀（不用 KeyLM 的那部分）。 */
    @Test
    fun doublePinyinSpellAndPrefix() {
        fun spell(s: String) = Corrector.spell(s.toByteArray(), DoublePinyin.FLYPY)?.let { String(it) }
        assertEquals("nihao", spell("nihc"))
        assertEquals("xiangsh", spell("xlu"))
        assertEquals("nihui", spell("nihv"))
        assertNull(spell("nifk"))
        assertEquals(4, Corrector.pairPrefix("nihc".toByteArray(), DoublePinyin.FLYPY))
        assertEquals(5, Corrector.pairPrefix("nihcm".toByteArray(), DoublePinyin.FLYPY))
        assertEquals(3, Corrector.pairPrefix("nifkma".toByteArray(), DoublePinyin.FLYPY))
    }

    @Test
    fun doublePinyinCorrectorUsesSharedTable() {
        val lm = KeyLM.open(TestData.requireKeyLM(KeyLM.QWERTY_FILE))!!
        val c = Corrector(lm, false, DoublePinyin.FLYPY)
        // nihc = nihao；hc 按反成 ch（小鹤 ch 是 cang，拼得成）：改回来放第二位。
        assertEquals(Corrector.Guess("nihc", 2), c.guess("nich"))
        assertNull(c.guess("nihc"))
    }

    @Test
    fun memoryRejectsAndBiases() {
        val memory = CorrectionMemory(MemoryStore())
        assertTrue(memory.isEnabled(false))
        memory.setEnabled(false, nineKey = true)
        assertFalse(memory.isEnabled(true))
        assertFalse(memory.isRejected("nihoa"))
        memory.reject("nihoa")
        assertTrue(memory.isRejected("nihoa"))
        memory.accepted("tushuguna")
        assertEquals(-1.0, memory.bias("tushuguna"), 0.0)
        repeat(5) { memory.declined("tushuguna") }
        assertEquals(6.0, memory.bias("tushuguna"), 0.0)
    }
}

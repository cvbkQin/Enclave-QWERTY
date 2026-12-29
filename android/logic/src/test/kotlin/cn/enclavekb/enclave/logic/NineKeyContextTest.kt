package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.engine.EngineSession
import cn.enclavekb.enclave.logic.engine.NineKeyContext
import cn.enclavekb.enclave.logic.engine.NineKeyContext.Menu
import cn.enclavekb.enclave.logic.engine.NineKeyContext.digits
import org.junit.Assert.*
import org.junit.Test

class NineKeyContextTest {
    private val opinion = "tong yi qian wen"
    private val parts = mapOf("tong'yi" to "同意", "qian'wen" to "前文")

    private fun suggest(reading: String, vararg words: String, dict: Map<String, String> = parts) =
        NineKeyContext.suggest(digits(reading), Menu(reading, words.toList())) { key, limit ->
            assertTrue(limit in 1..24)
            dict.entries.firstOrNull { (input, _) -> input == key || ('\'' !in input && digits(input) == key) }
                ?.let { Menu(it.key, listOf(it.value)) }
        }

    @Test fun boundaryAndExplicitInput() {
        assertEquals("5353", digits("ke'le"))
        assertEquals("", digits("a-b"))
        assertTrue(NineKeyContext.complete(Menu("ke le", listOf("可乐")), "5353"))
        assertFalse(NineKeyContext.complete(Menu("ke l", listOf("可乐")), "535"))
        assertFalse(NineKeyContext.complete(Menu("ke le", listOf("可")), "5353"))
        val code = digits(opinion)
        for (raw in listOf("53", "535", "ke'xi", "ke53", "wo$code", "96'$code", code.dropLast(1), code.repeat(6))) {
            assertNull(NineKeyContext.suggest(raw, Menu(opinion, listOf("通义千问"))) { _, _ -> error("不应试查") })
        }
    }

    @Test fun alternativeAndPriority() {
        assertEquals(1, suggest(opinion, "通义千问", "同一")?.index)
        assertEquals(2, suggest(opinion, "通义千问", "同一篇文")?.index)
        assertNull(suggest(opinion, "通义千问", "同意前文"))
        assertNull(suggest(opinion, "同意前文"))
        assertNull(suggest(opinion, "通义千问", dict = parts - "tong'yi"))
        assertEquals("他也同意前文", suggest("ta ye $opinion", "他也通义千问")?.text)
        assertEquals("同意前文的结论", suggest("$opinion de jie lun", "通义千问的结论")?.text)
        val named = mapOf(opinion to "通义千问")
        assertEquals("登录通义千问", suggest("deng lu $opinion", "登录同意前文", dict = named)?.text)
        assertNull(suggest("deng lu $opinion", "登录同意前文", dict = mapOf(opinion to "通义")))
    }

    @Test fun modifiersAndOverlap() {
        val heat = mapOf("da" to "打", "kong'tiao" to "空调", "ba" to "把")
        assertEquals("我想打空调吧", suggest("wo xiang da kong tiao ba", "我想大空调吧", dict = heat)?.text)
        assertEquals("买两台大空调", suggest("mai liang tai da kong tiao", "买两台打空调", dict = heat + ("da" to "大"))?.text)
        val send = mapOf("bu" to "不", "chong'xin" to "重新", "fa'song" to "发送")
        assertEquals("不重新发送", suggest("bu chong xin fa song", "补充锌发送", dict = send)?.text)
        assertEquals("应该补充钙", suggest("ying gai bu chong gai", "应该不重改",
            dict = mapOf("bu'chong" to "补充", "gai" to "钙"))?.text)
    }

    @Test fun incompleteSurroundingsCannotBeGuessed() {
        for (reading in listOf("w", "wu", "wo")) {
            val result = NineKeyContext.suggest(digits("wo $opinion"), Menu("wo tong yi qian w", listOf("我通义千问"))) { key, _ ->
                if (key == "96") Menu(reading, listOf("我")) else parts[key]?.let { Menu(key, listOf(it)) }
            }
            assertEquals(if (reading == "wo") "我同意前文" else null, result?.text)
        }
    }

    @Test fun nativeIndexSurvivesPagingAndSyntheticTextNeverSelectsItsNeighbour() {
        val raw = digits("wo $opinion")
        val text = "我同意前文"
        val old = "我通义千问"
        val rest = List(40) { "备选$it" }
        val calls = mutableListOf<Int>()
        val native = object : EngineSession by FakeSession(emptyList()) {
            override fun preedit() = if (input() == raw) "wo $opinion" else null
            override fun candidates(start: Int, limit: Int) = (listOf(old) + rest + text).drop(start).take(limit)
            override fun selectCandidate(index: Int): Boolean = calls.add(index)
            override fun deleteCandidate(index: Int): Boolean = calls.add(index)
        }
        val probe = object : EngineSession by FakeSession(emptyList()) {
            // FakeSession 只收字母和数字，试查去掉分隔符。
            override fun candidates(start: Int, limit: Int) = when (input()) {
                "tongyi" -> listOf("同意")
                "qianwen" -> listOf("前文")
                else -> emptyList()
            }
        }
        val engine = ComposingEngine({ native }, { probe }, ComposingEngine.Config(nineKey = true))
        engine.input(raw)
        assertEquals(listOf(text, old), engine.candidates.take(2))
        assertFalse(engine.deleteCandidate(0))
        assertEquals(text, engine.select(0))
        assertTrue(calls.isEmpty())
        engine.input(raw)
        engine.loadMoreCandidates()
        assertEquals(listOf(text, old) + rest, engine.candidates)
        engine.select(0)
        engine.deleteCandidate(2)
        engine.select(1)
        assertEquals(listOf(41, 1, 0), calls)
        assertEquals(old, engine.candidates.first())
        engine.endSession()
        engine.input(raw)
        assertEquals(text, engine.candidates.first())
        engine.config = engine.config.copy(priorityPhrases = setOf(old))
        engine.replaceInput(raw)
        assertEquals(old, engine.candidates.first())
    }
}

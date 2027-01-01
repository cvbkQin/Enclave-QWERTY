package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.predict.EmojiTable
import cn.enclavekb.enclave.logic.predict.EnglishPredictor
import cn.enclavekb.enclave.logic.predict.Predictor
import cn.enclavekb.enclave.logic.store.MemoryStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PredictTest {
    private fun english(store: MemoryStore = MemoryStore()) = EnglishPredictor(store).apply {
        load { name -> TestData.file("Keyboard/English/$name.tsv").takeIf { it.isFile }?.readBytes() }
    }

    @Test
    fun englishCompletesCommonWordsFirst() {
        val p = english()
        assertTrue(p.isLoaded)
        val words = p.complete("th")
        assertEquals(6, words.size)
        assertTrue(words.toString(), "the" in words)
        assertFalse("th" in words)
        // 大小写跟着打的走。
        assertTrue(p.complete("Th").all { it[0].isUpperCase() })
        assertTrue(p.complete("TH").contains("THE"))
        assertTrue(p.next("thank").isNotEmpty())
        // 景点名合进来了（en_names）。
        assertTrue(p.complete("chang").isNotEmpty())
    }

    @Test
    fun englishLearnsWords() {
        val store = MemoryStore()
        val p = english(store)
        assertFalse("zqxvoord" in p.complete("zqx"))
        p.learn("zqxvoord")
        p.learn("zqxvoord")
        assertTrue(p.complete("zqx").contains("zqxvoord"))
        p.flush()
        assertTrue(english(store).complete("zqx").contains("zqxvoord"))
        p.learn("a")
        p.learn("中文")
    }

    @Test
    fun chinesePredictionUsesSuffix() {
        val file = File.createTempFile("predict", ".tsv")
        file.writeText("今天\t天气 晚上 是\n你好\t啊\n")
        val p = Predictor(MemoryStore())
        p.load(file)
        assertEquals(listOf("天气", "晚上", "是"), p.next("我们今天"))
        assertEquals(listOf("啊"), p.next("你好"))
        assertEquals(emptyList<String>(), p.next("好"))
        p.isEnabled = false
        assertEquals(emptyList<String>(), p.next("今天"))
        file.delete()
    }

    @Test
    fun emojiTable() {
        val table = EmojiTable(TestData.file("Keyboard/Emoji/zh_emoji.tsv").readText())
        assertTrue(table.size > 1000)
        assertTrue(table.emoji("开心") != null)
        assertEquals(null, table.emoji("不存在的词"))
        val none = EmojiTable("猫\t🐈 🐱\n", supported = { it == "🐱" })
        assertEquals("🐱", none.emoji("猫"))
        none.enabled = false
        assertEquals(null, none.emoji("猫"))
    }
}

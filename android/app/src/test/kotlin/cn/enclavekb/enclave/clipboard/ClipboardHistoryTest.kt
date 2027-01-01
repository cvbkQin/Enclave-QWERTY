package cn.enclavekb.enclave.clipboard

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardHistoryTest {
    private val hour = 3600_000L

    @Test
    fun insertingPutsNewestFirstAndMovesDuplicates() {
        var items = ClipboardHistory.inserting("a", emptyList(), 1_000, 20)
        items = ClipboardHistory.inserting("b", items, 2_000, 20)
        items = ClipboardHistory.inserting("a", items, 3_000, 20)
        assertEquals(listOf("a", "b"), items.map { it.text })
        assertEquals(3_000, items[0].time)
    }

    /** 复制时间（帮回键 1 分钟从这里算）：ClipDescription.timestamp 是墙上时间，原来当成开机后的毫秒，算到几十年以后。 */
    @Test
    fun copiedAtUsesWallClock() {
        val now = 1_765_000_000_000L
        val elapsed = 5 * hour
        assertEquals(now - 3_000, ClipboardHistory.copiedAt(now - 3_000, now, elapsed))
        // 比现在还晚（改过时钟）、拿不到：按现在算。
        assertEquals(now, ClipboardHistory.copiedAt(now + 60_000, now, elapsed))
        assertEquals(now, ClipboardHistory.copiedAt(0, now, elapsed))
        // 老系统按开机后的毫秒记：照旧换算。
        assertEquals(now - 2_000, ClipboardHistory.copiedAt(elapsed - 2_000, now, elapsed))
    }

    @Test
    fun limitAndLifetime() {
        var items = emptyList<ClipItem>()
        for (i in 1..12) items = ClipboardHistory.inserting("t$i", items, i * 1000L, 10)
        assertEquals(10, items.size)
        assertEquals("t12", items.first().text)
        assertEquals("t3", items.last().text)
        // 超过 24 小时的读的时候删掉。
        val old = listOf(ClipItem("old", 0), ClipItem("new", 20 * hour))
        assertEquals(listOf("new"), ClipboardHistory.pruned(old, 25 * hour, 20).map { it.text })
        assertEquals(20, ClipboardHistory.limit(7))
        assertEquals(50, ClipboardHistory.limit(50))
        assertEquals(3, ClipboardHistory.removedCount(23, 20))
        assertEquals(0, ClipboardHistory.removedCount(5, 20))
    }

    @Test
    fun digitsLookSensitive() {
        assertTrue(ClipboardHistory.looksLikeDigits("123456"))
        assertTrue(ClipboardHistory.looksLikeDigits(" +86 138-0000-0000 "))
        assertFalse(ClipboardHistory.looksLikeDigits("验证码 123456"))
        assertFalse(ClipboardHistory.looksLikeDigits("--"))
        assertFalse(ClipboardHistory.looksLikeDigits(""))
    }

    @Test
    fun consentOnlyWhenTurningOn() {
        assertTrue(ClipboardHistory.needsAutoSaveConsent(wasOn = false, turningOn = true))
        assertFalse(ClipboardHistory.needsAutoSaveConsent(wasOn = true, turningOn = false))
        assertFalse(ClipboardHistory.needsAutoSaveConsent(wasOn = true, turningOn = true))
    }

    @Test
    fun ageText() {
        assertEquals("刚刚", ClipboardHistory.age(0, 59_000))
        assertEquals("5 分钟前", ClipboardHistory.age(0, 5 * 60_000))
        assertEquals("3 小时前", ClipboardHistory.age(0, 3 * hour + 1))
    }

    /** 文件格式和 iOS 的 Clipboard/history.json 一样（JSONEncoder，日期是 1970 年起的秒）。 */
    @Test
    fun readsIosJson() {
        val ios = """[{"id":"6F9619FF-8B86-D011-B42D-00C04FC964FF","text":"你好","date":1765000000.5}]"""
        val items = ClipboardHistory.decode(ios)
        assertEquals(1, items.size)
        assertEquals("你好", items[0].text)
        assertEquals(1765000000500L, items[0].time)
        assertEquals("6F9619FF-8B86-D011-B42D-00C04FC964FF", items[0].id)
        assertEquals(items, ClipboardHistory.decode(ClipboardHistory.encode(items)))
        assertEquals(emptyList<ClipItem>(), ClipboardHistory.decode("坏了"))
    }

    @Test
    fun fileStore() {
        val dir = Files.createTempDirectory("clip").toFile()
        var now = 10 * hour
        var limit = 20
        val store = ClipboardFile(File(dir, "clipboard/history.json"), { limit }, { now })
        store.add("a")
        now += 1000
        store.add("b")
        assertEquals(listOf("b", "a"), store.load().map { it.text })
        store.remove(store.load().last().id)
        assertEquals(listOf("b"), store.load().map { it.text })
        now += 25 * hour
        assertEquals(emptyList<ClipItem>(), store.load())
        assertFalse(File(dir, "clipboard/history.json").exists())
        for (i in 1..5) { now += 1000; store.add("t$i") }
        store.trim(3)
        assertEquals(listOf("t5", "t4", "t3"), store.load().map { it.text })
        store.clear()
        assertEquals(emptyList<ClipItem>(), store.load())
        dir.deleteRecursively()
    }
}

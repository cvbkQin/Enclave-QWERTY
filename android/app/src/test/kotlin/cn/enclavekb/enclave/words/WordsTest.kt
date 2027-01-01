package cn.enclavekb.enclave.words

import cn.enclavekb.enclave.ui.PhraseOps
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 常用词、常用语（07-11）：上屏计数、导入文件的编码、带换行的常用语换回原文、加改排序。 */
class WordsTest {
    @Test fun weekCountsLastSevenDays() {
        val today = LocalDate.of(2026, 12, 8)
        var days = WordUsage.Days.decode(null)
        repeat(2) { days = WordUsage.Days.add(days, today, listOf(WordUsage.COMMIT, WordUsage.wordKey("有限公司"))) }
        days = WordUsage.Days.add(days, today.minusDays(6), listOf(WordUsage.COMMIT))
        days = WordUsage.Days.add(days, today.minusDays(7), listOf(WordUsage.COMMIT))
        // 存了再读回来一样。
        days = WordUsage.Days.decode(WordUsage.Days.encode(days))
        assertEquals(3, WordUsage.Days.week(days, WordUsage.COMMIT, today))
        assertEquals(2, WordUsage.Days.week(days, WordUsage.wordKey("有限公司"), today))
        // 只留 8 天：再往后加一天，最早那天丢掉。
        val later = WordUsage.Days.add(days, today.plusDays(1), listOf(WordUsage.COMMIT))
        assertNull(later[today.minusDays(7).toString()])
        assertEquals(emptyMap<String, Map<String, Int>>(), WordUsage.Days.decode("坏的"))
    }

    @Test fun importTextEncodings() {
        val text = "'ni'hao 你好\n'fei'di 飞地\n"
        assertEquals(text, ImportText.decode(text.toByteArray(Charsets.UTF_8)))
        assertEquals(text, ImportText.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)))
        assertEquals(text, ImportText.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, ImportText.decode(text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, ImportText.decode(text.toByteArray(charset("GB18030"))))
    }

    @Test fun multilinePhraseExpandsBack() {
        val phrases = listOf(
            KeyboardPhrase("北京市海淀区\n邮编 100080", title = "地址", shortcut = "dz"),
            KeyboardPhrase("没有简码\n两行"),
        )
        assertEquals("北京市海淀区\n邮编 100080", PhraseSync.original("北京市海淀区 邮编 100080", phrases))
        // 没简码的不进候选，同样的字也不换。
        assertEquals("没有简码 两行", PhraseSync.original("没有简码 两行", phrases))
        assertEquals("你好", PhraseSync.original("你好", phrases))
    }

    @Test fun phraseAddReplaceMove() {
        val a = KeyboardPhrase("A", title = "甲")
        val b = KeyboardPhrase("B")
        val c = KeyboardPhrase("C", shortcut = "cc")
        // 加：内容已有的更新那条，没有的放最后。
        assertEquals(listOf(KeyboardPhrase("A", title = "新"), b), PhraseOps.add(listOf(a, b), KeyboardPhrase("A", title = "新")))
        assertEquals(listOf(a, b, c), PhraseOps.add(listOf(a, b), c))
        // 改成已有的另一条：并成一条，留原来这条的位置。
        assertEquals(listOf(KeyboardPhrase("C", title = "甲"), b), PhraseOps.replace(listOf(a, b, c), a, KeyboardPhrase("C", title = "甲")))
        // 拖：从 0 挪到 2。
        assertEquals(listOf(b, c, a), PhraseOps.move(listOf(a, b, c), 0, 2))
        assertEquals(listOf(a, b, c), PhraseOps.move(listOf(a, b, c), 0, 5))
    }

    /** 常用语标题最多 10 个字，按「字」截（iOS prefix(10)）：emoji 不截成半个。 */
    @Test fun phraseTitleClipsByCharacter() {
        assertEquals("公司地址", KeyboardPhrase.clipTitle("  公司地址 "))
        assertEquals("一二三四五六七八九十", KeyboardPhrase.clipTitle("一二三四五六七八九十一"))
        val emoji = "🏠🏠🏠🏠🏠🏠🏠🏠🏠🏠🏠"
        assertEquals("🏠".repeat(10), KeyboardPhrase.clipTitle(emoji))
    }
}

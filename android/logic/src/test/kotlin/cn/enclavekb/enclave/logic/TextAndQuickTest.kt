package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.common.CommonWords
import cn.enclavekb.enclave.logic.common.KeyboardPhrase
import cn.enclavekb.enclave.logic.common.PhraseEntry
import cn.enclavekb.enclave.logic.quick.AlternatesRow
import cn.enclavekb.enclave.logic.quick.QuickInput
import cn.enclavekb.enclave.logic.quick.QuickPunct
import cn.enclavekb.enclave.logic.quick.QuickSplit
import cn.enclavekb.enclave.logic.text.TraditionalChinese
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAndQuickTest {
    private val traditional: TraditionalChinese by lazy {
        val dir = TestData.file("Shared/Traditional")
        val phrases = RandomAccessFile(dir.resolve(TraditionalChinese.PHRASES_FILE), "r").use {
            it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())
        }
        TraditionalChinese(dir.resolve(TraditionalChinese.CHARS_FILE).readText(), phrases)
    }

    /** 繁体输出（同 iOS 的 TraditionalChineseTests）：结果和 OpenCC 默认的 s2t 一致。 */
    @Test
    fun traditionalPhrasesWin() {
        val cases = mapOf(
            "输入法" to "輸入法", "头发" to "頭髮", "发展" to "發展", "干净" to "乾淨", "干部" to "幹部",
            "头发很干" to "頭髮很乾", "联系" to "聯繫", "系统" to "系統", "一只" to "一隻", "汉语拼音" to "漢語拼音",
            "我们" to "我們", "中国" to "中國", "皇后" to "皇后", "abc123" to "abc123", "" to "", "好的，OK" to "好的，OK",
        )
        for ((s, t) in cases) assertEquals(s, t, traditional.convert(s))
    }

    @Test
    fun quickPunct() {
        assertEquals("，", QuickPunct.tap(true))
        assertEquals("。", QuickPunct.up(true))
        assertEquals(",", QuickPunct.tap(false))
        assertEquals(".", QuickPunct.up(false))
        for (chinese in listOf(true, false)) {
            val row = QuickPunct.row(chinese)
            assertEquals(QuickPunct.tap(chinese), row.main)
            assertEquals(QuickPunct.up(chinese), row.right.first())
            val all = listOf(row.main) + row.left + row.right
            assertEquals(6, all.toSet().size)
        }
        assertEquals(AlternatesRow("，", listOf("？", "！", "、"), listOf("。", "；")), QuickPunct.row(true))
    }

    @Test
    fun dateShortcuts() {
        val now = LocalDateTime.of(2026, 12, 7, 9, 5) // 星期一
        assertEquals(listOf("2026年12月7日", "2026-12-07", "12月7日"), QuickInput.dateCandidates("rq", now))
        assertEquals(listOf("09:05", "9点5分", "2026年12月7日 09:05"), QuickInput.dateCandidates("sj", now))
        assertEquals(listOf("星期一", "周一", "12月7日 星期一"), QuickInput.dateCandidates("xq", now.plusDays(6).minusDays(6)))
        assertEquals("星期日", QuickInput.dateCandidates("xq", now.plusDays(6))!![0])
        assertNull(QuickInput.dateCandidates("rqq", now))
    }

    @Test
    fun numberCandidates() {
        assertEquals(listOf("壹佰贰拾叁元肆角伍分", "壹佰贰拾叁点肆伍", "一百二十三点四五", "123.45"), QuickInput.numberCandidates("123.45"))
        assertEquals(listOf("壹拾元整", "壹拾", "十", "10"), QuickInput.numberCandidates("10"))
        assertEquals("壹拾万零壹拾", QuickInput.numberCandidates("100010")[1])
        assertEquals("十万零一十", QuickInput.numberCandidates("100010")[2])
        assertEquals("零元整", QuickInput.numberCandidates("0")[0])
        assertEquals("伍角整", QuickInput.numberCandidates("0.5")[0])
        assertEquals("壹元零伍分", QuickInput.numberCandidates("1.05")[0])
        assertEquals(listOf("1.2.3"), QuickInput.numberCandidates("1.2.3"))
        assertTrue(QuickInput.isNumberKey("7"))
        assertTrue(QuickInput.isNumberKey("."))
        assertTrue(!QuickInput.isNumberKey("a"))
    }

    @Test
    fun calculate() {
        assertEquals("3", QuickInput.calculate("1+2="))
        assertEquals("13.5", QuickInput.calculate("算一下3×4.5="))
        assertEquals("1", QuickInput.calculate("(1+2)÷3＝"))
        assertEquals("0.3333333333", QuickInput.calculate("1/3="))
        assertNull(QuickInput.calculate("1/0="))
        assertNull(QuickInput.calculate("12="))
        assertNull(QuickInput.calculate("1+2"))
        assertEquals("1e+20", QuickInput.calculate("1e10".let { "100000000000*1000000000=" }))
    }

    @Test
    fun quickSplit() {
        assertEquals(0.5, QuickSplit.stored(null), 0.0)
        assertEquals(0.5, QuickSplit.stored(2.0), 0.0)
        assertEquals(0.0 to true, QuickSplit.settle(0.1))
        assertEquals(1.0 to true, QuickSplit.settle(0.9))
        assertEquals(0.5 to true, QuickSplit.settle(0.52))
        assertEquals(0.6 to false, QuickSplit.settle(0.6))
        assertEquals(QuickSplit.Side.PHRASES, QuickSplit.collapsedSide(0.0))
        assertEquals(34.0 to 266.0, QuickSplit.widths(0.0, 300.0))
        assertEquals("1/3", QuickSplit.fraction(0.34))
        assertEquals("60%", QuickSplit.fraction(0.6))
    }

    @Test
    fun commonWords() {
        assertEquals("nihao", CommonWords.normalizeCode("Ni Hao"))
        assertEquals("lv", CommonWords.normalizeCode("lü"))
        assertEquals("64426", CommonWords.nineKeyCode("nihao"))
        val table = CommonWords.phraseTable(listOf(PhraseEntry("你好", "nihao")), true, priority = listOf(PhraseEntry("在吗 我", "zm")))
        assertEquals("# 由 Enclave 生成，改动会被覆盖。\n# no comment\n在吗 我\t96\t101\n你好\t64426\t100\n", table)
        val merged = KeyboardPhrase.merged(listOf(KeyboardPhrase(text = "a"), KeyboardPhrase("标题", "a", "x"), KeyboardPhrase(text = "")))
        assertEquals(listOf(KeyboardPhrase("标题", "a", "x")), merged)
        assertEquals("多 行", KeyboardPhrase(text = "多\n行").flattened)
        val imported = CommonWords.parseImport(
            "# 注释\n你好\tni hao\t1\n'ni'hao 你好\n谢谢(xie|xie) 1\n测试\nabc\n",
        ) { if (it == "测试") "ce shi" else "" }
        assertEquals(listOf("你好", "谢谢", "测试"), imported.words.map { it.text })
        assertEquals(5, imported.lines)
        assertEquals(1, imported.unreadable)
        assertEquals(CommonWords.ImportFormat.MIXED, imported.format)
        assertEquals("ni hao", CommonWords.cleanPinyin("nǐ hǎo".replace("ǐ", "i").replace("ǎ", "a")))
    }
}

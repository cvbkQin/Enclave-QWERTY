package cn.enclavekb.enclave.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** T130：X-ASR 识别结果的标点和数字整理。输入是 X-ASR 模型包自带样例的真实输出。 */
class XAsrTextTest {
    private fun n(s: String) = XAsrText.normalize(s)

    @Test
    fun spaceAfterChinesePunctuationRemoved() {
        assertEquals("这是第一种，第二种叫呃与 always，always 什么意思啊？", n("这是第一种， 第二种叫呃与 always， always 什么意思啊？"))
        assertEquals("这个是频繁的啊，不认识记下来，frequently 频繁的。", n("这个是频繁的啊， 不认识记下来， frequently 频繁的。"))
    }

    @Test
    fun englishPunctuationInsideEnglishKept() {
        assertEquals(
            "昨天是 Monday, today is 礼拜二，the day after tomorrow 是星期三。",
            n("昨天是 Monday, today is 礼拜二， the day after tomorrow 是星期三。"),
        )
        assertEquals("Hello, world.", n("Hello, world."))
        assertEquals("价格是 3.5 元", n("价格是 3.5 元"))
    }

    @Test
    fun halfWidthAfterChineseBecomesFullWidth() {
        assertEquals("今天是星期三。", n("今天是星期三."))
        assertEquals("好的，我知道了。", n("好的, 我知道了."))
        assertEquals("真的吗？", n("真的吗?"))
    }

    @Test
    fun clockAndDates() {
        assertEquals("开饭时间早上9点至下午5点。", n("开饭时间早上九点至下午五点。"))
        assertEquals("9点30分出发", n("九点三十分出发"))
        assertEquals("11点05分", n("十一点零五分"))
        assertEquals("9点半见", n("九点半见"))
        assertEquals("下午2点开会", n("下午两点开会"))
        assertEquals("2025年12月13号", n("二零二五年十二月十三号"))
        assertEquals("1月1号放假", n("一月一号放假"))
        assertEquals("十几点了", n("十几点了"))
    }

    @Test
    fun quantities() {
        assertEquals("花了35块", n("花了三十五块"))
        assertEquals("100块", n("一百块"))
        assertEquals("走了3公里", n("走了三公里"))
        assertEquals("50%", n("百分之五十"))
        assertEquals("等了3个小时", n("等了三个小时"))
    }

    @Test
    fun ordinaryWordsWithNumeralsUntouched() {
        for (s in listOf("快一点", "一般", "第一种", "一年四季", "三分之一", "三四十岁", "万一点错了", "礼拜二", "一样", "一块儿走")) {
            assertEquals(s, n(s))
        }
    }

    @Test
    fun explicitDecimalsKeepEveryPlace() {
        assertEquals("3.5米", n("三点五米"))
        assertEquals("1.5公里", n("一点五公里"))
        assertEquals("0.05元，3.50%，36.6度。", n("零点零五元，百分之三点五零，三十六点六度。"))
        assertEquals("0.30万元", n("零点三零万元"))
        assertEquals("今天11点05分，明天3点半", n("今天十一点零五分，明天三点半"))
    }

    @Test
    fun protectWordsAndIncompleteExpressions() {
        for (s in listOf(
            "十分重要", "百度", "几百元", "几十年", "几千万元", "第二点", "这两点",
            "三点一线", "三元一次方程", "一万二千三元", "一千三百五元", "一万二万三元",
            "三块五", "三四百元五角", "一万二元五角", "一百元二十元", "一元二角三",
            "百分之三点", "百分之三点五点六", "百分之三点十", "百分之三四十",
            "版本三点五", "一二元", "两三个月", "订单号一二三四", "三点五点六元",
            "七万亿二千元", "零点五点", "二十五点六十分", "三分之一", "一点五",
            "三分之一元", "三分之二米", "一块去", "一块蛋糕", "三毛流浪记", "一毛不拔", "五六号",
            "三元桥", "三元锂电池", "四元数", "一元复始", "二元对立", "两点建议", "有三点原因",
            "一万零二千元", "一百零二十元", "二十五点钟八十分", "一个百分点",
            "百分之三点五个百分点", "百分之三点五十", "七百元五十元", "三十点九分",
        )) {
            assertEquals(s, s, n(s))
        }
        val longDigits = "九".repeat(80)
        assertEquals("九点${longDigits}分", n("九点${longDigits}分"))
        assertEquals("百分之零点$longDigits", n("百分之零点$longDigits"))
    }

    @Test
    fun twoPassesAndBoundaries() {
        assertEquals("百度地图，5角钱，100度，十分感谢", n("百度地图，五角钱，一百度，十分感谢"))
        assertEquals("1元2角3分", n("一元二角三分"))
        assertEquals("100000001元", n("一亿零一元"))
        assertEquals("今天降了0.50%，售价一万二元。", n("今天降了百分之零点五零，售价一万二元。"))
        assertEquals("2026年12月1日", n("二零二六年十二月一日"))
        assertEquals("1点钟30分", n("一点钟三十分"))
        assertEquals("3毛钱", n("三毛钱"))
        assertEquals("1块5毛钱", n("一块五毛钱"))
        assertEquals("3.25个百分点", n("三点二五个百分点"))
        assertEquals("0.5千克和0.25毫米", n("零点五千克和零点二五毫米"))
        assertEquals("1.50美元", n("一点五零美元"))
        assertEquals("满5元就送，3元钱，2元起，5元整", n("满五元就送，三元钱，二元起，五元整"))
        assertEquals("下午2点见", n("下午两点见"))
    }

    /** 安卓 123 评测的 120 条人工输入，第二列为这次事先核定的期望值。 */
    @Test
    fun numberGuardCorpus() {
        val lines = requireNotNull(javaClass.getResourceAsStream("/xasr-number-guard.tsv"))
            .bufferedReader().use { it.readLines() }
        assertEquals(120, lines.map { it.substringBefore('\t') }.distinct().size)
        val failures = lines.mapNotNull { line ->
            val (input, expected) = line.split('\t')
            val actual = n(input)
            if (actual == expected && n(actual) == actual) null else "$input → $actual (期望 $expected)"
        }
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun values() {
        assertEquals("30", XAsrText.value("三十"))
        assertEquals("12", XAsrText.value("十二"))
        assertEquals("105", XAsrText.value("一百零五"))
        assertEquals("2025", XAsrText.value("两千零二十五"))
        assertEquals("35000", XAsrText.value("三万五千"))
        assertEquals("10500", XAsrText.value("一万零五百"))
        assertEquals("2025", XAsrText.value("二零二五"))
        assertEquals("05", XAsrText.value("零五"))
        assertNull(XAsrText.value("三四十"))
        assertNull(XAsrText.value("十十"))
        assertNull(XAsrText.value("万一"))
    }
}

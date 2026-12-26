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
        for (s in listOf("快一点", "一般", "第一种", "一年四季", "三分之一", "三点五米", "一点五公里", "三四十岁", "万一点错了", "礼拜二", "一样", "一块儿走")) {
            assertEquals(s, n(s))
        }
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

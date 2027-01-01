package cn.enclavekb.enclave.ime.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 润色 / 问答风格下拉框瘦身（SD1）：照 iOS Tests/DropdownMetricsTests.swift 一条一条搬。 */
class DropdownMetricsTest {
    /** 效果图那一张：三条默认风格 + 帮回一行，帮回那行最宽，框宽约 185。 */
    @Test
    fun widthFollowsTheWidestRow() {
        val help = DropdownMetrics.helpWidth(title = 30f, hint = 62.5f)
        val rows = listOf(DropdownMetrics.itemWidth(30f), DropdownMetrics.itemWidth(30f), DropdownMetrics.addWidth(90f), help)
        assertEquals(172.5f, help, 0f)
        assertEquals(185f, DropdownMetrics.boxWidth(rows), 0f)
        // 每条风格都给 ✓ 留 13 + 4：名字 30 的一行 97，选不选中都一样。
        assertEquals(97f, DropdownMetrics.itemWidth(30f), 0f)
    }

    /** 名字再长也最多 224（原来的固定宽），尾巴省略。 */
    @Test
    fun widthIsCappedAt224() {
        assertEquals(224f, DropdownMetrics.boxWidth(listOf(DropdownMetrics.itemWidth(400f), DropdownMetrics.addWidth(90f))), 0f)
    }

    /**
     * 去掉上面一行（26）和下面一行（38）：三条风格带帮回 198.5。最矮是帮回 + 一条，「添加」不算（滑到底能看到）：
     * 横屏九宫格键下面只剩约 107，最矮 90.5 放得下，不用往上挪盖住问答、帮回键（02 核对 dc02547 建议 1，iOS #313）。
     */
    @Test
    fun heightsWithoutTheTwoCaptionLines() {
        assertEquals(198.5f, DropdownMetrics.naturalHeight(3, help = true), 0f)
        assertEquals(156f, DropdownMetrics.naturalHeight(3, help = false), 0f)
        assertEquals(90.5f, DropdownMetrics.minimumHeight(help = true), 0f)
        assertEquals(48f, DropdownMetrics.minimumHeight(help = false), 0f)
        assertTrue(DropdownMetrics.minimumHeight(help = true) < 107f)
        // 缩到最矮时列表还看得到一条，「添加」在下面，有滚动条、下渐隐。
        val region = DropdownMetrics.minimumHeight(help = true) - DropdownMetrics.INSET * 2 - DropdownMetrics.HELP
        assertEquals(DropdownMetrics.ITEM, region, 0f)
        val content = DropdownMetrics.ITEM + DropdownMetrics.ADD
        assertNotNull(DropdownMetrics.scrollBar(region, content, 0f))
        assertTrue(DropdownMetrics.fades(region, content, 0f).bottom)
    }

    /** 帮回那一块和实际画的一样高：滑到底时不再判成下面还有（iOS 复审 PR #306）。 */
    @Test
    fun scrolledToTheEndHasNoBottomFadeWithTheHelpRow() {
        assertEquals(36f + 0.5f + 3f * 2, DropdownMetrics.HELP, 0f)
        val height = 150f
        val region = height - DropdownMetrics.INSET * 2 - DropdownMetrics.HELP
        assertEquals(height - 6f * 2 - (36f + 0.5f + 3f * 2), region, 0f)
        val content = 6 * 36f + 36f
        assertFalse(DropdownMetrics.fades(region, content, content - region).bottom)
        val bar = assertNotNullBar(DropdownMetrics.scrollBar(region, content, content - region))
        assertEquals(region - 4f, bar.y + bar.height, 0.001f)
    }

    /** 放得下：不渐隐、没有滚动条。 */
    @Test
    fun nothingWhenTheListFits() {
        val fades = DropdownMetrics.fades(144f, 144f, 0f)
        assertFalse(fades.top)
        assertFalse(fades.bottom)
        assertNull(DropdownMetrics.scrollBar(144f, 144f, 0f))
    }

    /** 放不下：在顶上只有下面渐隐，滑到中间两头都有，滑到底只有上面。 */
    @Test
    fun fadesFollowTheScrollPosition() {
        val region = 157.5f
        val content = 252f
        DropdownMetrics.fades(region, content, 0f).let { assertFalse(it.top); assertTrue(it.bottom) }
        DropdownMetrics.fades(region, content, 50f).let { assertTrue(it.top); assertTrue(it.bottom) }
        DropdownMetrics.fades(region, content, content - region).let { assertTrue(it.top); assertFalse(it.bottom) }
    }

    /** 滚动条：长 = 看得见的比例，最短 24；上下各留 4，滑过头停在两头。 */
    @Test
    fun scrollBarLengthAndPosition() {
        val region = 157.5f
        val content = 252f
        val top = assertNotNullBar(DropdownMetrics.scrollBar(region, content, 0f))
        assertEquals(4f, top.y, 0f)
        assertEquals(region * region / content, top.height, 0.001f)
        val bottom = assertNotNullBar(DropdownMetrics.scrollBar(region, content, content - region))
        assertEquals(region - 4f, bottom.y + bottom.height, 0.001f)
        assertEquals(4f, assertNotNullBar(DropdownMetrics.scrollBar(region, content, -30f)).y, 0f)
        val over = assertNotNullBar(DropdownMetrics.scrollBar(region, content, content))
        assertEquals(region - 4f, over.y + over.height, 0.001f)
        assertEquals(24f, assertNotNullBar(DropdownMetrics.scrollBar(60f, 1000f, 0f)).height, 0f)
    }

    private fun assertNotNullBar(bar: DropdownMetrics.Bar?): DropdownMetrics.Bar {
        assertNotNull(bar)
        return bar!!
    }
}

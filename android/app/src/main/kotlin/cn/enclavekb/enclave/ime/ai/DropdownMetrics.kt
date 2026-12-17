package cn.enclavekb.enclave.ime.ai

import kotlin.math.ceil

/**
 * 润色 / 问答风格下拉框的尺寸（iOS Keyboard/DropdownMetrics.swift，SD1 12-16 定版，design/style-dropdown/说明.md）。
 * 单位 dp。纯 Kotlin，单测在 DropdownMetricsTest。
 */
internal object DropdownMetrics {
    /** 最宽 224（SD1 之前的固定宽），名字再长尾巴省略。 */
    const val MAX_WIDTH = 224f
    /** 框的内边距，左右上下都是 6。 */
    const val INSET = 6f
    const val ITEM = 36f
    const val ADD = 36f
    /** 帮回一行 36 + 细线上下各 3 + 0.5 = 42.5，和实际画的一样（iOS 复审 PR #306：取整 43 会让滑到底还判成下面有东西）。 */
    const val HELP = ITEM + 6.5f
    /** 列表放不下时上下两头的渐隐高（SD1 ③）。 */
    const val FADE = 28f

    /** 一条风格：左 10 + 名字 + 至少 4 + ✓ 13 + 4 + 图钉 36。没选中的行也给 ✓ 留位置，换选中时宽度不跳。 */
    fun itemWidth(name: Float) = 10f + name + 4f + 13f + 4f + 36f

    /** 帮回一行：左 10 + 图标 16 + 6 +「帮回」+ 6 + 2 +「用「润色」」+ 至少 4 + 图钉 36。 */
    fun helpWidth(title: Float, hint: Float) = 10f + 16f + 6f + title + 6f + 2f + hint + 4f + 36f

    /** 「＋ 添加润色风格」：左 10 + ＋ 18 + 6 + 字 + 右 10。 */
    fun addWidth(text: Float) = 10f + 18f + 6f + text + 10f

    /** 框宽 = 最宽那一行 + 左右各 6，最多 224。 */
    fun boxWidth(rows: List<Float>) = minOf(MAX_WIDTH, ceil((rows.maxOrNull() ?: 0f) + INSET * 2))

    /** 全部摆开要多高：上下 6 + 帮回一行（有的话）+ 每条 36 + 「添加」36。三条风格带帮回 198.5。 */
    fun naturalHeight(count: Int, help: Boolean) = INSET * 2 + (if (help) HELP else 0f) + count * ITEM + ADD

    /**
     * 最矮能缩到多高：上下 6 + 帮回一行（有的话）+ 一条风格，带帮回 90.5、不带 48。「添加」不算：它在列表里，
     * 放不下时滑到底就看到（有渐隐和滚动条）。原来算上「添加」（126.5），横屏九宫格键下面只剩约 107，
     * 框只好往上挪、盖住问答、帮回键下半截（02 核对 dc02547 建议 1，和 iOS #313 同一个数）。
     */
    fun minimumHeight(help: Boolean) = INSET * 2 + (if (help) HELP else 0f) + ITEM

    /** 列表那一块（帮回一行不算，它不跟着滑）上面、下面还有没有被遮住的。放得下就两头都不渐隐。 */
    fun fades(region: Float, content: Float, offset: Float): Fades {
        if (content <= region + 0.5f) return Fades(top = false, bottom = false)
        return Fades(top = offset > 0.5f, bottom = offset + region < content - 0.5f)
    }

    /** 右边的细滚动条（SD1 ④）：只在放不下时有；长 = 看得见的比例 × region，最短 24；在 region 里上下各留 4。y 从列表那一块的顶上量。 */
    fun scrollBar(region: Float, content: Float, offset: Float): Bar? {
        if (content <= region + 0.5f || region <= 8f) return null
        val track = region - 8f
        val height = minOf(track, maxOf(24f, region * region / content))
        val progress = (offset / (content - region)).coerceIn(0f, 1f)
        return Bar(y = 4f + (track - height) * progress, height = height)
    }

    data class Fades(val top: Boolean, val bottom: Boolean)

    data class Bar(val y: Float, val height: Float)
}

import CoreGraphics

/// 润色 / 问答风格下拉框（KB1、KB2，SD1 瘦身）的尺寸：宽按内容、高、放不下时的渐隐和细滚动条。
/// 纯计算，不碰视图；字有多宽由 StyleDropdown 量好传进来。单测在 DropdownMetricsTests。
enum DropdownMetrics {
    /// 最宽 224（SD1 之前的固定宽），名字再长尾巴省略。
    static let maxWidth: CGFloat = 224
    /// 框的内边距，左右上下都是 6。
    static let inset: CGFloat = 6
    static let itemHeight: CGFloat = 36
    static let addHeight: CGFloat = 36
    /// 帮回一行 36 + 细线上下各 3 + 0.5 = 42.5，和实际画的一样（原来取整 43，算出的列表可见高度矮 0.5，
    /// 滑到底时还判成「下面还有」，最后一行一直被渐隐盖着，复审 PR #306）。
    static let helpHeight: CGFloat = itemHeight + 6.5
    /// 列表放不下时上下两头的渐隐高（SD1 ③）。
    static let fade: CGFloat = 28

    /// 一条风格：左 10 + 名字 + 至少 4 + ✓ 13 + 4 + 图钉 36。没选中的行也给 ✓ 留位置，换选中时宽度不跳。
    static func itemWidth(name: CGFloat) -> CGFloat { 10 + name + 4 + 13 + 4 + 36 }

    /// 帮回一行：左 10 + 图标 16 + 6 +「帮回」+ 6 + 2 +「用「润色」」+ 至少 4 + 图钉 36。
    static func helpWidth(title: CGFloat, hint: CGFloat) -> CGFloat { 10 + 16 + 6 + title + 6 + 2 + hint + 4 + 36 }

    /// 「＋ 添加润色风格」：左 10 + ＋ 18 + 6 + 字 + 右 10。
    static func addWidth(text: CGFloat) -> CGFloat { 10 + 18 + 6 + text + 10 }

    /// 框宽 = 最宽那一行 + 左右各 6，最多 224。
    static func boxWidth(rows: [CGFloat]) -> CGFloat {
        min(maxWidth, ((rows.max() ?? 0) + inset * 2).rounded(.up))
    }

    /// 全部摆开要多高：上下 6 + 帮回一行（有的话）+ 每条 36 + 「添加」36。三条风格带帮回 198.5（稿子写约 199）。
    static func naturalHeight(count: Int, help: Bool) -> CGFloat {
        inset * 2 + (help ? helpHeight : 0) + CGFloat(count) * itemHeight + addHeight
    }

    /// 最矮能缩到多高：上下 6 + 帮回一行（有的话）+ 一条风格，带帮回 90.5、不带 48。「添加」不算：它在列表里，
    /// 放不下时滑到底就看到（有渐隐和滚动条）。原来算上「添加」（126.5），iPhone 横屏九宫格键下面只剩约 107，
    /// 框只好往上挪、盖住问答、帮回键下半截（02 安卓核对 dc02547 建议 1，安卓同一个数）。
    static func minimumHeight(help: Bool) -> CGFloat {
        inset * 2 + (help ? helpHeight : 0) + itemHeight
    }

    /// 列表那一块（帮回一行不算，它不跟着滑）上面、下面还有没有被遮住的。
    /// region 能看到多高，content 整个列表多高，offset 往上滚了多少。放得下就两头都不渐隐。
    static func fades(region: CGFloat, content: CGFloat, offset: CGFloat) -> (top: Bool, bottom: Bool) {
        guard content > region + 0.5 else { return (false, false) }
        return (offset > 0.5, offset + region < content - 0.5)
    }

    /// 右边的细滚动条（SD1 ④）：只在放不下时有；长 = 看得见的比例 × region，最短 24；在 region 里上下各留 4。
    /// y 从列表那一块的顶上量。滑过头（回弹）时停在两头。
    static func scrollBar(region: CGFloat, content: CGFloat, offset: CGFloat) -> (y: CGFloat, height: CGFloat)? {
        guard content > region + 0.5, region > 8 else { return nil }
        let track = region - 8
        let height = min(track, max(24, region * region / content))
        let progress = min(max(offset / (content - region), 0), 1)
        return (4 + (track - height) * progress, height)
    }
}

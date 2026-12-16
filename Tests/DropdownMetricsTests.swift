import CoreGraphics
import XCTest

/// 润色 / 问答风格下拉框瘦身（SD1）：宽按内容、高去掉两行说明、放不下时两头渐隐和细滚动条。
final class DropdownMetricsTests: XCTestCase {
    /// 效果图那一张：三条默认风格 + 帮回一行，帮回那行最宽，框宽约 185（「帮回」15 半粗 30、「用「润色」」12.5 约 62.5）。
    func testWidthFollowsTheWidestRow() {
        let help = DropdownMetrics.helpWidth(title: 30, hint: 62.5)
        let rows = [DropdownMetrics.itemWidth(name: 30), DropdownMetrics.itemWidth(name: 30),
                    DropdownMetrics.addWidth(text: 90), help]
        XCTAssertEqual(help, 172.5)
        XCTAssertEqual(DropdownMetrics.boxWidth(rows: rows), 185)
        // 每条风格都给 ✓ 留 13 + 4：名字 30 的一行 97，选不选中都一样。
        XCTAssertEqual(DropdownMetrics.itemWidth(name: 30), 97)
    }

    /// 名字再长也最多 224（原来的固定宽），尾巴省略。
    func testWidthIsCappedAt224() {
        let rows = [DropdownMetrics.itemWidth(name: 400), DropdownMetrics.addWidth(text: 90)]
        XCTAssertEqual(DropdownMetrics.boxWidth(rows: rows), 224)
    }

    /// 去掉上面一行（26）和下面一行（38）：三条风格带帮回 198.5。最矮是帮回 + 一条，「添加」不算（滑到底能看到）：
    /// iPhone 横屏九宫格键下面只剩约 107，最矮 90.5 放得下，不用往上挪盖住问答、帮回键（02 安卓核对 dc02547 建议 1）。
    func testHeightsWithoutTheTwoCaptionLines() {
        XCTAssertEqual(DropdownMetrics.naturalHeight(count: 3, help: true), 198.5)
        XCTAssertEqual(DropdownMetrics.naturalHeight(count: 3, help: false), 156)
        XCTAssertEqual(DropdownMetrics.minimumHeight(help: true), 90.5)
        XCTAssertEqual(DropdownMetrics.minimumHeight(help: false), 48)
        XCTAssertLessThan(DropdownMetrics.minimumHeight(help: true), 107)
        // 缩到最矮时列表还看得到一条，「添加」在下面，有滚动条、下渐隐。
        let region = DropdownMetrics.minimumHeight(help: true) - DropdownMetrics.inset * 2 - DropdownMetrics.helpHeight
        XCTAssertEqual(region, DropdownMetrics.itemHeight)
        let content = DropdownMetrics.itemHeight + DropdownMetrics.addHeight
        XCTAssertNotNil(DropdownMetrics.scrollBar(region: region, content: content, offset: 0))
        XCTAssertEqual(DropdownMetrics.fades(region: region, content: content, offset: 0).bottom, true)
    }

    /// 帮回那一块和实际画的一样高：一行 36 + 细线 0.5 + 上下各 3。原来取 43，列表可见高度算矮 0.5，
    /// 滑到底时还判成下面有东西，「＋ 添加润色风格」一直被渐隐盖着（复审 PR #306）。
    func testScrolledToTheEndHasNoBottomFadeWithTheHelpRow() {
        XCTAssertEqual(DropdownMetrics.helpHeight, 36 + 0.5 + 3 * 2)
        // iPhone 横屏：键盘里往下只剩 150，六条风格 + 添加 252。
        let height: CGFloat = 150
        let drawnRegion = height - 6 * 2 - (36 + 0.5 + 3 * 2)
        let region = height - DropdownMetrics.inset * 2 - DropdownMetrics.helpHeight
        XCTAssertEqual(region, drawnRegion)
        let content: CGFloat = 6 * 36 + 36
        XCTAssertFalse(DropdownMetrics.fades(region: region, content: content, offset: content - drawnRegion).bottom)
        let bar = DropdownMetrics.scrollBar(region: region, content: content, offset: content - drawnRegion)
        XCTAssertEqual((bar?.y ?? 0) + (bar?.height ?? 0), region - 4, accuracy: 0.001)
    }

    /// 放得下：不渐隐、没有滚动条。
    func testNothingWhenTheListFits() {
        let fades = DropdownMetrics.fades(region: 144, content: 144, offset: 0)
        XCTAssertFalse(fades.top)
        XCTAssertFalse(fades.bottom)
        XCTAssertNil(DropdownMetrics.scrollBar(region: 144, content: 144, offset: 0))
    }

    /// 放不下：在顶上只有下面渐隐，滑到中间两头都有，滑到底只有上面。
    func testFadesFollowTheScrollPosition() {
        // 效果图：六条风格 + 添加 = 252，键盘里只剩 212 高，列表那块 212 − 12 − 42.5 = 157.5。
        let region: CGFloat = 157.5, content: CGFloat = 252
        var fades = DropdownMetrics.fades(region: region, content: content, offset: 0)
        XCTAssertFalse(fades.top)
        XCTAssertTrue(fades.bottom)
        fades = DropdownMetrics.fades(region: region, content: content, offset: 50)
        XCTAssertTrue(fades.top)
        XCTAssertTrue(fades.bottom)
        fades = DropdownMetrics.fades(region: region, content: content, offset: content - region)
        XCTAssertTrue(fades.top)
        XCTAssertFalse(fades.bottom)
    }

    /// 滚动条：长 = 看得见的比例，最短 24；上下各留 4，滑过头停在两头。
    func testScrollBarLengthAndPosition() {
        let region: CGFloat = 157.5, content: CGFloat = 252
        let top = DropdownMetrics.scrollBar(region: region, content: content, offset: 0)
        XCTAssertEqual(top?.y, 4)
        XCTAssertEqual(top?.height ?? 0, region * region / content, accuracy: 0.001)
        let bottom = DropdownMetrics.scrollBar(region: region, content: content, offset: content - region)
        XCTAssertEqual((bottom?.y ?? 0) + (bottom?.height ?? 0), region - 4, accuracy: 0.001)
        // 回弹拉过头：不跑出去。
        XCTAssertEqual(DropdownMetrics.scrollBar(region: region, content: content, offset: -30)?.y, 4)
        let over = DropdownMetrics.scrollBar(region: region, content: content, offset: content)
        XCTAssertEqual((over?.y ?? 0) + (over?.height ?? 0), region - 4, accuracy: 0.001)
        // 列表很长：最短 24。
        XCTAssertEqual(DropdownMetrics.scrollBar(region: 60, content: 1000, offset: 0)?.height, 24)
    }
}

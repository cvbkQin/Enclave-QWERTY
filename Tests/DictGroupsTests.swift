import XCTest

/// T109：热门词库按分类分组。游戏词库页的排序、折叠、搜索，工业品名字去前缀。
final class DictGroupsTests: XCTestCase {
    private func entry(_ id: String, _ platform: GamePlatform, _ state: GameDictEntry.State = .available, heat: Int, aliases: [String] = []) -> GameDictEntry {
        GameDictEntry(id: id, name: id, platform: platform, aliases: aliases, state: state, heat: heat)
    }

    func testSectionFallsBackToCommon() {
        XCTAssertEqual(DictSection(catalogValue: nil), .common)
        XCTAssertEqual(DictSection(catalogValue: "industry"), .industry)
        // 以后加的新分组，这版 App 不认识：放常用，不丢。
        XCTAssertEqual(DictSection(catalogValue: "anime"), .common)
        XCTAssertEqual(DictSection.allCases, [.common, .pop, .game, .industry])
    }

    func testInstalledFirstThenRemovedThenHeat() {
        let sorted = GameDictLayout.sorted([
            entry("c", .mobile, heat: 1),
            entry("b", .mobile, .installed, heat: 5),
            entry("r", .mobile, .removed, heat: 9),
            entry("a", .mobile, heat: 0),
        ])
        XCTAssertEqual(sorted.map(\.id), ["b", "r", "a", "c"])
    }

    func testAllFoldsPlatformGroupsOverFour() {
        let mobile = (0..<6).map { entry("m\($0)", .mobile, heat: $0) }
        let pc = (0..<4).map { entry("p\($0)", .pc, heat: $0) }
        let general = (0..<6).map { entry("g\($0)", .general, heat: $0) }
        let hot = [entry("wzry", .hot, .installed, heat: 0)]
        let groups = GameDictLayout.groups(mobile + pc + general + hot)
        // 顺序照七组，空的（Steam、主机、小游戏）不显示。
        XCTAssertEqual(groups.map(\.platform), [.hot, .general, .mobile, .pc])
        // 通用全露；手机 6 个露 3 个；电脑 4 个以内全露。
        XCTAssertEqual(groups[1].rows.count, 6)
        XCTAssertFalse(groups[1].folded)
        XCTAssertEqual(groups[2].rows.map(\.id), ["m0", "m1", "m2"])
        XCTAssertTrue(groups[2].folded)
        XCTAssertEqual(groups[2].total, 6)
        XCTAssertEqual(groups[3].rows.count, 4)
        XCTAssertFalse(groups[3].folded)
        XCTAssertEqual(groups[0].installed, 1)
    }

    func testOnlyOnePlatformListsAll() {
        let mobile = (0..<6).map { entry("m\($0)", .mobile, heat: $0) } + [entry("done", .mobile, .installed, heat: 99)]
        let groups = GameDictLayout.groups(mobile + [entry("p", .pc, heat: 0)], only: .mobile)
        XCTAssertEqual(groups.count, 1)
        XCTAssertEqual(groups[0].rows.count, 7)
        XCTAssertEqual(groups[0].rows.first?.id, "done")
        XCTAssertFalse(groups[0].folded)
        XCTAssertTrue(GameDictLayout.groups(mobile, only: .console).isEmpty)
    }

    func testCounts() {
        let counts = GameDictLayout.counts([entry("a", .steam, heat: 0), entry("b", .steam, heat: 1), entry("c", .retro, heat: 2)])
        XCTAssertEqual(counts[.steam], 2)
        XCTAssertEqual(counts[.retro], 1)
        XCTAssertNil(counts[.pc])
    }

    func testSearchMatchesNamesAndAliases() {
        XCTAssertTrue(GameDictLayout.matches("lol", name: "英雄联盟", aliases: ["LOL"]))
        XCTAssertTrue(GameDictLayout.matches("王者", name: "王者荣耀"))
        // 分隔号、空格不算：「三国志战略版」能搜到「三国志·战略版」，「cs 2」能搜到 CS2。
        XCTAssertTrue(GameDictLayout.matches("三国志战略版", name: "三国志·战略版"))
        XCTAssertTrue(GameDictLayout.matches("重返未来1999", name: "重返未来：1999"))
        XCTAssertTrue(GameDictLayout.matches("cs 2", name: "射击游戏", aliases: ["CS2"]))
        XCTAssertFalse(GameDictLayout.matches("原神", name: "王者荣耀", aliases: ["王者"]))
        // 空的、只有空格的不算搜。
        XCTAssertFalse(GameDictLayout.matches("  ", name: "王者荣耀"))
    }

    func testSearchAcrossPlatformsInstalledFirst() {
        let hits = GameDictLayout.search("三国", in: [
            entry("三国杀", .mobile, heat: 10),
            entry("三国人物", .general, .installed, heat: 20),
            entry("原神", .hot, .installed, heat: 0),
        ])
        XCTAssertEqual(hits.map(\.id), ["三国人物", "三国杀"])
    }

    func testStripFamilyPrefix() {
        XCTAssertEqual(DictGroupText.stripFamilyPrefix("工业品·电力电气"), "电力电气")
        XCTAssertEqual(DictGroupText.stripFamilyPrefix("Industrial · Electrical"), "Electrical")
        XCTAssertEqual(DictGroupText.stripFamilyPrefix("工業製品・電気"), "電気")
        XCTAssertEqual(DictGroupText.stripFamilyPrefix("医学"), "医学")
    }
}

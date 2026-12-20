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
        XCTAssertEqual(DictSection(catalogValue: "brand"), .brand)
        // 首页方块、搜索结果、已装页的组都按这个顺序（DP1 ①）。
        XCTAssertEqual(DictSection.allCases, [.common, .pop, .brand, .game, .industry])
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

    // MARK: - 热门词库页改版（design/dict-page，DP1、DP2）

    private func hot(_ id: String, _ section: DictSection, _ state: HotDictEntry.State = .available, family: String? = nil,
                     entries: Int = 100, enabled: Bool = true, isNew: Bool = false, summary: String? = nil, aliases: [String] = []) -> HotDictEntry {
        HotDictEntry(id: id, name: id, section: section, family: family, summary: summary, aliases: aliases,
                     state: state, enabled: enabled, entries: entries, isNew: isNew)
    }

    func testTilesCountAndSkipEmptySections() {
        let tiles = HotDictLayout.tiles([
            hot("chengyu", .common, .installed, entries: 8500),
            hot("diming", .common, .installed, entries: 45000, enabled: false),
            hot("baike", .common),
            hot("renwu", .pop, isNew: true),
            hot("meme", .pop, .installed, entries: 300),
            hot("lol", .game, .removed),
            hot("it", .industry, .installed, entries: 13000),
            hot("gongye_jixie", .industry, family: "gongye"),
        ])
        // 品牌和产品一个词库都没有：不出方块。
        XCTAssertEqual(tiles.map(\.kind), [.installed, .section(.common), .section(.pop), .section(.game), .section(.industry)])
        // 已装：装着 4 个，开着 3 个，只算开着的词数。
        XCTAssertEqual(tiles[0].total, 4)
        XCTAssertEqual(tiles[0].installed, 3)
        XCTAssertEqual(tiles[0].enabledEntries, 8500 + 300 + 13000)
        // 常用 3 个 · 已装 2（关着的也算装着）。
        XCTAssertEqual(tiles[1].total, 3)
        XCTAssertEqual(tiles[1].installed, 2)
        XCTAssertFalse(tiles[1].isNew)
        XCTAssertTrue(tiles[2].isNew)
        // 删掉的内置算这一类的词库，不算装了。
        XCTAssertEqual(tiles[3].total, 1)
        XCTAssertEqual(tiles[3].installed, 0)
        XCTAssertEqual(tiles[4].total, 2)
        XCTAssertEqual(tiles[4].installed, 1)
        // 有品牌词库以后多一块，排在明星和热梗后面。
        let withBrand = HotDictLayout.tiles([hot("pinpai", .brand), hot("meme", .pop, .installed)])
        XCTAssertEqual(withBrand.map(\.kind), [.installed, .section(.pop), .section(.brand)])
    }

    func testCategoryInstalledThenRemovedThenAvailable() {
        let page = HotDictLayout.category(.common, entries: [
            hot("baike", .common),
            hot("chengyu", .common, .installed),
            hot("diming", .common, .removed),
            hot("poem", .common),
            hot("food", .common, .installed, enabled: false),
            hot("renwu", .pop),
        ])
        XCTAssertEqual(page.installed.map(\.id), ["chengyu", "food"])
        // 删掉的内置排在「可以下载」最前面。
        XCTAssertEqual(page.available.map(\.id), ["diming", "baike", "poem"])
        XCTAssertTrue(page.families.isEmpty)
    }

    func testCategoryFamilyGroupSortedByEntries() {
        let page = HotDictLayout.category(.industry, entries: [
            hot("it", .industry, .installed),
            hot("medical", .industry),
            hot("gongye_dianqi", .industry, family: "gongye", entries: 543),
            hot("gongye_jixie", .industry, .installed, family: "gongye", entries: 4937),
            hot("gongye_dianzi", .industry, family: "gongye", entries: 1385),
            hot("gongye_nonglin", .industry, family: "gongye", entries: 572),
        ])
        // 装了的那类挪到「已装」；没装的单独一组，按词数从多到少，不进「可以下载」。
        XCTAssertEqual(page.installed.map(\.id), ["it", "gongye_jixie"])
        XCTAssertEqual(page.available.map(\.id), ["medical"])
        XCTAssertEqual(page.families.count, 1)
        XCTAssertEqual(page.families[0].family, "gongye")
        XCTAssertEqual(page.families[0].rows.map(\.id), ["gongye_dianzi", "gongye_nonglin", "gongye_dianqi"])
        XCTAssertEqual(page.families[0].total, 4)
        XCTAssertEqual(page.families[0].installed, 1)
        // 全装了：这一组不出。
        let all = HotDictLayout.category(.industry, entries: [hot("gongye_a", .industry, .installed, family: "gongye")])
        XCTAssertTrue(all.families.isEmpty)
        XCTAssertEqual(all.installed.map(\.id), ["gongye_a"])
    }

    func testInstalledGroupsBySection() {
        let groups = HotDictLayout.installedGroups([
            hot("it", .industry, .installed),
            hot("wzry", .game, .installed),
            hot("chengyu", .common, .installed, enabled: false),
            hot("baike", .common),
            hot("lol", .game, .removed),
        ])
        // 只有装了的分类才出组，组顺序同方块；关着的也列出来。
        XCTAssertEqual(groups.map(\.section), [.common, .game, .industry])
        XCTAssertEqual(groups.map { $0.rows.map(\.id) }, [["chengyu"], ["wzry"], ["it"]])
    }

    func testHomeSearchGroupsBySectionAndMatchesSummaryAndAliases() {
        let entries = [
            hot("历史名人", .common, summary: "帝王、名臣、文人"),
            hot("地名", .common, .installed),
            hot("名人", .pop),
            hot("游戏名", .game),
            hot("英雄联盟", .game, .installed, aliases: ["LOL"]),
            hot("医学", .industry, summary: "疾病、症状、检查"),
        ]
        let hits = HotDictLayout.search("名", in: entries)
        XCTAssertEqual(hits.map(\.section), [.common, .pop, .game])
        // 组里先装着的。
        XCTAssertEqual(hits[0].rows.map(\.id), ["地名", "历史名人"])
        // 简称、收什么里也找。
        XCTAssertEqual(HotDictLayout.search("lol", in: entries).flatMap { $0.rows.map(\.id) }, ["英雄联盟"])
        XCTAssertEqual(HotDictLayout.search("症状", in: entries).flatMap { $0.rows.map(\.id) }, ["医学"])
        XCTAssertTrue(HotDictLayout.search(" ", in: entries).isEmpty)
        XCTAssertTrue(HotDictLayout.search("原神", in: entries).isEmpty)
    }

    func testHighlightOnlyInName() {
        let name = "历史名人"
        let range = HotDictLayout.highlight("名", in: name)
        XCTAssertEqual(range.map { String(name[$0]) }, "名")
        let latin = "LOL 英雄"
        XCTAssertEqual(HotDictLayout.highlight("lol", in: latin).map { String(latin[$0]) }, "LOL")
        XCTAssertNil(HotDictLayout.highlight("lol", in: "英雄联盟"))
        XCTAssertNil(HotDictLayout.highlight("  ", in: name))
    }
}

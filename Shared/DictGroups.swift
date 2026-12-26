import Foundation

// T109：热门词库页按分类分组（design/dict-groups/说明.md）；12-16 改版（design/dict-page/说明.md，DP1、DP2）：
// 首页搜索框 + 分类方块（已装、常用、明星和热梗、品牌和产品、游戏、行业），一类一页；游戏词库页按平台分组、能搜索。
// 这里只放不碰界面和存储的逻辑（方块的数、分类页分组、搜索、组头文字），测试能测。

/// 热门词库页的分类，顺序就是首页方块、搜索结果、已装页各组的顺序。清单里的 group 没写或不认识的算常用。
enum DictSection: String, CaseIterable, Hashable {
    case common, pop, brand, game, industry

    init(catalogValue: String?) {
        self = catalogValue.flatMap(Self.init(rawValue:)) ?? .common
    }

    var title: String {
        switch self {
        case .common: return L("常用", "Common", "よく使う辞書")
        case .pop: return L("明星和热梗", "Celebrities & Trends", "有名人・流行")
        case .brand: return L("品牌和产品", "Brands & Products", "ブランド・製品")
        case .game: return L("游戏", "Games", "ゲーム")
        case .industry: return L("行业", "Industry", "業界の辞書")
        }
    }
}

/// 热门词库页的一项（DP1、DP2）：内置的、下好的、没下的、删掉的内置。首页方块、分类页、已装页、首页搜索都用它。
struct HotDictEntry: Equatable, Identifiable {
    enum State: Int, Equatable {
        /// 装着（内置或下好的）：开关、›、左滑删除。
        case installed
        /// 删掉的内置：「恢复」，排在「可以下载」最前面。
        case removed
        /// 没下：「下载」。
        case available
    }

    let id: String
    let name: String
    let section: DictSection
    /// 同一类里的一批同系列的（gongye）：分类页里单独成组；游戏的是 game（游戏词库页自己排）。
    var family: String? = nil
    /// 收什么（清单的 summary），搜索也在这里找。
    var summary: String? = nil
    var aliases: [String] = []
    let state: State
    var enabled = true
    var entries = 0
    /// 服务器上新加的、还没看过（DU2「新」）。
    var isNew = false
}

enum HotDictLayout {
    /// 首页的一块：「已装」或一个分类。
    struct Tile: Equatable, Identifiable {
        enum Kind: Hashable {
            case installed
            case section(DictSection)
        }

        let kind: Kind
        /// 分类：一共几个词库；已装：装着几个。
        let total: Int
        /// 分类：装了几个；已装：开着几个。
        let installed: Int
        /// 已装：开着的一共多少词。
        var enabledEntries = 0
        /// 里面有没看过的新词库。
        var isNew = false

        var id: Kind { kind }
    }

    /// 首页方块：先「已装」，再按分类顺序；一个词库都没有的分类不出（比如品牌和产品还没上线）。
    static func tiles(_ entries: [HotDictEntry]) -> [Tile] {
        let installed = entries.filter { $0.state == .installed }
        let on = installed.filter(\.enabled)
        var tiles = [Tile(kind: .installed, total: installed.count, installed: on.count,
                          enabledEntries: on.reduce(0) { $0 + $1.entries })]
        for section in DictSection.allCases {
            let items = entries.filter { $0.section == section }
            guard !items.isEmpty else { continue }
            tiles.append(Tile(kind: .section(section), total: items.count,
                              installed: items.filter { $0.state == .installed }.count,
                              isNew: items.contains(where: \.isNew)))
        }
        return tiles
    }

    /// 分类页里一批同系列的（工业品）：没装的那几类，按词数从多到少；装了的挪到「已装」。
    struct FamilyGroup: Equatable {
        let family: String
        let rows: [HotDictEntry]
        /// 这一批一共几类。
        let total: Int
        let installed: Int
    }

    struct Category: Equatable {
        /// 「已装」：装着的，同系列的也在这里（名字写全）。
        var installed: [HotDictEntry] = []
        /// 「可以下载」：删掉的内置在前（恢复），再没下的；不含同系列的。
        var available: [HotDictEntry] = []
        /// 同系列的各成一组，放在「可以下载」下面；全装了的那批不出组。
        var families: [FamilyGroup] = []
    }

    /// 分类页（DP1 ②、DP2 ③）。同一种里照传进来的顺序。
    static func category(_ section: DictSection, entries: [HotDictEntry]) -> Category {
        let items = entries.filter { $0.section == section }
        var result = Category()
        result.installed = items.filter { $0.state == .installed }
        let notInstalled = items.filter { $0.state != .installed }
        result.available = notInstalled.filter { $0.family == nil && $0.state == .removed }
            + notInstalled.filter { $0.family == nil && $0.state == .available }
        var families: [String] = []
        for item in items { if let family = item.family, !families.contains(family) { families.append(family) } }
        result.families = families.compactMap { family in
            let members = items.filter { $0.family == family }
            let rest = members.filter { $0.state != .installed }
            guard !rest.isEmpty else { return nil }
            // 按词数从多到少；一样多照原来的顺序。
            let sorted = rest.enumerated().sorted { ($1.element.entries, $0.offset) < ($0.element.entries, $1.offset) }.map(\.element)
            return FamilyGroup(family: family, rows: sorted, total: members.count,
                               installed: members.count - rest.count)
        }
        return result
    }

    /// 按分类分的一组（已装页、搜索结果）。
    struct SectionGroup: Equatable {
        let section: DictSection
        let rows: [HotDictEntry]
    }

    /// 已装页（DP2 ⑤）：装着的按分类分组，只有装了的分类才出组。
    static func installedGroups(_ entries: [HotDictEntry]) -> [SectionGroup] {
        DictSection.allCases.compactMap { section in
            let rows = entries.filter { $0.section == section && $0.state == .installed }
            return rows.isEmpty ? nil : SectionGroup(section: section, rows: rows)
        }
    }

    /// 首页搜索（DP2 ④）：在名字、收什么、简称里找，按分类分组；组里先装着的、再删掉的内置、再没下的。
    static func search(_ query: String, in entries: [HotDictEntry]) -> [SectionGroup] {
        guard !GameDictLayout.normalized(query).isEmpty else { return [] }
        let hits = entries.filter { entry in
            GameDictLayout.matches(query, name: entry.name, aliases: entry.aliases + (entry.summary.map { [$0] } ?? []))
        }
        return DictSection.allCases.compactMap { section in
            let rows = hits.filter { $0.section == section }
            guard !rows.isEmpty else { return nil }
            let sorted = rows.enumerated().sorted { ($0.element.state.rawValue, $0.offset) < ($1.element.state.rawValue, $1.offset) }.map(\.element)
            return SectionGroup(section: section, rows: sorted)
        }
    }

    /// 名字里搜到的那几个字（标紫色）。不分大小写、全半角；只在简称、收什么里搜到的不标。
    static func highlight(_ query: String, in name: String) -> Range<String.Index>? {
        let query = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return nil }
        return name.range(of: query, options: [.caseInsensitive, .widthInsensitive])
    }
}

/// 游戏词库页的分类，顺序就是「全部」里各组的顺序。
enum GamePlatform: String, CaseIterable, Hashable {
    case hot, general, mobile, pc, steam, console, retro

    var title: String {
        switch self {
        case .hot: return L("热门", "Popular", "人気")
        case .general: return L("通用", "General", "共通")
        case .mobile: return L("手机", "Mobile", "スマホ")
        case .pc: return L("电脑", "PC", "PC")
        case .steam: return "Steam"
        case .console: return L("主机", "Console", "家庭用ゲーム機")
        case .retro: return L("小游戏和怀旧", "Casual & Classic", "カジュアル・レトロ")
        }
    }

    /// 热门、通用整组都露；平台组超过 4 个只露前 3 个。
    var alwaysExpanded: Bool { self == .hot || self == .general }
}

/// 游戏词库页的一项：内置的、下好的、没下的、删掉的内置。
struct GameDictEntry: Equatable, Identifiable {
    enum State: Int, Equatable {
        /// 装着（内置或下好的）：开关、›、左滑删除。
        case installed
        /// 删掉的内置：「恢复」，排在没装的最前面。
        case removed
        /// 没下：「下载」。
        case available
    }

    let id: String
    let name: String
    let platform: GamePlatform
    var aliases: [String] = []
    let state: State
    /// 热度顺序（越小越靠前），照 01 游戏清单的顺序。
    let heat: Int
}

enum GameDictLayout {
    /// 平台组折叠时露几个。
    static let foldedCount = 3

    struct Group: Equatable {
        let platform: GamePlatform
        /// 要显示的行（折叠时只有前 3 个）。
        let rows: [GameDictEntry]
        /// 这一类一共几个。
        let total: Int
        let installed: Int
        /// 有没有折起来（最后加一行「全部 N 个 ›」）。
        var folded: Bool { rows.count < total }
    }

    /// 先装着的，再删掉的内置，再没下的；同一种按热度。
    static func sorted(_ entries: [GameDictEntry]) -> [GameDictEntry] {
        entries.sorted { ($0.state.rawValue, $0.heat) < ($1.state.rawValue, $1.heat) }
    }

    /// only 为 nil 是「全部」：七组按顺序，空组不显示，平台组超过 4 个只露前 3 个。
    /// 选了一类：只有那一组，全部列出。
    static func groups(_ entries: [GameDictEntry], only: GamePlatform? = nil) -> [Group] {
        let platforms = only.map { [$0] } ?? GamePlatform.allCases
        return platforms.compactMap { platform in
            let rows = sorted(entries.filter { $0.platform == platform })
            guard !rows.isEmpty else { return nil }
            let fold = only == nil && !platform.alwaysExpanded && rows.count > foldedCount + 1
            return Group(platform: platform, rows: fold ? Array(rows.prefix(foldedCount)) : rows,
                         total: rows.count, installed: rows.filter { $0.state == .installed }.count)
        }
    }

    /// 每一类几个（分类那一排的数字）。
    static func counts(_ entries: [GameDictEntry]) -> [GamePlatform: Int] {
        Dictionary(grouping: entries, by: \.platform).mapValues(\.count)
    }

    /// 搜索用：不分大小写，去掉空格和「：」「·」这些分隔号（搜「三国志战略版」「cs 2」也能找到）。
    static func normalized(_ text: String) -> String {
        let separators = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "：:·・-—_"))
        return String(String.UnicodeScalarView(text.lowercased().unicodeScalars.filter { !separators.contains($0) }))
    }

    /// 名字或简称里包含搜的字就算。
    static func matches(_ query: String, name: String, aliases: [String] = []) -> Bool {
        let query = normalized(query)
        guard !query.isEmpty else { return false }
        return ([name] + aliases).contains { normalized($0).contains(query) }
    }

    /// 有词库的搜索结果：所有分类里找，先装着的、再按热度。
    static func search(_ query: String, in entries: [GameDictEntry]) -> [GameDictEntry] {
        sorted(entries.filter { matches(query, name: $0.name, aliases: $0.aliases) })
    }
}

enum DictGroupText {
    /// 组头灰字：「已装 3 个，约 4.5 万词」，一个没装写「还没装」。只算开着的。
    static func sectionSummary(installed: Int, enabled: Int, enabledEntries: Int) -> String {
        guard installed > 0 else { return L("还没装", "None installed", "未インストール") }
        return L("已装 \(enabled) 个，约 ", "\(enabled) installed, about ", "\(enabled) 個インストール済み、約 ") + wordsText(enabledEntries)
    }

    /// 首页二级页那一行的「已装 3 个」；一个没装写「还没装」（和组头一样）。
    static func installedCount(_ count: Int) -> String {
        count == 0 ? L("还没装", "None installed", "未インストール") : L("已装 \(count) 个", "\(count) installed", "\(count) 個インストール済み")
    }

    /// 游戏词库页平台组的组头：「12 个 · 已装 2 个」；主机前面加「任天堂、PlayStation · 」；通用写「不分平台」。
    static func platformSummary(_ platform: GamePlatform, total: Int, installed: Int) -> String {
        if platform == .general { return L("不分平台", "Any platform", "プラットフォーム共通") }
        var text = L("\(total) 个", "\(total)", "\(total) 個")
        if platform == .console { text = L("任天堂、PlayStation · ", "Nintendo, PlayStation · ", "任天堂、PlayStation · ") + text }
        if installed > 0 { text += L(" · 已装 \(installed) 个", " · \(installed) installed", " · \(installed) 個インストール済み") }
        return text
    }

    /// 首页游戏那一行的第三行：「王者荣耀、和平精英、原神、英雄联盟等」。
    static func sampleNames(_ names: [String], limit: Int = 4) -> String {
        let shown = names.prefix(limit).joined(separator: L("、", ", ", "、"))
        return names.count > limit ? shown + L("等", " and more", "など") : shown
    }

    /// 首页分类方块下面那行：「10 个 · 已装 3」，一个没装写「10 个 · 还没装」（DP1 ①）。
    static func tileSummary(total: Int, installed: Int) -> String {
        let count = L("\(total) 个", "\(total)", "\(total) 個")
        guard installed > 0 else { return count + L(" · 还没装", " · none installed", " · 未インストール") }
        return count + L(" · 已装 \(installed)", " · \(installed) installed", " · \(installed) 個インストール済み")
    }

    /// 「已装」方块前半句（绿字）：「开着 11 个」。
    static func enabledCount(_ count: Int) -> String {
        L("开着 \(count) 个", "\(count) on", "\(count) 個オン")
    }

    /// 分类页里同系列那组的组头灰字：「7 类 · 已装 2 个」，一个没装写「7 类 · 还没装」（DP2 ③）。
    static func familySummary(total: Int, installed: Int) -> String {
        L("\(total) 类", "\(total) categories", "\(total) 分類") + " · " + installedCount(installed)
    }

    /// 已装页、搜索结果的组头灰字：「3 个」。
    static func count(_ count: Int) -> String {
        L("\(count) 个", "\(count)", "\(count) 個")
    }

    /// 工业品二级页里的名字去掉「工业品·」前缀：「工业品·电力电气」→「电力电气」。
    static func stripFamilyPrefix(_ name: String) -> String {
        guard let range = name.range(of: "·") ?? name.range(of: "・") else { return name }
        let rest = name[range.upperBound...].trimmingCharacters(in: .whitespaces)
        return rest.isEmpty ? name : rest
    }

    /// 「8,500 词」「4.5 万词」（万后面不再空格）/「45k words」。ExtDictStore 也用这个。
    static func wordsText(_ count: Int) -> String {
        let number = countText(count)
        return number + (number.hasSuffix("万") ? L("词", " words", "語") : L(" 词", " words", " 語"))
    }

    /// 「8,500」「4.5 万」/「8,500」「45k」。
    static func countText(_ count: Int) -> String {
        let rounded = count >= 1000 ? (count + 50) / 100 * 100 : count
        if count >= 10_000 {
            let tenThousands = Double(rounded) / 10_000
            let zh = (tenThousands >= 10 ? String(Int(tenThousands.rounded())) : String(format: "%.1f", tenThousands)).replacingOccurrences(of: ".0", with: "") + " 万"
            let thousands = Double(rounded) / 1000
            let en = (thousands >= 100 ? String(Int(thousands.rounded())) : String(format: "%.1f", thousands)).replacingOccurrences(of: ".0", with: "") + "k"
            return L(zh, en, zh)
        }
        return rounded.formatted()
    }
}

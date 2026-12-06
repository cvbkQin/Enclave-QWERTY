import Foundation

// T109：热门词库页按分类分组（design/dict-groups/说明.md）。
// 首页四组：常用、明星和热梗、游戏、行业词库；游戏、工业品收进二级页。游戏词库页按平台分组、能搜索。
// 这里只放不碰界面和存储的逻辑（排序、折叠、搜索、组头文字），测试能测。

/// 热门词库页的四组。清单里的 group 没写或不认识的算常用。
enum DictSection: String, CaseIterable, Hashable {
    case common, pop, game, industry

    init(catalogValue: String?) {
        self = catalogValue.flatMap(Self.init(rawValue:)) ?? .common
    }

    var title: String {
        switch self {
        case .common: return L("常用", "Common", "よく使う辞書")
        case .pop: return L("明星和热梗", "Celebrities & Trends", "有名人・流行")
        case .game: return L("游戏", "Games", "ゲーム")
        case .industry: return L("行业词库", "Industry", "業界の辞書")
        }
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

import Combine
import CryptoKit
import Foundation
import StoreKit
import SwiftUI

/// 扩展词库（B6）：内置、从在线词库下载、从文件导入三种。
/// 词库页只放概况，内置和下载的在「热门词库」页管，导入的在「导入的词库」页管（第 49 条）。
/// 内置的随 App 带（Configs/ExtDicts），下载和导入的放 App Group 的 Rime/ext_dicts/。
/// 部署时把打开的词库拷进共享副本、加进 import_tables（见 RimeDeployer）；装、删、开关都重新部署。
enum ExtDict {
    enum Kind: String, Codable {
        case builtin, downloaded, imported

        /// 在哪一页管：内置、下载的在「热门词库」，导入的在「导入的词库」。
        var group: Group { self == .imported ? .imported : .hot }
    }

    /// 词库页下面的两行，各进一个子页。
    enum Group: Hashable {
        case hot, imported
    }

    /// 来源和许可：决定署名文字。
    enum License: String, Codable {
        /// 飞地自己整理的游戏、流行语。
        case own
        /// THUOCL 清华大学开放中文词库，MIT。
        case thuocl
        /// 维基百科词条整理（fcitx5-pinyin-zhwiki），CC BY-SA 4.0。
        case wiki
        /// Wikidata 的中文标签和别名，CC0 1.0（T106：景点机场地标、名人）。
        case wikidata
        /// OpenStreetMap 的名称，ODbL 1.0（T106：海外餐厅；按 05 单独一个词库、单列署名）。
        case osm
        /// 政府公开目录里的名称（T108：工业品、药品与器械、化学品；05 意见第 1 节）。不写「官方」「权威」「国家标准」。
        case gov
    }

    /// 下载和导入的词库记在这里；内置的只记关掉和删掉了哪些（升级 App 后保持原状，新加的内置默认打开）。
    struct Installed: Codable, Identifiable, Equatable {
        var id: String
        var kind: Kind
        var name: String
        var entries: Int
        var size: Int64
        /// 在线词库的版本日期（yyyy-MM-dd）；导入的写导入时间。
        var version: String
        var license: License?
        /// 导入时的原文件名。
        var fileName: String?
        var addedAt: Date
        /// 下载时清单里的 sha256（第 99 条起记，判断有没有更新看它变没变；更早下的没有，按 version 比）。
        var sha256: String?
    }

    /// 随 App 带的词库。词条数和版本读 builtin.json（scripts/build-ext-dicts.py 生成）。
    struct Builtin: Identifiable {
        let id: String
        let name: String
        let category: String
        let blurb: String
        let license: License
        /// 热门词库页里放哪一组（T109）。游戏的收进「游戏词库」二级页的「热门」。
        var section: DictSection = .common
        /// 游戏词库页「热门」里第二行先写的平台（「手机、电脑 · 约 5,100 词」）。
        var platforms: [GamePlatform] = []
        /// 搜索用的简称。
        var aliases: [String] = []
    }

    static var builtins: [Builtin] {
        let game = L("游戏", "Game", "ゲーム")
        let gameBlurb = L("英雄、角色、装备、技能名。随 App 带着，也会跟着服务器更新，不用单独下载。", "Heroes, characters, items and skills. Comes with the app and also updates from the server; no separate download.", "ヒーロー、キャラクター、装備、スキル名。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。")
        return [
            Builtin(id: "lol", name: L("英雄联盟", "League of Legends", "リーグ・オブ・レジェンド"), category: game, blurb: gameBlurb, license: .own, section: .game, platforms: [.pc], aliases: ["LOL", "英雄联盟手游"]),
            Builtin(id: "wzry", name: L("王者荣耀", "Honor of Kings", "王者栄耀"), category: game, blurb: gameBlurb, license: .own, section: .game, platforms: [.mobile], aliases: ["王者"]),
            Builtin(id: "genshin", name: L("原神", "Genshin Impact", "原神"), category: game, blurb: gameBlurb, license: .own, section: .game, platforms: [.mobile, .pc], aliases: ["Genshin"]),
            Builtin(id: "dota2", name: "Dota 2", category: game, blurb: gameBlurb, license: .own, section: .game, platforms: [.steam], aliases: ["Dota", "刀塔", "DOTA2"]),
            Builtin(id: "hpjy", name: L("和平精英", "Peacekeeper Elite", "和平精英"), category: game, blurb: gameBlurb, license: .own, section: .game, platforms: [.mobile], aliases: ["吃鸡", "和平"]),
            Builtin(id: "meme", name: L("网络流行语", "Internet slang", "ネット流行語"), category: "",
                    blurb: L("近年的网络流行语。随 App 带着，也会跟着服务器更新，不用单独下载。", "Recent internet slang. Comes with the app and also updates from the server; no separate download.", "最近のネット流行語。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。"), license: .own, section: .pop),
            Builtin(id: "chengyu", name: L("成语", "Idioms", "成語"), category: "THUOCL",
                    blurb: L("常用成语。随 App 带着，也会跟着服务器更新，不用单独下载。", "Common four-character idioms. Comes with the app and also updates from the server; no separate download.", "よく使う成語。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。"), license: .thuocl),
            Builtin(id: "diming", name: L("地名", "Place names", "地名"), category: "THUOCL",
                    blurb: L("省市区县、乡镇、景点。随 App 带着，也会跟着服务器更新，不用单独下载。", "Provinces, cities, counties, towns and sights. Comes with the app and also updates from the server; no separate download.", "省・市・県、町村、観光地。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。"), license: .thuocl),
            Builtin(id: "it", name: "IT", category: "THUOCL",
                    blurb: L("互联网、软件、硬件术语。随 App 带着，也会跟着服务器更新，不用单独下载。", "Internet, software and hardware terms. Comes with the app and also updates from the server; no separate download.", "インターネット、ソフトウェア、ハードウェアの用語。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。"), license: .thuocl, section: .industry),
            Builtin(id: "caijing", name: L("财经", "Finance", "財経"), category: "THUOCL",
                    blurb: L("金融、经济、公司术语。随 App 带着，也会跟着服务器更新，不用单独下载。", "Finance, economics and business terms. Comes with the app and also updates from the server; no separate download.", "金融、経済、企業の用語。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。"), license: .thuocl, section: .industry),
            // T106：生成词库文件（scripts/fetch-wikidata-names.py → build-ext-dicts.py）之前 builtin.json 里没有它，不显示。
            Builtin(id: "lvyou", name: L("景点、机场、地标", "Places & airports", "観光地・空港・ランドマーク"), category: "Wikidata",
                    blurb: L("世界各地的热门景点、机场、地标、购物中心和有名的餐厅，比如樟宜机场、圣家堂。随 App 带着，也会跟着服务器更新，不用单独下载。", "Popular sights, airports, landmarks, malls and well-known restaurants around the world, such as Changi Airport. Comes with the app and also updates from the server; no separate download.", "世界の人気観光地、空港、ランドマーク、ショッピングモール、有名レストラン（チャンギ空港など）。アプリに付属し、サーバーからも更新されます。別途ダウンロードは不要です。"), license: .wikidata),
        ]
    }

    struct BuiltinManifest: Decodable {
        struct Item: Decodable {
            let id: String
            let entries: Int
            let version: String
            let size: Int64
            /// 第 99 条起 build-ext-dicts.py 写进来；和服务器 builtinUpdates 里的比，看服务器那份是不是新的。
            let sha256: String?
        }
        let dicts: [Item]
    }

    static let builtinFolder = Bundle.main.url(forResource: "ExtDicts", withExtension: nil)

    static let builtinManifest: [String: BuiltinManifest.Item] = {
        guard let url = builtinFolder?.appendingPathComponent("builtin.json"),
              let data = try? Data(contentsOf: url),
              let manifest = try? JSONDecoder().decode(BuiltinManifest.self, from: data) else { return [:] }
        return Dictionary(manifest.dicts.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
    }()

    /// 内置词库现在用的那一份：服务器下的（builtinUpdates）比 App 自带的新就用服务器的，不然用自带的（用户 11-26 定内置也跟着服务器更新）。
    struct BuiltinCopy {
        var entries: Int
        var version: String
        var sha256: String?
        var url: URL
        var fromServer: Bool
    }

    static func builtinCopy(_ id: String) -> BuiltinCopy? {
        let bundled = builtinManifest[id]
        if let server = builtinServer[id], let url = builtinServerURL(id: id),
           DictUpdatePolicy.usesServerCopy(serverVersion: server.version, bundledVersion: bundled?.version),
           FileManager.default.fileExists(atPath: url.path) {
            return BuiltinCopy(entries: server.entries, version: server.version, sha256: server.sha256, url: url, fromServer: true)
        }
        guard let bundled, let url = fileURL(id: id, kind: .builtin) else { return nil }
        return BuiltinCopy(entries: bundled.entries, version: bundled.version, sha256: bundled.sha256, url: url, fromServer: false)
    }

    /// 有文件的内置词库（builtin.json 里有的才算）。
    static var availableBuiltins: [Builtin] {
        builtins.filter { builtinManifest[$0.id] != nil }
    }

    // MARK: - 存储（App Group defaults，部署时也要读）

    private static let installedKey = "extDicts.installed"
    private static let offKey = "extDicts.off"
    private static let removedKey = "extDicts.removedBuiltins"
    private static let builtinServerKey = "extDicts.builtinServer"

    static var installed: [Installed] {
        get {
            guard let data = SharedStorage.defaults.data(forKey: installedKey) else { return [] }
            return (try? JSONDecoder().decode([Installed].self, from: data)) ?? []
        }
        set { SharedStorage.defaults.set(try? JSONEncoder().encode(newValue), forKey: installedKey) }
    }

    static var off: Set<String> {
        get { Set(SharedStorage.defaults.stringArray(forKey: offKey) ?? []) }
        set { SharedStorage.defaults.set(newValue.sorted(), forKey: offKey) }
    }

    static var removedBuiltins: Set<String> {
        get { Set(SharedStorage.defaults.stringArray(forKey: removedKey) ?? []) }
        set { SharedStorage.defaults.set(newValue.sorted(), forKey: removedKey) }
    }

    /// 从服务器下的内置词库新版（id → 记录，kind 是 builtin）。文件在 ext_dicts/builtin/。
    static var builtinServer: [String: Installed] {
        get {
            guard let data = SharedStorage.defaults.data(forKey: builtinServerKey) else { return [:] }
            return (try? JSONDecoder().decode([String: Installed].self, from: data)) ?? [:]
        }
        set { SharedStorage.defaults.set(try? JSONEncoder().encode(newValue), forKey: builtinServerKey) }
    }

    static func builtinServerURL(id: String) -> URL? {
        folder?.appendingPathComponent("builtin", isDirectory: true).appendingPathComponent("ext_\(id).dict.yaml")
    }

    /// 下载、导入的词库文件夹：Rime/ext_dicts/（共享副本每次部署整份替换，所以不放 shared 里）。
    static var folder: URL? {
        RimeStore.paths?.shared.deletingLastPathComponent().appendingPathComponent("ext_dicts", isDirectory: true)
    }

    static func fileURL(id: String, kind: Kind) -> URL? {
        let name = "ext_\(id).dict.yaml"
        return kind == .builtin ? builtinFolder?.appendingPathComponent(name) : folder?.appendingPathComponent(name)
    }

    /// 部署时要接进去的词库：打开着、文件在的。
    static var active: [(id: String, version: String, url: URL)] {
        let off = off
        let removed = removedBuiltins
        var list: [(String, String, URL)] = []
        for item in installed where !off.contains(item.id) {
            if let url = fileURL(id: item.id, kind: item.kind), FileManager.default.fileExists(atPath: url.path) {
                list.append((item.id, item.version + "@" + String(Int(item.addedAt.timeIntervalSince1970)), url))
            }
        }
        for builtin in availableBuiltins where !off.contains(builtin.id) && !removed.contains(builtin.id) {
            if let copy = builtinCopy(builtin.id) {
                list.append((builtin.id, copy.version, copy.url))
            }
        }
        return list
    }

    /// 写进已部署版本号的后缀：装、删、开关、内置词库随 App 更新，都会变，触发重新部署。
    static func versionTag(_ active: [(id: String, version: String, url: URL)]) -> String {
        active.isEmpty ? "" : "+ext:" + active.map { "\($0.id)@\($0.version)" }.sorted().joined(separator: ",")
    }

    /// 打开着的扩展词库一共多少词（首页「扩展 N」、组标题用）。
    static var activeCount: Int {
        let off = off
        let removed = removedBuiltins
        return installed.filter { !off.contains($0.id) }.count
            + availableBuiltins.filter { !off.contains($0.id) && !removed.contains($0.id) }.count
    }
}

// MARK: - 在线词库清单

/// 词库线路（DictLine）上的 catalog.json：名称、内容、词条数、大小、许可、版本、sha256、下载地址。
/// 「自动更新词库」开着时打开热门词库页拉一次、约 7 天自动拉一次（DictAutoUpdate）；关着时只在「检查更新」、下载整句模型（中国大陆线路）时拉。拉不到用上次的，第一次用 App 里带的这份。
/// schema 2（第 99 条）加了 updated、grammar（整句模型的版本和两条线路的地址）、builtinUpdates（内置词库的新版）；
/// builtinUpdates 不能放进 dicts，不然老版本 App 会把内置词库当成「可以下载」的显示。
struct ExtDictCatalog: Codable, Equatable {
    struct Text: Codable, Equatable {
        var zh: String
        var en: String?
        var ja: String?
        var value: String { L(zh, en ?? zh, ja ?? zh) }
    }

    struct Item: Codable, Identifiable, Equatable, ExtDictCatalogFile {
        var id: String
        var name: Text
        var summary: Text?
        var license: ExtDict.License
        var entries: Int
        var size: Int64
        var version: String
        var sha256: String?
        /// 空着表示拿不到下载地址：显示「暂时无法下载」，不能下载。
        var url: String?
        /// 热门词库页的分组（T109）：common、pop、game、industry，没写算常用。
        var group: String? = nil
        /// 收进二级页的（game、gongye）：同一个 family 在首页合成一行。
        var family: String? = nil
        /// 游戏词库页的分类：hot、general、mobile、pc、steam、console、retro。
        var platform: String? = nil
        /// 搜索用的简称和合进来的游戏名（LOL、梦幻西游手游）。
        var aliases: [String]? = nil
        /// 热门里的游戏在哪些平台上玩（第二行先写「手机、电脑」）。
        var platforms: [String]? = nil

        /// 服务器上还是 T109 以前的清单（没有 group、family）时按 id 和许可猜，不至于全挤在「常用」里：
        /// 工业品收进工业品页；医学、法律、药品与器械、化学品放行业；名人、网红打卡放明星和热梗；其余自己整理的是游戏（放「通用」）。
        private var isLegacy: Bool { group == nil && family == nil }

        var section: DictSection {
            guard isLegacy else { return DictSection(catalogValue: group) }
            if familyID == "gongye" || ["medical", "law", "yaoxie", "huaxue"].contains(id) { return .industry }
            if ["renwu", "daka"].contains(id) { return .pop }
            return familyID == "game" ? .game : .common
        }

        /// 收进哪个二级页（game、gongye），没有是 nil。
        var familyID: String? {
            guard isLegacy else { return family }
            if id.hasPrefix("gongye_") { return "gongye" }
            return license == .own && id != "daka" ? "game" : nil
        }

        /// 大陆界面「百科词库」，其他地区「维基百科词库」（05 许可结论）。
        var displayName: String {
            guard license == .wiki else { return name.value }
            return Storefront.isMainlandChina ? L("百科词库", "Encyclopedia", "百科辞書") : L("维基百科词库", "Wikipedia", "ウィキペディア辞書")
        }
    }

    /// 内置词库的服务器新版：只有文件信息，名字、许可用 App 里的。
    struct BuiltinUpdate: Codable, Equatable, Identifiable, ExtDictCatalogFile {
        var id: String
        var entries: Int
        var size: Int64
        var version: String
        var sha256: String?
        var url: String?
    }

    /// 二级页（游戏词库、工业品）的名字和页底那句灰字（T109）。
    struct Family: Codable, Equatable {
        var name: Text
        var note: Text?
    }

    /// 只收了游戏名、没有单独词库的游戏：游戏词库页搜索第二组。
    struct GameTitle: Codable, Equatable {
        var name: String
        var platform: String
    }

    /// 整句模型：版本、大小、sha256，两条线路的地址（键是 GrammarLine.catalogKey）。
    struct Grammar: Codable, Equatable {
        var version: String
        var size: Int64?
        var sha256: String?
        var urls: [String: String]?
    }

    var dicts: [Item]
    var schema: Int? = nil
    /// 生成清单的时间（ISO 8601），publish-dicts.sh 发完拿它核对。
    var updated: String? = nil
    var grammar: Grammar? = nil
    var builtinUpdates: [BuiltinUpdate]? = nil
    var families: [String: Family]? = nil
    var gameTitles: [GameTitle]? = nil

    /// 一条线路上清单所在的目录，两边的文件和目录结构一样。
    static func baseURL(_ line: DictLine) -> URL {
        #if DEBUG
        // 模拟器里用本机的服务器测下载：-extDictBase http://localhost:8765/ -extDictGitHubBase http://localhost:8766/
        let key = line == .cn ? "extDictBase" : "extDictGitHubBase"
        if let value = UserDefaults.standard.string(forKey: key), let url = URL(string: value) { return url }
        #endif
        switch line {
        case .cn: return URL(string: "https://enclavekb.cn/dicts/")!
        case .github: return URL(string: "https://raw.githubusercontent.com/cvbkQin/Enclave-QWERTY/dict-release/dicts/")!
        }
    }

    /// 手上这份清单是从哪条线路拿的，词库从同一条下。以前的版本只有飞地服务器，没记过就是它。
    static var line: DictLine {
        DictLine.source(recorded: UserDefaults.standard.string(forKey: lineKey))
    }

    /// 拉清单先试哪条、再试哪条：上次成功的在前，没有就按 App Store 地区。
    static func lineOrder(byUser: Bool) -> [DictLine] {
        DictLine.order(remembered: UserDefaults.standard.string(forKey: rememberedKey).flatMap(DictLine.init(rawValue:)),
                       mainland: Storefront.isMainlandChina, byUser: byUser)
    }

    /// 这条线路成功了，下次先用它。
    static func remember(_ line: DictLine) {
        UserDefaults.standard.set(DictLine.remembering(line, mainland: Storefront.isMainlandChina)?.rawValue, forKey: rememberedKey)
    }

    /// App 里带的清单（服务器拉不到时用）。百科词库等敏感词过滤、上传后在服务器清单里补上地址。
    static let fallback = ExtDictCatalog(dicts: [
        Item(id: "baike", name: Text(zh: "百科词库", en: "Wikipedia", ja: "ウィキペディア辞書"),
             summary: Text(zh: "人名、地名、作品、游戏角色", en: "People, places, works and game characters", ja: "人名、地名、作品、ゲームキャラクター"),
             license: .wiki, entries: 200_000, size: 5_467_811, version: "", sha256: nil, url: nil),
        Item(id: "medical", name: Text(zh: "医学", en: "Medicine", ja: "医学"), summary: nil, license: .thuocl,
             entries: 18_749, size: 621_167, version: "2026-10-31", sha256: nil, url: "ext_medical.dict.yaml", group: "industry"),
        Item(id: "law", name: Text(zh: "法律", en: "Law", ja: "法律"), summary: nil, license: .thuocl,
             entries: 9_896, size: 586_974, version: "2026-10-31", sha256: nil, url: "ext_law.dict.yaml", group: "industry"),
        Item(id: "poem", name: Text(zh: "诗词", en: "Poetry", ja: "詩詞"), summary: nil, license: .thuocl,
             entries: 13_703, size: 633_781, version: "2026-10-31", sha256: nil, url: "ext_poem.dict.yaml"),
        Item(id: "lishimingren", name: Text(zh: "历史名人", en: "Historical figures", ja: "歴史上の人物"), summary: nil, license: .thuocl,
             entries: 13_654, size: 305_860, version: "2026-10-31", sha256: nil, url: "ext_lishimingren.dict.yaml"),
    ])

    private static let cacheKey = "extDicts.catalog"
    private static let etagKey = "extDicts.catalogETag"
    private static let lineKey = "extDicts.catalogLine"
    private static let rememberedKey = "extDicts.line"

    static var cached: ExtDictCatalog {
        guard let data = UserDefaults.standard.data(forKey: cacheKey),
              let catalog = try? JSONDecoder().decode(ExtDictCatalog.self, from: data) else { return fallback }
        return catalog
    }

    /// 按顺序从各条线路拉清单，拉到就停，都拉不到返回 nil。没同意隐私政策、被取消了就不连，也不换线路。
    /// 存下来的规则见 load(_:timeout:)；返回的是那条线路上的清单，不一定比手上的新。
    @MainActor
    static func fetch(from lines: [DictLine]) async -> (line: DictLine, value: ExtDictCatalog)? {
        await DictLine.firstSuccess(lines, mayGoOn: { PrivacyConsent.isAgreed && !Task.isCancelled }) { line, hasOther in
            await load(line, timeout: hasOther ? DictLine.stallTimeout : 10).map { .success($0) } ?? .tryOther
        }
    }

    /// 从一条线路拉清单。手上这份就是从它拿的话带上次的 ETag（If-None-Match），没变时服务器只回 304，用缓存的那份。拉不到返回 nil。
    /// 另一条线路的清单比手上的旧时不存（DictUpdatePolicy.acceptsCatalog）。
    static func load(_ line: DictLine, timeout: TimeInterval) async -> ExtDictCatalog? {
        let defaults = UserDefaults.standard
        let hasCache = defaults.data(forKey: cacheKey) != nil
        let etag = hasCache && line == Self.line ? defaults.string(forKey: etagKey) : nil
        guard let (data, http) = await request(line, timeout: timeout, etag: etag) else { return nil }
        if http.statusCode == 304 { return cached }
        guard http.statusCode == 200, let catalog = try? JSONDecoder().decode(ExtDictCatalog.self, from: data) else { return nil }
        if hasCache, !DictUpdatePolicy.acceptsCatalog(sameLine: line == Self.line, updated: catalog.updated, current: cached.updated) {
            return catalog
        }
        // 少了整句模型那一段的清单：留着手上的，整句模型的地址、校验值不丢。
        let kept = catalog.grammar == nil ? defaults.data(forKey: cacheKey).flatMap { takingGrammar(from: $0, into: data) } : nil
        defaults.set(kept ?? data, forKey: cacheKey)
        defaults.set(http.value(forHTTPHeaderField: "ETag"), forKey: etagKey)
        defaults.set(line.rawValue, forKey: lineKey)
        return catalog
    }

    /// 下载「中国大陆」线路的整句模型之前，从飞地服务器拿它的地址、校验值。热门词库也在用飞地服务器时就是平常那样拉一次清单；
    /// 在用 GitHub 时只取整句模型那一段，词库的清单和线路都不动。拉不到返回 false。
    static func loadGrammar() async -> Bool {
        if DictLine.grammarListServesDicts(source: line, order: lineOrder(byUser: true)) { return await load(.cn, timeout: 10) != nil }
        guard let (data, http) = await request(.cn, timeout: 10, etag: nil), http.statusCode == 200 else { return false }
        // 还没拉过词库清单的，放进 App 自带的那份。
        guard let current = UserDefaults.standard.data(forKey: cacheKey) ?? (try? JSONEncoder().encode(fallback)),
              let merged = takingGrammar(from: data, into: current) else { return false }
        UserDefaults.standard.set(merged, forKey: cacheKey)
        return true
    }

    /// 把 source 里整句模型那一段放进 target，别的一字不改（重新编码会丢掉这版 App 不认识的条目）。source 里没有时返回 nil。
    private static func takingGrammar(from source: Data, into target: Data) -> Data? {
        guard let grammar = (try? JSONSerialization.jsonObject(with: source) as? [String: Any])?["grammar"],
              var object = try? JSONSerialization.jsonObject(with: target) as? [String: Any] else { return nil }
        object["grammar"] = grammar
        return try? JSONSerialization.data(withJSONObject: object)
    }

    /// 请求里只有地址和 URLSession 默认的头，不带设备、用户编号（05 合规条件 4）。
    private static func request(_ line: DictLine, timeout: TimeInterval, etag: String?) async -> (Data, HTTPURLResponse)? {
        var request = URLRequest(url: baseURL(line).appendingPathComponent("catalog.json"))
        request.timeoutInterval = timeout
        request.cachePolicy = .reloadIgnoringLocalCacheData
        if let etag { request.setValue(etag, forHTTPHeaderField: "If-None-Match") }
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let http = response as? HTTPURLResponse else { return nil }
        return (data, http)
    }

    /// 相对地址按清单所在目录解析。
    static func downloadURL(_ item: Item) -> URL? {
        resolve(item.url)
    }

    static func resolve(_ url: String?, line: DictLine = ExtDictCatalog.line) -> URL? {
        guard let url, !url.isEmpty else { return nil }
        return URL(string: url, relativeTo: baseURL(line))?.absoluteURL
    }
}

/// 清单里能下载的一份文件：在线词库（Item），或者内置词库的新版（BuiltinUpdate）。
protocol ExtDictCatalogFile {
    var id: String { get }
    var version: String { get }
    var sha256: String? { get }
    var url: String? { get }
}

extension ExtDictCatalog {
    /// 清单里有这版 App 不认识的条目（比如以后加的新许可）时只跳过那一条，别的词库照常显示（T106 起）。
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        dicts = try container.decode([Lossy<Item>].self, forKey: .dicts).compactMap(\.value)
        schema = try container.decodeIfPresent(Int.self, forKey: .schema)
        updated = try container.decodeIfPresent(String.self, forKey: .updated)
        grammar = try? container.decodeIfPresent(Grammar.self, forKey: .grammar)
        builtinUpdates = try container.decodeIfPresent([Lossy<BuiltinUpdate>].self, forKey: .builtinUpdates)?.compactMap(\.value)
        // T109 起的分组信息：坏了也不影响词库列表，只是不分组。
        families = try? container.decodeIfPresent([String: Family].self, forKey: .families)
        gameTitles = (try? container.decodeIfPresent([Lossy<GameTitle>].self, forKey: .gameTitles))?.compactMap(\.value)
    }

    private struct Lossy<Value: Decodable>: Decodable {
        let value: Value?
        init(from decoder: Decoder) throws { value = try? Value(from: decoder) }
    }
}

// MARK: - 管理：开关、删除、恢复、下载、导入

@MainActor
final class ExtDictStore: NSObject, ObservableObject {
    static let shared = ExtDictStore()

    /// 热门词库、导入的词库页里的一行。
    struct Row: Identifiable, Equatable {
        var id: String
        var kind: ExtDict.Kind
        var name: String
        var subtitle: String
        var entries: Int
        var enabled: Bool
        var hasUpdate: Bool
    }

    @Published private(set) var installed = ExtDict.installed
    @Published private(set) var off = ExtDict.off
    @Published private(set) var removedBuiltins = ExtDict.removedBuiltins
    /// 内置词库现在用的那一份（服务器下的或 App 自带的），换了服务器版本后刷新。
    @Published private(set) var builtinCopies = ExtDictStore.loadBuiltinCopies()
    @Published private(set) var catalog = ExtDictCatalog.cached
    /// 正在下载的：id → (已下, 总共) 字节。
    @Published private(set) var downloads: [String: (received: Int64, expected: Int64)] = [:]
    @Published var downloadError: String?
    /// 导入：文件选择器开着、等确认的、没认出来的文件名。
    @Published var picking = false
    @Published var draft: ImportDraft?
    @Published var failedFile: String?
    /// 这次部署是哪一页的改动引起的：词库页对应那一行副标题写「部署中…」。部署完清空。
    @Published private(set) var deployGroups: Set<ExtDict.Group> = []

    /// 正在下的一个词库。清单和文件从同一条线路拿：item 是 line 那边清单里的，中途清单刷新了也照它校验、记版本。
    private struct Download {
        var item: ExtDictCatalog.Item
        var line: DictLine
        /// 还没试过的线路。
        var others: [DictLine]
        var task: URLSessionDownloadTask?
        /// 换线路时先拉那边的清单。
        var switching: Task<Void, Never>?
        /// 第一条线路上的错：两边都没下成时报它。
        var error: String?
    }

    private var active: [String: Download] = [:]
    private var deployTask: Task<Void, Never>?
    private lazy var session = URLSession(configuration: .default, delegate: self, delegateQueue: .main)
    private var deployWatch: AnyCancellable?

    override init() {
        super.init()
        // 部署完（部署途中又改了的话，等接着的那次也完）才清空。state 只在主线程改，这里同步收到。
        deployWatch = RimeDeployer.shared.$state.sink { [weak self] state in
            MainActor.assumeIsolated {
                guard let self, state != .deploying, self.deployTask == nil else { return }
                if state == .done, RimeDeployer.shared.needsDeploy { return }
                self.deployGroups = []
                // 下载完原地等部署的那几行：部署完再挪到「已装」的位置，带移动动画（用户 12-06）。
                if !self.settling.isEmpty {
                    withAnimation(.easeInOut(duration: 0.45)) { self.settling = [] }
                }
            }
        }
    }

    // MARK: 列表

    /// 下载、导入的在前（新加的在最上），内置的在后（固定顺序）。
    var rows: [Row] {
        let added = installed.sorted { $0.addedAt > $1.addedAt }.map { item -> Row in
            let detail: String
            switch item.kind {
            case .imported:
                detail = Self.entryText(item.entries) + " · " + (item.fileName ?? "")
            default:
                // 热门词库页每行最多两行字：第二行只写「约 x 词 · 版本日期」，大小、来源挪到详情（DP1 ②）。
                detail = Self.entryText(item.entries) + " · " + Self.versionText(item.version)
            }
            return Row(id: item.id, kind: item.kind, name: displayName(item), subtitle: detail, entries: item.entries,
                       enabled: !off.contains(item.id), hasUpdate: update(for: item) != nil)
        }
        // 内置的副本跟着服务器更新（第 99 条）：副标题写现在用的那份的版本日期，不再写「随 App 更新」；来源（THUOCL 等）挪到详情（DP1 ②）。
        let builtin = ExtDict.availableBuiltins.filter { !removedBuiltins.contains($0.id) }.map { pack -> Row in
            let copy = builtinCopies[pack.id]
            let entries = copy?.entries ?? 0
            let parts = [Self.entryText(entries), copy.map { Self.versionText($0.version) } ?? ""].filter { !$0.isEmpty }
            return Row(id: pack.id, kind: .builtin, name: pack.name, subtitle: parts.joined(separator: " · "), entries: entries,
                       enabled: !off.contains(pack.id), hasUpdate: builtinUpdate(for: pack.id) != nil)
        }
        return added + builtin
    }

    func displayName(_ item: ExtDict.Installed) -> String {
        if item.license == .wiki, let entry = catalog.dicts.first(where: { $0.id == item.id }) { return entry.displayName }
        return item.name
    }

    var enabledEntries: Int { rows.filter(\.enabled).reduce(0) { $0 + $1.entries } }

    func rows(_ group: ExtDict.Group) -> [Row] { rows.filter { $0.kind.group == group } }

    /// 这一组的改动正在等部署或部署中（词库页那一行写「部署中…」）。
    func isDeploying(_ group: ExtDict.Group) -> Bool {
        deployGroups.contains(group) && (deployTask != nil || RimeDeployer.shared.state == .deploying)
    }

    /// 删掉的内置词库：出现在热门词库「可以下载」第一行，点「恢复」加回来。
    var removedBuiltinPacks: [ExtDict.Builtin] {
        ExtDict.availableBuiltins.filter { removedBuiltins.contains($0.id) }
    }

    func isDownloaded(_ id: String) -> Bool { installed.contains { $0.id == id } }

    /// 刚下完、还在等部署的：列表里留在原来那行，按钮换成「部署中」；部署完一起挪到「已装」的位置（用户 12-06）。
    @Published private(set) var settling: Set<String> = []

    /// 列表里按「装着」排的：下好了、而且不在等部署。
    func showsInstalled(_ id: String) -> Bool { isDownloaded(id) && !settling.contains(id) }

    // MARK: 分组（T109）

    func catalogItem(_ id: String) -> ExtDictCatalog.Item? { catalog.dicts.first { $0.id == id } }

    /// 放在热门词库页哪一组。内置的看 ExtDict.builtins；下载的照清单，清单里没有了按 id 猜（gongye_ 是行业），别的算常用。
    func section(of id: String) -> DictSection {
        if let builtin = ExtDict.builtins.first(where: { $0.id == id }) { return builtin.section }
        if let item = catalogItem(id) { return item.section }
        return id.hasPrefix("gongye_") ? .industry : .common
    }

    /// 收进哪个二级页（game、gongye），没有是 nil。内置游戏也收进游戏词库。
    func family(of id: String) -> String? {
        if let builtin = ExtDict.builtins.first(where: { $0.id == id }) { return builtin.section == .game ? "game" : nil }
        if let item = catalogItem(id) { return item.familyID }
        return id.hasPrefix("gongye_") ? "gongye" : nil
    }

    /// 二级页的名字和页底那句：清单里有用清单的，没有用 App 里这份（和 05 定稿一致）。
    func familyInfo(_ family: String) -> ExtDictCatalog.Family {
        if let info = catalog.families?[family] { return info }
        switch family {
        case "game":
            return .init(name: .init(zh: "游戏词库", en: "Game Dictionaries", ja: "ゲーム辞書"),
                         note: .init(zh: "只收角色、装备、技能、地图这些名字，不含图片和介绍。名字由飞地输入法按各游戏的官方简体中文叫法整理，权利归各游戏厂商所有，词库与厂商无关。没有单独词库的游戏，名字在「游戏名」里，搜索能找到。删掉的内置回到「热门」，点「恢复」。",
                                     en: "Names only — characters, gear, skills and maps; no images or descriptions. Compiled by Enclave from each game's official Simplified Chinese names. Names belong to their publishers; these dictionaries are not affiliated with them. Games without their own dictionary are listed in “Game titles” and show up in search. Deleted built-in dictionaries go back to “Popular”; tap “Restore”.",
                                     ja: "キャラクター、装備、スキル、マップの名前だけを収録し、画像や説明は含みません。名前は各ゲームの公式簡体字中国語の表記をもとに Enclave が整理したもので、権利は各ゲーム会社に帰属します。ゲーム会社とは関係ありません。専用の辞書がないゲームの名前は「ゲームタイトル」に入っていて、検索で見つかります。削除した内蔵辞書は「人気」に戻り、「戻す」で元に戻せます。"))
        default:
            return .init(name: .init(zh: "工业品", en: "Industrial", ja: "工業製品"),
                         note: .init(zh: "名称整理自国家统计局《统计用产品分类目录》（2010）。只取了名称，拼音标注、筛选和整理由飞地输入法完成。本词库与国家统计局无关，词条不代表其官方解释。",
                                     en: "Names compiled from the National Bureau of Statistics' Statistical Classification of Products (2010). Names only; pinyin, filtering and curation by Enclave. Not affiliated with or endorsed by the National Bureau of Statistics.",
                                     ja: "名称は中国国家統計局『統計用製品分類目録』（2010）から整理しました。名称のみを使い、ピンインの付与、選別、整理は Enclave が行っています。国家統計局とは関係がなく、公式の解釈を示すものではありません。"))
        }
    }

    /// 热门里内置游戏的顺序（照 01 游戏清单）。
    static let hotGameOrder = ["wzry", "hpjy", "genshin", "lol", "dota2"]

    /// 游戏词库页的所有项：内置游戏（装着或删掉的）+ 清单里 family 是 game 的（照清单顺序，也就是热度）。
    var gameEntries: [GameDictEntry] {
        let builtins = ExtDict.availableBuiltins.filter { $0.section == .game }.map { pack in
            GameDictEntry(id: pack.id, name: pack.name, platform: .hot, aliases: pack.aliases,
                          state: removedBuiltins.contains(pack.id) ? .removed : .installed,
                          heat: Self.hotGameOrder.firstIndex(of: pack.id) ?? Self.hotGameOrder.count)
        }
        let online = catalog.dicts.enumerated().filter { $0.element.familyID == "game" }.map { index, item in
            GameDictEntry(id: item.id, name: item.displayName, platform: item.platform.flatMap(GamePlatform.init(rawValue:)) ?? .general,
                          aliases: item.aliases ?? [], state: showsInstalled(item.id) ? .installed : .available, heat: 100 + index)
        }
        return builtins + online
    }

    /// 热门词库页的所有项（DP1、DP2）：装着的（刚下完、等部署的不算，还留在「可以下载」里）、删掉的内置、清单里没装的。
    /// 游戏的照游戏词库页的热度排（内置的照 01 清单，下载的照清单顺序），别的照现在列表的顺序。fresh 是没看过的新词库（标「新」）。
    func hotEntries(fresh: Set<String>) -> [HotDictEntry] {
        var result: [HotDictEntry] = []
        for row in rows(.hot) where !settling.contains(row.id) {
            let item = catalogItem(row.id)
            let builtin = ExtDict.builtins.first { $0.id == row.id }
            result.append(HotDictEntry(id: row.id, name: item?.displayName ?? row.name, section: section(of: row.id), family: family(of: row.id),
                                       summary: item?.summary?.value, aliases: builtin?.aliases ?? item?.aliases ?? [],
                                       state: .installed, enabled: row.enabled, entries: row.entries))
        }
        for pack in removedBuiltinPacks {
            result.append(HotDictEntry(id: pack.id, name: pack.name, section: pack.section, family: family(of: pack.id),
                                       aliases: pack.aliases, state: .removed, entries: builtinCopies[pack.id]?.entries ?? 0))
        }
        for item in catalog.dicts where !showsInstalled(item.id) {
            result.append(HotDictEntry(id: item.id, name: item.displayName, section: item.section, family: item.familyID,
                                       summary: item.summary?.value, aliases: item.aliases ?? [], state: .available,
                                       entries: item.entries, isNew: fresh.contains(item.id)))
        }
        let heat = Dictionary(gameEntries.map { ($0.id, $0.heat) }, uniquingKeysWith: { a, _ in a })
        let games = result.enumerated().filter { $0.element.section == .game }
            .sorted { (heat[$0.element.id] ?? Int.max, $0.offset) < (heat[$1.element.id] ?? Int.max, $1.offset) }
            .map(\.element)
        return result.filter { $0.section != .game } + games
    }

    // MARK: 排队下载（工业品「下载其余 N 个」）

    /// 排着队还没开始下的。
    @Published private(set) var queue: [String] = []
    /// 队里正在下的那个。
    private var queueActive: String?

    /// 一个一个下：前一个下完才开始下一个；中途失败或取消，后面的不下了。
    func downloadAll(_ items: [ExtDictCatalog.Item]) {
        guard PrivacyConsent.isAgreed else { return }
        queue += items.map(\.id).filter { !isDownloaded($0) && active[$0] == nil && !queue.contains($0) }
        startQueued()
    }

    func isQueued(_ id: String) -> Bool { queue.contains(id) }

    private func startQueued() {
        while queueActive == nil, !queue.isEmpty {
            let id = queue.removeFirst()
            guard let item = catalogItem(id), !isDownloaded(id) else { continue }
            download(item)
            if active[id] != nil { queueActive = id }
        }
    }

    /// 队里那个下完了：成功接着下一个，失败或取消清掉队。
    private func queueEnded(_ id: String, ok: Bool) {
        guard id == queueActive else { return }
        queueActive = nil
        if ok { startQueued() } else { queue.removeAll() }
    }

    /// 服务器上有新版：返回清单里的那一项。看 sha256 变没变（老记录没有 sha256 的按版本比），
    /// 修掉以前每次生成都写当天日期、内容没变也报「有更新」的问题（第 99 条）。
    func update(for item: ExtDict.Installed) -> ExtDictCatalog.Item? {
        guard item.kind == .downloaded, let entry = catalog.dicts.first(where: { $0.id == item.id }),
              ExtDictCatalog.downloadURL(entry) != nil,
              DictUpdatePolicy.isNewer(remoteSHA: entry.sha256, remoteVersion: entry.version,
                                       localSHA: item.sha256, localVersion: item.version) else { return nil }
        return entry
    }

    /// 内置词库在服务器上有比现在用的那份新的：只有比 App 自带的也新时才算（App 升级后自带的更新了就不用下）。删掉的内置不管。
    func builtinUpdate(for id: String) -> ExtDictCatalog.BuiltinUpdate? {
        guard !removedBuiltins.contains(id), let entry = catalog.builtinUpdates?.first(where: { $0.id == id }),
              ExtDictCatalog.resolve(entry.url) != nil,
              DictUpdatePolicy.usesServerCopy(serverVersion: entry.version, bundledVersion: ExtDict.builtinManifest[id]?.version),
              let current = builtinCopies[id],
              DictUpdatePolicy.isNewer(remoteSHA: entry.sha256, remoteVersion: entry.version,
                                       localSHA: current.sha256, localVersion: current.version) else { return nil }
        return entry
    }

    /// 要自动更新的：下载过的（关着的也更新文件，保持关着）和内置的。导入的没有服务器版本。
    var pendingUpdates: (dicts: [ExtDictCatalog.Item], builtins: [ExtDictCatalog.BuiltinUpdate]) {
        (installed.compactMap(update(for:)), ExtDict.availableBuiltins.compactMap { builtinUpdate(for: $0.id) })
    }

    var updateCount: Int {
        let pending = pendingUpdates
        return pending.dicts.count + pending.builtins.count
    }

    nonisolated private static func loadBuiltinCopies() -> [String: ExtDict.BuiltinCopy] {
        Dictionary(ExtDict.availableBuiltins.compactMap { pack in ExtDict.builtinCopy(pack.id).map { (pack.id, $0) } },
                   uniquingKeysWith: { a, _ in a })
    }

    // MARK: 改动（每次改完都排一次部署）

    func setEnabled(_ id: String, _ value: Bool) {
        if value { off.remove(id) } else { off.insert(id) }
        ExtDict.off = off
        scheduleDeploy(group(of: id))
    }

    /// 导入的词库改名：只改显示的名字，词库文件不变，不用重新部署。
    func rename(_ id: String, to name: String) {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, let index = installed.firstIndex(where: { $0.id == id }), installed[index].name != name else { return }
        installed[index].name = name
        ExtDict.installed = installed
    }

    private func group(of id: String) -> ExtDict.Group {
        installed.first { $0.id == id }?.kind.group ?? .hot
    }

    func remove(_ id: String) {
        let group = group(of: id)
        if ExtDict.availableBuiltins.contains(where: { $0.id == id }) && !installed.contains(where: { $0.id == id }) {
            removedBuiltins.insert(id)
            ExtDict.removedBuiltins = removedBuiltins
        } else if let item = installed.first(where: { $0.id == id }) {
            if let url = ExtDict.fileURL(id: id, kind: item.kind) { try? FileManager.default.removeItem(at: url) }
            installed.removeAll { $0.id == id }
            ExtDict.installed = installed
        }
        off.remove(id)
        ExtDict.off = off
        settling.remove(id)
        scheduleDeploy(group)
    }

    func restore(_ id: String) {
        removedBuiltins.remove(id)
        ExtDict.removedBuiltins = removedBuiltins
        off.remove(id)
        ExtDict.off = off
        scheduleDeploy(.hot)
    }

    /// 连着改几个开关合并成一次部署：最后一次改动 1.5 秒后才开始。部署中又改了，部署完会自己再来一次。
    private func scheduleDeploy(_ group: ExtDict.Group) {
        deployGroups.insert(group)
        deployTask?.cancel()
        deployTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            guard !Task.isCancelled else { return }
            self?.deployTask = nil
            RimeDeployer.shared.deploy()
            // 部署没开始（比如出错了）也别让下完的那几行一直停在「部署中」：
            // 部署中的话等 deployWatch 收到部署完再挪。
            if RimeDeployer.shared.state != .deploying, let self, !self.settling.isEmpty {
                withAnimation(.easeInOut(duration: 0.45)) { self.settling = [] }
            }
        }
    }

    /// 打开热门词库页、游戏词库页时拉一次清单，显示「有更新」「新」：同意了隐私政策、「自动更新词库」开着才拉（bug #56、复审 AM1）。
    /// 关着时不连服务器，用上次拉到的清单；点「检查更新」、下载时照旧连。
    func refreshCatalogOnOpen() async {
        guard DictUpdatePolicy.fetchesCatalogOnOpen(agreed: PrivacyConsent.isAgreed, autoUpdate: DictAutoUpdate.shared.enabled) else { return }
        guard let fetched = await ExtDictCatalog.fetch(from: ExtDictCatalog.lineOrder(byUser: false)) else { return }
        ExtDictCatalog.remember(fetched.line)
        reloadCatalog()
    }

    /// 下载「中国大陆」线路的整句模型之前调：只连飞地服务器，不影响热门词库用哪条线路。拿到了返回 true。
    @discardableResult
    func refreshCatalog() async -> Bool {
        guard PrivacyConsent.isAgreed, await ExtDictCatalog.loadGrammar() else { return false }
        reloadCatalog()
        return true
    }

    /// 换成刚存下的清单（拉清单以后调）。另一条线路的旧清单不会存，这里就还是原来那份。
    func reloadCatalog() {
        let fresh = ExtDictCatalog.cached
        if fresh != catalog { catalog = fresh }
    }

    // MARK: 导入

    struct ImportDraft: Identifiable {
        let id = UUID()
        var fileName: String
        var format: String
        var fileSize: Int64
        var name: String
        var entries: [ExtDictFormat.Entry]
    }

    /// 读用户选的文件；不认识的格式返回 nil。
    nonisolated static func readImport(_ url: URL) -> ImportDraft? {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url),
              let parsed = try? ExtDictFormat.parse(data, fileName: url.lastPathComponent) else { return nil }
        let scel = url.pathExtension.lowercased() == "scel"
        var name = url.lastPathComponent
        for suffix in [".scel", ".dict.yaml", ".yaml", ".txt"] where name.lowercased().hasSuffix(suffix) {
            name = String(name.dropLast(suffix.count))
            break
        }
        return ImportDraft(fileName: url.lastPathComponent,
                           format: scel ? L("细胞词库", "Cell dictionary", "セル辞書") : L("Rime 词库", "Rime dictionary", "Rime 辞書"),
                           fileSize: Int64(data.count), name: parsed.title ?? name, entries: parsed.entries)
    }

    func commitImport(_ draft: ImportDraft) throws {
        guard let folder = ExtDict.folder else { throw ImportError.noAppGroup }
        let id = "imp" + String(Int(Date().timeIntervalSince1970 * 1000), radix: 36)
        let version = ISO8601DateFormatter().string(from: Date())
        let text = ExtDictFormat.rimeText(draft.entries, id: id, source: draft.fileName, version: version)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appendingPathComponent("ext_\(id).dict.yaml")
        try text.write(to: url, atomically: true, encoding: .utf8)
        Self.excludeFromBackup(url)
        let name = draft.name.trimmingCharacters(in: .whitespacesAndNewlines)
        installed.append(ExtDict.Installed(id: id, kind: .imported, name: name.isEmpty ? draft.fileName : name,
                                           entries: draft.entries.count, size: Int64(text.utf8.count), version: version,
                                           license: nil, fileName: draft.fileName, addedAt: Date()))
        ExtDict.installed = installed
        scheduleDeploy(.imported)
    }

    enum ImportError: AppError {
        case noAppGroup
        var errorDescription: String? {
            L("App Group 没有生效，放不了词库。", "The App Group isn't working, so the dictionary can't be saved.", "App Group が有効でないため、辞書を保存できません。")
        }
    }

    // MARK: 下载

    func download(_ item: ExtDictCatalog.Item) {
        // 没同意隐私政策不连服务器（bug #56）。页面上的按钮先弹「先同意」，这里兜底。
        guard PrivacyConsent.isAgreed, active[item.id] == nil, let url = ExtDictCatalog.downloadURL(item) else { return }
        guard ExtDict.folder != nil else {
            downloadError = ImportError.noAppGroup.errorDescription
            return
        }
        downloadError = nil
        let lines = ExtDictCatalog.lineOrder(byUser: true)
        downloads[item.id] = (0, item.size)
        if let first = lines.first, DictLine.canUseList(from: ExtDictCatalog.line, order: lines) {
            active[item.id] = Download(item: item, line: first, others: Array(lines.dropFirst()))
            startTask(item.id, url: url)
        } else {
            // 手上的清单不是从该用的那条线路拿的（比如从只有飞地服务器的旧版升级上来）：先拉那边的清单，再从那边下。
            active[item.id] = Download(item: item, line: ExtDictCatalog.line, others: lines)
            nextLine(item.id)
        }
    }

    private func startTask(_ id: String, url: URL) {
        guard let current = active[id] else { return }
        var request = URLRequest(url: url)
        // 还有另一边可换：卡住几秒就换。没有就照系统默认的等。
        if !current.others.isEmpty { request.timeoutInterval = DictLine.stallTimeout }
        let task = session.downloadTask(with: request)
        task.taskDescription = id
        active[id]?.task = task
        downloads[id] = (0, current.item.size)
        task.resume()
    }

    /// 这条线路没下成：换另一边接着下。两边都试过了才报错，报第一次的错。
    private func switchLine(_ id: String, error message: String) {
        if active[id]?.error == nil { active[id]?.error = message }
        nextLine(id)
    }

    /// 从还没试过的下一条线路下：先拉那边的清单，词库从同一边下。没有可试的了就报错。
    private func nextLine(_ id: String) {
        guard let current = active[id] else { return }
        guard PrivacyConsent.isAgreed, let next = current.others.first else {
            fail(id, current.error ?? L("没连上服务器", "Couldn't reach the server", "サーバーに接続できません"))
            return
        }
        active[id]?.others.removeFirst()
        active[id]?.task = nil
        active[id]?.switching = Task { [weak self] in
            let hasOther = current.others.count > 1
            let fetched = await ExtDictCatalog.load(next, timeout: hasOther ? DictLine.stallTimeout : 10)
            // 拉清单的时候取消了、撤回了同意：cancelDownload 已经收拾好了。
            guard let self, !Task.isCancelled, self.active[id] != nil else { return }
            guard PrivacyConsent.isAgreed else {
                self.cancelDownload(id)
                return
            }
            if fetched != nil { self.reloadCatalog() }
            guard let item = fetched?.dicts.first(where: { $0.id == id }),
                  DictUpdatePolicy.canReplace(version: item.version, wanted: current.item.version),
                  let url = ExtDictCatalog.resolve(item.url, line: next) else {
                self.nextLine(id)
                return
            }
            self.active[id]?.switching = nil
            self.active[id]?.item = item
            self.active[id]?.line = next
            self.startTask(id, url: url)
        }
    }

    private func fail(_ id: String, _ message: String) {
        active[id] = nil
        downloads[id] = nil
        downloadError = message
        queueEnded(id, ok: false)
    }

    /// 撤回隐私政策同意、选了「仅使用基础功能」时调（bug #56）：排着的不下了，正在下的取消。
    func cancelAllDownloads() {
        queue.removeAll()
        for id in Array(active.keys) { cancelDownload(id) }
    }

    func cancelDownload(_ id: String) {
        let current = active.removeValue(forKey: id)
        current?.switching?.cancel()
        current?.task?.cancel()
        downloads[id] = nil
        queueEnded(id, ok: false)
    }

    private func finishDownload(id: String, location: URL) {
        guard let current = active[id] else { return }
        do {
            let data = try Data(contentsOf: location)
            // 先占住原来的位置：下载完不马上跳到「已装」，原地写「部署中」，部署完再挪过去。
            // 只管第一次装的：已装的更新本来就在「已装」里，原地等部署，不挪去「可以下载」，详情页也不变回没装的样子。
            if !isDownloaded(id) { settling.insert(id) }
            try install(current.item, data: data, keepOff: false)
            ExtDictCatalog.remember(current.line)
            active[id] = nil
            downloads[id] = nil
            scheduleDeploy(.hot)
            queueEnded(id, ok: true)
        } catch {
            settling.remove(id)
            // 我们自己的错误按 App 语言写好了；系统的错误只带错误码（系统的说明跟系统语言，会和 App 语言混在一起）。
            let message = errorText(error) {
                L("没能装上词库（错误 \($0)）。\(DeviceName.checkStorageZh)，再试一次。",
                  "Couldn't install the dictionary (error \($0)). Check your free storage and try again.",
                  "辞書をインストールできませんでした（エラー \($0)）。空き容量を確認して、もう一度お試しください。")
            }
            // 文件校验不对才换线路；手机存不下，换了也一样。
            if error is DownloadError { switchLine(id, error: message) } else { fail(id, message) }
        }
    }

    /// 校验 sha256 和词库名，写进 ext_dicts/，更新本地记录。返回装之前和之后的词条数（自动更新的提示写「+N 词」）。
    /// keepOff：自动更新时用户关着的词库保持关着；手动下载的打开。
    @discardableResult
    func install(_ item: ExtDictCatalog.Item, data: Data, keepOff: Bool) throws -> (old: Int?, new: Int) {
        guard let folder = ExtDict.folder else { throw ImportError.noAppGroup }
        let text = try Self.verified(data, id: item.id, sha256: item.sha256)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let target = folder.appendingPathComponent("ext_\(item.id).dict.yaml")
        try data.write(to: target, options: .atomic)
        Self.excludeFromBackup(target)
        let old = installed.first(where: { $0.id == item.id })
        let entry = ExtDict.Installed(id: item.id, kind: .downloaded, name: item.name.zh, entries: ExtDictFormat.entryCount(text),
                                      size: Int64(data.count), version: item.version, license: item.license, fileName: nil,
                                      addedAt: old?.addedAt ?? Date(), sha256: item.sha256?.lowercased())
        installed.removeAll { $0.id == item.id }
        installed.append(entry)
        ExtDict.installed = installed
        if !keepOff {
            off.remove(item.id)
            ExtDict.off = off
        }
        return (old?.entries, entry.entries)
    }

    /// 内置词库的服务器新版：放进 ext_dicts/builtin/，以后部署用这份（比 App 自带的新时）。返回装之前和之后的词条数。
    @discardableResult
    func installBuiltin(_ update: ExtDictCatalog.BuiltinUpdate, data: Data) throws -> (old: Int?, new: Int) {
        guard let target = ExtDict.builtinServerURL(id: update.id) else { throw ImportError.noAppGroup }
        let text = try Self.verified(data, id: update.id, sha256: update.sha256)
        try FileManager.default.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
        try data.write(to: target, options: .atomic)
        Self.excludeFromBackup(target)
        let old = builtinCopies[update.id]?.entries
        let name = ExtDict.builtins.first { $0.id == update.id }?.name ?? update.id
        var server = ExtDict.builtinServer
        server[update.id] = ExtDict.Installed(id: update.id, kind: .builtin, name: name, entries: ExtDictFormat.entryCount(text),
                                              size: Int64(data.count), version: update.version, license: nil, fileName: nil,
                                              addedAt: Date(), sha256: update.sha256?.lowercased())
        ExtDict.builtinServer = server
        builtinCopies = Self.loadBuiltinCopies()
        return (old, server[update.id]?.entries ?? 0)
    }

    /// 清单里有 sha256 就校验；文件里的词库名要对得上。
    nonisolated static func verified(_ data: Data, id: String, sha256 expected: String?) throws -> String {
        if let expected, !expected.isEmpty {
            let actual = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
            guard actual == expected.lowercased() else { throw DownloadError.corrupt }
        }
        guard let text = String(data: data, encoding: .utf8), text.contains("name: ext_\(id)") else { throw DownloadError.corrupt }
        return text
    }

    /// 合并成一次部署（自动更新在前台下完时调）。
    func deploySoon() { scheduleDeploy(.hot) }

    enum DownloadError: AppError {
        case corrupt
        var errorDescription: String? {
            L("下载的文件不完整，请再试一次。", "The downloaded file is incomplete. Please try again.", "ダウンロードしたファイルが不完全です。もう一度お試しください。")
        }
    }

    private static func excludeFromBackup(_ url: URL) {
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var url = url
        try? url.setResourceValues(values)
    }

    // MARK: 文字

    static func entryText(_ count: Int) -> String {
        L("约 ", "About ", "約 ") + wordsText(count)
    }

    /// 「8,500 词」「4.5 万词」/「45k words」（写法在 Shared/DictGroups.swift，测试能测）。
    static func wordsText(_ count: Int) -> String { DictGroupText.wordsText(count) }

    /// 「8,500」「4.5 万」/「8,500」「45k」。
    static func countText(_ count: Int) -> String { DictGroupText.countText(count) }

    /// 不到 1 KB 的也写「1 KB」，不写「769 字节」（02 对图 12-06：和别的行单位一致）。
    static func sizeText(_ bytes: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: max(bytes, 1000), countStyle: .file)
    }

    /// 「10月30日版」。
    static func versionText(_ version: String) -> String {
        guard let date = parseVersion(version) else { return version }
        return L("\(Loc.monthDay(date))版", "\(Loc.monthDay(date)) edition", "\(Loc.monthDay(date))版")
    }

    static func parseVersion(_ version: String) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: String(version.prefix(10)))
    }
}

extension ExtDictStore: URLSessionDownloadDelegate {
    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                                didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        MainActor.assumeIsolated {
            guard let id = downloadTask.taskDescription, active[id]?.task === downloadTask else { return }
            let expected = totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : (downloads[id]?.expected ?? 0)
            downloads[id] = (totalBytesWritten, expected)
        }
    }

    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        MainActor.assumeIsolated {
            guard let id = downloadTask.taskDescription, active[id]?.task === downloadTask else { return }
            active[id]?.task = nil
            if let response = downloadTask.response as? HTTPURLResponse, response.statusCode != 200 {
                switchLine(id, error: L("下载失败（HTTP \(response.statusCode)）。", "Download failed (HTTP \(response.statusCode)).", "ダウンロードに失敗しました（HTTP \(response.statusCode)）。"))
                return
            }
            finishDownload(id: id, location: location)
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        MainActor.assumeIsolated {
            guard let error, let id = task.taskDescription, active[id]?.task === task else { return }
            if (error as? URLError)?.code == .cancelled {
                cancelDownload(id)
                return
            }
            let code = errorCode(error)
            switchLine(id, error: L("下载中断了（错误 \(code)）。请再试一次。", "Download interrupted (error \(code)). Please try again.", "ダウンロードが中断しました（エラー \(code)）。もう一度お試しください。"))
        }
    }
}

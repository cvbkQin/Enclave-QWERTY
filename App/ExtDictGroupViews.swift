import SwiftUI

// 热门词库的二级页（12-16 改版，design/dict-page/说明.md，DP1、DP2）：分类页（常用、明星和热梗、品牌和产品、行业）、
// 已装页、首页搜索结果，和游戏词库页（T109 DG2、DG3，结构不变）。首页在 ExtDictViews.swift 的 HotDictsView。
// 行：装着的用 ExtDictRow（开关、›、左滑删除），没装的用 OnlineRow（下载）；点行都进详情（05 许可前提 2）。

// MARK: - 共用

/// 组头：分类名 15pt 半粗、主文字色，后面 13pt 灰字。
struct ExtDictGroupHeader: View {
    let title: String
    var summary: String = ""

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            // 用 Color.primary：在 section header 里 .primary 会跟着组头的灰色走（02 对图 12-06）。
            Text(title).font(.system(size: 15, weight: .semibold)).foregroundStyle(Color.primary)
            if !summary.isEmpty {
                // Color.secondary 不用 .secondary：组头本身是灰的，.secondary 会在灰上再淡一层（06 iPad 核对）。
                Text(summary).font(.system(size: 13)).foregroundStyle(Color.secondary)
            }
        }
        .textCase(nil)
    }
}

/// 没装的那行右边：下载中圆圈 / 部署中 / 排队中 / 已下载 / 暂时无法下载 / 下载。
struct OnlineButton: View {
    let item: ExtDictCatalog.Item
    @EnvironmentObject private var router: AppRouter
    @ObservedObject var store = ExtDictStore.shared

    var body: some View {
        if let progress = store.downloads[item.id] {
            DownloadRing(fraction: Double(progress.received) / Double(max(progress.expected, 1))) { store.cancelDownload(item.id) }
        } else if store.settling.contains(item.id) {
            // 进度圈走完原地换成「部署中」，部署完这一行才挪到「已装」（用户 12-06）。
            DeployingCapsule()
        } else if store.isQueued(item.id) {
            CapsuleButton(title: L("排队中", "Queued", "待機中"), active: false) {}
        } else if store.isDownloaded(item.id) {
            CapsuleButton(title: L("已下载", "Downloaded", "ダウンロード済み"), active: false) {}
        } else if ExtDictCatalog.downloadURL(item) == nil {
            // 不写「准备中 / Coming soon」：审核指南 2.3.1 不让写还没有的功能（05 上架风险报告低 4）。
            CapsuleButton(title: L("暂时无法下载", "Unavailable", "現在ダウンロード不可"), active: false) {}
        } else {
            CapsuleButton(title: L("下载", "Download", "ダウンロード"), active: true) {
                if router.allowsDictNetwork() { store.download(item) }
            }
        }
    }
}

/// 下载完、等部署时按钮的位置：小转圈 +「部署中」，灰色不能点。
struct DeployingCapsule: View {
    var body: some View {
        HStack(spacing: 6) {
            ProgressView().controlSize(.mini)
            Text(L("部署中", "Installing", "インストール中"))
                .font(.system(size: 15, weight: .semibold))
        }
        .foregroundStyle(.secondary)
        .padding(.horizontal, 12)
        .frame(height: 30)
        .background(Capsule().fill(Color(.systemGray5)))
        .fixedSize()
        .transition(.opacity)
        .accessibilityElement(children: .combine)
    }
}

/// 页底灰字：下载中换成进度那句，出错时下面加红字。
struct ExtDictDownloadStatus: View {
    let idle: String
    @ObservedObject var store = ExtDictStore.shared

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let progress = store.downloads.values.first {
                Text(L("正在下载 \(megabytes(progress.received)) / \(megabytes(progress.expected)) MB。可以离开这页，点圆圈里的方块取消。",
                       "Downloading \(megabytes(progress.received)) / \(megabytes(progress.expected)) MB. You can leave this page; tap the square in the circle to cancel.",
                       "ダウンロード中 \(megabytes(progress.received)) / \(megabytes(progress.expected)) MB。このページを離れても大丈夫です。円の中の四角でキャンセルします。"))
            } else if !idle.isEmpty {
                Text(idle)
            }
            if let error = store.downloadError {
                Text(error).foregroundStyle(.red)
            }
        }
    }

    private func megabytes(_ bytes: Int64) -> String {
        String(format: "%.1f", Double(bytes) / 1_000_000)
    }
}

/// 装着的一行，开关、›、左滑删除；部署中开关变灰。subtitle 不为空时换掉第二行（游戏词库页第二行先写平台）。
struct InstalledDictRow: View {
    let row: ExtDictStore.Row
    var subtitle: String?
    var name: String?
    /// 首页搜索：名字里搜到的字标紫。
    var query = ""
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = ExtDictStore.shared
    @ObservedObject private var deployer = RimeDeployer.shared
    @ObservedObject private var auto = DictAutoUpdate.shared

    var body: some View {
        var shown = row
        if let subtitle { shown.subtitle = subtitle }
        if let name { shown.name = name }
        let deploying = deployer.state == .deploying
        return ExtDictRow(row: shown, disabled: deploying, justUpdated: auto.recentIDs.contains(row.id), query: query) {
            router.keyboardPath.append(AppRouter.ExtDictPage(id: row.id))
        } toggle: { store.setEnabled(row.id, $0) }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(L("删除", "Delete", "削除"), role: .destructive) { store.remove(row.id) }
                .disabled(deploying)
        }
    }
}

/// 「已装 3 个，约 4.5 万词」里的数字：只算开着的。
private func enabledSummary(_ rows: [ExtDictStore.Row]) -> (count: Int, entries: Int) {
    let on = rows.filter(\.enabled)
    return (on.count, on.reduce(0) { $0 + $1.entries })
}

// MARK: - 搜索框（首页、游戏词库页共用）

/// 顶上停住不动的搜索框：高 36、圆角 10、灰底；有字时右边 ×。iPad 宽屏时和下面的列表一样宽（内容最宽 640 减去左右各 16）。
struct DictSearchBar<Below: View>: View {
    @Binding var text: String
    let prompt: String
    @ViewBuilder let below: Below
    @EnvironmentObject private var router: AppRouter

    /// 宽屏时和下面的卡片一样宽：内容 640，分组列表两边各留 8，卡片 624（06 iPad 核对：之前 608，每边窄 8）。
    static var padRowWidth: CGFloat { PadWidth.content - 16 }

    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass").font(.system(size: 15)).foregroundStyle(.secondary)
                // 提示字自己画：系统的提示字放不下只会省略（SE 英文截成「…Gen…」），这里先缩小再省略。
                TextField("", text: $text)
                    .font(.system(size: 16))
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .accessibilityLabel(prompt)
                    .background(alignment: .leading) {
                        if text.isEmpty {
                            Text(prompt)
                                .font(.system(size: 16))
                                .foregroundStyle(Color(.placeholderText))
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                                .allowsHitTesting(false)
                                .accessibilityHidden(true)
                        }
                    }
                if !text.isEmpty {
                    Button { text = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(.tertiary)
                    }
                    .buttonStyle(.borderless)
                    .accessibilityLabel(L("清除", "Clear", "クリア"))
                }
            }
            .padding(.horizontal, 10)
            .frame(height: 36)
            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color(.tertiarySystemFill)))
            .frame(maxWidth: router.wideLayout ? Self.padRowWidth : .infinity)
            below
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 10)
        // 底色铺满整宽：宽屏时搜索框限宽 624，之前底色只有中间一截，往下滑时两边露出系统的模糊条（06 iPad 核对）。
        // 用 background(_ style:)：它默认铺进所有安全区，往上铺到标题栏后面；写成 Color(…).ignoresSafeArea(edges: .horizontal)
        // 就不往上铺了，滑动时标题栏变成浅色模糊条、透出下面的字，和搜索框之间还多一条细线（06 复测 #314）。
        .frame(maxWidth: .infinity)
        .background(Color(.systemGroupedBackground))
    }
}

extension DictSearchBar where Below == EmptyView {
    init(text: Binding<String>, prompt: String) {
        self.init(text: text, prompt: prompt) { EmptyView() }
    }
}

// MARK: - 热门词库页的一行（分类页、已装页、首页搜索）

/// 装着的：开关、›、左滑删除；删掉的内置：「恢复」；没装的：「下载 / 下载中 / 部署中」。
/// 点行（开关、按钮以外）进详情：没装的、删掉的内置也能进，看收什么、来源和许可（05 许可前提 2）。
struct HotDictRow: View {
    let entry: HotDictEntry
    /// 首页搜索：名字里搜到的字标紫。
    var query = ""
    /// 分类页里同系列那组：名字去掉「工业品·」（DP2 ③）。
    var shortName = false
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = ExtDictStore.shared
    @ObservedObject private var deployer = RimeDeployer.shared

    var body: some View {
        switch entry.state {
        case .installed:
            if let row = store.rows.first(where: { $0.id == entry.id }) {
                InstalledDictRow(row: row, name: entry.name, query: query)
            }
        case .removed:
            OnlineRow(title: entry.name, query: query,
                      detail: ExtDictStore.entryText(entry.entries) + " · " + HotDictText.restorable, open: openDetail) {
                CapsuleButton(title: L("恢复", "Restore", "戻す"), active: deployer.state != .deploying) { store.restore(entry.id) }
            }
        case .available:
            if let item = store.catalogItem(entry.id) {
                OnlineRow(title: shortName ? DictGroupText.stripFamilyPrefix(entry.name) : entry.name, isNew: entry.isNew, query: query,
                          detail: HotDictText.onlineDetail(item, platform: nil), open: openDetail) {
                    OnlineButton(item: item)
                }
            }
        }
    }

    private func openDetail() {
        router.keyboardPath.append(AppRouter.ExtDictPage(id: entry.id))
    }
}

/// 热门词库页几页共用的文字。ExtDictStore 是 @MainActor，它的 entryText / sizeText 也是，这里跟着标。
@MainActor
enum HotDictText {
    /// 没装的第二行：「（平台 · ）约 x 词 · 大小 · 收什么」。同系列的（工业品）不写收什么：那几条写的是来源（来源在页底和详情里）。
    static func onlineDetail(_ item: ExtDictCatalog.Item, platform: String?) -> String {
        var parts = [ExtDictStore.entryText(item.entries), ExtDictStore.sizeText(item.size)]
        if let platform, !platform.isEmpty { parts.insert(platform, at: 0) }
        if item.familyID != "gongye", let summary = item.summary?.value, !summary.isEmpty { parts.append(summary) }
        return parts.joined(separator: " · ")
    }

    /// 删掉的内置第二行后半：「内置，可以恢复」。
    static var restorable: String {
        L("内置，可以恢复", "built in, can be restored", "内蔵、戻せます")
    }

    /// 分类页页底（DP1 ②）。
    static var categoryFooter: String {
        L("「内置」随 App 带着，「已下载」是你下的。左滑删除，删掉的内置在原来的分类里点「恢复」。词库只在你点「下载」时下载，不上传任何内容。",
          "Built-in dictionaries come with the app; Downloaded ones are ones you downloaded. Swipe left to delete; deleted built-in ones can be brought back with Restore in their category. Dictionaries download only when you tap Download, and nothing is uploaded.",
          "「内蔵」はアプリに付属し、「ダウンロード済み」はあなたがダウンロードしたものです。左にスワイプで削除できます。削除した内蔵辞書は元の分類で「戻す」をタップします。辞書は「ダウンロード」をタップしたときだけダウンロードし、何もアップロードしません。")
    }

    /// 部署中页底换成这句。
    static var deploying: String {
        L("部署中开关先变灰，部署完才能再改。", "Switches are grayed out while installing and come back when it's done.", "インストール中はスイッチを変更できません。終わると戻ります。")
    }
}

// MARK: - 首页搜索（DP2 ④）

/// 一打字，方块和自动更新收起，只列搜到的词库，按分类分组（组头「分类名 · N 个」，顺序同方块）。
/// 游戏没有单独词库但「游戏名」里有时，照游戏词库页出「只收了游戏名」那组。
struct HotDictSearchSections: View {
    let query: String
    let entries: [HotDictEntry]
    @ObservedObject private var store = ExtDictStore.shared

    var body: some View {
        let groups = HotDictLayout.search(query, in: entries)
        let titles = (store.catalog.gameTitles ?? []).filter { GameDictLayout.matches(query, name: $0.name) }
        if groups.isEmpty && titles.isEmpty {
            Section {} footer: {
                ExtDictDownloadStatus(idle: L("没有找到。可以回到上一页「导入的词库」从文件导入。",
                                              "Nothing found. You can go back and import a file under Imported dictionaries.",
                                              "見つかりませんでした。前のページの「読み込んだ辞書」でファイルから読み込めます。"))
            }
        } else {
            ForEach(Array(groups.enumerated()), id: \.element.section) { index, group in
                Section {
                    ForEach(group.rows) { entry in HotDictRow(entry: entry, query: query) }
                } header: {
                    ExtDictGroupHeader(title: group.section.title, summary: DictGroupText.count(group.rows.count))
                } footer: {
                    if index == groups.count - 1 && titles.isEmpty { footer }
                }
            }
            if !titles.isEmpty {
                let hits = Set(groups.flatMap { $0.rows.map(\.id) })
                let names = entries.first { $0.id == GameTitleRow.dictID && !hits.contains($0.id) }
                // 「游戏名」那行和下面的游戏放进同一个 ForEach：分开写时两段之间多一条细缝（02 对图 12-06）。
                let items = (names.map { [NameOnlyItem.dict($0)] } ?? []) + titles.map(NameOnlyItem.title)
                Section {
                    ForEach(items) { item in
                        switch item {
                        case .dict(let entry): HotDictRow(entry: entry, query: query)
                        case .title(let title): GameTitleRow(title: title)
                        }
                    }
                } header: {
                    ExtDictGroupHeader(title: L("只收了游戏名", "Name only", "名前のみ"), summary: DictGroupText.count(titles.count))
                } footer: {
                    footer
                }
            }
        }
    }

    private var footer: some View {
        ExtDictDownloadStatus(idle: L("没找到的，可以回到上一页「导入的词库」从文件导入。",
                                      "Can't find it? Go back and import a file under Imported dictionaries.",
                                      "見つからないものは、前のページの「読み込んだ辞書」でファイルから読み込めます。"))
    }

    private enum NameOnlyItem: Identifiable {
        case dict(HotDictEntry)
        case title(ExtDictCatalog.GameTitle)

        var id: String {
            switch self {
            case .dict(let entry): return "dict:" + entry.id
            case .title(let title): return "title:" + title.name
            }
        }
    }
}

/// 「只收了游戏名」那组里的一个游戏（首页搜索、游戏词库页搜索）：点了进「游戏名」词库的详情，看来源和许可。
struct GameTitleRow: View {
    static let dictID = "gamenames"

    let title: ExtDictCatalog.GameTitle
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = ExtDictStore.shared

    var body: some View {
        let platform = GamePlatform(rawValue: title.platform)?.title ?? ""
        let dict = store.catalogItem(Self.dictID)?.displayName ?? L("游戏名", "Game titles", "ゲームタイトル")
        VStack(alignment: .leading, spacing: 3) {
            Text(title.name).font(.system(size: 17))
            Text([platform, L("装上「\(dict)」就能打出这个名字", "Install “\(dict)” to type this name", "「\(dict)」を入れるとこの名前を入力できます")]
                .filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.system(size: 13)).foregroundStyle(.secondary).lineLimit(1)
        }
        .padding(.vertical, 2)
        .frame(maxWidth: .infinity, minHeight: DictRowMetrics.minHeight, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture {
            if store.catalogItem(Self.dictID) != nil || store.isDownloaded(Self.dictID) {
                router.keyboardPath.append(AppRouter.ExtDictPage(id: Self.dictID))
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

// MARK: - 分类页（DP1 ②、DP2 ③）

/// 「已装 · N 个，约 x 词」：装着的（同系列的也在这里，名字写全）；「可以下载 · N 个」：删掉的内置在前（恢复），再没下的；
/// 同系列的一批（工业品）单独一组，组头「工业品 · 7 类 · 已装 N 个」，按词数从多到少，最后一行「下载全部 7 类」，来源放页底。
struct ExtDictCategoryView: View {
    let section: DictSection
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = ExtDictStore.shared
    @ObservedObject private var deployer = RimeDeployer.shared
    @ObservedObject private var auto = DictAutoUpdate.shared

    private var deploying: Bool { deployer.state == .deploying }

    var body: some View {
        let page = HotDictLayout.category(section, entries: store.hotEntries(fresh: HotDictFresh.ids(store: store, auto: auto)))
        let last: Part = !page.families.isEmpty ? .family(page.families.count - 1) : !page.available.isEmpty ? .available : .installed
        List {
            // 部署提示统一放在最上面（用户 12-06）。
            if deploying {
                Section { ExtDictDeployBanner() }
            }
            if !page.installed.isEmpty {
                Section {
                    ForEach(page.installed) { entry in HotDictRow(entry: entry) }
                } header: {
                    let on = page.installed.filter(\.enabled)
                    ExtDictGroupHeader(title: L("已装", "Installed", "インストール済み"),
                                       summary: L("\(on.count) 个，约 ", "\(on.count), about ", "\(on.count) 個、約 ")
                                           + ExtDictStore.wordsText(on.reduce(0) { $0 + $1.entries }))
                } footer: {
                    if last == .installed { footer(page) }
                }
            }
            if !page.available.isEmpty {
                Section {
                    ForEach(page.available) { entry in HotDictRow(entry: entry) }
                } header: {
                    ExtDictGroupHeader(title: L("可以下载", "Available to download", "ダウンロードできる辞書"), summary: DictGroupText.count(page.available.count))
                } footer: {
                    if last == .available { footer(page) }
                }
            }
            ForEach(Array(page.families.enumerated()), id: \.element.family) { index, group in
                Section {
                    ForEach(group.rows) { entry in HotDictRow(entry: entry, shortName: true) }
                    downloadAllRow(group)
                } header: {
                    ExtDictGroupHeader(title: store.familyInfo(group.family).name.value,
                                       summary: DictGroupText.familySummary(total: group.total, installed: group.installed))
                } footer: {
                    if last == .family(index) { footer(page) }
                }
            }
            if page.installed.isEmpty && page.available.isEmpty && page.families.isEmpty {
                Section {} footer: { footer(page) }
            }
        }
        .animation(.easeInOut(duration: 0.3), value: deploying)
        .navigationTitle(section.title)
        .navigationBarTitleDisplayMode(.inline)
    }

    private enum Part: Equatable {
        case installed, available, family(Int)
    }

    /// 「下载全部 7 类（约 640 KB）」，装了几类以后写「下载其余 5 类」；排队一个一个下，全下了（或都在下）这一行不出。
    @ViewBuilder
    private func downloadAllRow(_ group: HotDictLayout.FamilyGroup) -> some View {
        let rest = group.rows.compactMap { store.catalogItem($0.id) }.filter {
            store.downloads[$0.id] == nil && !store.isQueued($0.id) && !store.isDownloaded($0.id) && ExtDictCatalog.downloadURL($0) != nil
        }
        if !rest.isEmpty {
            let size = ExtDictStore.sizeText(rest.reduce(0) { $0 + $1.size })
            Button { if router.allowsDictNetwork() { store.downloadAll(rest) } } label: {
                Text(rest.count == group.total
                     ? L("下载全部 \(rest.count) 类（约 \(size)）", "Download all \(rest.count) (about \(size))", "\(rest.count) 分類をすべてダウンロード（約 \(size)）")
                     : L("下载其余 \(rest.count) 类（约 \(size)）", "Download the other \(rest.count) (about \(size))", "残りの \(rest.count) 分類をダウンロード（約 \(size)）"))
                    .font(.system(size: 16))
                    .foregroundStyle(DictNameText.highlight)
                    .frame(maxWidth: .infinity, minHeight: 34, alignment: .center)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }

    /// 页底：一般是「「内置」随 App 带着……」；有同系列那组时换成「只下你用得到的那几类就行。」+ 来源那句（05 定稿）。
    /// 部署中、下载中照旧换成进度那句。
    private func footer(_ page: HotDictLayout.Category) -> some View {
        let idle: String
        if deploying {
            idle = HotDictText.deploying
        } else if !page.families.isEmpty {
            let notes = page.families.compactMap { store.familyInfo($0.family).note?.value }
            idle = ([L("只下你用得到的那几类就行。", "Just get the categories you'll actually use.", "使う分類だけダウンロードすれば十分です。")] + notes)
                .joined(separator: L("", " ", ""))
        } else {
            idle = HotDictText.categoryFooter
        }
        return ExtDictDownloadStatus(idle: idle)
    }
}

// MARK: - 已装页（DP2 ⑤）

/// 所有装着的（内置和下载的，含游戏、工业品）按分类分组，只有装了的分类才出组；开关、›、左滑删除和分类页一样。
struct ExtDictInstalledView: View {
    @ObservedObject private var store = ExtDictStore.shared
    @ObservedObject private var deployer = RimeDeployer.shared

    private var deploying: Bool { deployer.state == .deploying }

    var body: some View {
        let groups = HotDictLayout.installedGroups(store.hotEntries(fresh: []))
        List {
            if deploying {
                Section { ExtDictDeployBanner() }
            }
            ForEach(Array(groups.enumerated()), id: \.element.section) { index, group in
                Section {
                    ForEach(group.rows) { entry in HotDictRow(entry: entry) }
                } header: {
                    ExtDictGroupHeader(title: group.section.title, summary: DictGroupText.count(group.rows.count))
                } footer: {
                    if index == groups.count - 1 { footer }
                }
            }
            if groups.isEmpty {
                Section {} footer: {
                    Text(L("还没装词库。回到「热门词库」点一类，下载用得到的。",
                           "No dictionaries installed yet. Go back to Popular dictionaries and pick a category to download from.",
                           "まだ辞書が入っていません。「人気の辞書」に戻って分類を選び、ダウンロードしてください。"))
                }
            }
        }
        .animation(.easeInOut(duration: 0.3), value: deploying)
        .navigationTitle(L("已装", "Installed", "インストール済み"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private var footer: some View {
        ExtDictDownloadStatus(idle: deploying ? HotDictText.deploying
            : L("关掉的不出候选；左滑删除。删掉的内置回到原来的分类，点「恢复」。",
                "Dictionaries that are off don't show up as candidates; swipe left to delete. Deleted built-in ones go back to their category, where you can tap Restore.",
                "オフの辞書の語は候補に出ません。左にスワイプで削除できます。削除した内蔵辞書は元の分類に戻り、「戻す」で戻せます。"))
    }
}

// MARK: - 游戏词库（DG2、DG3）

/// 顶上搜索框和一排分类停住不动；下面「全部」按七组排，平台组露 3 个 +「全部 N 个 ›」；点一类只看那一类、全列出。
/// 搜索在所有分类里找，分「有词库」「只收了游戏名」两组。
struct GameDictsView: View {
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = ExtDictStore.shared
    @ObservedObject private var deployer = RimeDeployer.shared
    @ObservedObject private var auto = DictAutoUpdate.shared
    @State private var query = ""
    /// nil 是「全部」。
    @State private var selected: GamePlatform?

    private var deploying: Bool { deployer.state == .deploying }
    private var searching: Bool { !GameDictLayout.normalized(query).isEmpty }

    var body: some View {
        let entries = store.gameEntries
        List {
            if deploying {
                Section { ExtDictDeployBanner() }
            }
            if searching {
                searchSections(entries)
            } else {
                let groups = GameDictLayout.groups(entries, only: selected)
                ForEach(Array(groups.enumerated()), id: \.element.platform) { index, group in
                    platformSection(group, last: index == groups.count - 1)
                }
            }
        }
        .animation(.easeInOut(duration: 0.3), value: deploying)
        // iPad 宽屏：列表和搜索框最宽 640 居中（和别的设置页一样）；分类一排可以比列表宽，
        // 整页放得下就一行排开、不用滑（iPad 交接说明第 103 条），放不下才和 iPhone 一样滑动。
        .padReadableKeepingState(router.wideLayout)
        .safeAreaInset(edge: .top, spacing: 0) { topBar(entries) }
        .navigationTitle(store.familyInfo("game").name.value)
        .navigationBarTitleDisplayMode(.inline)
        // 没同意隐私政策、「自动更新词库」关着时不拉清单，同意了马上拉（bug #56、复审 AM1）。
        .task(id: router.privacyAgreed) { await store.refreshCatalogOnOpen() }
    }

    // MARK: 顶上：搜索框 + 分类

    private func topBar(_ entries: [GameDictEntry]) -> some View {
        DictSearchBar(text: $query, prompt: L("搜索游戏，如「原神」「LOL」", "Search games, e.g. Genshin, LOL", "ゲームを検索（例：原神、LOL）")) {
            if !searching { chips(entries) }
        }
    }

    /// iPad 宽屏时搜索框、滑动的分类一排和下面的列表一样宽：内容最宽 640 减去左右各 16。
    private static var padRowWidth: CGFloat { DictSearchBar<EmptyView>.padRowWidth }

    @ViewBuilder
    private func chips(_ entries: [GameDictEntry]) -> some View {
        if router.wideLayout {
            // 整页宽度放得下就一行排开、居中，不用滑；放不下（窗口窄）时和列表一样宽、照样滑。
            ViewThatFits(in: .horizontal) {
                chipRow(entries)
                scrollingChips(entries).frame(maxWidth: Self.padRowWidth)
            }
        } else {
            scrollingChips(entries)
        }
    }

    private func scrollingChips(_ entries: [GameDictEntry]) -> some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                chipRow(entries)
            }
            .onChange(of: selected) { value in
                withAnimation { proxy.scrollTo(value?.rawValue ?? "all", anchor: .center) }
            }
        }
    }

    private func chipRow(_ entries: [GameDictEntry]) -> some View {
        let counts = GameDictLayout.counts(entries)
        let platforms = GamePlatform.allCases.filter { (counts[$0] ?? 0) > 0 }
        return HStack(spacing: 8) {
            chip(L("全部", "All", "すべて"), count: entries.count, on: selected == nil) { selected = nil }
                .id("all")
            ForEach(platforms, id: \.self) { platform in
                chip(platform.title, count: counts[platform] ?? 0, on: selected == platform) { selected = platform }
                    .id(platform.rawValue)
            }
        }
    }

    private static let chipPurple = Color(UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0x7D / 255, green: 0x70 / 255, blue: 0xF5 / 255, alpha: 1)
        : UIColor(red: 0x5B / 255, green: 0x4B / 255, blue: 0xE8 / 255, alpha: 1) })

    private func chip(_ title: String, count: Int, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Text(title).font(.system(size: 15, weight: on ? .semibold : .regular))
                Text("\(count)").font(.system(size: 13)).opacity(on ? 0.85 : 1)
                    .foregroundStyle(on ? Color.white : Color.secondary)
            }
            .foregroundStyle(on ? Color.white : Color.primary)
            .padding(.horizontal, 14)
            .frame(height: 32)
            .background(Capsule().fill(on ? Self.chipPurple : Color(.secondarySystemGroupedBackground)))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    // MARK: 分组

    private func platformSection(_ group: GameDictLayout.Group, last: Bool) -> some View {
        Section {
            ForEach(group.rows) { entry in row(entry, label: group.platform == .hot ? hotLabel(entry) : nil) }
            if group.folded {
                Button { selected = group.platform } label: {
                    HStack(spacing: 4) {
                        Text(L("全部 \(group.total) 个", "All \(group.total)", "すべて \(group.total) 個"))
                        Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold))
                    }
                    .font(.system(size: 15))
                    .foregroundStyle(AppColor.purple)
                    .frame(maxWidth: .infinity, alignment: .center)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        } header: {
            ExtDictGroupHeader(title: group.platform.title, summary: groupSummary(group))
        } footer: {
            if last { footer }
        }
    }

    private func groupSummary(_ group: GameDictLayout.Group) -> String {
        guard group.platform == .hot else {
            return DictGroupText.platformSummary(group.platform, total: group.total, installed: group.installed)
        }
        let rows = store.rows(.hot).filter { row in group.rows.contains { $0.id == row.id } }
        let on = enabledSummary(rows)
        return DictGroupText.sectionSummary(installed: rows.count, enabled: on.count, enabledEntries: on.entries)
    }

    /// 热门里第二行先写的平台（「手机、电脑」）：内置的照 ExtDict.builtins，下载的照清单里的 platforms。
    private func hotLabel(_ entry: GameDictEntry) -> String? {
        let platforms = ExtDict.builtins.first { $0.id == entry.id }?.platforms
            ?? (store.catalogItem(entry.id)?.platforms ?? []).compactMap(GamePlatform.init(rawValue:))
        return platforms.isEmpty ? nil : platforms.map(\.title).joined(separator: L("、", ", ", "、"))
    }

    /// 搜索结果第二行先写的分类。
    private func searchLabel(_ entry: GameDictEntry) -> String {
        hotLabel(entry) ?? entry.platform.title
    }

    private var fresh: Set<String> {
        DictUpdatePolicy.newIDs(catalog: store.catalog.dicts.map(\.id), seen: auto.seenIDs)
    }

    /// 行和分类页一样两行字（DP1「游戏」）：装着的「平台 · 约 x 词 · 版本」，没装的「平台 · 约 x 词 · 大小 · 收什么」，不写许可行。
    /// 点行（开关、按钮以外）进详情，看来源和许可（05 许可前提 2）。
    @ViewBuilder
    private func row(_ entry: GameDictEntry, label: String?) -> some View {
        let open = { router.keyboardPath.append(AppRouter.ExtDictPage(id: entry.id)) }
        switch entry.state {
        case .installed:
            if let row = store.rows.first(where: { $0.id == entry.id }) {
                InstalledDictRow(row: row, subtitle: installedSubtitle(row, label: label))
            }
        case .removed:
            OnlineRow(title: entry.name,
                      detail: ([label] + [ExtDictStore.entryText(store.builtinCopies[entry.id]?.entries ?? 0), HotDictText.restorable])
                          .compactMap { $0 }.joined(separator: " · "),
                      open: open) {
                CapsuleButton(title: L("恢复", "Restore", "戻す"), active: !deploying) { store.restore(entry.id) }
            }
        case .available:
            if let item = store.catalogItem(entry.id) {
                OnlineRow(title: item.displayName, isNew: fresh.contains(item.id),
                          detail: HotDictText.onlineDetail(item, platform: label), open: open) {
                    OnlineButton(item: item)
                }
            }
        }
    }

    /// 内置的第二行：「手机 · 约 1,060 词 · 10月31日版」（不写「游戏」）；下载的照旧，要写平台时加在前面。
    private func installedSubtitle(_ row: ExtDictStore.Row, label: String?) -> String? {
        if row.kind == .builtin {
            let copy = store.builtinCopies[row.id]
            return [label, ExtDictStore.entryText(row.entries), copy.map { ExtDictStore.versionText($0.version) }]
                .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        }
        return label.map { $0 + " · " + row.subtitle }
    }

    // MARK: 搜索

    @ViewBuilder
    private func searchSections(_ entries: [GameDictEntry]) -> some View {
        let hits = GameDictLayout.search(query, in: entries)
        let titles = (store.catalog.gameTitles ?? []).filter { GameDictLayout.matches(query, name: $0.name) }
        let names = entries.first { $0.id == "gamenames" }
        if hits.isEmpty && titles.isEmpty {
            Section {} footer: {
                VStack(alignment: .leading, spacing: 12) {
                    Text(L("没有这个游戏。可以回到「导入的词库」从文件导入。",
                           "No game found. You can go back and import a file under Imported dictionaries.",
                           "見つかりませんでした。「読み込んだ辞書」でファイルから読み込めます。"))
                    footer
                }
            }
        } else {
            if !hits.isEmpty {
                Section {
                    ForEach(hits) { entry in row(entry, label: searchLabel(entry)) }
                } header: {
                    ExtDictGroupHeader(title: L("有词库", "With a dictionary", "辞書あり"), summary: countText(hits.count))
                } footer: {
                    if titles.isEmpty { footer }
                }
            }
            if !titles.isEmpty {
                // 「游戏名」那行和下面的游戏放进同一个 ForEach：分开写时两段之间多一条贯穿整张卡的细缝（02 对图 12-06）。
                let first = names.flatMap { names in hits.contains { $0.id == names.id } ? nil : names }
                let items = (first.map { [NameOnlyItem.dict($0)] } ?? []) + titles.map(NameOnlyItem.title)
                Section {
                    ForEach(items) { item in
                        switch item {
                        case .dict(let entry): row(entry, label: nil)
                        case .title(let title): GameTitleRow(title: title)
                        }
                    }
                } header: {
                    ExtDictGroupHeader(title: L("只收了游戏名", "Name only", "名前のみ"), summary: countText(titles.count))
                } footer: {
                    footer
                }
            }
        }
    }

    private func countText(_ count: Int) -> String {
        L("\(count) 个", "\(count)", "\(count) 個")
    }

    /// 「只收了游戏名」那组的一行：「游戏名」词库，或者一个只收了名字的游戏。
    private enum NameOnlyItem: Identifiable {
        case dict(GameDictEntry)
        case title(ExtDictCatalog.GameTitle)

        var id: String {
            switch self {
            case .dict(let entry): return "dict:" + entry.id
            case .title(let title): return "title:" + title.name
            }
        }
    }

    private var footer: some View {
        ExtDictDownloadStatus(idle: store.familyInfo("game").note?.value ?? "")
    }
}

import SwiftUI

// T109 热门词库按分类分组（design/dict-groups/说明.md，DG1–DG3）。
// 首页四组在 ExtDictViews.swift 的 HotDictsView；这里是收进二级页的两页：游戏词库（②）、工业品（③），和几页共用的小部件。
// 行的样子照旧：装着的用 ExtDictRow，没装的用 OnlineRow。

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
                Text(summary).font(.system(size: 13)).foregroundStyle(.secondary)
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
private struct InstalledDictRow: View {
    let row: ExtDictStore.Row
    var subtitle: String?
    var name: String?
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = ExtDictStore.shared
    @ObservedObject private var deployer = RimeDeployer.shared
    @ObservedObject private var auto = DictAutoUpdate.shared

    var body: some View {
        var shown = row
        if let subtitle { shown.subtitle = subtitle }
        if let name { shown.name = name }
        let deploying = deployer.state == .deploying
        return ExtDictRow(row: shown, disabled: deploying, justUpdated: auto.recentIDs.contains(row.id)) {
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
        // 没同意隐私政策时不拉清单，同意了马上拉（bug #56）。
        .task(id: router.privacyAgreed) { if router.privacyAgreed { await store.refreshCatalog() } }
    }

    // MARK: 顶上：搜索框 + 分类

    private func topBar(_ entries: [GameDictEntry]) -> some View {
        VStack(spacing: 10) {
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass").font(.system(size: 15)).foregroundStyle(.secondary)
                TextField(L("搜索游戏，如「原神」「LOL」", "Search games, e.g. Genshin, LOL", "ゲームを検索（例：原神、LOL）"), text: $query)
                    .font(.system(size: 16))
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                if !query.isEmpty {
                    Button { query = "" } label: {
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
            if !searching { chips(entries) }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 10)
        .background(Color(.systemGroupedBackground))
    }

    /// iPad 宽屏时搜索框、滑动的分类一排和下面的列表一样宽：内容最宽 640 减去左右各 16。
    private static let padRowWidth = PadWidth.content - 32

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

    @ViewBuilder
    private func row(_ entry: GameDictEntry, label: String?) -> some View {
        switch entry.state {
        case .installed:
            if let row = store.rows.first(where: { $0.id == entry.id }) {
                InstalledDictRow(row: row, subtitle: installedSubtitle(row, label: label))
            }
        case .removed:
            OnlineRow(title: entry.name,
                      detail: ([label] + [ExtDictStore.entryText(store.builtinCopies[entry.id]?.entries ?? 0)]).compactMap { $0 }.joined(separator: " · "),
                      license: L("内置词库 · 删掉后可以恢复", "Built in · can be restored", "内蔵辞書 · 削除後も戻せます")) {
                CapsuleButton(title: L("恢复", "Restore", "戻す"), active: !deploying) { store.restore(entry.id) }
            }
        case .available:
            if let item = store.catalogItem(entry.id) {
                OnlineRow(title: item.displayName, isNew: fresh.contains(item.id),
                          detail: ([label] + [ExtDictStore.entryText(item.entries), ExtDictStore.sizeText(item.size)]).compactMap { $0 }.joined(separator: " · "),
                          license: item.summary?.value) {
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
                        case .title(let title): titleRow(title, dictName: names?.name)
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

    private func titleRow(_ title: ExtDictCatalog.GameTitle, dictName: String?) -> some View {
        let platform = GamePlatform(rawValue: title.platform)?.title ?? ""
        let dict = dictName ?? L("游戏名", "Game titles", "ゲームタイトル")
        return VStack(alignment: .leading, spacing: 3) {
            Text(title.name).font(.system(size: 17))
            Text([platform, L("装上「\(dict)」就能打出这个名字", "Install “\(dict)” to type this name", "「\(dict)」を入れるとこの名前を入力できます")]
                .filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.system(size: 13)).foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }

    private var footer: some View {
        ExtDictDownloadStatus(idle: store.familyInfo("game").note?.value ?? "")
    }
}

// MARK: - 工业品（DG1 ③）

/// 「已装」：下好的（名字去掉「工业品·」），开关、左滑删除；「可以下载」：其余的；页底来源那句；再下面「下载其余 N 个」排队一个一个下。
struct FamilyDictsView: View {
    let family: String
    @EnvironmentObject private var router: AppRouter
    @ObservedObject var store = ExtDictStore.shared
    @ObservedObject var deployer = RimeDeployer.shared

    private var deploying: Bool { deployer.state == .deploying }

    var body: some View {
        let info = store.familyInfo(family)
        let rows = store.rows(.hot).filter { store.family(of: $0.id) == family && !store.settling.contains($0.id) }
        // 刚下完、等部署的还留在「可以下载」里，按钮写「部署中」；部署完再挪到「已装」。
        let available = store.catalog.dicts.filter { $0.familyID == family && !store.showsInstalled($0.id) }
        let rest = available.filter { store.downloads[$0.id] == nil && !store.isQueued($0.id) && !store.isDownloaded($0.id)
            && ExtDictCatalog.downloadURL($0) != nil }
        List {
            // 部署提示统一放在最上面（用户 12-06）。
            if deploying {
                Section { ExtDictDeployBanner() }
            }
            if !rows.isEmpty {
                Section {
                    ForEach(rows) { row in InstalledDictRow(row: row, name: DictGroupText.stripFamilyPrefix(name(row))) }
                } header: {
                    let on = enabledSummary(rows)
                    ExtDictGroupHeader(title: L("已装 · \(on.count) 个，约 ", "Installed · \(on.count), about ", "インストール済み · \(on.count) 個、約 ")
                                       + ExtDictStore.wordsText(on.entries))
                } footer: {
                    if available.isEmpty { note(info) }
                }
            }
            if !available.isEmpty {
                Section {
                    ForEach(available) { item in
                        OnlineRow(title: DictGroupText.stripFamilyPrefix(item.displayName),
                                  detail: ExtDictStore.entryText(item.entries) + " · " + ExtDictStore.sizeText(item.size), license: nil) {
                            OnlineButton(item: item)
                        }
                    }
                } header: {
                    ExtDictGroupHeader(title: L("可以下载", "Available to download", "ダウンロードできる辞書"))
                } footer: {
                    note(info)
                }
            }
            if !rest.isEmpty {
                Section {
                    Button { if router.allowsDictNetwork() { store.downloadAll(rest) } } label: {
                        Text(L("下载其余 \(rest.count) 个（约 \(ExtDictStore.sizeText(rest.reduce(0) { $0 + $1.size }))）",
                               "Download the other \(rest.count) (about \(ExtDictStore.sizeText(rest.reduce(0) { $0 + $1.size })))",
                               "残りの \(rest.count) 個をダウンロード（約 \(ExtDictStore.sizeText(rest.reduce(0) { $0 + $1.size }))）"))
                            .font(.system(size: 17))
                            .foregroundStyle(AppColor.purple)
                            .frame(maxWidth: .infinity, alignment: .center)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                } footer: {
                    Text(L("只下你用得到的那几类就行。", "Just get the categories you'll actually use.", "使う分類だけダウンロードすれば十分です。"))
                }
            }
        }
        .animation(.easeInOut(duration: 0.3), value: deploying)
        .navigationTitle(info.name.value)
        .navigationBarTitleDisplayMode(.inline)
        // 没同意隐私政策时不拉清单，同意了马上拉（bug #56）。
        .task(id: router.privacyAgreed) { if router.privacyAgreed { await store.refreshCatalog() } }
    }

    /// 下载的记录里存的是中文名；清单里有就用当前语言的。
    private func name(_ row: ExtDictStore.Row) -> String {
        store.catalogItem(row.id)?.displayName ?? row.name
    }

    private func note(_ info: ExtDictCatalog.Family) -> some View {
        ExtDictDownloadStatus(idle: info.note?.value ?? "")
    }
}

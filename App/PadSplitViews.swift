import SwiftUI

// iPad 宽屏的两栏（PA2、PA3、PA4 ⑧）：左边列表、右边内容，和系统设置 App 一样。左栏竖屏 330 宽。
// 右边打开的页面内容照 iPhone，最宽 640（解锁页 560）居中。

// MARK: - 提示词（PA2 ③）

/// iPad 宽屏「提示词」标签：左边润色风格、问答风格列表（图钉、默认、本周次数，选中那一行紫底白字），右边直接是编辑页。
/// 右上「编辑」「＋」照旧，拖动排序就是 AI 栏的顺序。
struct PromptsSplitView: View {
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var router: AppRouter
    @State private var choosesNewKind = false
    /// 竖屏也两栏并排（PA4 ⑧），不把左栏收成浮层。
    @State private var columns: NavigationSplitViewVisibility = .all
    @State private var windowWidth: CGFloat = 1180

    typealias Selection = AppRouter.PromptSelection

    /// 右边正在编辑的那条。放在 router 里（0.99 复审 S5、S7）：先切到别的标签再拉窄，这个标签没了也收不到 onDisappear，
    /// 由 RootView 拉窄时统一收拾（见 RootView.leaveWidePrompts）。
    private var selection: Selection? {
        get { router.promptSelection }
        nonmutating set { router.promptSelection = newValue }
    }
    /// 「＋」刚加的那条：什么都没填就换到别的、拉窄，去掉它（NewPromptCleanup）。
    private var added: Selection? {
        get { router.promptAdded }
        nonmutating set { router.promptAdded = newValue }
    }

    var body: some View {
        NavigationSplitView(columnVisibility: $columns) {
            sidebar
                .navigationSplitViewColumnWidth(PadWidth.sidebar(windowWidth))
        } detail: {
            NavigationStack { detail }
        }
        .navigationSplitViewStyle(.balanced)
        .readWidth($windowWidth)
        .tint(DashColor.ai)
        .onAppear {
            takeHandoff()
            selectDefault()
        }
        .onChange(of: router.promptHandoff) { _ in takeHandoff() }
        // 拉窄时这个标签没了：刚新建、什么都没填的那条去掉、「AI 优化」取消，在 RootView 拉窄时统一做（0.99 复审 Q6、S5、S7）。
        // 左边换了一条（含这条被删）时原来那条的「AI 优化」取消，见 AppRouter.promptSelection。
        .onChange(of: selection) { _ in dropAddedIfLeft() }
        .onChange(of: store.settings.styles.map(\.id)) { _ in keepSelectionValid() }
        .onChange(of: store.settings.answerStyles.map(\.id)) { _ in keepSelectionValid() }
        // enclave://prompts-answer：右边打开默认的问答风格。
        .onChange(of: router.promptKind) { kind in
            guard kind == .answer else { return }
            router.promptKind = .polish
            if let id = store.settings.selectedAnswerStyle?.id ?? store.settings.answerStyles.first?.id {
                selection = Selection(id: id, answer: true)
            }
        }
    }

    private var sidebar: some View {
        List {
            PromptListSections(answer: false, settings: $store.settings) { selection = Selection(id: $0, answer: false) }
            PromptListSections(answer: true, settings: $store.settings) { selection = Selection(id: $0, answer: true) }
            DeletedPresetsSection(settings: $store.settings)
        }
        .environment(\.selectedPromptID, selection?.id)
        .environment(\.padSplit, true)
        .pinnedTabTitle(caption: caption, title: L("提示词", "Prompts", "プロンプト")) {
            EmptyView()
        } trailing: {
            EditButton()
                .environment(\.locale, Loc.locale)
            Button { choosesNewKind = true } label: {
                Image(systemName: "plus").font(.title3)
            }
            .accessibilityLabel(L("添加", "Add", "追加"))
            // 挂在「＋」上：iPad 上弹框的箭头指着这个按钮（挂在整个列表上时指在左栏中间）。
            .confirmationDialog(L("添加哪一种？", "Add which kind?", "どちらを追加しますか？"), isPresented: $choosesNewKind, titleVisibility: .visible) {
                Button(L("润色风格", "Polish style", "整えるスタイル")) { add(answer: false) }
                Button(L("问答风格", "Answer style", "回答スタイル")) { add(answer: true) }
            }
        }
        .navigationTitle(L("提示词", "Prompts", "プロンプト"))
        .tabRootPage()
    }

    @ViewBuilder
    private var detail: some View {
        if let selection, let binding = styleBinding(selection) {
            Group {
                if selection.answer {
                    AnswerStyleEditor(style: binding, settings: $store.settings)
                } else {
                    StyleEditor(style: binding, settings: $store.settings)
                }
            }
            .id(selection)
            .padReadable()
        } else {
            SplitPlaceholder(systemImage: "text.quote", text: L("选左边的一个风格来编辑", "Choose a style on the left to edit", "左のスタイルを選んで編集"))
        }
    }

    /// 按 id 找，不按下标：编辑页里删掉这条后，旧的绑定不会越界。
    private func styleBinding(_ selection: Selection) -> Binding<StylePreset>? {
        let list = selection.answer ? store.settings.answerStyles : store.settings.styles
        guard let current = list.first(where: { $0.id == selection.id }) else { return nil }
        return Binding(get: {
            let list = selection.answer ? store.settings.answerStyles : store.settings.styles
            return list.first { $0.id == selection.id } ?? current
        }, set: { style in
            if selection.answer {
                if let index = store.settings.answerStyles.firstIndex(where: { $0.id == selection.id }) { store.settings.answerStyles[index] = style }
            } else {
                if let index = store.settings.styles.firstIndex(where: { $0.id == selection.id }) { store.settings.styles[index] = style }
            }
        })
    }

    private var caption: String {
        let count = store.settings.styles.count + store.settings.answerStyles.count
        let pinned = store.settings.pinnedStyles.count
        return L("\(count) 个风格 · \(pinned) 个固定在 AI 栏", "\(count) styles · \(pinned) pinned to the AI bar", "\(count) 個のスタイル・\(pinned) 個を AI バーに固定")
    }

    /// 一进来右边就有内容：默认的润色风格（和系统设置 App 一样总有一项选中）。
    private func selectDefault() {
        guard selection == nil else { return }
        if let id = store.settings.selectedStyle?.id ?? store.settings.styles.first?.id {
            selection = Selection(id: id, answer: false)
        }
    }

    private func keepSelectionValid() {
        guard let current = selection else { return }
        let list = current.answer ? store.settings.answerStyles : store.settings.styles
        if !list.contains(where: { $0.id == current.id }) {
            selection = nil
            selectDefault()
        }
    }

    private func add(answer: Bool) {
        let style = StylePreset(name: answer ? NewPromptCleanup.answerName : NewPromptCleanup.polishName, prompt: "")
        if answer { store.settings.answerStyles.append(style) } else { store.settings.styles.append(style) }
        let new = Selection(id: style.id, answer: answer)
        selection = new
        added = new
    }

    /// 变宽前窄屏正在编辑的那条：右边直接选中它；是刚新建的就记成 added，没填就换到别的照样去掉（0.99 三审 N16，02 定）。
    private func takeHandoff() {
        guard let handoff = router.promptHandoff else { return }
        router.promptHandoff = nil
        let handed = Selection(id: handoff.id, answer: handoff.answer)
        guard styleBinding(handed) != nil else { return }
        if let old = added, old != handed {
            NewPromptCleanup.dropIfBlank(old.id, answer: old.answer, settings: &store.settings)
        }
        added = handoff.added ? handed : nil
        selection = handed
    }

    private func dropAddedIfLeft() {
        guard let added, added != selection else { return }
        self.added = nil
        NewPromptCleanup.dropIfBlank(added.id, answer: added.answer, settings: &store.settings)
    }
}

// MARK: - 历史（PA2 ④）

/// iPad 宽屏「历史」：左边列表（搜索、图例、按天分组，筛选在右上菜单），右边详情：你打的、每一版、用了哪版。
/// 历史记录设置也在右边打开。
struct HistorySplitView: View {
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var store = HistoryStore.shared
    @State private var columns: NavigationSplitViewVisibility = .all
    @State private var windowWidth: CGFloat = 1180

    var body: some View {
        NavigationSplitView(columnVisibility: $columns) {
            HistoryListView()
                .environment(\.padSplit, true)
                .padSidebarTop()
                .navigationSplitViewColumnWidth(PadWidth.sidebar(windowWidth))
        } detail: {
            NavigationStack(path: $router.historyPath) {
                Group {
                    if let id = router.historySelection, store.entry(id) != nil {
                        HistoryDetailView(id: id).id(id)
                    } else {
                        SplitPlaceholder(systemImage: "clock", text: L("选左边的一条记录看详情", "Choose a record on the left", "左の記録を選んで詳細を表示"))
                    }
                }
                .padReadable()
                .padDetailRootTop()
                .navigationDestination(for: AppRouter.HistoryPage.self) { page in
                    Group {
                        switch page {
                        case .detail(let id): HistoryDetailView(id: id)
                        case .settings: HistorySettingsView()
                        }
                    }
                    .padReadable()
                }
            }
        }
        .navigationSplitViewStyle(.balanced)
        .readWidth($windowWidth)
    }
}

// MARK: - 设置（PA3 ⑤）

/// iPad 宽屏「设置」：左边就是 iPhone 的设置列表（一行不少），右边打开选中的那一页；点 AI 卡片右边是解锁页。
/// 路径还是 router.settingsPath：第一项是左边选中的那一行，后面是右边往里推的页面。变窄时就是一列里的路径。
struct SettingsSplitView<Sidebar: View, Destination: View>: View {
    @EnvironmentObject private var router: AppRouter
    @ViewBuilder var sidebar: Sidebar
    let destination: (AppRouter.SettingsPage) -> Destination
    @State private var columns: NavigationSplitViewVisibility = .all
    @State private var windowWidth: CGFloat = 1180

    var body: some View {
        NavigationSplitView(columnVisibility: $columns) {
            sidebar
                .environment(\.padSplit, true)
                .padSidebarTop()
                .navigationSplitViewColumnWidth(PadWidth.sidebar(windowWidth))
        } detail: {
            NavigationStack(path: detailPath) {
                Group {
                    if let page = router.settingsPath.first {
                        destination(page).id(page)
                    } else {
                        // 没选时右边是 AI 卡片打开的那一页（内测版没有解锁，是首次设置）。
                        destination(BuiltinAPI.isInternalBuild ? .setup : .unlock)
                    }
                }
                .padDetailRootTop()
                .navigationDestination(for: AppRouter.SettingsPage.self) { destination($0) }
            }
        }
        .navigationSplitViewStyle(.balanced)
        .readWidth($windowWidth)
    }

    /// 右边那一摞：settingsPath 去掉第一项（左边选中的那行）。
    private var detailPath: Binding<[AppRouter.SettingsPage]> {
        Binding(get: { Array(router.settingsPath.dropFirst()) }, set: { pages in
            let root = router.settingsPath.first ?? (BuiltinAPI.isInternalBuild ? .setup : .unlock)
            router.settingsPath = [root] + pages
        })
    }
}

// MARK: - 左栏顶边

/// 右栏一推子页面（出现返回按钮），系统给左栏的导航控制器多加约 64pt 顶上安全区（左栏导航栏一直藏着，
/// 安全区也不是两栏容器给的），返回后也不收回，整个左栏被往下顶（历史、设置都有；12-07 cvbk：明显的问题小版本就修）。
/// 做法：从 UIKit 读左栏导航控制器的顶上安全区和它容器的顶上安全区，左栏改用容器的那个，多出来的那段不要。
/// 例外：竖屏推着页面转横屏再转回来，系统把两栏整体放到了标签栏下沿以上（两栏顶边在标签栏下沿上面），
/// 这时那 64 正好把左栏垫回标签栏下面，保留不减。读的是系统给的安全区，换 iPadOS 大版本时要再看一次。
private struct PadSidebarTop: ViewModifier {
    @State private var top: CGFloat?

    func body(content: Content) -> some View {
        content
            .safeAreaInset(edge: .top, spacing: 0) { Color.clear.frame(height: top ?? 0) }
            .ignoresSafeArea(.container, edges: top == nil ? [] : .top)
            .background(PadSidebarTopReader { if top != $0 { top = $0 } })
    }
}

/// 读左栏该留的顶上安全区。读的是 UIKit 那层的值，不受上面 SwiftUI 改动影响，不会来回跳。
private struct PadSidebarTopReader: UIViewControllerRepresentable {
    let onChange: (CGFloat) -> Void

    func makeUIViewController(context: Context) -> Controller { Controller() }
    func updateUIViewController(_ vc: Controller, context: Context) { vc.onChange = onChange }

    final class Controller: UIViewController {
        var onChange: ((CGFloat) -> Void)?

        override func viewWillAppear(_ animated: Bool) { super.viewWillAppear(animated); report() }
        override func viewDidLayoutSubviews() { super.viewDidLayoutSubviews(); report() }
        override func viewSafeAreaInsetsDidChange() { super.viewSafeAreaInsetsDidChange(); report() }

        private func report() {
            guard let nav = navigationController, let split = nav.splitViewController,
                  let container = nav.view.superview else { return }
            let navTop = nav.view.safeAreaInsets.top
            var top = container.safeAreaInsets.top
            if let tabBar = split.tabBarController?.tabBar, !tabBar.isHidden {
                let splitTop = split.view.convert(split.view.bounds, to: nil).minY
                let tabBottom = tabBar.convert(tabBar.bounds, to: nil).maxY
                if splitTop < tabBottom { top = navTop }
            }
            DispatchQueue.main.async { [onChange] in onChange?(top) }
        }
    }
}

extension View {
    fileprivate func padSidebarTop() -> some View { modifier(PadSidebarTop()) }
}

// MARK: - 右栏根页面顶边

/// 右栏推一页再返回，系统给右栏的导航控制器加的约 54pt 顶上安全区不收回（推之前是 0），
/// 根页面的导航栏和内容整体比推之前低约 44pt（设置「隐私」的标题、历史的占位图都往下掉）。
/// 做法：右栏回到根页面时，用 additionalSafeAreaInsets 把导航控制器多出来的那段抵掉，回到推之前的样子；
/// 一推子页面就放开（子页面保持系统原样）。例外同左栏：两栏顶边在标签栏下沿上面时（推着页面转屏回来）不抵。
private struct PadDetailRootTopFixer: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> Controller { Controller() }
    func updateUIViewController(_ vc: Controller, context: Context) {}

    final class Controller: UIViewController {
        override func viewWillAppear(_ animated: Bool) { super.viewWillAppear(animated); fix() }
        override func viewDidLayoutSubviews() { super.viewDidLayoutSubviews(); fix() }
        override func viewWillDisappear(_ animated: Bool) { super.viewWillDisappear(animated); set(0) }

        private func fix() {
            guard let nav = navigationController, nav.viewControllers.count == 1,
                  let container = nav.view.superview else { return }
            // 不算自己加的那段，免得一改就又算一遍、来回跳。
            let base = nav.view.safeAreaInsets.top - nav.additionalSafeAreaInsets.top
            var extra = max(0, base - container.safeAreaInsets.top)
            if let split = nav.splitViewController, let tabBar = split.tabBarController?.tabBar, !tabBar.isHidden {
                let splitTop = split.view.convert(split.view.bounds, to: nil).minY
                let tabBottom = tabBar.convert(tabBar.bounds, to: nil).maxY
                if splitTop < tabBottom { extra = 0 }
            }
            set(-extra)
        }

        private func set(_ top: CGFloat) {
            guard let nav = navigationController, nav.additionalSafeAreaInsets.top != top else { return }
            nav.additionalSafeAreaInsets.top = top
        }
    }
}

extension View {
    fileprivate func padDetailRootTop() -> some View { background(PadDetailRootTopFixer()) }
}

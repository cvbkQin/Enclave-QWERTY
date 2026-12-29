import StoreKit
import SwiftUI

/// 「接口和提示词」标签（原来的「AI」，R0、R2，11-22）：顶上系统分段「接口 | 提示词」，每次冷启动停在「接口」。
/// 接口：润色、问答各一组系统列表（正在用的配置、最近 20 次、测试连接、在键盘上显示开关）→ 联网搜索 → 键盘里的 AI。
/// 提示词（R2b）：润色风格、问答风格上下两组，带图钉和本周次数；右上「编辑」就地排序、删除，「＋」新建；最下面删掉的预设可加回。
struct AITab: View {
    @EnvironmentObject private var router: AppRouter
    /// iPad 宽屏的「接口」标签（PA1 ②）：固定在接口，没有分段；nil 时照 iPhone 用顶上的分段。
    var segment: AppRouter.AISegment?

    var body: some View {
        NavigationStack(path: $router.aiPath) {
            AIView(fixedSegment: segment)
                .navigationDestination(for: AppRouter.AIPage.self) { page in
                    Group {
                        switch page {
                        case .api(let answer): ModelSettingsView(answer: answer)
                        case .resultKey: ResultKeySettingsView()
                        case .recent(let answer): RecentRequestsView(answer: answer)
                        }
                    }
                    // 子页面内容照 iPhone，iPad 宽屏时最宽 640 居中。宽窄切换时不换视图结构（padReadable 是 if / else），
                    // 不然打开着的接口配置页整页重建，编辑到一半的丢了（0.99 复审 R3）。
                    .padReadableKeepingState(router.wideLayout)
                }
        }
    }
}

#if DEBUG
/// 截图用（-promptsDebug）：提示词停在某个样子。
enum PromptsDebug {
    static var scene: String?
}
#endif

struct AIView: View {
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var router: AppRouter
    /// iPad 宽屏的「接口」标签固定在接口（PA1 ②），不显示「接口 | 提示词」分段。
    var fixedSegment: AppRouter.AISegment?

    private var segment: AppRouter.AISegment { fixedSegment ?? router.aiSegment }
    /// 没同意隐私政策时点「测试连接」：先去同意。
    @State private var needsPrivacy = false
    /// 大陆店面从「禁止」改成「开 / 每次询问」前的确认框（AP4）：选的那一档。
    @State private var pendingWebMode: WebSearchMode?
    /// 测试连接成功、这个地址还没同意过时弹出的确认（P05）。
    @State private var consentEndpoint: ConsentPrompt?
    @State private var recent: [UsageStats.Request] = []
    @State private var answerRecent: [UsageStats.Request] = []
    /// 打开这一条的编辑页：「＋ 新建」之后、截图用（-promptsDebug）。
    @State private var debugEditing: UUID?
    @State private var editingAnswerStyle: UUID?
    /// 「＋」刚加的那条（还开着编辑页）：变宽交给「提示词」标签时告诉它是新建的（0.99 三审 N16）。
    @State private var addedStyle: UUID?
    /// 右上「＋」：先问加润色风格还是问答风格。
    @State private var choosesNewKind = false

    private struct ConsentPrompt: Identifiable {
        let stamp: AIWithdrawal.Stamp
        let endpoint: String
        var id: String { endpoint }
    }

    private var locked: Bool { BuiltinAPI.isInternalBuild }

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if segment == .api && fixedSegment != nil {
                    // iPad「接口」标签（PA1 ②）：润色和键盘里的 AI 在左，问答和联网搜索在右；竖屏一列、最宽 640。
                    PadColumns {
                        apiSection(answer: false)
                        KeyboardAISection()
                    } right: {
                        apiSection(answer: true)
                        webSearchSection
                    }
                } else {
                    List {
                        if segment == .api {
                            apiSection(answer: false)
                            apiSection(answer: true)
                            webSearchSection
                            KeyboardAISection()
                        } else {
                            // 提示词（R2b）：润色风格、问答风格上下两组，不再有第二层分段；右上「编辑」「＋」。
                            PromptListSections(answer: false, settings: $store.settings) { debugEditing = $0 }
                            PromptListSections(answer: true, settings: $store.settings) { editingAnswerStyle = $0 }
                            DeletedPresetsSection(settings: $store.settings)
                        }
                    }
                }
            }
            .tint(DashColor.ai)
            .onAppear { openAnswerWebSearch(proxy) }
            .onChange(of: router.showsAnswerWebSearch) { _ in openAnswerWebSearch(proxy) }
            .onAppear { openAnswerStyles(proxy) }
            .onChange(of: router.promptKind) { _ in openAnswerStyles(proxy) }
        }
        .pinnedTabTitle(caption: caption, title: fixedSegment == .api ? L("接口", "API", "API") : AppRouter.aiTabTitle) {
            if fixedSegment == nil {
                Picker("", selection: $router.aiSegment) {
                    Text(L("接口", "API", "API")).tag(AppRouter.AISegment.api)
                    Text(L("提示词", "Prompts", "プロンプト")).tag(AppRouter.AISegment.prompts)
                }
                .pickerStyle(.segmented)
                .frame(height: 34)
            }
        } trailing: {
            if segment == .prompts {
                // 系统的编辑按钮：自己管 editMode 时拖过一次后再拖、点 ⊖ 都没反应（PH2 的经验）。
                EditButton()
                    .environment(\.locale, Loc.locale)
                Button { choosesNewKind = true } label: {
                    Image(systemName: "plus").font(.title3)
                }
                .accessibilityLabel(L("添加", "Add", "追加"))
            }
        }
        .tint(DashColor.ai)
        .confirmationDialog(L("添加哪一种？", "Add which kind?", "どちらを追加しますか？"), isPresented: $choosesNewKind, titleVisibility: .visible) {
            Button(L("润色风格", "Polish style", "整えるスタイル")) { addStyle(answer: false) }
            Button(L("问答风格", "Answer style", "回答スタイル")) { addStyle(answer: true) }
        }
        .navigationTitle(fixedSegment == .api ? L("接口", "API", "API") : AppRouter.aiTabTitle)
        .tabRootPage()
        .onAppear {
            reloadRecent()
            #if DEBUG
            applyDebugScene()
            #endif
        }
        // 键盘里用过再切回 App：柱子跟着更新。
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in reloadRecent() }
        .onChange(of: store.test) { _ in recent = UsageStats.polishRecent }
        .onChange(of: store.answerTest) { _ in answerRecent = UsageStats.answerRecent }
        .onChange(of: store.test) { test in
            guard case .success = test, let endpoint = ConsentStore.endpoint(of: store.settings.baseURL),
                  !ConsentStore.isConsented(endpoint) else { return }
            guard let state = AIWithdrawal.read(), state.block([endpoint], includeWithdrawn: false) == nil else { return }
            consentEndpoint = ConsentPrompt(stamp: state.stamp([endpoint]), endpoint: endpoint)
        }
        .sheet(item: $consentEndpoint) { prompt in
            ConsentSheet(provider: Provider.detect(store.settings.baseURL).title, endpoint: prompt.endpoint) {
                defer { consentEndpoint = nil }
                guard ConsentStore.endpoint(of: store.settings.baseURL) == prompt.endpoint,
                      PrivacyConsent.isAgreed else { return }
                ConsentStore.grant(prompt.endpoint, expecting: prompt.stamp, dependencies: [prompt.endpoint])
            } later: {
                consentEndpoint = nil
            }
            .presentationDetents([.large])
        }
        .alert(L("打开联网调用？", "Turn on web search?", "ウェブ検索をオンにしますか？"), isPresented: Binding(
            get: { pendingWebMode != nil }, set: { if !$0 { pendingWebMode = nil } })) {
            Button(L("取消", "Cancel", "キャンセル"), role: .cancel) { pendingWebMode = nil }
            Button(L("打开", "Turn On", "オンにする")) {
                store.settings.webSearchMode = pendingWebMode
                pendingWebMode = nil
            }
        } message: {
            if let provider = store.settings.answerSearch {
                Text(L("需要联网时，问题会发给 \(provider.name) 的搜索服务（\(provider.company)）。每次约 0.01 元，从你的 \(provider.name) 账户扣。可以随时改回「禁止」。",
                       "When the web is needed, your question goes to \(provider.name) search (\(provider.company)), billed to your \(provider.name) account. You can switch back to Off at any time.",
                       "ウェブが必要なとき、質問は \(provider.name) の検索サービス（\(provider.company)）に送られ、\(provider.name) のアカウントに課金されます。いつでも「オフ」に戻せます。"))
            }
        }
        .alert(L("用 AI 之前，先同意隐私政策", "Agree to the Privacy Policy to use AI", "AI を使う前にプライバシーポリシーに同意してください"), isPresented: $needsPrivacy) {
            Button(L("取消", "Cancel", "キャンセル"), role: .cancel) {}
            Button(L("阅读并同意", "Read and Agree", "読んで同意する")) { router.showsPrivacyWelcome = true }
        } message: {
            Text(L("同意后才能测试接口和使用 AI。拼音输入不受影响。", "Agree first to test the API and use AI. Pinyin input still works.", "同意すると API のテストと AI が使えます。ピンイン入力はそのまま使えます。"))
        }
        // iPad 变宽：开着的风格编辑页交给「提示词」标签，这边的编辑页清掉（0.99 三审 N16，02 定）。
        .onChange(of: router.wideLayout) { wide in
            if wide { handOffEditingStyle() } else { dropUntakenHandoff() }
        }
        // 「＋ 新建」后没改名也没填内容就返回：这条空的不留。
        .navigationDestination(isPresented: Binding(get: { debugEditing != nil }, set: { if !$0 {
            PromptOptimizer.close(debugEditing)
            NewPromptCleanup.dropIfBlank(debugEditing, answer: false, settings: &store.settings)
            debugEditing = nil
            addedStyle = nil
        } })) {
            if let index = store.settings.styles.firstIndex(where: { $0.id == debugEditing }) {
                StyleEditor(style: $store.settings.styles[index], settings: $store.settings)
            }
        }
        .navigationDestination(isPresented: Binding(get: { editingAnswerStyle != nil }, set: { if !$0 {
            PromptOptimizer.close(editingAnswerStyle)
            NewPromptCleanup.dropIfBlank(editingAnswerStyle, answer: true, settings: &store.settings)
            editingAnswerStyle = nil
            addedStyle = nil
        } })) {
            if let index = store.settings.answerStyles.firstIndex(where: { $0.id == editingAnswerStyle }) {
                AnswerStyleEditor(style: $store.settings.answerStyles[index], settings: $store.settings)
            }
        }
    }

    private func reloadRecent() {
        recent = UsageStats.polishRecent
        answerRecent = UsageStats.answerRecent
    }

    // MARK: 提示词（第 54 条）

    /// 「＋ 添加润色风格 / 问答风格」：先加一条空的，直接进编辑页；什么都没填就返回时去掉（NewPromptCleanup）。
    private func addStyle(answer: Bool) {
        if answer {
            let style = StylePreset(name: NewPromptCleanup.answerName, prompt: "")
            store.settings.answerStyles.append(style)
            editingAnswerStyle = style.id
            addedStyle = style.id
        } else {
            let style = StylePreset(name: NewPromptCleanup.polishName, prompt: "")
            store.settings.styles.append(style)
            debugEditing = style.id
            addedStyle = style.id
        }
    }

    /// iPad 变宽（分屏、台前调度拉宽）时窄屏的风格编辑页开着：交给「提示词」标签右边接着编辑，这边的清掉。
    /// 原来留在「接口」标签里，「提示词」标签右边是默认风格；新建的空风格也一直留在列表里（0.99 三审 N16，02 定）。
    /// 先清 id 再清页面：返回时那段「空的去掉」不会再跑，空的交给「提示词」标签管。
    private func handOffEditingStyle() {
        let editing = debugEditing.map { (id: $0, answer: false) } ?? editingAnswerStyle.map { (id: $0, answer: true) }
        guard let editing else { return }
        router.promptHandoff = AppRouter.PromptHandoff(id: editing.id, answer: editing.answer, added: editing.id == addedStyle)
        debugEditing = nil
        editingAnswerStyle = nil
        addedStyle = nil
    }

    /// 拉宽马上又拉窄，「提示词」标签还没接手：交出去的那条是刚新建的空风格就去掉，不留在列表里（0.99 复审 Q6）；
    /// 它的「AI 优化」没人接手，取消（0.99 复审 S5）。
    private func dropUntakenHandoff() {
        guard let handoff = router.promptHandoff else { return }
        router.promptHandoff = nil
        PromptOptimizer.close(handoff.id)
        if handoff.added { NewPromptCleanup.dropIfBlank(handoff.id, answer: handoff.answer, settings: &store.settings) }
    }

    /// 键盘「去开启」：切到问答页，滚到「联网搜索」。
    private func openAnswerWebSearch(_ proxy: ScrollViewProxy) {
        guard router.showsAnswerWebSearch else { return }
        router.showsAnswerWebSearch = false
        router.aiSegment = .api
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
            withAnimation { proxy.scrollTo("webSearch", anchor: .center) }
        }
    }

    /// enclave://prompts-answer：提示词页滚到「问答风格」那一组。
    private func openAnswerStyles(_ proxy: ScrollViewProxy) {
        guard router.aiSegment == .prompts, router.promptKind == .answer else { return }
        router.promptKind = .polish
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
            withAnimation { proxy.scrollTo("answerStyles", anchor: .top) }
        }
    }

    /// 标题上的灰字：「润色 DeepSeek · 问答 Kimi」，同一个接口时「润色、问答都用 DeepSeek」。
    private var caption: String {
        let polishOn = store.settings.polishEnabled, answerOn = store.settings.answerEnabled
        if !polishOn || !answerOn {
            let polish = polishOn ? L("润色 ", "Polish ", "整える ") + (store.settings.isConfigured ? ProviderName.of(store.settings.baseURL, model: store.settings.model) : L("未配置", "not set up", "未設定"))
                : L("润色已关闭", "Polish off", "整えるはオフ")
            let ask: String = {
                guard answerOn else { return L("问答已关闭", "Q&A off", "質問はオフ") }
                let c = store.settings.forAnswers
                return L("问答 ", "Q&A ", "質問 ") + (!(store.settings.separateAnswer && !store.settings.usesAnswerEndpoint) && c.isConfigured ? ProviderName.of(c.baseURL, model: c.model) : L("未配置", "not set up", "未設定"))
            }()
            return polish + " · " + ask
        }
        guard store.settings.isConfigured else { return L("还没有配置接口", "No API set up yet", "API はまだ設定されていません") }
        let main = ProviderName.of(store.settings.baseURL, model: store.settings.model)
        // 问答单独配、但还没配好：别写成「都用」。
        if store.settings.separateAnswer && !store.settings.usesAnswerEndpoint {
            return L("润色 \(main) · 问答未配置", "Polish \(main) · Q&A not set up", "整える \(main)・質問は未設定")
        }
        guard store.settings.usesAnswerEndpoint else {
            return L("润色、问答都用 \(main)", "Polish & Q&A: \(main)", "整える・質問とも \(main)")
        }
        let ask = ProviderName.of(store.settings.answerBaseURL, model: store.settings.answerModel)
        return L("润色 \(main) · 问答 \(ask)", "Polish \(main) · Q&A \(ask)", "整える \(main)・質問 \(ask)")
    }

    // MARK: 接口（R2，11-22）

    /// 润色、问答各一组系统列表（R2）。润色：正在用的配置 → 最近 20 次 → 测试连接 → 在键盘上显示润色键 → 复制后弹出帮回键。
    /// 问答：和润色用同一个配置 → 正在用的配置 → 最近 20 次 → 测试连接 → 在键盘上显示问答键；用同一个配置时不重复列配置和测试。
    /// 「在键盘上显示…键」关掉时这一组只剩这一行（原来卡片的抽屉收起）。
    @ViewBuilder
    private func apiSection(answer: Bool) -> some View {
        let enabled = answer ? store.settings.answerEnabled : store.settings.polishEnabled
        let ownConfig = !answer || store.settings.separateAnswer
        Section {
            if answer && enabled { SameAPIToggle(locked: locked) }
            if enabled {
                if ownConfig { configRow(answer: answer) }
                recentRow(answer: answer)
                if ownConfig { testRow(answer: answer) }
            }
            Toggle(isOn: Binding(get: { enabled }, set: { on in
                withAnimation {
                    if answer { store.settings.answerEnabled = on } else { store.settings.polishEnabled = on }
                }
            })) {
                Text(answer ? L("在键盘上显示问答键", "Show the Ask key", "キーボードに質問キーを表示")
                            : L("在键盘上显示润色键", "Show the Polish key", "キーボードに整えるキーを表示"))
            }
            .tint(Color(.systemGreen))
            if !answer && enabled { helpAutoToggle }
        } header: {
            Text(answer ? L("问答", "Q&A", "質問") : L("润色", "Polish", "整える"))
        } footer: {
            if !enabled {
                // 润色关了帮回也一起没有（帮回开关方案第 7 节）。
                Text(answer ? L("键盘上不显示问答键。", "The Ask key is hidden on the keyboard.", "キーボードに質問キーを表示しません。")
                            : L("键盘上不显示润色键和帮回。", "The Polish key and Help Reply are hidden on the keyboard.",
                                "キーボードに整えるキーと返信アシストを表示しません。"))
            }
        }
    }

    /// 正在用的配置：名称（服务商）、模型 · 地址，右边绿点「正常」；点进接口配置列表（可换、添加、从剪贴板导入）。
    @ViewBuilder
    private func configRow(answer: Bool) -> some View {
        let ownAnswer = answer && store.settings.separateAnswer
        let configured = ownAnswer ? store.settings.usesAnswerEndpoint : store.settings.isConfigured
        let baseURL = ownAnswer ? store.settings.answerBaseURL : store.settings.baseURL
        let model = ownAnswer ? store.settings.answerModel : store.settings.model
        let usable = answer ? store.settings.answerUsable : store.settings.polishUsable
        let status = cardStatus(answer: answer, ownAnswer: ownAnswer, configured: configured, enabled: true, average: false)
        let keyName = answer ? L("问答键", "the Ask key", "質問キー") : L("润色键", "the Polish key", "整えるキー")
        let missing = ownAnswer ? store.answerMissingModel : store.missingModel
        NavigationLink(value: AppRouter.AIPage.api(answer: ownAnswer)) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    if configured {
                        Text(store.currentSavedAPI(answer: ownAnswer)?.name ?? ProviderName.of(baseURL, model: model)).lineLimit(1)
                        Text([model, URL(string: baseURL)?.host ?? baseURL].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                        if !usable && !locked {
                            Text(L("能用之前，键盘上先不显示\(keyName)", "\(keyName.prefix(1).uppercased() + keyName.dropFirst()) stays off the keyboard until this works",
                                   "使えるようになるまで、キーボードに\(keyName)は表示しません"))
                                .font(.footnote)
                                .foregroundStyle(Color(.systemOrange))
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    } else {
                        Text(L("还没有配置", "Not set up yet", "まだ設定されていません")).foregroundStyle(.secondary)
                        Text(locked ? L("查看接口", "View API", "API を見る") : L("去配置", "Set up", "設定する"))
                            .font(.subheadline)
                            .foregroundStyle(DashColor.ai)
                    }
                }
                Spacer(minLength: 8)
                if configured {
                    HStack(spacing: 5) {
                        if let dot = status.dot { Circle().fill(dot).frame(width: 7, height: 7) }
                        Text(status.text).lineLimit(1)
                    }
                    .font(.subheadline)
                    .foregroundStyle(status.color)
                }
            }
            .padding(.vertical, 2)
        }
        if !locked, let missing {
            missingModelTip(missing) { router.aiPath.append(AppRouter.AIPage.api(answer: ownAnswer)) }
                .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
        }
    }

    /// 最近 20 次：「19 次成功 · 平均 1.0 秒」和小柱，点进「最近 20 次」页。
    private func recentRow(answer: Bool) -> some View {
        let requests = answer ? answerRecent : recent
        let ok = requests.filter(\.ok)
        let average = ok.isEmpty ? nil : Double(ok.reduce(0) { $0 + $1.ms }) / Double(ok.count) / 1000
        var detail = requests.isEmpty ? L("还没有调用记录", "No requests yet", "まだ呼び出しはありません")
            : L("\(ok.count) 次成功", "\(ok.count) OK", "\(ok.count) 回成功")
        if let average {
            detail += " · " + L("平均 \(String(format: "%.1f", average)) 秒", "avg \(String(format: "%.1f", average)) s", "平均 \(String(format: "%.1f", average)) 秒")
        }
        return NavigationLink(value: AppRouter.AIPage.recent(answer: answer)) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L("最近 \(UsageStats.recentLimit) 次", "Last \(UsageStats.recentLimit)", "直近 \(UsageStats.recentLimit) 回"))
                    Text(detail).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 8)
                if !requests.isEmpty { MiniBars(requests: Array(requests.suffix(12))) }
            }
            .padding(.vertical, 2)
        }
    }

    /// 「测试连接」文字按钮；没同意隐私政策时先去同意。
    private func testRow(answer: Bool) -> some View {
        let ownAnswer = answer && store.settings.separateAnswer
        let configured = ownAnswer ? store.settings.usesAnswerEndpoint : store.settings.isConfigured
        let state = ownAnswer ? store.answerTest : store.test
        return Button {
            if router.privacyAgreed {
                store.startTest(answer: ownAnswer)
            } else {
                needsPrivacy = true
            }
        } label: {
            HStack(spacing: 8) {
                Text(L("测试连接", "Test Connection", "接続テスト"))
                if state == .running { ProgressView().controlSize(.small) }
            }
        }
        .disabled(!configured || state == .running)
    }

    /// 复制后弹出帮回键（帮回入口 v2，原「帮回自动判断」）：跟在润色组里，润色关掉时一起收起。
    /// 和键盘上润色 ⌄ 里帮回那行的📌是同一个开关。
    private var helpAutoToggle: some View {
        Toggle(isOn: $store.settings.helpAuto) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L("复制后弹出帮回键", "Show Help Reply key after copying", "コピー後に返信アシストキーを表示"))
                Text(L("刚复制别人的话时，问答键右边弹出「帮回」。关掉后，润色键换成帮回图标，输入框空着时点润色就是帮回。",
                       "Right after you copy someone's message, a Help Reply key pops up next to the Ask key. When off, the Polish key shows the Help Reply icon instead, and tapping it with an empty field starts Help Reply.",
                       "相手のメッセージをコピーした直後、質問キーの右に「返信」キーが出ます。オフにすると、整えるキーが返信アシストのアイコンに変わり、入力欄が空のときにタップすると返信アシストになります。"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .tint(Color(.systemGreen))
    }

    /// 卡片头的状态行。
    private func cardStatus(answer: Bool, ownAnswer: Bool, configured: Bool, enabled: Bool, average showsAverage: Bool = true) -> (text: String, color: Color, dot: Color?) {
        let gray = Color.secondary, green = DashColor.ok, orange = Color(hex: 0xEA580C)
        guard enabled else {
            // 润色关了帮回也一起没有（帮回开关方案第 7 节）。
            return answer
                ? (L("已关闭 · 键盘上不显示问答键", "Off · Ask key hidden on the keyboard", "オフ・キーボードに質問キーを表示しません"), gray, nil)
                : (L("已关闭 · 键盘上不显示润色键和帮回", "Off · Polish key and Help Reply hidden on the keyboard",
                     "オフ・キーボードに整えるキーと返信アシストを表示しません"), gray, nil)
        }
        if !configured {
            return (L("还没有配置", "Not set up", "未設定"), orange, orange)
        }
        let state = ownAnswer ? store.answerTest : store.test
        let requests = answer ? answerRecent : recent
        let config = answer ? store.settings.forAnswers : store.settings
        func normal(_ seconds: Double?) -> (String, Color, Color?) {
            let text = L("正常", "Working", "正常")
            guard showsAverage, let seconds else { return (text, green, green) }
            return (text + " · " + L("平均 \(String(format: "%.1f", seconds)) 秒", "avg \(String(format: "%.1f", seconds)) s", "平均 \(String(format: "%.1f", seconds)) 秒"), green, green)
        }
        let average: Double? = {
            let ok = requests.filter(\.ok)
            return ok.isEmpty ? nil : Double(ok.reduce(0) { $0 + $1.ms }) / Double(ok.count) / 1000
        }()
        switch state {
        case .running: return (L("正在测试…", "Testing…", "テスト中…"), orange, orange)
        case .failure: return (failedText(answer: answer), orange, orange)
        case .success(_, let seconds): return normal(average ?? seconds)
        case .idle: break
        }
        switch EnclaveSettings.testOK(baseURL: config.baseURL, model: config.model) {
        case false?: return (failedText(answer: answer), orange, orange)
        case true?: return normal(average)
        case nil: break
        }
        if requests.last?.ok == true { return normal(average) }
        return (L("还没测试", "Not tested", "未テスト"), gray, Color(.systemGray3))
    }

    /// 「测试没通过 · Key 无效」：润色知道失败原因，问答只写测试没通过。
    private func failedText(answer: Bool) -> String {
        let head = L("测试没通过", "Test failed", "テスト失敗")
        guard !answer, let failure = store.testFailure else { return head }
        switch failure {
        case .unauthorized: return head + " · " + L("Key 无效", "invalid key", "キーが無効")
        case .noBalance: return head + " · " + L("余额不足", "no balance", "残高不足")
        case .network: return head + " · " + L("连不上", "can't connect", "接続できません")
        case .other: return head
        }
    }

    /// 接口卡里的统计和 20 根小柱，点了进「最近 20 次」。还没有记录时只写一行灰字。
    @ViewBuilder
    private func recentSummary(_ requests: [UsageStats.Request], answer: Bool) -> some View {
        let open = { router.aiPath.append(AppRouter.AIPage.recent(answer: answer)) }
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                if requests.isEmpty {
                    Text(L("还没有调用记录", "No requests yet", "まだ呼び出しはありません")).font(.system(size: 14)).foregroundStyle(.secondary)
                } else {
                    RecentStatsText(requests: requests, slowest: false)
                }
                Spacer(minLength: 6)
                Button(action: open) {
                    Text(L("最近 \(UsageStats.recentLimit) 次 ›", "Last \(UsageStats.recentLimit) ›", "直近 \(UsageStats.recentLimit) 回 ›"))
                        .font(.system(size: 14)).foregroundStyle(DashColor.ai)
                }
                .buttonStyle(.plain)
            }
            if !requests.isEmpty {
                RecentBars(requests: requests, height: 30)
                    .contentShape(Rectangle())
                    .onTapGesture(perform: open)
            }
        }
        .padding(.top, 2)
    }

    /// 右上状态：● 连接正常 · 0.8 秒 / 连不上 / 还没测试。测试刚失败时下面红字写原因。
    private func status(_ ownAnswer: Bool) -> (text: String, color: Color, error: String?) {
        let configured = ownAnswer ? store.settings.usesAnswerEndpoint : store.settings.isConfigured
        guard configured else { return (L("未配置", "Not set up", "未設定"), DashColor.system, nil) }
        let state = ownAnswer ? store.answerTest : store.test
        let requests = ownAnswer ? answerRecent : recent
        func connected(_ seconds: Double?) -> (String, Color, String?) {
            let text = L("连接正常", "Connected", "接続 OK")
            guard let seconds else { return (text, DashColor.ok, nil) }
            return (text + " · " + L("\(String(format: "%.1f", seconds)) 秒", "\(String(format: "%.1f", seconds)) s", "\(String(format: "%.1f", seconds)) 秒"), DashColor.ok, nil)
        }
        let failed = L("连不上", "Can't connect", "接続できません")
        switch state {
        case .running: return (L("正在测试…", "Testing…", "テスト中…"), .orange, nil)
        case .failure(let message): return (failed, .red, message)
        case .success(_, let seconds): return connected(seconds)
        case .idle: break
        }
        if let last = requests.last {
            return last.ok ? connected(Double(last.ms) / 1000) : (L("最近一次失败", "Last request failed", "直近は失敗"), .red, nil)
        }
        if !ownAnswer {
            switch store.lastTestOK {
            case true?: return connected(nil)
            case false?: return (failed, .red, nil)
            case nil: break
            }
        }
        return (L("还没测试", "Not tested", "未テスト"), DashColor.system, nil)
    }

    /// 接口卡里的橙色提示（ML5）：连得上，但服务商的列表里已经没有这个模型。「选择其他模型」进接口详情。
    private func missingModelTip(_ model: String, choose: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Color(hex: 0xFF9500))
                Text(L("服务商的模型列表里没有 \(model)，这个模型可能已下线。现在仍能连接，但随时可能停止服务。",
                       "\(model) isn't in the provider's model list and may be retired. It still connects for now but could stop working anytime.",
                       "サービスのモデル一覧に \(model) がありません。提供終了の可能性があります。今は接続できますが、いつ停止するかわかりません。"))
                    .font(.footnote)
                    .foregroundStyle(Color(light: 0x7C2D12, dark: 0xFDBA74))
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button(action: choose) {
                Text(L("选择其他模型", "Choose another model", "別のモデルを選ぶ"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color(hex: 0xC2410C))
                    .padding(.horizontal, 14)
                    .frame(height: 32)
                    .background(Capsule().fill(Color(.systemBackground)))
                    .overlay(Capsule().stroke(Color(hex: 0xFF9500), lineWidth: 1))
            }
            .buttonStyle(.plain)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color(light: 0xFFF4E5, dark: 0x3A2810)))
    }

    // MARK: 联网搜索

    /// 联网搜索（AP2–AP4 + QP1）：上面「联网调用」三段，下面「调用偏好」5 档条。问答接口不能联网时整组变灰，设置值保留。
    private var webSearchSection: some View {
        let provider = store.settings.answerSearch
        return Section {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 10) {
                    Text(L("联网调用", "Web search", "ウェブ検索")).font(.system(size: 17, weight: .semibold))
                    Picker("", selection: Binding(
                        get: { store.settings.webSearchMode ?? .off },
                        set: { mode in
                            // 大陆店面从「禁止」改成可以联网，先确认；改回「禁止」不用。
                            if Storefront.isMainlandChina, mode != .off, (store.settings.webSearchMode ?? .off) == .off {
                                pendingWebMode = mode
                            } else {
                                store.settings.webSearchMode = mode
                            }
                        })) {
                        ForEach(WebSearchMode.allCases) { Text($0.title).tag($0) }
                    }
                    .pickerStyle(.segmented)
                }
                Divider()
                SearchTendencyCard(settings: $store.settings)
            }
            .padding(.vertical, 6)
            .opacity(!store.settings.answerEnabled ? 0.38 : provider == nil ? 0.45 : 1)
            .saturation(store.settings.answerEnabled ? 1 : 0)
            .disabled(provider == nil || !store.settings.answerEnabled)
            .animation(.easeInOut(duration: 0.45), value: store.settings.answerEnabled)
        } header: {
            Text(L("问答 · 联网搜索", "Q&A · Web search", "質問・ウェブ検索"))
        } footer: {
            if store.settings.answerEnabled {
                Text(webSearchFooter(provider))
            } else {
                Text(L("问答已关闭：上面的联网设置先不生效，打开后照旧。", "Q&A is off: these web settings don't apply until you turn it back on.", "質問はオフです。下のウェブ設定はオンに戻すまで効きません。"))
            }
        }
        .id("webSearch")
    }

    private func webSearchFooter(_ provider: SearchProvider?) -> String {
        guard let provider else {
            let name = ProviderName.of(store.settings.forAnswers.baseURL, model: store.settings.forAnswers.model)
            return L("\(name) 不能联网，问答只用模型自己的知识。想联网，请选通义千问、Kimi、智谱 GLM 或腾讯混元。", "\(name) can't search the web, so answers use only the model's own knowledge. To search, choose Qwen, Kimi, Zhipu GLM or Tencent Hunyuan.", "\(name) はウェブ検索できないため、回答はモデル自身の知識だけを使います。検索するには Qwen・Kimi・Zhipu GLM・Tencent Hunyuan を選んでください。")
        }
        let lead = L("只对问答有效。", "Q&A only. ", "質問だけに使います。")
        let mode: String
        switch store.settings.webSearchMode ?? .off {
        case .on: mode = L("需要联网时直接搜；第一次用这家服务商时，键盘上先问你一次。", "When it does, it searches right away; the first time with a provider, the keyboard asks you once.", "必要なときはそのまま検索します。そのサービスを初めて使うときは、キーボードで一度確認します。")
        case .ask: mode = L("需要联网时，键盘上先问你一次，点「允许」才搜。", "When it does, the keyboard asks you first and searches only if you tap Allow.", "必要なときはキーボードで先に確認し、「許可」したときだけ検索します。")
        case .off: mode = L("不联网。遇到要最新信息的问题，键盘上会提示你，可以去开启，也可以直接回答。", "No web search. When a question needs current info, the keyboard tells you, and you can turn it on or answer anyway.", "ウェブ検索はしません。最新情報が必要な質問では、キーボードでお知らせします。オンにするか、そのまま回答できます。")
        }
        let tail = L("\n每次搜索把问题发给 \(provider.name) 的搜索服务，约 ¥0.01，从你的 \(provider.name) 账户扣。润色不调用联网搜索。", "\nEach search sends your question to \(provider.name) search, billed to your \(provider.name) account. Polish never calls web search.", "\n検索のたびに質問を \(provider.name) の検索サービスに送り、\(provider.name) のアカウントに課金されます。整えるではウェブ検索を使いません。")
        return lead + mode + tail
    }

    #if DEBUG
    private func applyDebugScene() {
        guard let scene = PromptsDebug.scene else { return }
        PromptsDebug.scene = scene == "optimized" ? scene : nil
        store.settings.styles = StylePreset.defaults
        switch scene {
        case "missing":
            store.settings.styles.removeAll { $0.name == "正式" || $0.name == "结构" }
        case "empty":
            let blank = StylePreset(name: NewPromptCleanup.polishName, prompt: "")
            store.settings.styles.append(blank)
            debugEditing = blank.id
        case "optimized":
            let custom = StylePreset(name: "客户", prompt: "发给客户的，客气点，别太啰嗦")
            store.settings.styles.append(custom)
            debugEditing = custom.id
        default: break
        }
    }
    #endif
}

/// 润色风格一行下面的一句说明（列表和下拉共用）。
enum PolishPromptSections {
    /// 一句说明：自带的 5 条用固定的说明，自己加的显示提示词内容。
    static func summary(_ style: StylePreset) -> String {
        if let builtIn = StyleSuggestions.builtIn(style), builtIn.prompt == style.prompt {
            switch style.name {
            case "润色": return L("不加额外要求，按原文的语气改顺、改通", "No extra instructions. Smooths the text in its own tone", "追加の指示なし。元の語調のまま読みやすく整えます")
            case "正式": return L("书面、得体、礼貌，适合工作沟通和对外发送", "Written, polite and proper, for work and outside contacts", "書き言葉で丁寧に。仕事や社外向けに")
            case "口语": return L("像本人平时说话一样自然随意", "Natural and casual, the way you talk", "普段話すように自然でカジュアルに")
            case "简短": return L("只留核心意思，能一句说清就一句", "Just the point, in one sentence if possible", "要点だけ。できれば一文で")
            case "结构": return L("提炼关键信息，整理成编号要点", "Pulls out the key points as a numbered list", "要点を抜き出して番号付きで整理")
            default: break
            }
        }
        return style.prompt.isEmpty ? L("不加额外要求，按原文的语气改顺、改通", "No extra instructions. Smooths the text in its own tone", "追加の指示なし。元の語調のまま読みやすく整えます") : style.prompt
    }
}

/// 问答风格内容空着时的说明。
enum AnswerStyleSections {
    static let answerFallback = L("简短直接，几句话说清楚", "Brief and direct, in a few sentences", "短く率直に、数文で")
}

/// 键盘 AI 栏上的「✨」和「名字 ▾」的小样，提示词页和编辑页用。
struct KeyboardChipPreview: View {
    var name: String

    var body: some View {
        HStack(spacing: 5) {
            Image(systemName: "sparkles")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 38, height: 24)
                .background(Capsule().fill(LinearGradient(colors: [Color(hex: 0x4F46E5), Color(hex: 0x7C3AED)], startPoint: .leading, endPoint: .trailing)))
            HStack(spacing: 2) {
                Text(name).lineLimit(1).truncationMode(.tail)
                Image(systemName: "chevron.down").font(.system(size: 7, weight: .bold))
            }
            .font(.system(size: 12))
            .padding(.horizontal, 8)
            .frame(maxWidth: 92)
            .frame(height: 24)
            .background(Capsule().fill(DashColor.card))
            .overlay(Capsule().strokeBorder(Color(.systemGray4), lineWidth: 0.5))
        }
        .fixedSize()
        .accessibilityHidden(true)
    }
}

struct StyleEditor: View {
    @Binding var style: StylePreset
    @Binding var settings: EnclaveSettings
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss
    /// 按风格 id 放在视图外面（见 PromptOptimizer.editing）：iPad 改窗口宽度换了编辑页、切到别的标签再回来，
    /// 「AI 优化」的结果不丢（0.99 复审 Q9、S4）。编辑页真关了由打开它的那一页收（PromptOptimizer.close）。
    @ObservedObject private var optimizer: PromptOptimizer
    @FocusState private var editingPrompt: Bool

    init(style: Binding<StylePreset>, settings: Binding<EnclaveSettings>) {
        _style = style
        _settings = settings
        _optimizer = ObservedObject(wrappedValue: PromptOptimizer.editing(style.wrappedValue.id))
    }

    private var builtIn: StylePreset? { StyleSuggestions.builtIn(style) }

    var body: some View {
        Form {
            Section {
                HStack(spacing: 8) {
                    TextField(L("名称", "Name", "名前"), text: $style.name)
                    Text(L("键盘上显示", "On keyboard", "キーボード")).font(.caption).foregroundStyle(.secondary)
                    KeyboardChipPreview(name: style.displayName)
                }
            } header: {
                Text(L("名称", "Name", "名前"))
            } footer: {
                Text(L("显示在键盘 ✨ 旁边和「润色风格 ⌄」的下拉里，四个字以内最好。", "Shown next to ✨ on the keyboard and in its polish style ⌄ menu. Keep it short.", "キーボードの ✨ の横と「整えるスタイル ⌄」のメニューに表示されます。短めがおすすめです。"))
            }
            Section {
                TextEditor(text: $style.prompt)
                    .focused($editingPrompt)
                    .frame(minHeight: 120)
                    .overlay(alignment: .topLeading) {
                        if style.prompt.isEmpty {
                            Text(L("比如：翻成日语，发给客户，客气一点", "e.g. Translate into Japanese for a client, keep it polite", "例：日本語に訳して、お客様向けに丁寧に"))
                                .foregroundStyle(.tertiary)
                                .padding(.top, 8)
                                .padding(.leading, 5)
                                .allowsHitTesting(false)
                        }
                    }
                PromptOptimizeButton(optimizer: optimizer, prompt: style.prompt, name: style.displayName, answer: false)
            } header: {
                Text(L("提示词内容", "Prompt", "プロンプトの内容"))
            } footer: {
                Text(L("写清楚场景和要求，什么都可以写，比如「翻成日语，发给客户，客气一点」。每次点 ✨ 都会带上。", "Describe the situation and what you want. Anything goes, like \"translate into Japanese for a client, keep it polite\". It's sent every time you tap ✨.", "場面と要望をはっきり書きます。何でも書けます（例：「日本語に訳して、お客様向けに丁寧に」）。✨ をタップするたびに送られます。"))
            }
            if let result = optimizer.result {
                PromptOptimizedSection(optimizer: optimizer, result: result, prompt: $style.prompt)
            }
            Section {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 4) {
                        Image(systemName: "sparkle")
                        Text(L("建议", "Suggestions", "候補"))
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(AppColor.deepPurple)
                    SuggestionChips(tags: StyleSuggestions.tags(for: style), prompt: $style.prompt)
                    Text(builtIn == nil ? L("点一下加进提示词，再点一下拿掉。自己加的提示词显示通用建议。", "Tap to add to the prompt, tap again to remove. Prompts you added show general suggestions.", "タップでプロンプトに追加、もう一度タップで外します。追加したプロンプトには汎用の候補を表示します。") : L("点一下加进提示词，再点一下拿掉。", "Tap to add to the prompt, tap again to remove.", "タップでプロンプトに追加、もう一度タップで外します。"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                // 和上面分组标题、说明文字对齐。
                .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                .listRowBackground(Color.clear)
            }
            Section {
                if let builtIn {
                    Button(L("恢复这条的默认内容", "Restore default text", "元の内容に戻す")) { style.prompt = builtIn.prompt }
                        .disabled(style.prompt == builtIn.prompt)
                }
                Button(L("设为默认润色风格", "Set as default", "デフォルトにする")) { settings.selectedStyleID = style.id }
                    .disabled(settings.selectedStyle?.id == style.id)
                Button(L("删除这条润色风格", "Delete polish style", "この整えるスタイルを削除"), role: .destructive) {
                    let id = style.id
                    dismiss()
                    // 先退回列表再删，免得正在显示的编辑页绑定到已删除的项。
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                        settings.styles.removeAll { $0.id == id }
                        if settings.selectedStyleID == id { settings.selectedStyleID = nil }
                    }
                }
                .disabled(settings.styles.count <= 1)
            }
        }
        .navigationTitle(L("编辑润色风格", "Edit polish style", "整えるスタイルを編集"))
        .doneEditingButton(editingPrompt)
        .navigationBarTitleDisplayMode(.inline)
        #if DEBUG
        .onAppear {
            guard PromptsDebug.scene == "optimized" else { return }
            PromptsDebug.scene = nil
            optimizer.result = PromptOptimizer.Result(
                prompt: "这段话要发给客户。语气礼貌客气，称呼用「您」；表达简洁，去掉重复和口语词，保留原文里的时间、数字和具体安排。",
                suggestions: ["开头加问候", "结尾加致谢", "先说结论"])
        }
        #endif
    }
}

// MARK: - AI 优化（润色风格 PR2、问答风格 PT4 共用）

/// 提示词框下面一行：「✨ AI 优化」，生成中显示转圈，出错写一行红字。
/// 问答风格（PT4）：第一次带橙色「新」小标签，下面一行灰字说明。
struct PromptOptimizeButton: View {
    @Environment(\.featureBadges) private var badges
    @ObservedObject var optimizer: PromptOptimizer
    let prompt: String
    let name: String
    let answer: Bool
    @EnvironmentObject private var store: AppStore
    @AppStorage("answerOptimizeSeen") private var answerOptimizeSeen = false

    var body: some View {
        let empty = prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        // 按钮和下面的说明 / 红字放在同一行里上下排，中间不要分隔线。
        VStack(alignment: .leading, spacing: 4) {
            Button {
                UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                if answer { answerOptimizeSeen = true }
                if optimizer.running {
                    optimizer.cancel()
                } else {
                    optimizer.run(name: name, prompt: prompt, answer: answer, settings: store.settings, apiKey: store.apiKey)
                }
            } label: {
                HStack(spacing: 6) {
                    if optimizer.running {
                        ProgressView().controlSize(.small)
                        Text(L("AI 正在优化…点一下取消", "Optimizing… tap to cancel", "AI が最適化中…タップでキャンセル"))
                    } else {
                        Image(systemName: "sparkles")
                        Text(answer ? L("AI 优化", "Improve with AI", "AI で改善") : L("AI 优化提示词", "Improve with AI", "AI で改善"))
                        if badges.showsAnswerOptimization(answer: answer, seen: answerOptimizeSeen, running: optimizer.running) {
                            Text(L("新", "New", "新"))
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1.5)
                                .background(Capsule().fill(Color.orange))
                                .fixedSize()
                                .allowsHitTesting(false)
                        }
                    }
                }
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(empty && !optimizer.running ? Color.secondary : AppColor.deepPurple)
            }
            .disabled(empty && !optimizer.running)
            .buttonStyle(.borderless)
            if empty && !optimizer.running {
                Text(L("先写几个字，AI 再帮你改清楚", "Write a few words first, then AI can sharpen it", "数文字書いてから AI で整えられます"))
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)
            } else if answer && !optimizer.running && optimizer.error == nil {
                Text(L("让 AI 把这段要求改得更清楚，和润色提示词一样", "Let AI make these instructions clearer, just like polish prompts", "整えるプロンプトと同じく、AI がこの指示をわかりやすくします"))
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)
            }
            if let error = optimizer.error {
                Text(error).font(.footnote).foregroundStyle(.red)
            }
        }
    }
}

/// AI 给的结果：优化后的整段（「用这一版」替换掉现在的），下面几条还能补的要求（点一下加进去）。
struct PromptOptimizedSection: View {
    @ObservedObject var optimizer: PromptOptimizer
    let result: PromptOptimizer.Result
    @Binding var prompt: String

    var body: some View {
        Section {
            Text(result.prompt)
                .font(.body)
                .ownCopySelectable()
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(AppColor.chipSelectedFill))
                .listRowSeparator(.hidden)
            HStack(spacing: 12) {
                Button(L("用这一版", "Use this", "これを使う")) {
                    prompt = result.prompt
                    optimizer.result = nil
                }
                .buttonStyle(PrimaryButtonStyle())
                Button(L("不用了", "Dismiss", "使わない")) { optimizer.result = nil }
                    .buttonStyle(.borderless)
                    .foregroundStyle(.secondary)
            }
            .listRowSeparator(.hidden)
            if !result.suggestions.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(L("还可以加上", "You could also add", "追加するなら"))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.secondary)
                    // 加进淡紫框里这一版，「用这一版」时一起带上。
                    SuggestionChips(tags: result.suggestions,
                                    prompt: Binding(get: { optimizer.result?.prompt ?? "" },
                                                    set: { optimizer.result?.prompt = $0 }))
                }
                .padding(.vertical, 4)
                .listRowSeparator(.hidden)
            }
        } header: {
            HStack(spacing: 4) {
                Image(systemName: "sparkles")
                Text(L("AI 优化结果", "AI suggestion", "AI の提案"))
            }
        } footer: {
            Text(L("「用这一版」会换掉上面的内容；下面的建议点一下加进这一版。", "\"Use this\" replaces the text above. Tap a suggestion to add it to this version.", "「これを使う」で上の内容を置き換えます。下の候補はタップでこの案に追加します。"))
        }
    }
}

/// 编辑页的「AI 优化」：把名称和提示词（问答风格的「怎么回答」）发给接口页配置的模型，让它改得更清楚具体，另给几条能补的要求。
@MainActor
final class PromptOptimizer: ObservableObject {
    struct Result: Equatable {
        var prompt: String
        var suggestions: [String]
    }

    @Published var result: Result?
    @Published private(set) var running = false
    @Published private(set) var error: String?
    private var task: Task<Void, Never>?

    /// 开着的编辑页用的，按风格 id 记。iPad 改窗口宽度时编辑页从窄屏换到「提示词」标签（或者整页重建）、切到别的标签再回来，
    /// 新的编辑页拿到同一个，正在跑的、还没采用的结果不丢（0.99 复审 Q9、S4）。
    /// 编辑页真关了才取消、不再记着，下次进来和原来一样是空的，跑完也不再记 AI 用量（0.99 复审 S5）：窄屏返回、交给宽屏没人接手
    /// （AIView），宽屏左边换了一条、这条被删（PromptsSplitView），拉窄时宽屏「提示词」标签没了、改界面语言整个 App 重建（RootView）。
    /// 不在编辑页的 onDisappear 里收：切标签也会 onDisappear（原来切一下标签结果就没了，S4）。
    private static var open: [UUID: PromptOptimizer] = [:]

    static func editing(_ styleID: UUID) -> PromptOptimizer {
        if let optimizer = open[styleID] { return optimizer }
        let optimizer = PromptOptimizer()
        open[styleID] = optimizer
        return optimizer
    }

    /// 这条风格的编辑页真关了：取消，不再记着。
    static func close(_ styleID: UUID?) {
        guard let styleID, let optimizer = open.removeValue(forKey: styleID) else { return }
        optimizer.cancel()
    }

    /// 改界面语言整个 App 重建，开着的编辑页都关了；只留 keep（宽屏「提示词」标签右边那条，选中的放在 router 里，重建后还在）。
    static func closeAll(except keep: UUID?) {
        for id in Array(open.keys) where id != keep { close(id) }
    }

    func run(name: String, prompt: String, answer: Bool = false, settings: EnclaveSettings, apiKey: String) {
        error = nil
        result = nil
        // 没同意隐私政策、没配置接口、到期后今天次数用完，都不发请求。
        guard PrivacyConsent.isAgreed else {
            error = L("先在首页同意隐私说明，才能用 AI。", "Agree to the privacy notice on the Home tab first.", "まずホームでプライバシーの説明に同意してください。")
            return
        }
        guard settings.isConfigured else {
            // 键盘里那句是「请先打开飞地输入法 App」，这里已经在 App 里了，直接指到接口页。
            error = L("还没有配置 API，请先在「接口和提示词 › 接口」里填写。", "No API set up yet. Add one under API & Prompts › API.", "API が未設定です。「API とプロンプト › API」で設定してください。")
            return
        }
        guard AIAccess.current.allowsAI else {
            error = L("今天的 AI 次数用完了，明天再试，或在 App 里解锁。", "You've used today's AI uses. Try tomorrow or unlock in the app.", "今日の AI の回数を使い切りました。明日もう一度試すか、アプリで購入してください。")
            return
        }
        running = true
        let client = LLMClient(settings: settings, apiKey: apiKey)
        let messages = Self.messages(name: name, prompt: prompt, answer: answer)
        let start = Date()
        task = Task { [weak self] in
            var raw = ""
            var failure: String?
            var reason: String?
            do {
                for try await piece in client.stream(messages) { raw += piece }
            } catch is CancellationError {
                failure = nil
            } catch {
                failure = errorText(error) {
                    L("出错了（错误 \($0)）。再试一次。", "Something went wrong (error \($0)). Try again.", "エラーが発生しました（エラー \($0)）。もう一度お試しください。")
                }
                reason = UsageStats.Request.Failure.of(error)
            }
            guard let self, !Task.isCancelled else { return }
            self.running = false
            guard client.permit?.valid == true else { self.error = WithdrawalCopy.unavailable; return }
            let ok = failure == nil
            UsageStats.recordRequest(ms: Int(Date().timeIntervalSince(start) * 1000), ok: ok, model: client.settings.model, error: reason)
            if let failure { self.error = failure; return }
            if let parsed = Self.parse(ModelOutput.clean(raw)) {
                self.result = parsed
                AIAccess.recordUse()
            } else {
                self.error = L("模型没按格式回复，再试一次。", "The model's reply wasn't usable. Try again.", "モデルの応答を読み取れませんでした。もう一度試してください。")
            }
        }
    }

    func cancel() {
        task?.cancel()
        task = nil
        running = false
    }

    static func messages(name: String, prompt: String, answer: Bool = false) -> [ChatMessage] {
        if answer { return answerMessages(name: name, prompt: prompt) }
        let system = """
        你是提示词编辑助手。用户在输入法里给「AI 润色」功能写了一条提示词，每次润色时它会和要改的那段文字一起发给模型。
        帮用户把这条提示词改得更清楚、具体、能照着做：
        - 保持用户原来的意图、语气和语言（用户写中文就用中文，写英文就用英文），不要加用户没提过的新要求；
        - 写成给模型的指令，一两句话到一小段，不超过 150 字，不用 markdown、不用标题；
        - 不要写「请润色下面的文字」这类开头，原文会另外附上。
        另外给 2 到 4 条用户还可以补充的要求，每条 12 个字以内，能直接接在提示词后面。
        严格按这个格式输出，不要别的内容：
        【优化后】
        （优化后的提示词）
        【建议】
        - （一条要求）
        - （一条要求）
        """
        return [.system(system), .user("名称：\(name)\n提示词：\(prompt)")]
    }

    /// 问答风格（PT4）：把这段问答风格要求改清楚；建议用问答的（附上出处、不超过三句、举个例子、用中文回答…）。
    static func answerMessages(name: String, prompt: String) -> [ChatMessage] {
        let system = """
        你是提示词编辑助手。用户在输入法里给「AI 问答」功能写了一段问答风格要求，每次提问时它会和问题一起发给模型，规定模型怎么回答。
        帮用户把这段问答风格要求改得更清楚、具体、能照着做：
        - 保持用户原来的意图和语言（用户写中文就用中文，写英文就用英文），不要加用户没提过的新要求；
        - 写成给模型的指令，一两句话到一小段，不超过 150 字，不用 markdown、不用标题；
        - 只说怎么回答（长短、结构、语气、要不要举例或给出处），不要写「请回答下面的问题」这类开头，问题会另外附上。
        另外给 2 到 4 条用户还可以补充的回答要求，比如「附上出处」「不超过三句」「举个例子」「用中文回答」，每条 12 个字以内，能直接接在后面。
        严格按这个格式输出，不要别的内容：
        【优化后】
        （优化后的问答风格要求）
        【建议】
        - （一条要求）
        - （一条要求）
        """
        return [.system(system), .user("名称：\(name)\n问答风格要求：\(prompt)")]
    }

    /// 取出「【优化后】」和「【建议】」两段；没有「【优化后】」就当失败。
    static func parse(_ text: String) -> Result? {
        guard let head = text.range(of: "【优化后】") else { return nil }
        let rest = text[head.upperBound...]
        let tips = rest.range(of: "【建议】")
        let body = String(tips.map { rest[..<$0.lowerBound] } ?? rest).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty else { return nil }
        var suggestions: [String] = []
        if let tips {
            for line in rest[tips.upperBound...].split(whereSeparator: \.isNewline) {
                var item = line.trimmingCharacters(in: .whitespaces)
                while let first = item.first, "-•*·0123456789.、 ".contains(first) { item.removeFirst() }
                item = item.trimmingCharacters(in: CharacterSet(charactersIn: "。；; "))
                if !item.isEmpty, !suggestions.contains(item), suggestions.count < 4 { suggestions.append(item) }
            }
        }
        return Result(prompt: body, suggestions: suggestions)
    }
}

/// 问答那页的天蓝：字 #0284C7、浅底 #E0F2FE。
enum AnswerColor {
    static let text = Color(hex: 0x0284C7)
    static let soft = Color(hex: 0xE0F2FE)
}

/// 调用偏好（QP1–QP4，原「联网倾向」）：5 档的条，只能停在档上；下面说明框跟着档位换。联网调用是「禁止」时整张变灰、不能拖。
/// 接口卡头的功能图标：34pt、圆角 10；润色 #8B5CF6→#6D4AE8 渐变底 ✨，问答 #3B82F6→#4F7FE8 渐变底 ?。
struct FeatureIcon: View {
    var answer: Bool

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(LinearGradient(colors: answer ? [Color(hex: 0x3B82F6), Color(hex: 0x4F7FE8)] : [Color(hex: 0x8B5CF6), Color(hex: 0x6D4AE8)],
                                     startPoint: .topLeading, endPoint: .bottomTrailing))
            if answer {
                Text("?").font(.system(size: 19, weight: .bold)).foregroundStyle(.white)
            } else {
                Image(systemName: "sparkles").font(.system(size: 16, weight: .semibold)).foregroundStyle(Color(hex: 0xFFE27A))
            }
        }
        .frame(width: 34, height: 34)
        .accessibilityHidden(true)
    }
}

/// 接口卡里 12 根小条：最近 12 次耗时，绿成功、橙超过 3 秒、红失败。
struct MiniBars: View {
    let requests: [UsageStats.Request]

    var body: some View {
        HStack(alignment: .bottom, spacing: 2) {
            ForEach(Array(requests.enumerated()), id: \.offset) { _, request in
                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                    .fill(RecentBars.color(request))
                    .frame(width: 3, height: request.ok ? max(5, min(CGFloat(request.ms) / 4000, 1) * 18) : 18)
            }
        }
        .frame(height: 18, alignment: .bottom)
        .accessibilityHidden(true)
    }
}

struct SearchTendencyCard: View {
    @Binding var settings: EnclaveSettings
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.scenePhase) private var scenePhase
    /// 第 69 条：点「编辑」才能改；改了要点「确认」才存，离开这页、切走、退到后台都回到原来的档。
    @State private var editing = false
    @State private var draft: Int?
    @State private var showsLockTip = false
    @State private var savedToast: String?

    private var off: Bool { (settings.webSearchMode ?? .off) == .off }
    private var saved: Int { settings.tendency }
    private var level: Int { draft ?? saved }
    private var changed: Bool { draft != nil && draft != saved }
    private static let blue = Color(hex: 0x0284C7)

    static let names = [L("不联网", "Never", "しない"), L("很少", "Rarely", "少なめ"), L("适中", "Balanced", "ふつう"),
                        L("积极", "Often", "多め"), L("尽量查", "When unsure", "できるだけ")]

    private static func name(_ i: Int) -> String { names[i] + (i == 2 ? L("（默认）", " (default)", "（デフォルト）") : "") }

    var body: some View {
        let active = editing && !off
        let accent = off ? Color(.systemGray) : AnswerColor.text
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Image(systemName: "globe")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(accent)
                    .frame(width: 28, height: 28)
                    .background(RoundedRectangle(cornerRadius: 7, style: .continuous).fill(off ? Color(.systemGray5) : AnswerColor.soft))
                Text(L("调用偏好", "Search preference", "検索の頻度"))
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(off ? .secondary : .primary)
                Spacer(minLength: 6)
                levelLabel(active: active)
                editButton
            }
            TendencySlider(level: Binding(get: { level }, set: { next in draft = next == saved ? nil : next }),
                           disabled: off, locked: !active, onLockedTouch: lockedTouch)
                .frame(height: 26)
            HStack(spacing: 0) {
                ForEach(0..<5, id: \.self) { i in
                    Text(Self.names[i])
                        .font(.system(size: 12, weight: i == level && !off ? .semibold : .regular))
                        .foregroundStyle(i == level && active ? AnswerColor.text : .secondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .frame(maxWidth: .infinity)
                        .contentShape(Rectangle())
                        .onTapGesture {
                            guard !off else { return }
                            guard active else { lockedTouch(); return }
                            draft = i == saved ? nil : i
                            UISelectionFeedbackGenerator().selectionChanged()
                        }
                }
            }
            // 档名和条上的圆点对齐：两端各收进半个滑块。
            .padding(.horizontal, -8)
            Text(detail)
                .font(.system(size: 13.5))
                .foregroundStyle(level == 4 && !off ? Color(hex: 0x8A4B00) : .secondary)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(level == 4 && !off ? Color(hex: 0xFFF4E0) : Color(.systemGray6)))
            if active {
                Text(changed ? L("点「确认」才保存；不确认就离开这页，回到「\(Self.names[saved])」",
                                 "Tap Confirm to save. Leave without confirming and it goes back to \(Self.names[saved]).",
                                 "「確定」で保存します。確定せずに離れると「\(Self.names[saved])」に戻ります")
                             : L("拖动或点档位来调；不想改点「取消」", "Drag or tap a level. Tap Cancel to keep it.", "ドラッグか段階をタップして調整。変えないなら「キャンセル」"))
                    .font(.system(size: 12.5))
                    .foregroundStyle(changed ? Self.blue : .secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(active ? 10 : 0)
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Self.blue, lineWidth: 2)
                .opacity(active ? 1 : 0)
        )
        .padding(active ? -10 : 0)
        // 提示盖在下面的说明框上，不挡条和滑块。
        .overlay(alignment: .bottom) { tipOverlay }
        .animation(.easeInOut(duration: 0.2), value: editing)
        .animation(.easeInOut(duration: 0.2), value: changed)
        .accessibilityElement(children: .contain)
        .onDisappear(perform: discard)
        .onChange(of: scenePhase) { phase in if phase != .active { discard() } }
        .onChange(of: off) { isOff in if isOff { discard() } }
    }

    /// 右上档位：锁着是灰字，改了是「~~原~~ → 新」。
    @ViewBuilder private func levelLabel(active: Bool) -> some View {
        Group {
            if changed, let draft {
                (Text(Self.names[saved]).strikethrough().foregroundColor(.secondary)
                 + Text(" → ").foregroundColor(.secondary)
                 + Text(Self.names[draft]).foregroundColor(Self.blue))
            } else {
                Text(Self.name(level)).foregroundColor(active ? AnswerColor.text : .secondary)
            }
        }
        .font(.system(size: 15, weight: .semibold))
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .accessibilityLabel(changed ? L("从\(Self.names[saved])改成\(Self.names[level])", "From \(Self.names[saved]) to \(Self.names[level])", "\(Self.names[saved])から\(Self.names[level])へ") : Self.name(level))
    }

    /// 「编辑」浅蓝底、「取消」、改了以后实心「确认」。联网调用是「禁止」时不能点。
    private var editButton: some View {
        let title = !editing ? L("编辑", "Edit", "編集") : changed ? L("确认", "Confirm", "確定") : L("取消", "Cancel", "キャンセル")
        return Button {
            if !editing {
                editing = true
            } else if changed, let draft {
                settings.searchTendency = draft
                discard()
                UINotificationFeedbackGenerator().notificationOccurred(.success)
                let text = L("✓ 已保存 · \(Self.names[draft])", "✓ Saved · \(Self.names[draft])", "✓ 保存しました・\(Self.names[draft])")
                withAnimation { savedToast = text }
                UIAccessibility.post(notification: .announcement, argument: text)
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
                    if savedToast == text { withAnimation { savedToast = nil } }
                }
            } else {
                discard()
            }
        } label: {
            Text(title)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(off ? Color(.systemGray) : changed ? Color.white : Self.blue)
                .padding(.horizontal, 12)
                .frame(height: 28)
                .background(Capsule().fill(off ? Color(.systemGray5) : changed ? Self.blue : Color(hex: 0xE0F2FE)))
        }
        .buttonStyle(.plain)
        .disabled(off)
        .accessibilityHint(!editing ? L("打开后才能改调用偏好", "Unlocks the search preference", "検索の頻度を変更できるようにします") : "")
    }

    @ViewBuilder private var tipOverlay: some View {
        if let savedToast {
            bubble(savedToast, fill: DashColor.ok)
        } else if showsLockTip {
            bubble(L("点右上「编辑」再调", "Tap Edit at the top right first", "右上の「編集」をタップしてから調整"), fill: Color.black.opacity(0.78))
        }
    }

    private func bubble(_ text: String, fill: Color) -> some View {
        Text(text)
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(.white)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(Capsule().fill(fill))
            .padding(.bottom, 12)
            .transition(.opacity)
            .allowsHitTesting(false)
    }

    private func lockedTouch() {
        guard !off, !showsLockTip else { return }
        withAnimation { showsLockTip = true }
        UIAccessibility.post(notification: .announcement, argument: L("点右上「编辑」再调", "Tap Edit at the top right first", "右上の「編集」をタップしてから調整"))
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { withAnimation { showsLockTip = false } }
    }

    /// 不保存，回到原来的档，重新锁上。
    private func discard() {
        editing = false
        draft = nil
    }

    private var detail: String {
        if off {
            return L("联网调用是「禁止」，这根条不起作用。在上面改成「开」或「每次询问」", "Web search is Off, so this has no effect. Switch it to On or Ask each time above.", "ウェブ検索が「オフ」なので、この設定は効きません。上で「オン」か「毎回確認」にしてください")
        }
        switch level {
        case 0: return L("直接回答，不去搜。想查时点回答旁边的「使用联网查询」", "Answers without searching. To look something up, tap Search the web next to the answer.", "検索せずに答えます。調べたいときは回答の横の「ウェブで調べる」をタップ")
        case 1: return L("只有你说「查一下」，或问今天的天气、实时价格、汇率、比分时才联网", "Searches only when you ask it to, or for today's weather, live prices, exchange rates and scores.", "「調べて」と頼んだときや、今日の天気・リアルタイムの価格・為替・スコアを聞いたときだけ検索します")
        case 3: return L("在「适中」基础上，产品、公司、人物、政策这类近一两年可能变过的现状也会去查", "On top of Balanced, also checks the current state of products, companies, people and policies that may have changed lately.", "「ふつう」に加えて、製品・会社・人物・制度など、ここ1〜2年で変わったかもしれない現状も調べます")
        case 4: return L("在「积极」基础上，自己没把握的具体事实（数字、日期、时刻表、参数）也去查。事实类问题基本都会联网，费用会多一些。", "On top of Often, also checks specific facts it isn't sure of (numbers, dates, timetables, specs). Most factual questions will search, so it costs a bit more.", "「多め」に加えて、自信のない具体的な事実（数字・日付・時刻表・仕様）も調べます。事実を聞く質問はほぼ検索するので、費用が少し増えます。")
        default: return L("答案取决于最近几天到几周会变的事（天气、行情、新闻、刚发布的产品）才联网；拿不准就直接回答", "Searches when the answer depends on things that change over days or weeks (weather, markets, news, new releases). If unsure, it just answers.", "答えが数日〜数週間で変わること（天気・相場・ニュース・新製品）によるときだけ検索します。迷ったらそのまま答えます")
        }
    }
}

/// 5 档的条：轨道 6 高 #E5E5EA，已选部分 #7DD3FC→#0284C7，档位 6pt 小圆点（已过白、未到 #C7C7CC），26pt 白色滑块带阴影。
/// 锁着（第 69 条）：已选部分淡一些 #BAE6FD→#7DB8D6，滑块描 1pt 边、中间一把小锁；点、拖都只提示先点「编辑」。
private struct TendencySlider: View {
    @Binding var level: Int
    var disabled: Bool
    var locked: Bool = false
    var onLockedTouch: () -> Void = {}

    var body: some View {
        GeometryReader { geo in
            let inset: CGFloat = 13
            let width = geo.size.width - inset * 2
            let x = { (i: Int) in inset + width * CGFloat(i) / 4 }
            let mid = geo.size.height / 2
            let colors = locked ? [Color(hex: 0xBAE6FD), Color(hex: 0x7DB8D6)] : [Color(hex: 0x7DD3FC), Color(hex: 0x0284C7)]
            ZStack(alignment: .topLeading) {
                Capsule().fill(Color(hex: 0xE5E5EA))
                    .frame(width: width, height: 6)
                    .position(x: inset + width / 2, y: mid)
                Capsule().fill(disabled ? AnyShapeStyle(Color(.systemGray3))
                               : AnyShapeStyle(LinearGradient(colors: colors, startPoint: .leading, endPoint: .trailing)))
                    .frame(width: max(x(level) - inset, 6), height: 6)
                    .position(x: inset + max(x(level) - inset, 6) / 2, y: mid)
                ForEach(0..<5, id: \.self) { i in
                    Circle().fill(i <= level ? Color.white : Color(hex: 0xC7C7CC))
                        .frame(width: 6, height: 6)
                        .position(x: x(i), y: mid)
                }
                Circle().fill(Color.white)
                    .overlay(Circle().strokeBorder(Color(hex: 0xC7C7CC), lineWidth: locked && !disabled ? 1 : 0))
                    .overlay {
                        if locked && !disabled {
                            Image(systemName: "lock.fill").font(.system(size: 9, weight: .semibold)).foregroundStyle(Color(hex: 0x8E8E93))
                        }
                    }
                    .frame(width: 26, height: 26)
                    .shadow(color: .black.opacity(disabled || locked ? 0.08 : 0.2), radius: 3, y: 1)
                    .position(x: x(level), y: mid)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { value in
                guard !disabled else { return }
                guard !locked else { onLockedTouch(); return }
                let step = Int(((value.location.x - inset) / width * 4).rounded())
                let next = min(max(step, 0), 4)
                if next != level {
                    level = next
                    UISelectionFeedbackGenerator().selectionChanged()
                }
            })
        }
        .opacity(disabled ? 0.6 : 1)
        .accessibilityElement()
        .accessibilityLabel(L("调用偏好", "Search preference", "検索の頻度"))
        .accessibilityValue(SearchTendencyCard.names[level])
        .accessibilityHint(locked && !disabled ? L("先点「编辑」才能调", "Tap Edit first to change", "先に「編集」をタップ") : "")
        .accessibilityAdjustableAction { direction in
            guard !disabled else { return }
            guard !locked else { onLockedTouch(); return }
            switch direction {
            case .increment: level = min(level + 1, 4)
            case .decrement: level = max(level - 1, 0)
            @unknown default: break
            }
        }
    }
}

/// 编辑一条问答风格：名字、提示词（空着就按「简短直接，几句话说清楚」），设为默认、删除。
struct AnswerStyleEditor: View {
    @Binding var style: StylePreset
    @Binding var settings: EnclaveSettings
    @Environment(\.dismiss) private var dismiss
    /// 同 StyleEditor：按风格 id 放在视图外面，iPad 改窗口宽度换了编辑页、切到别的标签再回来，「AI 优化」的结果不丢（0.99 复审 Q9、S4）。
    @ObservedObject private var optimizer: PromptOptimizer
    @FocusState private var editingPrompt: Bool

    init(style: Binding<StylePreset>, settings: Binding<EnclaveSettings>) {
        _style = style
        _settings = settings
        _optimizer = ObservedObject(wrappedValue: PromptOptimizer.editing(style.wrappedValue.id))
    }

    private var builtIn: StylePreset? { StylePreset.answerDefaults.first { $0.name == style.name } }

    var body: some View {
        Form {
            Section {
                TextField(L("名称", "Name", "名前"), text: $style.name)
            } header: {
                Text(L("名称", "Name", "名前"))
            } footer: {
                Text(L("显示在键盘「问答 ⌄」的下拉里；问答键上固定写「问答」。", "Shown in the keyboard's Ask ⌄ menu. The key itself always reads Ask.", "キーボードの「質問 ⌄」のメニューに表示されます。キーには常に「質問」と表示されます。"))
            }
            Section {
                TextEditor(text: $style.prompt)
                    .focused($editingPrompt)
                    .frame(minHeight: 120)
                    .overlay(alignment: .topLeading) {
                        if style.prompt.isEmpty {
                            Text(AnswerStyleSections.answerFallback)
                                .foregroundStyle(.tertiary)
                                .padding(.top, 8)
                                .padding(.leading, 5)
                                .allowsHitTesting(false)
                        }
                    }
                PromptOptimizeButton(optimizer: optimizer, prompt: style.prompt, name: style.displayName, answer: true)
            } header: {
                Text(L("怎么回答", "How to answer", "答え方"))
            } footer: {
                Text(L("每次问答都会带上，比如「先给结论，一般不超过三句」。空着就按「简短直接，几句话说清楚」回答。只管问答，改写不受影响。", "Sent with every question, e.g. \"lead with the answer, three sentences at most\". Empty means brief and direct. Rewrites aren't affected.", "質問のたびに送られます（例：「結論から、3文以内で」）。空なら短く率直に答えます。書き換えには影響しません。"))
            }
            if let result = optimizer.result {
                PromptOptimizedSection(optimizer: optimizer, result: result, prompt: $style.prompt)
            }
            Section {
                if let builtIn {
                    Button(L("恢复这条的默认内容", "Restore default text", "元の内容に戻す")) { style.prompt = builtIn.prompt }
                        .disabled(style.prompt == builtIn.prompt)
                }
                Button(L("设为默认问答风格", "Set as default", "デフォルトにする")) { settings.selectedAnswerStyleID = style.id }
                    .disabled(settings.selectedAnswerStyle?.id == style.id)
                Button(L("删除这条问答风格", "Delete answer style", "この回答スタイルを削除"), role: .destructive) {
                    let id = style.id
                    dismiss()
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                        settings.answerStyles.removeAll { $0.id == id }
                        if settings.selectedAnswerStyleID == id { settings.selectedAnswerStyleID = nil }
                    }
                }
                .disabled(settings.answerStyles.count <= 1)
            }
        }
        .navigationTitle(L("编辑问答风格", "Edit answer style", "回答スタイルを編集"))
        // 原来没写模式，跟着提示词根页面是大标题；根页面改 inline（bug #44）后写明，样子不变。
        .navigationBarTitleDisplayMode(.large)
        .doneEditingButton(editingPrompt)
    }
}

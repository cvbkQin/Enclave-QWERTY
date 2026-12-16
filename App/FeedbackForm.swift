import PhotosUI
import StoreKit
import SwiftUI

// MARK: - 反馈问题：App 内填表提交（FB1–FB8，执行清单 A4）

/// 提交到 enclavekb.cn 的反馈接口（05 定的约定，见 compliance/A3-A4-服务器与反馈合规.md 第 2 节）：
/// POST JSON，整个请求不超过 6MB；截图放 images（base64 的 JPEG，最多 3 张，每张不超过 1.5MB）。
/// 服务器转成邮件发给开发者，正文不留存。
enum FeedbackAPI {
    static let url = URL(string: "https://enclavekb.cn/api/feedback")!
    static let maxBytes = 6 * 1024 * 1024
    static let maxImageBytes = 1_500_000
    static let maxImages = 3
    static let maxMessage = 1000

    enum Category: String { case bug, suggestion }

    enum Failure: Error, Equatable {
        /// 400：内容为空或太长。
        case invalid
        /// 413：超过上限，少放截图或去掉诊断记录再试。
        case tooLarge
        /// 429：发得太频繁。
        case rateLimited
        /// 502（服务器转发失败）、其他服务器错误。不给「改用邮件」：开发者邮箱不在反馈里显示（cvbk）。
        case server
        /// 网络不通、超时。
        case network
    }

    /// 发一次。成功返回；失败抛 Failure。
    static func submit(category: Category, message: String, contact: String, images: [Data], diagnostics: Any?) async throws {
        var body: [String: Any] = [
            "category": category.rawValue,
            "message": message,
            "meta": meta,
        ]
        if !contact.isEmpty { body["contact"] = contact }
        if !images.isEmpty { body["images"] = images.map { $0.base64EncodedString() } }
        if let diagnostics { body["diagnostics"] = diagnostics }
        guard let data = try? JSONSerialization.data(withJSONObject: body) else { throw Failure.invalid }
        guard data.count <= maxBytes else { throw Failure.tooLarge }
        #if DEBUG
        if let mock = mockResult { try await mock(); return }
        #endif
        var request = URLRequest(url: url, timeoutInterval: 20)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = data
        let response: URLResponse
        do {
            (_, response) = try await URLSession.shared.data(for: request)
        } catch {
            throw Failure.network
        }
        switch (response as? HTTPURLResponse)?.statusCode ?? 0 {
        case 200..<300: return
        case 400: throw Failure.invalid
        case 413: throw Failure.tooLarge
        case 429: throw Failure.rateLimited
        default: throw Failure.server
        }
    }

    /// 会一起发送的版本机型信息：不含 API Key、接口地址，也不含输入过的文字。
    static var meta: [String: String] {
        [
            "version": AboutView.devLabel ?? AboutView.version,
            "build": AboutView.build,
            "channel": channel,
            "device": FeedbackInfo.device,
            "os": FeedbackInfo.os,
            "locale": Locale.preferredLanguages.first ?? Loc.locale.identifier,
            "storefront": UserDefaults.standard.string(forKey: "storefront.country") ?? "",
            "keyboard": SettingsStore.load().keyboardLayout.shortTitle,
            "providers": FeedbackForm.providers(SettingsStore.load()),
        ]
    }

    /// 哪种包：开发版、内测、公测、正式。
    static var channel: String {
        #if DEBUG
        return "dev"
        #else
        if BuiltinAPI.isInternalBuild { return "internal" }
        if BuiltinAPI.isPublicBuild { return "public" }
        return "store"
        #endif
    }

    /// 截图压成长边 1600 的 JPEG；还超过 1.5MB 就降质量再压。
    static func compress(_ image: UIImage) -> Data? {
        let longSide = max(image.size.width, image.size.height)
        let scale = min(1, 1600 / max(longSide, 1))
        let size = CGSize(width: (image.size.width * scale).rounded(), height: (image.size.height * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let resized = UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        for quality in [0.8, 0.6, 0.4, 0.25] {
            if let data = resized.jpegData(compressionQuality: quality), data.count <= maxImageBytes { return data }
        }
        return nil
    }

    #if DEBUG
    /// 模拟器测试（接口要等 enclavekb.cn 网站备案后才打得开）：-feedbackMock ok / invalid / 413 / 429 / 502 / network。
    static var mockResult: (() async throws -> Void)? {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-feedbackMock"), args.indices.contains(i + 1) else { return nil }
        let mode = args[i + 1]
        return {
            try await Task.sleep(nanoseconds: 1_200_000_000)
            switch mode {
            case "invalid": throw Failure.invalid
            case "413": throw Failure.tooLarge
            case "429": throw Failure.rateLimited
            case "502": throw Failure.server
            case "network": throw Failure.network
            default: return
            }
        }
    }
    #endif
}

struct FeedbackForm {
    /// 「润色 / 问答」那一行：服务商名，不写地址和 Key。
    static func providers(_ settings: EnclaveSettings) -> String {
        guard settings.isConfigured else { return L("未设置", "Not set up", "未設定") }
        let rewrite = Provider.detect(settings.baseURL).title
        let answer = settings.usesAnswerEndpoint ? Provider.detect(settings.answerBaseURL).title : rewrite
        return "\(rewrite) / \(answer)"
    }
}

/// 表单页（FB3–FB8）。entries：内测版从「诊断与反馈」进来时可以附上的诊断记录（从某条记录进来时只有那一条）。
/// draft：填的内容放哪。设置里的「意见反馈」传 FeedbackDraft.settings、诊断与反馈里的传 FeedbackDraft.diagnostics：
/// iPad 改窗口宽度时设置标签整页重建（两栏和一列互换），写了一半的不丢（0.99 三审 N17、复审 Q2）；不传时跟着这一页。
struct FeedbackFormView: View {
    var entries: [CrashLog.Entry]
    var draft: FeedbackDraft?
    /// 从哪个入口进来的（内测版「反馈问题」是 all，「反馈这一条」是那条记录的 id；设置里的意见反馈是空的）。
    var entry: String
    @StateObject private var ownDraft = FeedbackDraft()

    init(entries: [CrashLog.Entry] = [], draft: FeedbackDraft? = nil, entry: String = "") {
        self.entries = entries
        self.draft = draft
        self.entry = entry
    }

    var body: some View {
        FeedbackFormPage(entries: entries, draft: draft ?? ownDraft, entry: entry)
    }
}

/// 填了什么、提交到哪一步。放在视图外面，见 FeedbackFormView。
@MainActor
final class FeedbackDraft: ObservableObject {
    /// 设置里的「意见反馈」那一页用的：页面关了（settingsPath 里没有 .feedback 了）才清掉，下次进来和原来一样是空的。
    static let settings = FeedbackDraft()
    /// 内测版「诊断与反馈」里的「反馈问题」「反馈这一条」用的：离开诊断与反馈（settingsPath 里没有 .diagnostics 了）才清。
    /// 这两个入口推进去的表单不在 settingsPath 里，iPad 改窗口宽度时会关掉，再点进来写的还在（0.99 复审 Q2）。
    static let diagnostics = FeedbackDraft()

    @Published var category: FeedbackAPI.Category = .bug
    @Published var message = ""
    @Published var contact = ""
    /// 附上诊断记录：默认关（合规要求），注明不含输入文字。
    @Published var attachDiagnostics = false
    /// 截图（选填，最多 3 张）：缩略图和压好的 JPEG。从相册选（PhotosPicker，不要相册权限）。
    @Published var screenshots: [FeedbackScreenshot] = []
    @Published var sending = false
    @Published var failure: FeedbackAPI.Failure?
    @Published var sent = false
    @Published var sentWithContact = false
    /// 收件邮箱在美国（Google）、服务器在中国大陆：所有店面都要单独同意（中国个人信息保护法第 39 条、GDPR 第 49(1)(a) 条，
    /// 加回欧洲 32 地区前 05 定；原来只在中国大陆店面显示）。每次提交都要勾，不和隐私政策同意合在一起。
    @Published var agreesOverseas = false

    /// 每清一次加一：提交到一半关了页面，提交完的结果不写进下一次打开的表单。
    private(set) var round = 0
    /// 这份草稿是从哪个入口写的（内测版「反馈问题」是 all，「反馈这一条」是那条记录的 id；设置里的意见反馈是空的）。
    private var entry = ""

    /// 打开表单：换了入口就清掉重来（0.99 复审 S9）。原来「反馈问题」和每条记录的「反馈这一条」共用一份，
    /// 在记录 A 写了一半返回、打开记录 B 的「反馈这一条」，预填着 A 的说明、截图和已打开的「附上诊断记录」开关（合规要求默认关）。
    /// 记入口，不记带了哪些记录：「反馈问题」带的是全部记录，新到一条、旧的过期，同一个入口写了一半的不能清（0.99 复审 #276 U10）。
    func use(for entry: String) {
        guard entry != self.entry else { return }
        clear()
        self.entry = entry
    }

    /// 发出去了、表单已经不在眼前（回到诊断与反馈、记录详情那一页）：清掉，下次进来是空表单，不是「收到了」。
    /// 设置里的意见反馈在 settingsPath 里，关了页面由 AppRouter 清。
    func clearIfSent() {
        if sent { clear() }
    }

    /// 清回刚打开的样子；已经是空的就不动（不发多余的更新）。
    func clear() {
        round += 1
        guard category != .bug || !message.isEmpty || !contact.isEmpty || attachDiagnostics || !screenshots.isEmpty
                || sending || failure != nil || sent || sentWithContact || agreesOverseas else { return }
        category = .bug
        message = ""
        contact = ""
        attachDiagnostics = false
        screenshots = []
        sending = false
        failure = nil
        sent = false
        sentWithContact = false
        agreesOverseas = false
    }
}

private struct FeedbackFormPage: View {
    var entries: [CrashLog.Entry]
    @ObservedObject var draft: FeedbackDraft
    var entry: String

    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss

    @State private var picked: [PhotosPickerItem] = []
    @State private var showsPolicy = false
    private var canSubmit: Bool { !trimmed.isEmpty && !draft.sending && draft.agreesOverseas }
    @FocusState private var focused: Bool

    private var trimmed: String { draft.message.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        Group {
            if draft.sent { sentPage } else { form }
        }
        .navigationTitle(L("反馈问题", "Send Feedback", "フィードバック"))
        .navigationBarTitleDisplayMode(.inline)
        // 不在这里 onDisappear 时清发出去的草稿：切一下标签、iPad 改窗口宽度也会 onDisappear，「收到了」变回空表单，
        // 用户以为没发出去再发一次（0.99 复审 S6）。设置里的由 settingsPath 清，诊断与反馈的回到上一页时清（clearIfSent）。
        .onAppear { draft.use(for: entry) }
        .sheet(isPresented: $showsPolicy) { NavigationStack { PrivacyPolicyView() } }
    }

    // MARK: 表单

    private var form: some View {
        List {
            Section {
                Picker(L("类型", "Type", "種類"), selection: $draft.category) {
                    Text(L("遇到问题", "Problem", "問題")).tag(FeedbackAPI.Category.bug)
                    Text(L("功能建议", "Suggestion", "要望")).tag(FeedbackAPI.Category.suggestion)
                }
                .pickerStyle(.segmented)
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)
            }
            Section {
                ZStack(alignment: .topLeading) {
                    if draft.message.isEmpty {
                        Text(placeholder).foregroundStyle(.tertiary).padding(.top, 8).padding(.leading, 5)
                            .allowsHitTesting(false)
                    }
                    TextEditor(text: $draft.message)
                        .focused($focused)
                        .submitLabel(.return)
                        .frame(minHeight: 140)
                        .scrollContentBackground(.hidden)
                        .onChange(of: draft.message) { text in
                            if text.count > FeedbackAPI.maxMessage { draft.message = String(text.prefix(FeedbackAPI.maxMessage)) }
                        }
                }
                .overlay(alignment: .bottomTrailing) {
                    Text(verbatim: "\(draft.message.count) / \(FeedbackAPI.maxMessage)").font(.caption).foregroundStyle(.secondary)
                }
            } header: {
                Text(L("说明", "Description", "内容"))
            }
            .disabled(draft.sending)
            Section {
                screenshotRow
            } header: {
                Text(L("截图（选填，最多 3 张）", "Screenshots (optional, up to 3)", "スクリーンショット（任意、3 枚まで）"))
            }
            .disabled(draft.sending)
            Section {
                HStack(spacing: 12) {
                    Text(L("联系方式", "Contact", "連絡先"))
                    TextField(L("邮箱或微信，选填", "Email or WeChat, optional", "メールまたは WeChat（任意）"), text: $draft.contact)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .onChange(of: draft.contact) { if $0.count > 200 { draft.contact = String($0.prefix(200)) } }
                }
            } footer: {
                Text(L("选填。想要回复就留一个；不留也能提交。", "Optional. Leave one if you'd like a reply; you can send without it.", "任意。返信が必要なら入力してください。なくても送信できます。"))
            }
            .disabled(draft.sending)
            Section {
                LabeledContent(L("版本", "Version", "バージョン"), value: versionText)
                LabeledContent(L("机型", "Device", "機種"), value: "\(FeedbackInfo.device) · \(FeedbackInfo.os)")
                LabeledContent(L("键盘", "Keyboard", "キーボード"), value: store.settings.keyboardLayout.shortTitle)
                LabeledContent(L("润色 / 问答", "Polish / Answers", "整える / 回答"), value: FeedbackForm.providers(store.settings))
                if !entries.isEmpty {
                    Toggle(isOn: $draft.attachDiagnostics) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L("附上最近的诊断记录", "Attach recent diagnostics", "最近の診断記録を添付"))
                            Text(L("\(entries.count) 条 · 闪退和卡顿记录，不含你输入的文字", "\(entries.count) · crash and hang records, nothing you typed", "\(entries.count) 件 · クラッシュとフリーズの記録、入力した文字は含みません"))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .tint(DashColor.ok)
                    .disabled(draft.sending)
                }
            } header: {
                Text(L("会一起发送", "Sent along", "一緒に送信"))
            } footer: {
                Text(L("用来排查问题。不会发送 API Key、接口地址，也不包含你输入过的任何文字。",
                       "Used to track down problems. Never includes your API key, API address, or anything you typed.",
                       "問題の調査に使います。API キー、API のアドレス、入力した文字は送信しません。"))
            }
            Section {
                overseasConsent
                if let failure = draft.failure { failureBanner(failure) }
                Button { Task { await submit() } } label: {
                    HStack(spacing: 8) {
                        if draft.sending { ProgressView().tint(.white) }
                        Text(draft.sending ? L("正在提交…", "Sending…", "送信中…")
                             : draft.failure != nil ? L("重新提交", "Send Again", "もう一度送信") : L("提交", "Send", "送信"))
                    }
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(
                        LinearGradient(colors: [Color(hex: 0x7B6BFA), Color(hex: 0x5B4BE8), Color(hex: 0x4A3BD6)],
                                       startPoint: .topLeading, endPoint: .bottomTrailing)))
                    .opacity(canSubmit || draft.sending ? 1 : 0.5)
                }
                .buttonStyle(.plain)
                .disabled(!canSubmit)
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)
            } footer: {
                Button { showsPolicy = true } label: {
                    (Text(L("提交即表示你同意按", "By sending, you agree that this is handled under the ", "送信すると、"))
                     + Text(L("《隐私政策》", "Privacy Policy", "プライバシーポリシー")).foregroundColor(GuideColor.purple)
                     + Text(L("处理以上信息。", ".", "に従って上記の情報が扱われることに同意したものとみなされます。")))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.leading)
                }
                .buttonStyle(.plain)
                .padding(.top, 8)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: draft.failure)
    }

    private var screenshotRow: some View {
        HStack(spacing: 12) {
            ForEach(draft.screenshots) { shot in
                Image(uiImage: shot.thumbnail)
                    .resizable().scaledToFill()
                    .frame(width: 60, height: 60)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(alignment: .topTrailing) {
                        Button { draft.screenshots.removeAll { $0.id == shot.id } } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 20))
                                .symbolRenderingMode(.palette)
                                .foregroundStyle(.white, Color(.systemGray))
                        }
                        .buttonStyle(.plain)
                        .offset(x: 8, y: -8)
                        .accessibilityLabel(L("删除截图", "Remove screenshot", "スクリーンショットを削除"))
                    }
            }
            if draft.screenshots.count < FeedbackAPI.maxImages {
                PhotosPicker(selection: $picked, maxSelectionCount: FeedbackAPI.maxImages - draft.screenshots.count,
                             matching: .images) {
                    VStack(spacing: 2) {
                        Image(systemName: "plus").font(.system(size: 16, weight: .medium))
                        Text(L("添加", "Add", "追加")).font(.caption2)
                    }
                    .foregroundStyle(.secondary)
                    .frame(width: 60, height: 60)
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(style: StrokeStyle(lineWidth: 1, dash: [4, 3])).foregroundStyle(.tertiary))
                }
                .buttonStyle(.plain)
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 6)
        .onChange(of: picked) { items in
            guard !items.isEmpty else { return }
            picked = []
            let round = draft.round
            Task {
                for item in items {
                    guard draft.screenshots.count < FeedbackAPI.maxImages,
                          let data = try? await item.loadTransferable(type: Data.self),
                          let image = UIImage(data: data),
                          let jpeg = FeedbackAPI.compress(image) else { continue }
                    guard draft.round == round else { return }
                    draft.screenshots.append(FeedbackScreenshot(thumbnail: image.preparingThumbnail(of: CGSize(width: 180, height: 180)) ?? image, jpeg: jpeg))
                }
            }
        }
    }

    /// 必勾项：不显示邮箱地址，措辞和隐私政策「反馈」一节的境外说明一致。所有店面都显示，写明经中国大陆服务器转到美国邮箱、
    /// 两地保护水平可能不同（05 定，GDPR 第 49(1)(a) 条的明确同意要说清去向和风险）。
    private var overseasConsent: some View {
        Button { draft.agreesOverseas.toggle() } label: {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: draft.agreesOverseas ? "checkmark.square.fill" : "square")
                    .font(.system(size: 20))
                    .foregroundStyle(draft.agreesOverseas ? GuideColor.purple : Color.secondary)
                Text(L("我同意将以上反馈信息经开发者位于中国大陆的服务器（enclavekb.cn）转发，由开发者使用的 Google 邮箱（Google LLC，美国）接收处理。这两地的个人信息保护水平可能与您所在地不同。",
                       "I agree that this feedback is sent through the developer's server in mainland China (enclavekb.cn) to the developer's Google mailbox (Google LLC, USA). Data protection there may differ from where you live.",
                       "上記のフィードバックが、中国本土にある開発者のサーバー（enclavekb.cn）を経由して、開発者が使う Google のメール（Google LLC、米国）で受け取られることに同意します。これらの場所の個人情報の保護水準は、お住まいの地域と異なる場合があります。"))
                    .font(.footnote)
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(draft.sending)
        .accessibilityAddTraits(draft.agreesOverseas ? .isSelected : [])
        // 这一行是分组里的第一行：系统按分组的圆角裁第一行，方框贴着左上角时被切掉一角（所有店面都显示以后才看出来）。
        // 上、左各让开 6，躲开圆角；和下面「提交」之间不要分隔线。
        .listRowInsets(EdgeInsets(top: 6, leading: 6, bottom: 12, trailing: 4))
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    private var placeholder: String {
        draft.category == .bug
            ? L("说说遇到了什么：在哪个 App 里、做了什么、出了什么问题", "What happened: which app, what you did, what went wrong", "どの App で、何をして、何が起きたか")
            : L("说说你希望飞地输入法多一个什么功能，用在什么时候", "What would you like Enclave to do, and when would you use it", "Enclave にどんな機能があるとよいか、どんなときに使うか")
    }

    /// 「0.95 (95)」；内测、公测加版本名。
    private var versionText: String {
        let base = FeedbackInfo.version
        if BuiltinAPI.isInternalBuild { return base + L(" 内测版", " beta", " ベータ") }
        if BuiltinAPI.isPublicBuild { return base + L(" 公测版", " public beta", " パブリックベータ") }
        return base
    }

    private func failureBanner(_ failure: FeedbackAPI.Failure) -> some View {
        Label(failureText(failure), systemImage: "exclamationmark.triangle")
            .font(.subheadline)
            .foregroundStyle(.red)
            .fixedSize(horizontal: false, vertical: true)
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color.red.opacity(0.08)))
            .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 10, trailing: 0))
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
    }

    private func failureText(_ failure: FeedbackAPI.Failure) -> String {
        switch failure {
        case .network:
            return L("没发出去：网络不通。填的内容都还在，连上网再点一次。", "Not sent: no network. Everything you entered is still here; connect and try again.", "送信できませんでした：ネットワークにつながりません。入力内容はそのままです。接続してからもう一度お試しください。")
        case .server:
            return L("没发出去：服务暂时不可用，稍后再试。", "Not sent: the service is unavailable right now. Try again later.", "送信できませんでした：サービスが一時的に使えません。後でお試しください。")
        case .rateLimited:
            return L("提交太频繁，稍后再试。", "Too many submissions. Try again later.", "送信が多すぎます。後でお試しください。")
        case .tooLarge:
            // 没有诊断记录时「附上最近的诊断记录」开关不显示，提示里也不提它。
            if entries.isEmpty {
                return L("没发出去：内容太大。少放几张截图再试。", "Not sent: too large. Remove a screenshot and try again.", "送信できませんでした：サイズが大きすぎます。スクリーンショットを減らしてお試しください。")
            }
            return L("没发出去：内容太大。少放几张截图，或关掉「附上最近的诊断记录」再试。", "Not sent: too large. Remove a screenshot or turn off Attach recent diagnostics and try again.", "送信できませんでした：サイズが大きすぎます。スクリーンショットを減らすか、「最近の診断記録を添付」をオフにしてお試しください。")
        case .invalid:
            return L("没发出去：说明是空的或太长，或者截图格式不对，改一下再提交。", "Not sent: the description is empty or too long, or a screenshot couldn't be read.", "送信できませんでした：内容が空か長すぎるか、スクリーンショットを読み取れませんでした。")
        }
    }

    private func submit() async {
        guard canSubmit else { return }
        focused = false
        draft.sending = true
        draft.failure = nil
        let diagnostics: Any? = draft.attachDiagnostics
            ? FeedbackInfo.attachment(entries: entries).flatMap { try? JSONSerialization.jsonObject(with: $0) }.map { ["records": $0] }
            : nil
        let round = draft.round
        do {
            try await FeedbackAPI.submit(category: draft.category, message: trimmed,
                                         contact: draft.contact.trimmingCharacters(in: .whitespacesAndNewlines),
                                         images: draft.screenshots.map(\.jpeg), diagnostics: diagnostics)
            guard draft.round == round else { return }
            draft.sentWithContact = !draft.contact.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            draft.message = ""
            draft.contact = ""
            draft.screenshots = []
            draft.attachDiagnostics = false
            draft.agreesOverseas = false
            draft.sent = true
        } catch {
            guard draft.round == round else { return }
            draft.failure = error as? FeedbackAPI.Failure ?? .network
        }
        draft.sending = false
    }

    // MARK: 成功（FB6）

    private var sentPage: some View {
        VStack(spacing: 14) {
            Spacer()
            Image(systemName: "checkmark")
                .font(.system(size: 28, weight: .bold))
                .foregroundStyle(DashColor.ok)
                .frame(width: 72, height: 72)
                .background(Circle().fill(DashColor.ok.opacity(0.14)))
            Text(L("收到了，谢谢", "Got it, thank you", "受け取りました。ありがとうございます"))
                .font(.title2.bold())
            Text(draft.sentWithContact
                 ? L("我们会认真看每一条。你留了联系方式，有进展会联系你。", "We read every one. You left a contact, so we'll reach out when there's news.", "すべて目を通します。連絡先をいただいたので、進展があればご連絡します。")
                 : L("我们会认真看每一条。", "We read every one.", "すべて目を通します。"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
            Spacer()
            Button { dismiss() } label: {
                Text(L("完成", "Done", "完了"))
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(GuideColor.chipText)
                    .frame(maxWidth: .infinity).frame(height: 50)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(GuideColor.chipFill))
            }
            .buttonStyle(.plain)
            .padding(.horizontal, 20)
            .padding(.bottom, 24)
        }
        .padListBar()
        .frame(maxWidth: .infinity)
        .background(Color(.systemGroupedBackground))
    }
}

/// 一张截图：缩略图给表单看，jpeg 是压好要上传的。
struct FeedbackScreenshot: Identifiable {
    let id = UUID()
    let thumbnail: UIImage
    let jpeg: Data
}

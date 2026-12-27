import StoreKit
import SwiftUI
import UIKit

// MARK: - 设置 › 隐私（P06）

/// 隐私政策（离线全文）、同意情况和撤回 / 阅读并同意（CP4、CP5），已同意的接口地址，本机记录的清除。
struct PrivacyView: View {
    @EnvironmentObject private var router: AppRouter
    @EnvironmentObject private var store: AppStore
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var consents = ConsentStore.records
    @State private var confirm: ClearTarget?
    @State private var cleared: Set<ClearTarget> = []
    @State private var historyFailure: HistoryRemoval?
    @State private var confirmsRevoke = false
    @State private var syncDevices: [ICloudSync.Device] = []

    private enum ClearTarget: Identifiable {
        case history, learning, stats, clipboard
        var id: Self { self }
    }

    var body: some View {
        List {
            Section {
                NavigationLink(value: AppRouter.SettingsPage.privacyPolicy) {
                    Text(L("隐私政策", "Privacy Policy", "プライバシーポリシー"))
                }
            } footer: {
                Text(L("完整文本放在 App 里，不联网也能看。", "The full text is in the app, so you can read it offline.", "全文はアプリ内にあり、オフラインでも読めます。"))
            }

            Section(L("隐私政策同意情况", "Privacy Policy consent", "プライバシーポリシーへの同意")) {
                HStack {
                    Text(L("状态", "Status", "状態"))
                    Spacer()
                    Text(router.privacyAgreed ? L("已同意", "Agreed", "同意済み") : L("未同意 · 仅基础功能", "Not agreed · Basic only", "未同意・基本機能のみ"))
                        .foregroundStyle(.secondary)
                }
                if router.privacyAgreed {
                    HStack {
                        Text(L("同意的版本", "Version", "同意した版"))
                        Spacer()
                        Text(agreedVersionText).foregroundStyle(.secondary)
                    }
                }
            }

            if router.privacyAgreed {
                Section {
                    Button(L("撤回同意", "Withdraw Consent", "同意を撤回"), role: .destructive) { confirmsRevoke = true }
                        .foregroundStyle(Color(hex: 0xFF3B30))
                } footer: {
                    Text(L("撤回后只能用基础拼音输入，AI 功能关闭；设置、常用词和接口都留着，重新同意就能接着用。",
                           "After withdrawing, only basic pinyin input works and AI is off. Your settings, words and API stay, so you can pick up again by agreeing.",
                           "撤回すると基本のピンイン入力だけになり、AI 機能はオフになります。設定・単語・API はそのまま残り、再び同意すれば続けて使えます。"))
                }
            } else {
                Section {
                    Button { router.showsPrivacyWelcome = true } label: {
                        Text(L("阅读并同意", "Read and Agree", "読んで同意する")).fontWeight(.semibold).foregroundStyle(AppColor.purple)
                    }
                } footer: {
                    Text(L("同意后可以使用 AI 润色。", "Agree to use AI features.", "同意すると AI 機能が使えます。"))
                }
            }

            // 按接口地址的发送确认（键盘里首次发送前那张卡），隐私政策写了可以在这里撤回。
            if router.privacyAgreed || !consents.isEmpty {
                Section {
                    if consents.isEmpty {
                        Text(L("没有已同意的地址", "No allowed addresses", "許可したアドレスはありません")).foregroundStyle(.secondary)
                    }
                    ForEach(ConsentRow.rows(consents, settings: store.settings)) { consentRow($0) }
                } header: {
                    Text(L("AI 发送", "AI sending", "AI の送信"))
                } footer: {
                    Text(consents.isEmpty
                        ? L("文字只会发送到你同意的地址。下次用 AI 时会先问你。",
                            "Text is only sent to addresses you've allowed. You'll be asked the next time you use AI.",
                            "文章は許可したアドレスにだけ送信されます。次に AI を使うときに確認します。")
                        : L("文字只会发送到你同意的地址。撤回后，下次用到它时会先问你。",
                            "Text is only sent to addresses you've allowed. After you withdraw one, you'll be asked before it's used again.",
                            "文章は許可したアドレスにだけ送信されます。撤回すると、次に使うときに確認します。"))
                }
            }

            Section {
                clearRow(L("清除使用统计", "Clear Usage Stats", "利用統計を消去"), target: .stats)
                clearRow(L("清除 AI 历史", "Clear AI History", "AI の履歴を消去"), target: .history)
                clearRow(L("清除拼音学习记录", "Clear Pinyin Learning", "ピンインの学習データを消去"), target: .learning,
                         detail: ICloudSync.isEnabled ? L("开着 iCloud 同步：所有设备一起清", "iCloud Sync is on: clears on all devices", "iCloud 同期オン：すべてのデバイスで消去") : nil)
                // B1：和 App › 键盘 › 剪贴板 里的「清除剪贴板记录」是同一个操作。
                clearRow(L("清除剪贴板记录", "Clear Clipboard History", "クリップボード履歴を消去"), target: .clipboard)
            } header: {
                Text(L("本地数据", "Data on this \(DeviceName.current)", "この \(DeviceName.current) のデータ"))
            } footer: {
                Text(L("统计只存在这台 \(DeviceName.current) 上，留 30 天，不上传。删除 App 会清除全部数据。",
                       "Stats stay on this \(DeviceName.current) for 30 days and are never uploaded. Deleting the app removes all data.",
                       "統計はこの \(DeviceName.current) にだけ 30 日間保存され、送信されません。アプリを削除するとすべて消えます。"))
            }
        }
        .navigationTitle(L("隐私", "Privacy", "プライバシー"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { consents = ConsentStore.records }
        // 键盘里刚同意过再切回 App：跟着更新。
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in consents = ConsentStore.records }
        // 清除弹窗里列的设备：读状态文件和每台设备的记录，放到后台先读好（04 复审 B13）。
        .task { if ICloudSync.isEnabled { syncDevices = await ICloudSync.devices() } }
        .alert(L("撤回同意？", "Withdraw consent?", "同意を撤回しますか？"), isPresented: $confirmsRevoke) {
            Button(L("取消", "Cancel", "キャンセル"), role: .cancel) {}
            Button(L("撤回同意", "Withdraw Consent", "同意を撤回"), role: .destructive) { router.revokePrivacy() }
        } message: {
            Text(L("AI 功能会关闭，拼音输入不受影响。", "AI features turn off. Pinyin input keeps working.", "AI 機能はオフになります。ピンイン入力はそのまま使えます。"))
        }
        .alert(confirmTitle, isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } })) {
            Button(L("取消", "Cancel", "キャンセル"), role: .cancel) {}
            Button(clearsAllDevices ? L("全部清除", "Clear All", "すべて消去") : L("清除", "Clear", "消去"), role: .destructive) {
                guard let target = confirm else { return }
                switch target {
                case .history:
                    // 历史页的记录和键盘里正在用的这一轮一起清。
                    HistoryRemoval.all.run(failure: $historyFailure) { cleared.insert(.history) }
                    return
                case .learning: RimeStore.clearLearning()
                case .stats: UsageStats.clearStats()
                case .clipboard: ClipboardHistory.clear()
                }
                cleared.insert(target)
            }
        } message: {
            if clearsAllDevices { Text(allDevicesMessage) }
        }
        .historyRemovalAlert($historyFailure) { cleared.insert(.history) }
    }

    /// 开着 iCloud 同步时清除拼音学习记录：所有设备一起清（IC4 ⑬）。
    private var clearsAllDevices: Bool { confirm == .learning && ICloudSync.isEnabled }

    /// ⑬ 正文（02 复审第二轮 B12）：这台马上清，其他设备下次同步时清、它们在 iCloud 里的旧副本跟着换掉；
    /// 很久不同步的旧设备要在设备页删掉，它的副本才会删。
    private var allDevicesMessage: String {
        let others = syncDevices.filter { !$0.isThis }
        let zh: String
        let en: String
        let ja: String
        if let first = others.first {
            zh = others.count == 1 ? first.name + " " : "\(first.name) 等其他设备"
            en = others.count == 1 ? first.name : "\(first.name) and your other devices"
            ja = others.count == 1 ? first.name + " " : "\(first.name) などほかのデバイス"
        } else {
            zh = "其他设备"
            en = "your other devices"
            ja = "ほかのデバイス"
        }
        return L("开着 iCloud 同步，学到的词会在所有设备上一起清掉：这台马上清，\(zh)下次同步时清，它们在 iCloud 里的旧副本也跟着换掉。很久不同步的旧设备，去「同步与备份 › 设备」里删掉它，才会把它的副本也删掉。候选会回到默认顺序。",
                 "With iCloud Sync on, learned words are cleared on all devices: this device right away, and \(en) the next time they sync, when their old copies in iCloud are replaced too. For an old device that hasn't synced in a long time, delete it under Sync & Backup › Devices to delete its copy. Candidates go back to the default order.",
                 "iCloud 同期がオンなので、学習した語はすべてのデバイスで消去されます。このデバイスはすぐに、\(ja)は次の同期時に消去され、iCloud 上の古いコピーも置き換わります。長い間同期していない古いデバイスは、「同期とバックアップ › デバイス」で削除するとそのコピーも削除されます。候補は初期の順番に戻ります。")
    }

    /// 「第 1 版 · 10月26日」。
    private var agreedVersionText: String {
        let version = PrivacyConsent.agreedVersion
        let date = PrivacyConsent.agreedDate.map { " · " + Loc.monthDay($0) } ?? ""
        return L("第 \(version) 版", "Version \(version)", "第 \(version) 版") + date
    }

    private var confirmTitle: String {
        switch confirm {
        case .history: return L("清除 AI 历史？历史页的记录和键盘里正在用的这一轮都会删除。", "Clear AI history? Records on the History tab and the round in use on the keyboard will be deleted.",
                                "AI の履歴を消去しますか？履歴タブの記録とキーボードで使用中の回が削除されます。")
        case .learning:
            if ICloudSync.isEnabled {
                return L("清除所有设备的拼音学习记录？", "Clear pinyin learning on all devices?", "すべてのデバイスのピンイン学習データを消去しますか？")
            }
            return L("清除拼音学习记录？候选会回到默认的顺序。", "Clear pinyin learning? Candidates go back to the default order.",
                     "ピンインの学習データを消去しますか？候補は初期の順番に戻ります。")
        case .stats: return L("清除使用统计？首页的次数和图表会从零开始。", "Clear usage stats? The counts and charts on Home start over.",
                              "利用統計を消去しますか？ホームの回数とグラフはゼロからになります。")
        case .clipboard: return L("清除剪贴板记录？键盘「常用 › 剪贴板」里的记录会全部删除。", "Clear clipboard history? Everything under Phrases › Clipboard on the keyboard will be deleted.",
                                  "クリップボード履歴を消去しますか？キーボードの「定型文 › クリップボード」の記録がすべて削除されます。")
        case nil: return ""
        }
    }

    /// 一个已同意的地址，右边只撤回它自己。长地址换行，辅助功能大字号时「撤回」放到下一行。
    private func consentRow(_ row: ConsentRow) -> some View {
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
        return layout {
            VStack(alignment: .leading, spacing: 2) {
                Text(row.endpoint)
                Text(row.detail).font(.footnote).foregroundStyle(.secondary)
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            Button(role: .destructive) {
                ConsentStore.revoke(row.endpoint)
                consents = ConsentStore.records
            } label: {
                Text(L("撤回", "Withdraw", "撤回"))
                    .foregroundStyle(Color(hex: 0xFF3B30))
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            // 只有按钮能点，点地址不算。
            .buttonStyle(.borderless)
            .accessibilityLabel(L("撤回 ", "Withdraw ", "撤回 ") + row.endpoint)
        }
    }

    /// 红字整行按钮（CP4），清除后换成灰色「已清除」。
    private func clearRow(_ title: String, target: ClearTarget, detail: String? = nil) -> some View {
        Button { confirm = target } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(cleared.contains(target) ? Color.secondary : Color(hex: 0xFF3B30))
                    if let detail { Text(detail).font(.caption).foregroundStyle(.secondary) }
                }
                Spacer()
                if cleared.contains(target) {
                    Label(L("已清除", "Cleared", "消去しました"), systemImage: "checkmark")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .disabled(cleared.contains(target))
    }
}

extension RimeStore {
    /// 拼音学习记录是用户目录里的 *.userdb，删掉后引擎下次启动会重新建。
    /// 没开完全访问时键盘用自己的目录，App 删不到，那份在关掉键盘后也不会同步过来。
    static func clearLearning() {
        guard let paths else { return }
        let fm = FileManager.default
        let items = (try? fm.contentsOfDirectory(at: paths.user, includingPropertiesForKeys: nil)) ?? []
        for url in items where url.lastPathComponent.contains(".userdb") {
            try? fm.removeItem(at: url)
        }
        // 开着 iCloud 同步时，所有设备一起清，iCloud 里的快照也删掉（同步方案 1.5）。
        ICloudSync.noteLearningCleared()
    }
}

// MARK: - 隐私政策（P07）

/// 顶部中文 / English / 日本語切换，默认跟界面语言；白色卡片，标题、生效日期、分节正文。
struct PrivacyPolicyView: View {
    @State private var language: AppLanguage = Loc.current == .system ? .zh : Loc.current

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Picker("", selection: $language) {
                    Text("中文").tag(AppLanguage.zh)
                    Text("English").tag(AppLanguage.en)
                    Text("日本語").tag(AppLanguage.ja)
                }
                .pickerStyle(.segmented)

                VStack(alignment: .leading, spacing: 12) {
                    Text(title).font(.system(size: 22, weight: .bold))
                    Text(effective).font(.footnote).foregroundStyle(.secondary)
                    ForEach(Array(PolicyBlock.parse(PrivacyPolicy.text(language)).enumerated()), id: \.offset) { _, block in
                        block.view
                    }
                }
                .padding(18)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
            }
            .padding(16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(L("隐私政策", "Privacy Policy", "プライバシーポリシー"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private var title: String {
        switch language {
        case .en: return "Enclave Privacy Policy"
        case .ja: return "Enclave プライバシーポリシー"
        case .zh, .system: return "飞地输入法隐私政策"
        }
    }

    private var effective: String {
        let formatter = DateFormatter()
        formatter.dateStyle = .long
        switch language {
        case .en:
            formatter.locale = Locale(identifier: "en_US")
            return "Effective date: " + formatter.string(from: PrivacyPolicy.effectiveDate)
        case .ja:
            formatter.locale = Locale(identifier: "ja_JP")
            return "施行日：" + formatter.string(from: PrivacyPolicy.effectiveDate)
        case .zh, .system:
            formatter.locale = Locale(identifier: "zh_CN")
            return "生效日期：" + formatter.string(from: PrivacyPolicy.effectiveDate)
        }
    }
}

/// 把隐私政策的 Markdown 拆成标题和段落；段落里的加粗用系统的 Markdown 解析。
private enum PolicyBlock {
    case heading(String), subheading(String), paragraph(String)

    static func parse(_ text: String) -> [PolicyBlock] {
        text.components(separatedBy: "\n\n").compactMap { chunk in
            let trimmed = chunk.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { return nil }
            if trimmed.hasPrefix("### ") { return .subheading(String(trimmed.dropFirst(4))) }
            if trimmed.hasPrefix("## ") { return .heading(String(trimmed.dropFirst(3))) }
            return .paragraph(trimmed)
        }
    }

    @ViewBuilder
    var view: some View {
        switch self {
        case .heading(let text):
            Text(text).font(.system(size: 16, weight: .semibold)).padding(.top, 6)
        case .subheading(let text):
            Text(text).font(.system(size: 14.5, weight: .semibold))
        case .paragraph(let text):
            let options = AttributedString.MarkdownParsingOptions(interpretedSyntax: .inlineOnlyPreservingWhitespace)
            Text((try? AttributedString(markdown: text, options: options)) ?? AttributedString(text))
                .font(.system(size: 14))
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

// MARK: - 关于（P08）

struct AboutView: View {
    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "—"
    }

    static var build: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "—"
    }

    /// 开发版标签（0.93_1 这样），正式、内测、公测包为空。
    static var devLabel: String? {
        (Bundle.main.object(forInfoDictionaryKey: "EnclaveDevLabel") as? String).flatMap { $0.isEmpty ? nil : $0 }
    }

    var body: some View {
        List {
            Section {
                VStack(spacing: 8) {
                    Image("AboutIcon")
                        .resizable()
                        .frame(width: 72, height: 72)
                        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                    Text(L("飞地输入法", "Enclave", "Enclave")).font(.system(size: 20, weight: .bold))
                    Text(Self.devLabel.map { L("开发版 \($0)（\(Self.build)）", "Dev \($0) (\(Self.build))", "開発版 \($0)（\(Self.build)）") }
                         ?? L("版本 \(Self.version)（\(Self.build)）", "Version \(Self.version) (\(Self.build))", "バージョン \(Self.version)（\(Self.build)）"))
                        .font(.system(size: 14))
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .listRowBackground(Color.clear)
            }
            Section {
                NavigationLink(value: AppRouter.SettingsPage.privacyPolicy) {
                    Text(L("隐私政策", "Privacy Policy", "プライバシーポリシー"))
                }
                Link(destination: LegalLinks.terms) {
                    rowLink(L("用户协议", "Terms of Use", "利用規約"))
                }
                if let mail = URL(string: "mailto:\(LegalInfo.email)"), LegalInfo.email.contains("@") {
                    Link(destination: mail) {
                        rowLink(L("联系我们", "Contact Us", "お問い合わせ"))
                    }
                }
            }
            Section {
                NavigationLink(value: AppRouter.SettingsPage.licenses) {
                    HStack {
                        Text(L("万象拼音 · 拼音词库", "Wanxiang Pinyin · Dictionary", "万象ピンイン · 辞書"))
                        Spacer()
                        Text("CC BY 4.0").foregroundStyle(.secondary)
                    }
                }
                NavigationLink(value: AppRouter.SettingsPage.licenses) {
                    HStack {
                        Text(L("Tatoeba · 英文联想", "Tatoeba · English suggestions", "Tatoeba · 英語の予測"))
                        Spacer()
                        Text("CC BY 2.0 FR").foregroundStyle(.secondary)
                    }
                }
                NavigationLink(value: AppRouter.SettingsPage.licenses) {
                    HStack {
                        Text(L("开源许可", "Open Source Licenses", "オープンソースライセンス"))
                        Spacer()
                        Text(L("\(OpenSource.components.count) 项", "\(OpenSource.components.count)", "\(OpenSource.components.count) 件"))
                            .foregroundStyle(.secondary)
                    }
                }
            } header: {
                Text(L("致谢", "Acknowledgements", "謝辞"))
            } footer: {
                Text(OpenSource.wanxiangAttribution)
            }
            // ICP 备案号（CP6）：号码下来之前整组不显示。
            if !LegalInfo.icpNumber.isEmpty {
                Section {
                    Link(destination: LegalLinks.icp) {
                        HStack {
                            Text(L("ICP备案号", "ICP filing", "ICP 届出番号")).foregroundStyle(.primary)
                            Spacer()
                            Text(LegalInfo.icpNumber).font(.system(size: 15)).foregroundStyle(AppColor.purple)
                            Image(systemName: "arrow.up.right").font(.footnote).foregroundStyle(AppColor.purple)
                        }
                    }
                }
            }
        }
        .navigationTitle(L("关于飞地输入法", "About Enclave", "Enclave について"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func rowLink(_ title: String) -> some View {
        HStack {
            Text(title).foregroundStyle(.primary)
            Spacer()
            Image(systemName: "arrow.up.right").font(.footnote).foregroundStyle(.tertiary)
        }
    }
}

// MARK: - 开源许可（P09）

/// 顶部「数据」卡片写全万象拼音 CC BY 4.0、Tatoeba CC BY 2.0 FR 要求的署名；下面是软件组件，点进去看版权声明和许可全文。
struct LicensesView: View {
    var body: some View {
        List {
            Section(L("数据", "Data", "データ")) {
                VStack(alignment: .leading, spacing: 8) {
                    Text(L("万象拼音", "Wanxiang Pinyin", "万象ピンイン")).font(.headline)
                    info(L("作者", "Author", "作者"), "amzxyz")
                    info(L("来源", "Source", "出典"), "github.com/amzxyz/rime_wanxiang")
                    info(L("许可", "License", "ライセンス"),
                         L("知识共享 署名 4.0 国际（CC BY 4.0）", "Creative Commons Attribution 4.0 International (CC BY 4.0)",
                           "クリエイティブ・コモンズ 表示 4.0 国際（CC BY 4.0）"))
                    info(L("改动", "Changes", "変更点"),
                         L("去掉了拼音声调，并按词频删减了词条。", "Tone marks removed and entries trimmed by frequency.", "声調を除き、頻度に応じて語を削っています。"))
                    Text(L("原作品按现状提供，不附带任何担保；改动由飞地输入法做出，与原作者无关。",
                           "The original work is provided as is, without warranty of any kind. Changes were made by Enclave and are not endorsed by the original author.",
                           "原著作物は現状のまま提供され、いかなる保証もありません。変更は Enclave によるもので、原作者とは関係ありません。"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Link("creativecommons.org/licenses/by/4.0", destination: URL(string: "https://creativecommons.org/licenses/by/4.0/")!)
                        .font(.footnote)
                }
                .padding(.vertical, 4)
                // 英文下一个词联想的相邻词统计（scripts/build-english.py）。写法照万象拼音那张（05 核对 #227 时建议加）。
                VStack(alignment: .leading, spacing: 8) {
                    Text(L("Tatoeba 英文例句", "Tatoeba English sentences", "Tatoeba 英語例文")).font(.headline)
                    info(L("作者", "Author", "作者"), L("Tatoeba 贡献者", "Tatoeba contributors", "Tatoeba の貢献者"))
                    info(L("来源", "Source", "出典"), "tatoeba.org")
                    info(L("许可", "License", "ライセンス"),
                         L("知识共享 署名 2.0 法国（CC BY 2.0 FR）", "Creative Commons Attribution 2.0 France (CC BY 2.0 FR)",
                           "クリエイティブ・コモンズ 表示 2.0 フランス（CC BY 2.0 FR）"))
                    info(L("改动", "Changes", "変更点"),
                         L("只用了英文例句里相邻两个词的统计，做英文下一个词联想；没有收录例句原文。",
                           "Only counts of adjacent word pairs in the English sentences are used, for English next-word suggestions. The sentences themselves are not included.",
                           "英語の例文で隣り合う 2 語の統計だけを英語の次の単語の予測に使っています。例文そのものは含みません。"))
                    Text(L("原作品按现状提供，不附带任何担保；改动由飞地输入法做出，与原作者无关。",
                           "The original work is provided as is, without warranty of any kind. Changes were made by Enclave and are not endorsed by the original authors.",
                           "原著作物は現状のまま提供され、いかなる保証もありません。変更は Enclave によるもので、原作者とは関係ありません。"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Link("creativecommons.org/licenses/by/2.0/fr", destination: URL(string: "https://creativecommons.org/licenses/by/2.0/fr/")!)
                        .font(.footnote)
                }
                .padding(.vertical, 4)
            }
            // 扩展词库（B6）的署名：THUOCL（MIT）、百科词库（CC BY-SA 4.0）、Wikidata（CC0，T106）。
            Section(L("扩展词库", "Extra dictionaries", "拡張辞書")) {
                VStack(alignment: .leading, spacing: 8) {
                    Text(L("THUOCL 清华大学开放中文词库", "THUOCL (Tsinghua Open Chinese Lexicon)", "THUOCL 清華大学オープン中国語辞書")).font(.headline)
                    Text(ExtDictAttribution.thuocl).font(.subheadline)
                    Text(L("内置的成语、地名、IT、财经，和在线的医学、法律、诗词、历史名人、饮食、汽车、动物词库。", "Built-in idioms, place names, IT and finance, and the online medicine, law, poetry, historical figures, food, cars and animals dictionaries.", "内蔵の成語・地名・IT・財経と、オンラインの医学・法律・詩詞・歴史上の人物・飲食・自動車・動物の辞書。"))
                        .font(.footnote).foregroundStyle(.secondary)
                    Link("github.com/thunlp/THUOCL", destination: URL(string: "https://github.com/thunlp/THUOCL/blob/master/LICENSE")!).font(.footnote)
                }
                .padding(.vertical, 4)
                VStack(alignment: .leading, spacing: 8) {
                    Text(Storefront.isMainlandChina ? L("百科词库", "Encyclopedia dictionary", "百科辞書") : L("维基百科词库", "Wikipedia dictionary", "ウィキペディア辞書")).font(.headline)
                    Text(ExtDictAttribution.wiki).font(.subheadline)
                    Text(L("原作品按现状提供，不附带任何担保；改动由飞地输入法做出，与原作者无关。",
                           "The original work is provided as is, without warranty of any kind. Changes were made by Enclave and are not endorsed by the original authors.",
                           "原著作物は現状のまま提供され、いかなる保証もありません。変更は Enclave によるもので、原作者とは関係ありません。"))
                        .font(.footnote).foregroundStyle(.secondary)
                    Link("creativecommons.org/licenses/by-sa/4.0", destination: URL(string: "https://creativecommons.org/licenses/by-sa/4.0/")!).font(.footnote)
                }
                .padding(.vertical, 4)
                VStack(alignment: .leading, spacing: 8) {
                    Text("Wikidata").font(.headline)
                    Text(ExtDictAttribution.wikidata).font(.subheadline)
                    Text(L("内置的景点、机场、地标、餐厅词库和英文补全里的地名，在线的名人、化学品、品牌与公司、产品与应用词库，以及游戏名词库里的部分游戏名。", "The built-in places dictionary, place names in English suggestions, the online people, chemicals, brands and products dictionaries, and some of the names in the game titles dictionary.", "内蔵の観光地辞書、英語の候補に出る地名、オンラインの人名・化学品・ブランド・製品辞書、ゲームタイトル辞書の一部の名前。"))
                        .font(.footnote).foregroundStyle(.secondary)
                    Link("creativecommons.org/publicdomain/zero/1.0", destination: URL(string: "https://creativecommons.org/publicdomain/zero/1.0/")!).font(.footnote)
                }
                .padding(.vertical, 4)
                VStack(alignment: .leading, spacing: 8) {
                    // 05：只写这一句，不提任何榜单或点评网站。
                    Text(L("网红打卡：飞地输入法整理", "Trending spots: compiled by Enclave", "話題のスポット：Enclave が編集")).font(.subheadline)
                }
                .padding(.vertical, 4)
                VStack(alignment: .leading, spacing: 8) {
                    // T108，05 意见第 1 节定的写法；只列实际用到的目录。
                    Text(L("政府公开目录", "Public government catalogs", "政府の公開目録")).font(.headline)
                    Text(ExtDictAttribution.gov).font(.subheadline)
                    Text(L("在线的工业品、药品与器械词库。", "The online industrial products and drugs & devices dictionaries.", "オンラインの工業製品・医薬品と医療機器の辞書。"))
                        .font(.footnote).foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)
                VStack(alignment: .leading, spacing: 8) {
                    Text("OpenStreetMap").font(.headline)
                    Text(ExtDictAttribution.osm).font(.subheadline)
                    Text(L("在线的海外餐厅词库和英文补全里的海外餐厅名。", "The online restaurants abroad dictionary and restaurant names in English suggestions.", "オンラインの海外のレストラン辞書と、英語の候補に出るレストラン名。"))
                        .font(.footnote).foregroundStyle(.secondary)
                    Link("openstreetmap.org/copyright", destination: URL(string: "https://www.openstreetmap.org/copyright")!).font(.footnote)
                    Link("opendatacommons.org/licenses/odbl/1-0", destination: URL(string: "https://opendatacommons.org/licenses/odbl/1-0/")!).font(.footnote)
                }
                .padding(.vertical, 4)
            }
            Section(L("软件组件", "Software", "ソフトウェア")) {
                ForEach(OpenSource.components) { component in
                    NavigationLink {
                        LicenseText(component: component)
                    } label: {
                        HStack {
                            Text(component.name)
                            Spacer()
                            Text(component.license.name).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .navigationTitle(L("开源许可", "Open Source Licenses", "オープンソースライセンス"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func info(_ label: String, _ value: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(label).font(.subheadline).foregroundStyle(.secondary).fixedSize().frame(minWidth: 64, alignment: .leading)
            Text(value).font(.subheadline).fixedSize(horizontal: false, vertical: true)
        }
    }
}

private struct LicenseText: View {
    let component: OpenSource.Component

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(component.copyright).font(.subheadline.weight(.semibold))
                if let url = URL(string: component.url) {
                    Link(component.url, destination: url).font(.footnote)
                }
                Text(component.license.text(copyright: component.copyright))
                    .font(.system(size: 12.5, design: .monospaced))
                    .ownCopySelectable()
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .navigationTitle(component.name)
        .navigationBarTitleDisplayMode(.inline)
    }
}

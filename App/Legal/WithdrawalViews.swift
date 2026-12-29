import SwiftUI

private typealias Copy = WithdrawalCopy

struct WithdrawalSections: View {
    @ObservedObject private var flow = WithdrawalFlow.shared
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var router: AppRouter
    private var rows: [ConsentRow] { ConsentRow.rows(flow.records, settings: store.settings) }

    var body: some View {
        Group {
            Section(L("隐私政策同意情况", "Privacy Policy consent", "プライバシーポリシーへの同意")) {
                LabeledContent(L("状态", "Status", "状態"), value: flow.summary(agreed: router.privacyAgreed))
                if router.privacyAgreed, flow.state != nil {
                    LabeledContent(L("同意的版本", "Version", "同意した版"), value: version)
                }
            }
            if let result = flow.result {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        if let host = result.scope.endpoint { address(host) }
                        Label(resultText(result.scope, result.withdrawn), systemImage: "checkmark.circle.fill")
                            .font(.subheadline).foregroundStyle(.green)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("withdrawal.result")
                }
            }
            if flow.state == nil || flow.issues[.all] != nil || router.privacyAgreed || flow.currentChoice(.all) != nil {
                Section {
                    control(.all)
                } footer: {
                    if flow.currentChoice(.all) == nil, flow.issues[.all] == nil, flow.state != nil { Text(Copy.intro) }
                }
            } else {
                Section {
                    Button { router.showsPrivacyWelcome = true } label: {
                        Text(L("阅读并同意", "Read and Agree", "読んで同意する")).fontWeight(.semibold)
                            .foregroundStyle(AppColor.purple).frame(minHeight: 44)
                    }
                } footer: { Text(Copy.readAgain) }
            }
            if !rows.isEmpty || router.privacyAgreed {
                Section {
                    if rows.isEmpty, flow.state != nil {
                        Text(L("没有已同意的地址", "No allowed addresses", "許可したアドレスはありません")).foregroundStyle(.secondary)
                    }
                    ForEach(rows) { row in
                        let scope = AIWithdrawal.Scope.address(row.endpoint)
                        VStack(alignment: .leading, spacing: 4) {
                            if idle(scope), flow.state != nil {
                                ViewThatFits(in: .horizontal) {
                                    HStack(spacing: 12) {
                                        information(row).fixedSize()
                                        Spacer(minLength: 0)
                                        action(scope, .pause, Copy.withdrawHost, destructive: true).fixedSize()
                                    }
                                    VStack(alignment: .leading, spacing: 0) {
                                        information(row)
                                        action(scope, .pause, Copy.withdrawHost, destructive: true)
                                    }
                                }
                            } else {
                                information(row)
                                if flow.state != nil { control(scope) }
                            }
                        }
                    }
                } header: {
                    Text(flow.result?.scope.endpoint != nil && flow.result?.withdrawn == true
                         ? Copy.other : L("AI 发送", "AI sending", "AI の送信"))
                } footer: {
                    Text(rows.isEmpty
                         ? L("文字只会发送到你同意的地址。下次用 AI 时会先问你。",
                             "Text is only sent to addresses you've allowed. You'll be asked the next time you use AI.",
                             "文章は許可したアドレスにだけ送信されます。次に AI を使うときに確認します。")
                         : Copy.hostIntro)
                }
            }
        }
    }

    private var version: String {
        let n = PrivacyConsent.agreedVersion
        let date = PrivacyConsent.agreedDate.map { " · " + Loc.monthDay($0) } ?? ""
        return L("第 \(n) 版", "Version \(n)", "第 \(n) 版") + date
    }

    private func resultText(_ scope: AIWithdrawal.Scope, _ withdrawn: Bool) -> String {
        if withdrawn { return scope == .all ? Copy.withdrawn : Copy.withdrawnHost }
        return scope == .all ? Copy.restoredAll : Copy.restored
    }

    private func idle(_ scope: AIWithdrawal.Scope) -> Bool {
        flow.busy != scope && flow.currentChoice(scope) == nil && flow.issues[scope] == nil
    }

    private func information(_ row: ConsentRow) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            address(row.endpoint)
            Text(row.detail).font(.footnote).foregroundStyle(.secondary)
        }.fixedSize(horizontal: false, vertical: true)
    }

    private func address(_ value: String) -> some View {
        Text(verbatim: value).lineLimit(nil).fixedSize(horizontal: false, vertical: true)
    }

    private func action(_ scope: AIWithdrawal.Scope, _ command: WithdrawalFlow.Action?,
                        _ title: String, destructive: Bool = false) -> some View {
        Button {
            if let command { flow.perform(command, scope: scope, router: router) }
            else { flow.review(scope) }
        } label: {
            Text(title).foregroundStyle(destructive ? Color.red : AppColor.purple)
                .frame(minWidth: 44, minHeight: 44, alignment: .leading).contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(Text(title + (scope.endpoint.map { " " + $0 } ?? "")))
        .disabled(flow.busy != nil || (scope != .all && (flow.currentChoice(.all) != nil || flow.issues[.all] != nil)))
    }

    @ViewBuilder private func control(_ scope: AIWithdrawal.Scope) -> some View {
        let global = scope == .all
        let paused = global ? Copy.paused : Copy.pausedHost
        let risk = global ? Copy.risk : Copy.hostRisk
        if flow.busy == scope {
            HStack { ProgressView(); Text(flow.status).font(.subheadline) }
        } else if case .unsaved = flow.issues[scope] {
            hint(Copy.unsaved, risk, error: true)
            action(scope, .pause, Copy.retryPause)
        } else if flow.state == nil || flow.issues[scope] == .changed {
            hint(Copy.changed, risk)
            action(scope, .check, Copy.recheck)
        } else if case let .unknown(command) = flow.issues[scope] {
            let text = switch command {
            case .finish(_, true): Copy.unknownWithdrawal
            case .finish(_, false): Copy.unknownRecovery
            default: Copy.unknownPause
            }
            hint(text, risk)
            action(scope, .check, Copy.recheck)
        } else if let choice = flow.currentChoice(scope) {
            let retry: Bool? = {
                if case let .incomplete(old, withdraw) = flow.issues[scope], old == choice { return withdraw }
                switch flow.state?[scope]?.phase {
                case .withdrawing: return true
                case .restoring: return false
                default: return nil
                }
            }()
            if let withdraw = retry {
                hint(paused, withdraw ? (global ? Copy.unfinished : Copy.unfinishedHost)
                                      : (global ? Copy.restoreFailed : Copy.pausedRecovery))
                action(scope, .finish(choice, withdraw), withdraw ? Copy.retryWithdraw : Copy.retryRestore, destructive: withdraw)
            } else {
                hint(paused, global ? Copy.resumeChoice : Copy.resumeHostChoice)
                action(scope, nil, Copy.review)
            }
        } else {
            action(scope, .pause, global ? Copy.withdraw : Copy.withdrawHost, destructive: true)
        }
    }

    private func hint(_ title: String, _ body: String, error: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(title, systemImage: "exclamationmark.circle.fill")
                .font(.subheadline.weight(.semibold)).foregroundStyle(error ? Color.red : Color.orange)
            Text(body).font(.footnote).foregroundStyle(.secondary)
        }
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityElement(children: .combine)
    }
}

private struct WithdrawalSheet: View {
    let item: WithdrawalFlow.Sheet
    let row: ConsentRow?
    let agreed: Bool
    let decide: (Bool) -> Void
    private var host: String? { item.choice.scope.endpoint }
    private var detail: String {
        guard let host else { return Copy.device.replacingOccurrences(of: "iPhone", with: DeviceName.current) }
        guard row?.endpoint == host else { return L("使用此地址的所有接口", "All services using this address", "このアドレスを使うすべてのサービス") }
        switch row?.use {
        case .polish: return Copy.polish
        case .answer: return L("用于问答", "Used for Q&A", "「質問」で使用")
        case .both: return L("用于润色、帮回和问答", "Used for Polish, Help Reply and Q&A", "「整える」「返信アシスト」「質問」で使用")
        default: return L("现在没在用", "Not in use", "現在は未使用")
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Label(host == nil ? Copy.paused : Copy.pausedHost, systemImage: "pause.circle.fill")
                    .font(.footnote.weight(.semibold)).foregroundStyle(.orange)
                Text(host == nil ? Copy.confirm : Copy.confirmHost).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                HStack(spacing: 12) {
                    Image(systemName: host == nil ? "checkmark.shield" : "globe").foregroundStyle(AppColor.purple)
                    VStack(alignment: .leading, spacing: 3) {
                        if let host { Text(verbatim: host).font(.headline).fixedSize(horizontal: false, vertical: true) }
                        Text(detail).font(host == nil ? .headline : .footnote)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(14)
                .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
                Text(host == nil ? Copy.effects : Copy.hostEffects)
                if host == nil { Text(Copy.downloadEffects) } else if agreed { Text(Copy.preserved) }
                Text(Copy.notice).font(.callout).foregroundStyle(.secondary)
                button(host == nil ? Copy.withdraw : Copy.finalHost, red: true)
                button(Copy.cancel, red: false)
            }
            .font(.subheadline).padding(24)
        }
    }

    private func button(_ title: String, red: Bool) -> some View {
        let color: Color = red ? .red : AppColor.purple
        return Button { decide(red) } label: {
            Text(title).font(.body.weight(.semibold)).foregroundStyle(color)
                .frame(maxWidth: .infinity, minHeight: 50).padding(.horizontal, 6)
                .background(color.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
        }.buttonStyle(.plain)
            .accessibilityIdentifier(red ? "withdrawal.confirm" : "withdrawal.cancel")
    }
}

struct WithdrawalPresentation: ViewModifier {
    @ObservedObject private var flow = WithdrawalFlow.shared
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var router: AppRouter
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var size

    private var rows: [ConsentRow] { ConsentRow.rows(flow.records, settings: store.settings) }

    func body(content: Content) -> some View {
        content
        .onAppear { flow.enter() }
        .onDisappear { flow.leave() }
        .onChange(of: phase) { phase in
            if phase == .active { flow.enter() } else if phase == .background { flow.leave() }
        }
        .sheet(item: $flow.sheet) { item in
            WithdrawalSheet(item: item, row: rows.first { $0.endpoint == item.choice.scope.endpoint },
                            agreed: router.privacyAgreed) { withdraw in
                flow.decide(item, withdraw: withdraw, router: router)
            }
            .presentationDetents([.fraction(size.isAccessibilitySize ? 0.95 : 0.76), .large])
        }
    }

}

import SwiftUI

private typealias Copy = WithdrawalCopy

struct WithdrawalSections: View {
    @ObservedObject private var flow = WithdrawalFlow.shared
    @EnvironmentObject private var store: AppStore
    @EnvironmentObject private var router: AppRouter
    private var rows: [ConsentRow] { ConsentRow.rows(flow.records, settings: store.settings) }

    // 核对可能比路由缓存更早读到已撤回。只约束本页显示，不能借此重新授予权限。
    private var policyAgreed: Bool {
        router.privacyAgreed && flow.state?.global?.phase != .withdrawn
    }

    var body: some View {
        Group {
            Section(L("隐私政策同意情况", "Privacy Policy consent", "プライバシーポリシーへの同意")) {
                LabeledContent(L("状态", "Status", "状態"), value: flow.summary(agreed: policyAgreed))
                if policyAgreed, flow.state != nil {
                    LabeledContent(L("同意的版本", "Version", "同意した版"), value: version)
                }
            }
            if let title = flow.policyOutcome {
                Section { outcome(title) }
            }
            if flow.state == nil || flow.issues[.all] != nil || policyAgreed || flow.currentChoice(.all) != nil {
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
            Section {
                if let result = flow.result, result.scope == .interfaces, result.withdrawn {
                    outcome(Copy.allDone, detail: Copy.laterUsage)
                } else {
                    if flow.result?.scope == .interfaces { outcome(Copy.cancelled) }
                    ForEach(rows) { row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: row.endpoint).lineLimit(nil)
                            Text(row.detail).font(.footnote).foregroundStyle(.secondary)
                        }
                        .fixedSize(horizontal: false, vertical: true)
                    }
                    if !rows.isEmpty || !idle(.interfaces) {
                        control(.interfaces)
                    } else if flow.state != nil {
                        Text(L("没有已同意的地址", "No allowed addresses", "許可したアドレスはありません"))
                            .foregroundStyle(.secondary)
                    }
                }
            } header: {
                Text(L("AI 发送", "AI sending", "AI の送信"))
            } footer: {
                if !rows.isEmpty, idle(.interfaces), policyAgreed { Text(Copy.interfacesIntro) }
            }
        }
    }

    private func outcome(_ title: String, detail: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(title, systemImage: "checkmark.circle.fill")
                .font(.subheadline.weight(.semibold)).foregroundStyle(.green)
            if let detail { Text(detail).font(.footnote).foregroundStyle(.secondary) }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("withdrawal.result")
    }

    private var version: String {
        let n = PrivacyConsent.agreedVersion
        let date = PrivacyConsent.agreedDate.map { " · " + Loc.monthDay($0) } ?? ""
        return L("第 \(n) 版", "Version \(n)", "第 \(n) 版") + date
    }

    private func idle(_ scope: AIWithdrawal.Scope) -> Bool {
        flow.busy != scope && flow.currentChoice(scope) == nil && flow.issues[scope] == nil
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
        .accessibilityLabel(Text(title))
        .disabled(flow.busy != nil || (scope != .all && (!policyAgreed || flow.currentChoice(.all) != nil || flow.issues[.all] != nil)))
    }

    @ViewBuilder private func control(_ scope: AIWithdrawal.Scope) -> some View {
        let global = scope == .all
        let paused = Copy.paused
        let risk = Copy.risk
        if flow.busy == scope {
            HStack { ProgressView(); Text(flow.status).font(.subheadline) }
        } else if flow.state == nil || flow.issues[scope] == .changed {
            hint(Copy.changed, Copy.invalid)
            action(scope, .check, Copy.recheck)
        } else if case .unsaved = flow.issues[scope] {
            hint(Copy.unsaved, risk, error: true)
            action(scope, .pause, Copy.retryPause)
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
                hint(paused, withdraw ? (global ? Copy.unfinished : Copy.incomplete)
                                      : Copy.restoreFailed)
                action(scope, .finish(choice, withdraw), withdraw ? Copy.retryWithdraw : Copy.retryRestore, destructive: withdraw)
            } else {
                hint(paused, global ? Copy.resumeChoice : Copy.continueAll)
                action(scope, nil, Copy.review)
            }
        } else {
            action(scope, .pause, global ? Copy.policyEntry : Copy.withdrawInterfaces, destructive: true)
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
    let count: Int
    let decide: (Bool) -> Void
    private var policy: Bool { item.choice.scope == .all }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Label(Copy.paused, systemImage: "pause.circle.fill")
                    .font(.footnote.weight(.semibold)).foregroundStyle(.orange)
                Text(policy ? Copy.confirm : Copy.askAll).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                HStack(spacing: 12) {
                    Image(systemName: policy ? "checkmark.shield" : "globe").foregroundStyle(AppColor.purple)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(policy ? Copy.device.replacingOccurrences(of: "iPhone", with: DeviceName.current)
                                    : Copy.count(count)).font(.headline).fixedSize(horizontal: false, vertical: true)
                        if !policy { Text(Copy.allAddresses).font(.footnote).foregroundStyle(.secondary) }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(14)
                .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
                Text(policy ? Copy.effects : Copy.unaffected)
                Text(policy ? Copy.downloadEffects : Copy.nextUsage)
                Text(Copy.notice).font(.callout).foregroundStyle(.secondary)
                button(policy ? Copy.withdraw : Copy.withdrawInterfaces, red: true)
                button(policy ? Copy.cancel : L("取消撤回", "Cancel", "キャンセル"), red: false)
            }
            .font(.subheadline).padding(24)
        }
    }

    private func button(_ title: String, red: Bool) -> some View {
        let color: Color = red ? .red : AppColor.purple
        return Button { decide(red) } label: {
            Text(title).font(.body.weight(.semibold)).foregroundStyle(color)
                .frame(maxWidth: .infinity, minHeight: 54).padding(.horizontal, 6)
                .background(color.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
        }.buttonStyle(.plain)
            .accessibilityIdentifier(red ? "withdrawal.confirm" : "withdrawal.cancel")
    }
}

struct WithdrawalPresentation: ViewModifier {
    @ObservedObject private var flow = WithdrawalFlow.shared
    @EnvironmentObject private var router: AppRouter
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var size

    func body(content: Content) -> some View {
        content
        .onAppear { flow.enter() }
        .onDisappear { flow.leave() }
        .onChange(of: router.showsPrivacyWelcome) { shown in
            // 说明页以表单展示时，关闭后底下的隐私页不一定会再触发 onAppear。
            if !shown, phase == .active, router.privacyAgreed, flow.state?.global?.phase == .withdrawn {
                flow.enter()
            }
        }
        .onChange(of: phase) { phase in
            if phase == .active { flow.enter() } else if phase == .background { flow.leave() }
        }
        .sheet(item: $flow.sheet) { item in
            WithdrawalSheet(item: item, count: flow.records.count) { withdraw in
                flow.decide(item, withdraw: withdraw, router: router)
            }
            .task(id: item.id) {
                while !Task.isCancelled, flow.sheet?.id == item.id {
                    flow.validate(item)
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
            .presentationDetents([.fraction(size.isAccessibilitySize ? 0.95 : 0.76), .large])
        }
    }

}

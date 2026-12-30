import SwiftUI

/// 所有需要主动发送的主 App 按钮均在用户点按时取得许可。关闭确认页不保留待发闭包。
struct EndpointButton<Label: View>: View {
    enum Purpose { case test, web, sample, optimize, models }
    let url: String
    let purpose: Purpose
    var usesKey = true
    var localAction: (() -> Void)? = nil
    let action: (AIWithdrawal.Permit) -> Void
    @ViewBuilder let label: () -> Label

    private struct Prompt: Identifiable {
        let id = UUID()
        let target: String
        let stamp: AIWithdrawal.Stamp
    }

    @State private var prompt: Prompt?
    @State private var unavailable = false
    @Environment(\.scenePhase) private var phase

    var body: some View {
        Button {
            if let localAction { localAction(); return }
            guard let host = ConsentStore.endpoint(of: url), PrivacyConsent.isAgreed,
                  let state = AIWithdrawal.read(), state.block == nil, !AIWithdrawal.locallyStopped else {
                unavailable = true
                return
            }
            if let permit = AIWithdrawal.appPermit(url, expecting: state.stamp) {
                action(permit)
            } else if !ConsentStore.isConsented(host) {
                prompt = Prompt(target: host, stamp: state.stamp)
            } else { unavailable = true }
        } label: { label() }
        .sheet(item: $prompt) { request in
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text(title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                    HStack {
                        Image(systemName: "globe").foregroundStyle(AppColor.purple)
                        Text(verbatim: request.target).font(.headline).fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading).padding(14)
                    .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
                    VStack(alignment: .leading, spacing: 6) {
                        Text(detail)
                        Text(SendingCopy.persistent)
                        Text(WithdrawalCopy.otherAddress)
                    }
                    Button {
                        guard prompt?.id == request.id else { return }
                        prompt = nil
                        guard phase == .active, ConsentStore.endpoint(of: url) == request.target,
                              let state = AIWithdrawal.read(), state.stamp == request.stamp, state.block == nil,
                              PrivacyConsent.isAgreed, !AIWithdrawal.locallyStopped else { unavailable = true; return }
                        if !ConsentStore.isConsented(request.target) {
                            ConsentStore.grant(request.target, expecting: request.stamp)
                        }
                        guard let permit = AIWithdrawal.appPermit(url, expecting: request.stamp) else {
                            unavailable = true
                            return
                        }
                        action(permit)
                    } label: {
                        Text(allow).fontWeight(.semibold).frame(maxWidth: .infinity, minHeight: 54)
                            .background(AppColor.purple.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
                    }
                    Button { prompt = nil } label: {
                        Text(L("取消", "Cancel", "キャンセル")).frame(maxWidth: .infinity, minHeight: 54)
                    }
                }
                .padding(24)
            }
            .tint(AppColor.purple)
            .presentationDetents([.fraction(0.66), .large])
        }
        .onChange(of: url) { _ in prompt = nil }
        .onChange(of: phase) { if $0 == .background { prompt = nil } }
        .alert(WithdrawalCopy.unavailable, isPresented: $unavailable) {
            Button(L("好", "OK", "OK"), role: .cancel) {}
        }
    }

    private var title: String {
        switch purpose {
        case .test, .web: return WithdrawalCopy.testTitle
        default: return L("允许把文字发送到这个接口？", "Allow sending text to this API?", "この API に文章を送信しますか？")
        }
    }

    private var detail: String {
        switch purpose {
        case .sample: return WithdrawalCopy.sample
        case .optimize: return WithdrawalCopy.style
        case .test: return usesKey ? WithdrawalCopy.testDetail
            : L("测试连接会发送测试内容。", "The connection test sends test content.", "接続テストではテスト用の内容を送信します。")
        case .web: return WithdrawalCopy.web
        case .models: return usesKey ? WithdrawalCopy.list
            : L("将向此地址请求模型列表。", "The model list will be requested from this address.", "このアドレスにモデル一覧をリクエストします。")
        }
    }

    private var allow: String {
        switch purpose {
        case .test, .web: return WithdrawalCopy.testAction
        case .sample: return L("同意并润色", "Allow and Polish", "許可して整える")
        case .optimize: return WithdrawalCopy.improveAction
        case .models: return WithdrawalCopy.fetchAction
        }
    }
}

import SwiftUI

/// 只读提示只在请求被拦截时出现。既不打开 App，也不创建重新授权或重试动作。
struct WithdrawalHint: View {
    let block: AIWithdrawal.Block
    let dismiss: () -> Void

    var body: some View {
        let message = text
        HStack(spacing: 10) {
            Image(systemName: message.paused ? "pause.circle.fill" : "lock")
                .foregroundStyle(Brand.deepPurple)
                .frame(width: 30, height: 30)
                .background(Brand.returnSoftFill, in: RoundedRectangle(cornerRadius: 8))
            ViewThatFits(in: .vertical) {
                lines(message.title, message.body)
                if let short = message.short { lines(message.title, short) }
                ScrollView {
                    lines(message.title, message.short ?? message.body)
                }
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .contentShape(Rectangle()).onTapGesture(perform: dismiss)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(message.title + " " + message.body))
        .accessibilityAction { dismiss() }
    }

    private func lines(_ title: String, _ body: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.system(size: 14, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.8)
            Text(verbatim: body).font(.system(size: 12.5)).foregroundStyle(Brand.cardBody)
                .lineLimit(nil).fixedSize(horizontal: false, vertical: true)
        }
    }

    private var text: (title: String, body: String, short: String?, paused: Bool) {
        let app = Loc.nameInSettings
        switch block {
        case .unknown:
            return (L("无法确认 AI 授权", "Can’t verify AI permission", "AI の許可を確認できません"),
                    L("请到「\(app)」的「设置 › 隐私」核对。当前 AI 操作不可用，基础输入仍可用。",
                      "Check Settings › Privacy in \(app). You can still type.",
                      "\(app) の「設定 › プライバシー」で確認してください。入力はできます。"), nil, false)
        case .paused(nil):
            return (L("本机 AI 发送已暂停", "AI requests are paused", "この端末の AI 送信は一時停止中です"),
                    L("请到「\(app)」的「设置 › 隐私」处理。基础输入仍可用。",
                      "Go to Settings › Privacy in \(app). You can still type.",
                      "\(app) の「設定 › プライバシー」でご確認ください。入力はできます。"), nil, true)
        case .paused(let host?):
            return (L("已暂停向此地址发送", "Sending to this address is paused", "このアドレスへの送信は一時停止中です"),
                    host + "\n" + L("请到「\(app)」的「设置 › 隐私」处理。", "Go to Settings › Privacy in \(app).",
                                    "\(app) の「設定 › プライバシー」でご確認ください。"),
                    L("请在「\(app)」的「设置 › 隐私」查看完整地址。", "See the full address in \(app) › Settings › Privacy.",
                      "詳細は \(app) の「設定 › プライバシー」へ。"), true)
        case .withdrawn(nil):
            return (L("本机 AI 已关闭", "AI is off on this device", "この端末の AI はオフです"),
                    L("如需 AI，请在「\(app)」的「设置 › 隐私」点「阅读并同意」。基础输入仍可用。",
                      "To use AI, open \(app) › Settings › Privacy › Read and Agree. You can still type.",
                      "再開するには \(app) の「設定 › プライバシー」で「読んで同意する」へ。入力はできます。"), nil, false)
        case .withdrawn(let host?):
            let later = L("下次主动使用此地址时，会先询问。", "We’ll ask before you use this address again.",
                          "次にこのアドレスを使う前に確認します。")
            return (L("已撤回此地址的发送授权", "Permission withdrawn", "送信許可を撤回しました"),
                    host + "\n" + later, later, false)
        }
    }
}

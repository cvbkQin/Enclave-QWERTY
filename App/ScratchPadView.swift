import SwiftUI

/// 打字板：一个空输入框，进来 0.6 秒后自动弹出键盘。App 里没有入口，只给 enclave://playground 和 -playground 启动参数用
/// （模拟器截图、scripts/bench/run-bench.sh 打字基准）。原来这两个打开的是使用指引的第一个场景，使用指引 11-26 去掉（对齐清单第 96 条）。
struct ScratchPadView: View {
    /// 输入框绑本地的 @State，改了再抄一份到 ScratchPadDraft（整页重建时从那里接着），打字时不用整页跟着重算。
    /// 打 ni 框里变 nni（bug #69）和绑在哪无关，是多行框带占位文字引起的，见 multilinePlaceholder。
    @State private var text = ScratchPadDraft.shared.text
    @FocusState private var focused: Bool

    var body: some View {
        ScrollView {
            TextField("", text: $text, axis: .vertical)
                .lineLimit(6...)
                .focused($focused)
                .onChange(of: text) { ScratchPadDraft.shared.text = $0 }
                .multilinePlaceholder(L("在这里输入…", "Type here…", "ここに入力…"), when: text.isEmpty)
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
                .padding(16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(L("打字板", "Scratch Pad", "入力テスト"))
        .navigationBarTitleDisplayMode(.inline)
        .task {
            try? await Task.sleep(nanoseconds: 600_000_000)
            focused = true
        }
        .toolbar {
            ToolbarItem(placement: .keyboard) {
                HStack {
                    Spacer()
                    Button(L("收起键盘", "Hide keyboard", "キーボードを閉じる")) { focused = false }
                }
            }
        }
    }
}

/// 打字板里打的字：放在视图外面，iPad 改窗口宽度时设置标签整页重建也不丢；打字板关了（settingsPath 里没有它了）才清（0.99 三审 N17）。
@MainActor
final class ScratchPadDraft: ObservableObject {
    static let shared = ScratchPadDraft()
    @Published var text = ""

    func clear() {
        if !text.isEmpty { text = "" }
    }
}

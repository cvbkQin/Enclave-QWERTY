import SwiftUI
import UIKit

/// 单行输入框，换掉 SwiftUI 的 TextField 用（bug #47）：常用语「标题」框里用九宫格打 yi shen long 选「易盛龙」，
/// 框里成了「y易盛龙」（0.97_23 真机录屏 12-06）。键盘发来的第一个拼音字母一进框就没了下划线，被当成正文落下，
/// 后面的拼音接在它后面。键盘只发了 setMarkedText，微信、备忘录这些 UIKit 输入框里同样打法没事，所以换掉 SwiftUI 的框。
/// 模拟器（iOS 27.2）上让键盘自己打、打字时不停刷新页面、从列表弹出，原来的框都复现不了，以真机为准。
/// 这里就是一个普通 UITextField：框里的字变了才同步到绑定；外面改了绑定才写回框里。正在打拼音（有标记文字）时，
/// 绑定只是没跟上框里的字（整页重画带着旧值）就不写，写回会把还没选字的拼音当正文落下；外面真改了绑定（比如点清除按钮清空）
/// 才写，先把拼音收掉再写，不然框里留着拼音、绑定已经空了（#69 复测：历史搜索框打 ni 没选字就点清除，框里还剩 ni）。
/// 样式照 Form 里的 TextField：正文字号跟着系统字号变、无边框、光标用 App 紫。
/// 历史页的搜索框也换成了它（bug #69）：原来的 SwiftUI 框绑在 HistorySearch.shared 上、每打一个字整个列表跟着刷新，
/// iPad 模拟器上 9 键、26 键打 ni 都成了 nni；同样写法的游戏词库搜索框没事。
struct PinyinSafeTextField: UIViewRepresentable {
    let placeholder: String
    @Binding var text: String
    /// 回车键上的字，默认「完成」；搜索框用 .search。
    var returnKey: UIReturnKeyType = .done
    /// 搜索框这类：不自动大写、不自动纠错（同 SwiftUI 的 .textInputAutocapitalization(.never) 和 .autocorrectionDisabled()）。
    var plain = false

    init(_ placeholder: String, text: Binding<String>, returnKey: UIReturnKeyType = .done, plain: Bool = false) {
        self.placeholder = placeholder
        _text = text
        self.returnKey = returnKey
        self.plain = plain
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextField {
        let field = UITextField()
        field.font = .preferredFont(forTextStyle: .body)
        field.adjustsFontForContentSizeCategory = true
        field.tintColor = UIColor(AppColor.purple)
        field.placeholder = placeholder
        field.text = text
        context.coordinator.synced = text
        // 和 App 里别的单行框一样（根视图 .submitLabel(.done)）：回车键默认写「完成」。
        field.returnKeyType = returnKey
        if plain {
            field.autocapitalizationType = .none
            field.autocorrectionType = .no
        }
        field.delegate = context.coordinator
        field.addTarget(context.coordinator, action: #selector(Coordinator.changed(_:)), for: .editingChanged)
        // 横向撑满这一行，不按字数撑宽。
        field.setContentHuggingPriority(.defaultLow, for: .horizontal)
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        if field.placeholder != placeholder { field.placeholder = placeholder }
        guard field.text != text else {
            coordinator.synced = text
            return
        }
        if field.markedTextRange != nil {
            // 绑定还是框上次同步出去的值：外面没改，只是没跟上正在打的拼音，不写。
            guard text != coordinator.synced else { return }
            coordinator.applying = true
            field.unmarkText()
            coordinator.applying = false
        }
        field.text = text
        coordinator.synced = text
    }

    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: PinyinSafeTextField
        /// 框和绑定最后一次对上的值（框同步出去的，或者外面写进框的）。绑定和它不一样，才是外面改了绑定。
        var synced = ""
        /// 正在把外面的改动写进框：这时框发的变动不往回同步。
        var applying = false

        init(_ parent: PinyinSafeTextField) { self.parent = parent }

        @objc func changed(_ field: UITextField) {
            guard !applying else { return }
            let value = field.text ?? ""
            synced = value
            if parent.text != value { parent.text = value }
        }

        /// 回车收起键盘，和 SwiftUI 的 TextField 一样。
        func textFieldShouldReturn(_ textField: UITextField) -> Bool {
            textField.resignFirstResponder()
            return true
        }
    }
}

extension View {
    /// 让 UIKit 输入框和左边的栏名按第一行文字的基线对齐（HStack(alignment: .firstTextBaseline)）：
    /// UIViewRepresentable 没有基线，不设就按底边对。UITextField 里的字上下居中。
    func pinyinSafeFieldBaseline() -> some View {
        alignmentGuide(.firstTextBaseline) { dimensions in
            let font = UIFont.preferredFont(forTextStyle: .body)
            return (dimensions.height - font.lineHeight) / 2 + font.ascender
        }
    }

    /// 多行输入框（TextField(axis: .vertical)）的占位文字：框本身的占位文字传空，灰字在这里自己叠一层画（bug #69）。
    /// 带占位文字的多行 TextField 在 iPad 上（iPadOS 27.2 模拟器，11、13 寸），空框打第一个拼音字母、占位文字消失的那一下，
    /// 正在拼的第一个字母被当成正文留下：打 ni 框里变 nni。占位文字传空就不会（06 线程对照过）。和 bug #47（单行框「y易盛龙」）
    /// 是同一类毛病，单行框换成了上面的 PinyinSafeTextField。
    /// 灰字用系统占位文字的颜色和正文字号，看上去和原来一样；不挡点击；读屏照旧把它念成输入框的名字。
    /// 接在 TextField 自己的修饰（lineLimit、focused 这些）后面、padding 和背景前面，灰字才和框里第一行字对齐。
    /// 空框的首行基线也在这里补（bug #70）：空的多行 TextField 报的首行基线在框顶上，放在按首行基线对齐的一行里
    /// （常用词「词」、键盘常用语「内容」），框被往下推了约一个字高，灰字比左边的栏名低一截，打第一个字整行才跳上去。
    /// 空着时按正文第一行的基线算（第一行顶着框的上边），有字时用框自己报的。
    func multilinePlaceholder(_ placeholder: String, when empty: Bool) -> some View {
        accessibilityLabel(Text(placeholder))
            .overlay(alignment: .topLeading) {
                if empty {
                    Text(placeholder)
                        .foregroundStyle(Color(uiColor: .placeholderText))
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
            }
            .alignmentGuide(.firstTextBaseline) { dimensions in
                empty ? UIFont.preferredFont(forTextStyle: .body).ascender : dimensions[.firstTextBaseline]
            }
    }
}

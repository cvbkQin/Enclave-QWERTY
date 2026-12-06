import SwiftUI
import UIKit

/// 单行输入框，换掉 SwiftUI 的 TextField 用（bug #47）：常用语「标题」框里用九宫格打 yi shen long 选「易盛龙」，
/// 框里成了「y易盛龙」（0.97_23 真机录屏 12-06）。键盘发来的第一个拼音字母一进框就没了下划线，被当成正文落下，
/// 后面的拼音接在它后面。键盘只发了 setMarkedText，微信、备忘录这些 UIKit 输入框里同样打法没事，所以换掉 SwiftUI 的框。
/// 模拟器（iOS 27.2）上让键盘自己打、打字时不停刷新页面、从列表弹出，原来的框都复现不了，以真机为准。
/// 这里就是一个普通 UITextField：框里的字变了才同步到绑定；外面改了绑定才写回框里，正在打拼音（有标记文字）时一律不写，
/// 写回会把还没选字的拼音当正文落下。样式照 Form 里的 TextField：正文字号跟着系统字号变、无边框、光标用 App 紫。
struct PinyinSafeTextField: UIViewRepresentable {
    let placeholder: String
    @Binding var text: String

    init(_ placeholder: String, text: Binding<String>) {
        self.placeholder = placeholder
        _text = text
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextField {
        let field = UITextField()
        field.font = .preferredFont(forTextStyle: .body)
        field.adjustsFontForContentSizeCategory = true
        field.tintColor = UIColor(AppColor.purple)
        field.placeholder = placeholder
        field.text = text
        // 和 App 里别的单行框一样（根视图 .submitLabel(.done)）：回车键写「完成」。
        field.returnKeyType = .done
        field.delegate = context.coordinator
        field.addTarget(context.coordinator, action: #selector(Coordinator.changed(_:)), for: .editingChanged)
        // 横向撑满这一行，不按字数撑宽。
        field.setContentHuggingPriority(.defaultLow, for: .horizontal)
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        context.coordinator.parent = self
        if field.placeholder != placeholder { field.placeholder = placeholder }
        guard field.markedTextRange == nil, field.text != text else { return }
        field.text = text
    }

    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: PinyinSafeTextField

        init(_ parent: PinyinSafeTextField) { self.parent = parent }

        @objc func changed(_ field: UITextField) {
            let value = field.text ?? ""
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
}

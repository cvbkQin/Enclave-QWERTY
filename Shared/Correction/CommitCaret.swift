import Foundation

/// 刚上屏的字后面，光标还在不在原处（bug #57）。撤回纠错、算「点错候选」都只管上屏后马上按删除：
/// 上屏时记下光标后的文字，按删除时核对光标前还以这段字结尾、光标后和上屏时一样、没选中文字。
/// 只看光标前不够：「你好你好」里点到两个「你好」中间，光标前也以「你好」结尾，光标后却多出一个「你好」。
/// 点了输入框别处、选了字、换了输入框，删的就不是刚上屏的字，照常删一个字。纯函数，单元测试用。
/// 系统给的光标后文字只是光标附近一截、长短不一：给的这截对得上就算，和 AI 替换前的核对（FieldSpan）一样；
/// 原来光标后要一字不差，长文本里连删、系统慢一拍时，撤回纠错、「点错候选」悄悄退成普通删除（0.99 审查清单 23）。
/// 上屏时光标后没有字（在末尾），现在光标后也要没有字：「你好你好」点到两个中间就是这样认出来的。
/// 光标前不放宽，要以上屏的字结尾：放宽成「给的这截是它的后半截」，「好好|好」点到「好|好好」也认成在原处，
/// 撤回纠错在新位置删字（bug #57 在开头附近回来，0.99 复审 R2）。
struct CommitCaret: Equatable {
    /// 上屏的字里还没被删掉的部分（繁体输出时是繁体）。
    var text: String
    /// 上屏后光标后的文字（系统给 nil 时当空的）。
    let after: String

    func isAtCaret(before: String, after: String, selected: String) -> Bool {
        guard !text.isEmpty, selected.isEmpty else { return false }
        let beforeOK = before.hasSuffix(text)
        let afterOK = self.after.isEmpty
            ? after.isEmpty
            : after.hasPrefix(self.after) || (!after.isEmpty && self.after.hasPrefix(after))
        return beforeOK && afterOK
    }
}

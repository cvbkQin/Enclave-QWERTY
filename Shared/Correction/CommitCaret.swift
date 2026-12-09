import Foundation

/// 刚上屏的字后面，光标还在不在原处（bug #57）。撤回纠错、算「点错候选」都只管上屏后马上按删除：
/// 上屏时记下光标后的文字，按删除时核对光标前还以这段字结尾、光标后和上屏时一样、没选中文字。
/// 只看光标前不够：「你好你好」里点到两个「你好」中间，光标前也以「你好」结尾，光标后却多出一个「你好」。
/// 点了输入框别处、选了字、换了输入框，删的就不是刚上屏的字，照常删一个字。纯函数，单元测试用。
struct CommitCaret: Equatable {
    /// 上屏的字里还没被删掉的部分（繁体输出时是繁体）。
    var text: String
    /// 上屏后光标后的文字（系统给 nil 时当空的）。
    let after: String

    func isAtCaret(before: String, after: String, selected: String) -> Bool {
        !text.isEmpty && selected.isEmpty && after == self.after && before.hasSuffix(text)
    }
}

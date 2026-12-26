import Foundation

/// 把字母键变成文字的输入引擎。
/// 第 1 步只有直通引擎（字母原样上屏），第 2 步在这里接入 RIME 拼音。
protocol InputEngine: AnyObject {
    /// 正在拼写、还没上屏的字母，例如 "nihao"。
    var composition: String { get }
    /// 当前候选词。
    var candidates: [String] { get }

    /// 输入一个字母。返回需要立刻上屏的文字；返回 nil 表示进入了组字。
    func input(_ letter: String) -> String?
    /// 组字中按删除键时由引擎处理并返回 true；没在组字返回 false。
    func backspace() -> Bool
    /// 选择候选词，返回要上屏的文字。
    func select(_ index: Int) -> String?
    /// 放弃候选，把拼写的字母原样上屏（回车键）。
    func commitComposition() -> String?
    func reset()
    /// 引擎收到的原始按键（九宫格是数字，选过拼音的部分是字母）。
    var rawInput: String { get }
    /// 整段换掉原始输入，用于九宫格在拼音列里选拼音。分段选过的词（selections）重输后再选回来。
    func replaceInput(_ raw: String, keeping selections: [InputSelection])
    /// 用户从九宫格拼音栏选择了读音，传入替换后的整串输入。与退格恢复、纠错重输区分。
    func choosePinyin(_ raw: String, keeping selections: [InputSelection])
    /// 分段选过、还没上屏的词，按顺序（九宫格）。
    var selections: [InputSelection] { get }
    /// 候选只先取了第一屏；滑到头或展开整页时再往后取。
    func loadMoreCandidates()
    /// 候选长按「删除」：删掉用户词库里学到的这个词，候选跟着刷新。删不了（词库自带的词、没有词库）返回 false。
    func deleteCandidate(_ index: Int) -> Bool
    /// 刚选了纠错层的纠正词、整段上屏时：原样按的键和上屏的字。
    var lastCorrection: CommittedCorrection? { get }
    /// 纠错层这会儿插进候选的纠正（拼音行要列出它的读法）；没有时为 nil。
    var pendingCorrection: PendingCorrection? { get }
}

/// 候选里有纠正的词：typed 是原样按的键，corrected 是改过的键，place 是放第几位（1 首选、2 第二），
/// reading 是引擎给改过的键的拼写（「jin tian」，九宫格是字母），拿不到时为空。
struct PendingCorrection: Equatable {
    var typed: String
    var corrected: String
    var place: Int
    var reading: String
}

/// 纠正的词上屏了：typed 是原样按的键，text 是上屏的字。
struct CommittedCorrection: Equatable {
    var typed: String
    var text: String
}

extension InputEngine {
    var isComposing: Bool { !composition.isEmpty }
    var rawInput: String { "" }
    func replaceInput(_ raw: String, keeping selections: [InputSelection]) {}
    func choosePinyin(_ raw: String, keeping selections: [InputSelection]) { replaceInput(raw, keeping: selections) }
    var selections: [InputSelection] { [] }
    func loadMoreCandidates() {}
    func deleteCandidate(_ index: Int) -> Bool { false }
    var lastCorrection: CommittedCorrection? { nil }
    var pendingCorrection: PendingCorrection? { nil }
}

/// 分段选定的一个词：end 是它在原始输入里结束的位置（字节下标，可能带上后面的分词符）。
struct InputSelection: Equatable {
    var end: Int
    var text: String
}

/// 字母原样上屏，用于英文模式，也是接入拼音之前的默认引擎。
final class DirectEngine: InputEngine {
    var composition: String { "" }
    var candidates: [String] { [] }
    func input(_ letter: String) -> String? { letter }
    func backspace() -> Bool { false }
    func select(_ index: Int) -> String? { nil }
    func commitComposition() -> String? { nil }
    func reset() {}
}

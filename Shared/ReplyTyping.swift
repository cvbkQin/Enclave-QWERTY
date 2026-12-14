import Foundation

/// 帮回这一版出来以后，输入框里的字是不是都在这个键盘上打的（0.99 复审 #276 U3，用户 12-14 定；#278 X1、X4–X8 改成比内容）。
/// 用户：「只要还是基于帮回的这句话，就还维持在帮回这里，除非有新的复制，或者识别到别的内容」。
/// 帮回这一版出来时记下输入框的字（seen），之后每看一次输入框，算出比上次多出来的那一段：是空的（退格、删字、换段后系统只给本段），
/// 或者是这期间经本键盘打的字（typed），就还在帮回里，记下这一次看到的；多出来的是别的字（对方 App 的粘贴菜单粘进来的、
/// 换了聊天、AI 插进去的），就离开。经本键盘粘贴、分词插入、键盘开着时换了对方的输入框，键盘那边直接记离开（left）。
/// 原来数「输入框长了几个字 == 经键盘打了几个字」，退格、选中改字、系统只给一截、收起再弹出都会数错。
struct ReplyTyping: Codable, Equatable {
    /// 是哪个会话、哪一版（会话开始的时间、原话、帮回这一版的序号）：换了会话、翻到别的版本就不算。
    var startedAt: Date?
    var original: String
    var index: Int
    /// 对方输入框的 documentIdentifier：键盘开着时换了框就离开（同一页的搜索框打的字不算「意思」，X8）。
    var document: UUID?
    /// 上一次认过的输入框文字（系统给的光标前后两截拼起来）。nil：帮回这一版出来时正在打拼音、选中了字，下一次看到时再记（X7）。
    var seen: String?
    /// 上一次认过以后经本键盘打进输入框的字（上屏、回车）。退格不从这里减：删掉的字不会再出现，多留几个字不影响认。
    var typed = ""
    /// 这一轮认过、后来看不到了的几段（换段后系统只给本段、往后打挤掉了前面一截时记下）：挪光标回到前面一段，
    /// 系统给的换成了那一段，也还是这个框里的字。最多留 knownLimit 个字。
    var known = ""
    /// 帮回这一版出来时剪贴板的 changeCount：之后变了、又不是自己复制或贴进识意框的，就是又复制了别的话（X2）。
    var changeCount: Int?
    /// 经本键盘粘贴、分词插入、换了输入框、看到了别的字：离开帮回，到下一次帮回出结果为止。
    var left = false

    init(startedAt: Date?, original: String, index: Int, document: UUID?, seen: String?, changeCount: Int?) {
        self.startedAt = startedAt
        self.original = original
        self.index = index
        self.document = document
        self.seen = seen
        self.changeCount = changeCount
    }

    /// 看一眼输入框（field：系统给的光标前后两截拼起来）：还在帮回里返回 true，并记下这一次看到的。
    mutating func check(_ field: String) -> Bool {
        guard !left else { return false }
        guard let seen else {
            // 帮回这一版出来时看不到（打拼音、选中了字）：第一次看到的就算起点，之前打的字都在里面了。
            self.seen = field
            typed = ""
            return true
        }
        if field == seen { return true }
        guard let judged = Self.judge(seen: seen, field: field, typed: typed, known: known) else {
            left = true
            return false
        }
        if judged.viewMoved { remember(seen) }
        self.seen = field
        typed = judged.rest
        return true
    }

    /// 键盘重新弹出（系统多半新建了键盘，也可能隔了很久、换了 App）。
    /// 还是原来那个框（documentIdentifier 一样）就照常比。认不出是不是原来那个框的，框里得有字，并且正好是上次看到的、
    /// 或者是上次看到的再加上后来打的，才接着算：空框、字变少了可能是换了聊天，在新聊天里打的字不能当成回旧消息的「意思」。
    mutating func reappear(field: String?, document: UUID?) -> Bool {
        guard !left else { return false }
        let sameField = document != nil && self.document == document
        self.document = document
        if !sameField {
            guard let field, let seen, !field.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  field == seen || (field.count > seen.count && Self.judge(seen: seen, field: field, typed: typed, known: "") != nil) else {
                left = true
                return false
            }
        }
        guard let field else { return true }
        return check(field)
    }

    /// 从 seen 变成 field，多出来的字是不是都是 typed 里的。是的话返回 typed 用剩下的（多出来那段之后打的字），
    /// 以及系统给的那一截是不是整个换了（viewMoved，原来那截要记进 known）；不是返回 nil。
    static func judge(seen: String, field: String, typed: String, known: String) -> (rest: String, viewMoved: Bool)? {
        let old = Array(seen), new = Array(field)
        var head = 0
        while head < old.count, head < new.count, old[head] == new[head] { head += 1 }
        var tail = 0
        while tail < old.count - head, tail < new.count - head, old[old.count - 1 - tail] == new[new.count - 1 - tail] { tail += 1 }
        let viewMoved = head == 0 && tail == 0 && !old.isEmpty
        let inserted = String(new[head..<(new.count - tail)])
        // 只删了字（退格、删选中的字、换段后系统只给新的一段）。
        if inserted.isEmpty { return (typed, viewMoved) }
        // 多出来的是这期间打的字（打字、选中后打字）。
        if let range = typed.range(of: inserted, options: .backwards) { return (String(typed[range.upperBound...]), viewMoved) }
        // 系统只给一截，往后打时前面被挤掉了（长输入框，X6）：field = 原来光标前那截挤掉前面几个字 + typed + 光标后原来的字。
        if !typed.isEmpty, let range = field.range(of: typed, options: .backwards) {
            let lead = String(field[..<range.lowerBound]), after = String(field[range.upperBound...])
            if seen.hasSuffix(after), String(seen.dropLast(after.count)).hasSuffix(lead) { return ("", true) }
        }
        // 挪光标回到这一轮认过的前面一段（系统换成了给那一段）。
        if !field.isEmpty, known.contains(field) { return (typed, true) }
        return nil
    }

    /// 看不到了的一截记进 known（只留最后 knownLimit 个字）。
    private mutating func remember(_ text: String) {
        guard !text.isEmpty, !known.contains(text) else { return }
        known += Self.separator + text
        if known.count > Self.knownLimit { known = String(known.suffix(Self.knownLimit)) }
    }

    static let knownLimit = 2000
    private static let separator = "\u{1F}"
}

extension ReplyTyping {
    private static let key = "replyTyping.v1"

    /// 键盘进程被系统回收过：从上次收起时存的接着认（X1）。
    static func load() -> ReplyTyping? {
        guard let data = SharedStorage.defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(ReplyTyping.self, from: data)
    }

    /// 帮回这一版出来、键盘收起或退后台时存一份。
    static func save(_ typing: ReplyTyping?) {
        if let typing, let data = try? JSONEncoder().encode(typing) {
            SharedStorage.defaults.set(data, forKey: key)
        } else {
            SharedStorage.defaults.removeObject(forKey: key)
        }
    }
}

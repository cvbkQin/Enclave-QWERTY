import CryptoKit
import Foundation

/// 帮回这一版出来以后，输入框里的字是不是都在这个键盘上打的（0.99 复审 #276 U3，用户 12-14 定；#278 X1、X4–X8 改成比内容；
/// #279 Y1、Y3–Y6、Y12，用户 12-14 选方案二：维持比内容的做法，键盘收起再弹出也要认）。
/// 用户：「只要还是基于帮回的这句话，就还维持在帮回这里，除非有新的复制，或者识别到别的内容」。
/// 帮回这一版出来时记下输入框的字（seen），之后每看一次输入框，算出比上次多出来的那一段：是这期间经本键盘打的字（typed），
/// 或者只少了字而本键盘删过字、打过回车，就还在帮回里，记下这一次看到的。多出来的是别的字（对方 App 的粘贴菜单粘进来的）、
/// 框被对方 App 清空了（发送了），就离开。经本键盘粘贴、分词插入、键盘开着时换了对方的输入框，键盘那边直接记离开。
/// 系统给的整截换了、这期间又没打字没删字（挪了光标，系统换成给另一段；也可能换了聊天）说不准：先不算在帮回里，也不记死。
///
/// 隐私（Y1）：输入框的字只在键盘显示着时放在内存里；存盘（App Group 的 replyTyping.v2，键盘收起、退后台、帮回出结果时写）
/// 只存会话的编号、版本序号、输入框编号、剪贴板编号，和上次认过的输入框文字的 SHA-256 摘要，不存字本身。
/// 离开帮回时连摘要一起删；会话没了、换了，清除 AI 历史，撤回隐私同意时整条删。不进 App 的备份和 iCloud 同步。
struct ReplyTyping: Equatable {
    /// 是哪个会话、哪一版（会话开始的时间、历史编号、帮回这一版的序号）：换了会话、翻到别的版本就不算。
    var startedAt: Date?
    var historyID: String?
    var index: Int
    /// 对方输入框的 documentIdentifier：键盘开着时换了框就离开（同一页的搜索框打的字不算「意思」，X8）。
    var document: UUID?
    /// 上一次认过的输入框文字（系统给的光标前后两截拼起来），只在内存里。nil：帮回这一版出来时正在打拼音、选中了字，
    /// 下一次看到时再记（X7）；或者是从存盘读回来的，只有 digest。
    var seen: String?
    /// 上一次认过以后经本键盘打进输入框的字（上屏、回车），只在内存里，最多 typedLimit 个字节（超过就离开帮回）。
    var typed = ""
    /// 上一次认过以后经本键盘删了几个字（只记个数）。
    var deleted = 0
    /// 这一轮认过、后来看不到了的几段（换段后系统只给本段时记下），只在内存里，最多 knownLimit 个字。
    var known = ""
    /// 从存盘读回来的：上次认过的输入框文字的摘要。重新弹出时输入框要和它对得上才接着认。
    var digest: String?
    /// 帮回请求发出时剪贴板的 changeCount：之后变了、又不是自己复制或贴进识意框的，就是又复制了别的话（X2、Y7）。
    var changeCount: Int?
    /// 经本键盘粘贴、分词插入、换了输入框、看到了别的字：离开帮回，到下一次帮回出结果为止。离开时字和摘要都清掉。
    var left = false

    init(startedAt: Date?, historyID: String?, index: Int, document: UUID?, seen: String?, changeCount: Int?) {
        self.startedAt = startedAt
        self.historyID = historyID
        self.index = index
        self.document = document
        self.seen = seen
        self.changeCount = changeCount
    }

    static let typedLimit = 2000
    static let knownLimit = 500

    /// 离开帮回：不再记，记下的字、摘要都清掉（只留会话编号和剪贴板编号，「又复制了别的话」还要用）。
    mutating func leave() {
        left = true
        digest = nil
        forgetText()
    }

    /// 键盘收起：内存里的字换成摘要，下次弹出拿输入框和它比。
    mutating func park() {
        if let seen { digest = Self.digest(seen) }
        forgetText()
    }

    private mutating func forgetText() {
        seen = nil
        typed = ""
        deleted = 0
        known = ""
    }

    /// 经本键盘打进输入框的字。
    mutating func noteTyped(_ text: String) {
        guard !left else { return }
        typed += text
        if typed.utf8.count > Self.typedLimit { leave() }
    }

    /// 经本键盘删了 count 个字。
    mutating func noteDeleted(_ count: Int) {
        guard !left, count > 0 else { return }
        deleted &+= count
    }

    /// 看一眼输入框（field：系统给的光标前后两截拼起来）：还在帮回里返回 true，并记下这一次看到的。
    /// 说不准的（见 judge）返回 false，但不记离开，回到原来那段还接着认。
    mutating func check(_ field: String) -> Bool {
        guard !left else { return false }
        guard let seen else {
            // 存盘读回来的：要和收起时认过的一样（Y4、Y12：收起时对方 App 把框清空了、换了字都不算）。
            if let digest {
                guard Self.digest(field) == digest else {
                    leave()
                    return false
                }
                self.digest = nil
            }
            // 帮回这一版出来时看不到（打拼音、选中了字）：第一次看到的就算起点，之前打的字都在里面了。
            self.seen = field
            typed = ""
            deleted = 0
            return true
        }
        if field == seen { return true }
        switch Self.judge(seen: seen, field: field, typed: typed, deleted: deleted, known: known) {
        case .continues(let rest, let viewMoved):
            if viewMoved { remember(seen) }
            self.seen = field
            typed = rest
            deleted = 0
            return true
        case .unsure:
            typed = ""
            deleted = 0
            return false
        case .other:
            leave()
            return false
        }
    }

    /// 键盘重新弹出（系统多半新建了键盘，也可能隔了很久、换了 App）。
    /// 还是原来那个框（documentIdentifier 一样）就照常比。认不出是不是原来那个框的，框里得有字，并且正好是上次认过的
    /// （或者是上次认过的再加上后来打的），才接着算：空框、字变少了可能是换了聊天，在新聊天里打的字不能当成回旧消息的「意思」。
    mutating func reappear(field: String?, document: UUID?) -> Bool {
        guard !left else { return false }
        let sameField = document != nil && self.document == document
        self.document = document
        if !sameField {
            guard let field, !field.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, matchesExactly(field) else {
                leave()
                return false
            }
        }
        guard let field else { return true }
        return check(field)
    }

    /// 输入框正好是上次认过的（或上次认过的加上后来打的字）。
    private func matchesExactly(_ field: String) -> Bool {
        if let seen {
            if field == seen { return true }
            guard field.count > seen.count, !typed.isEmpty else { return false }
            if case .continues = Self.judge(seen: seen, field: field, typed: typed, deleted: 0, known: "") { return true }
            return false
        }
        return digest.map { Self.digest(field) == $0 } ?? false
    }

    enum Judgement: Equatable {
        /// 还在帮回里：rest 是 typed 用剩下的（多出来那段之后打的字）；viewMoved：系统给的那一截整个换了，原来那截记进 known。
        case continues(rest: String, viewMoved: Bool)
        /// 说不准：系统给的整截换了，这期间没打字也没删字（挪了光标，也可能换了聊天）。
        case unsure
        /// 别的内容：粘贴进来的字、对方 App 清空了框。
        case other
    }

    /// 从 seen 变成 field 是怎么来的。
    static func judge(seen: String, field: String, typed: String, deleted: Int, known: String) -> Judgement {
        let old = Array(seen), new = Array(field)
        var head = 0
        while head < old.count, head < new.count, old[head] == new[head] { head += 1 }
        var tail = 0
        while tail < old.count - head, tail < new.count - head, old[old.count - 1 - tail] == new[new.count - 1 - tail] { tail += 1 }
        let viewMoved = head == 0 && tail == 0 && !old.isEmpty
        let inserted = String(new[head..<(new.count - tail)])
        if inserted.isEmpty {
            // 只少了字：本键盘删过字（退格、删选中的字），或打了回车（换段后系统只给新的一段）。
            if deleted > 0 || typed.contains("\n") { return .continues(rest: typed, viewMoved: viewMoved) }
            // 挪光标到认过的一段，系统只给那一段。
            if !field.isEmpty, seen.contains(field) || known.contains(field) { return .continues(rest: typed, viewMoved: true) }
            // 本键盘没删字，框却空了：对方 App 发送后清空了（Y12），之后在这个框写的是下一句，不是回这条的「意思」。
            if field.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return .other }
            return .unsure
        }
        // 多出来的是这期间打的字（打字、选中后打字）。从前往后配：typed 是按顺序打的，先上屏的先出现（Y5：连打「哈哈」时
        // 系统慢一拍只给了一个，原来从后往前配到第二个，剩下的对不上，记死离开）。
        if typed.hasPrefix(inserted) { return .continues(rest: String(typed.dropFirst(inserted.count)), viewMoved: viewMoved) }
        if let range = typed.range(of: inserted) { return .continues(rest: String(typed[range.upperBound...]), viewMoved: viewMoved) }
        // 系统只给一截，往后打时前面被挤掉了（长输入框，X6）：field = 原来光标前那截挤掉前面几个字 + typed + 光标后原来的字。
        if !typed.isEmpty, let range = field.range(of: typed, options: .backwards) {
            let lead = String(field[..<range.lowerBound]), after = String(field[range.upperBound...])
            if seen.hasSuffix(after), String(seen.dropLast(after.count)).hasSuffix(lead) { return .continues(rest: "", viewMoved: true) }
        }
        // 本键盘删过字、没打字：系统给的那截往回挪了（长输入框末尾退格），或段首退格把两段合成一段（Y6）。
        if deleted > 0, typed.isEmpty { return .continues(rest: "", viewMoved: true) }
        // 挪光标回到这一轮认过的一段（系统换成了给那一段）。
        if !field.isEmpty, known.contains(field) { return .continues(rest: typed, viewMoved: true) }
        // 整截换了、这期间没打字：挪光标到了帮回前就有的另一段，或者换了聊天。说不准，先不算，也不记死（Y6）。
        if viewMoved, typed.isEmpty { return .unsure }
        return .other
    }

    /// 看不到了的一截记进 known（只留最后 knownLimit 个字）。
    private mutating func remember(_ text: String) {
        guard !text.isEmpty, !known.contains(text) else { return }
        known += Self.separator + text
        if known.count > Self.knownLimit { known = String(known.suffix(Self.knownLimit)) }
    }

    private static let separator = "\u{1F}"

    static func digest(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

/// 存盘只存这些（Y1）：不存输入框的字（seen、typed、known），seen 换成摘要。
extension ReplyTyping: Codable {
    private enum CodingKeys: String, CodingKey {
        case startedAt, historyID, index, document, digest, changeCount, left
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        startedAt = try c.decodeIfPresent(Date.self, forKey: .startedAt)
        historyID = try c.decodeIfPresent(String.self, forKey: .historyID)
        index = try c.decode(Int.self, forKey: .index)
        document = try c.decodeIfPresent(UUID.self, forKey: .document)
        digest = try c.decodeIfPresent(String.self, forKey: .digest)
        changeCount = try c.decodeIfPresent(Int.self, forKey: .changeCount)
        left = try c.decode(Bool.self, forKey: .left)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(startedAt, forKey: .startedAt)
        try c.encodeIfPresent(historyID, forKey: .historyID)
        try c.encode(index, forKey: .index)
        try c.encodeIfPresent(document, forKey: .document)
        try c.encodeIfPresent(left ? nil : (seen.map(Self.digest) ?? digest), forKey: .digest)
        try c.encodeIfPresent(changeCount, forKey: .changeCount)
        try c.encode(left, forKey: .left)
    }
}

extension ReplyTyping {
    /// App Group 共享存储（SharedStorage.defaults）里的键。v1 存过字（0.99 开发中），读的时候顺手删掉。
    static let key = "replyTyping.v2"
    private static let oldKey = "replyTyping.v1"

    /// 键盘弹出时读回上次存的。
    static func load() -> ReplyTyping? {
        if SharedStorage.defaults.object(forKey: oldKey) != nil { SharedStorage.defaults.removeObject(forKey: oldKey) }
        guard let data = SharedStorage.defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(ReplyTyping.self, from: data)
    }

    /// 帮回这一版出来、离开帮回、键盘收起或退后台时存一份；nil 整条删（会话没了、清除 AI 历史、撤回同意）。
    static func save(_ typing: ReplyTyping?) {
        if let typing, let data = try? JSONEncoder().encode(typing) {
            SharedStorage.defaults.set(data, forKey: key)
        } else if SharedStorage.defaults.object(forKey: key) != nil {
            SharedStorage.defaults.removeObject(forKey: key)
        }
    }

    /// 这一条是不是这个会话的（不管哪一版）：不是就整条删（Y1）。
    func belongs(to session: EditSession) -> Bool {
        startedAt == session.startedAt && historyID == session.historyID
    }
}

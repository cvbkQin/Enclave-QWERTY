import CryptoKit
import Foundation

/// 帮回这一版出来以后，输入框里的字是不是都在这个键盘上打的（0.99 复审 #276 U3，用户 12-14 定；#278 X1、X4–X8 改成比内容；
/// #279 Y1、Y3–Y6、Y12，用户 12-14 选方案二：维持比内容的做法，键盘收起再弹出也要认；#280 Z1–Z7、Z9、Z10）。
/// 用户：「只要还是基于帮回的这句话，就还维持在帮回这里，除非有新的复制，或者识别到别的内容」。
/// 帮回这一版出来时记下输入框的字（seen），之后每看一次输入框，算出比上次多出来、少了的那一段：多出来的是这期间经本键盘打的字
/// （typed，中间删过字也算，Z1），或者只少了字而本键盘删过这么多字、打过回车，就还在帮回里，记下这一次看到的。
/// 多出来的是别的字（对方 App 的粘贴菜单粘进来的）、整个框被对方 App 清空了（发送了，Y12、Z2），就离开。
/// 经本键盘粘贴、分词插入、按发送键回车、键盘开着时换了对方的输入框，键盘那边直接记离开。
/// 系统给的整截换了、这期间的打字删字又解释不了（挪了光标，系统换成给另一段；也可能换了聊天）说不准：先不算在帮回里，也不记死。
///
/// 隐私（Y1、Z6）：输入框的字只在键盘显示着时放在内存里；存盘（App Group 的 replyTyping.v2，键盘收起、退后台、帮回出结果时写）
/// 只存会话的编号、版本序号、输入框编号、剪贴板编号、状态标记，和上次认过的输入框文字的摘要（HMAC-SHA256，密钥只在本机钥匙串里，
/// 见 ReplyTypingKey），不存字本身。离开帮回时删摘要；会话没了、换了、新一次帮回、清除 AI 历史、撤回隐私同意时整条删，密钥一起删。
/// 不进 App 的备份和 iCloud 同步。
struct ReplyTyping: Equatable {
    /// 系统给的光标前后两截。分开记：退格时露出前面的字（长输入框）要看光标后那截没变（Z3）。
    struct Field: Equatable, ExpressibleByStringLiteral {
        var before: String
        var after: String

        init(before: String, after: String = "") {
            self.before = before
            self.after = after
        }

        init(stringLiteral value: String) {
            self.init(before: value)
        }

        var text: String { before + after }
        var isBlank: Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    /// 是哪个会话、哪一版（会话开始的时间、历史编号、帮回这一版的序号）：换了会话、翻到别的版本就不算。
    var startedAt: Date?
    var historyID: String?
    var index: Int
    /// 同一会话、同一版也可能重新开始帮回。旧进程只可更新自己接手的那一条。
    private let markerID: UUID?
    /// 对方输入框的 documentIdentifier：键盘开着时换了框就离开（同一页的搜索框打的字不算「意思」，X8）。
    var document: UUID?
    /// 上一次认过的输入框文字（系统给的光标前后两截），只在内存里。nil：帮回这一版出来时正在打拼音、选中了字，
    /// 下一次看到时再记（X7）；或者是从存盘读回来的，只有 digest。
    var seen: Field?
    /// 上一次认过以后经本键盘打进输入框的字（上屏、回车），只在内存里，最多 typedLimit 个字节（超过就离开帮回）。
    var typed = ""
    /// 上一次认过以后经本键盘删了几个字（只记个数；删选中的字、选中后打字按选中的字数算）。
    var deleted = 0
    /// 这一轮认过、后来看不到了的几段（换段后系统只给本段时记下），只在内存里，最多 knownLimit 个字。
    var known = ""
    /// 从存盘读回来的：上次认过的输入框文字的摘要。重新弹出时输入框要和它对得上才接着认，对不上说不准（Z5）。
    var digest: String?
    /// 收起时没比成（正在选字、系统给的是收起那一下的空前后文），而上次认过以后又打过字、删过字：摘要是旧的，
    /// 弹出时还是原来那个框、框里有字就从那里接着认（Z5）。存盘。
    var pending = false
    /// 帮回请求发出时剪贴板的 changeCount：之后变了、又不是自己复制或贴进识意框的，就是又复制了别的话（X2、Y7）。
    var changeCount: Int?
    /// 经本键盘粘贴、分词插入、换了输入框、看到了别的字、出了不是帮回的一版：离开帮回，到下一次帮回出结果为止。
    /// 离开时字和摘要都清掉。
    var left = false
    /// 认得现在这个框就是帮回时那个（只在内存里）：这个键盘里刚记的是；从存盘读回来的要弹出时编号一样、
    /// 或者框里有字又正好对得上才是（0.99 复审 #282 AA1：原来认不出的空框，下一次比的时候拿空串的摘要就对上了，
    /// B 聊天里打的字被当成回 A 的意思）。认不出时空框不认、也不收存盘的标记（pending）。
    var fieldConfirmed = true
    /// 键盘开着时离开帮回那个框（换到不给编号的框）那一刻打过、删过多少（只在内存里，0.99 复审 #284 AC3）：
    /// 回来时只丢在别的框里打的、删的，离开前在帮回那个框里打了还没比到的留着。
    var away: Away?
    /// 帮回时框是空的、打的字还没比到整个框就是空的（AC1）：可能已经发出去了（只在内存里，0.99 复审 #286 AD1）。
    /// 在的时候框还是空的也不算在帮回里；只有框里出现了发送前打的那些字（系统慢一拍）才清掉，别的都离开（#287 AE1）。
    /// 键盘收起、退后台时直接离开（弹出时空框和空串摘要分不出来）。
    var maybeSent = false

    struct Away: Equatable {
        var typed: Int
        var deleted: Int
    }

    init(startedAt: Date?, historyID: String?, index: Int, document: UUID?, seen: Field?, changeCount: Int?) {
        self.startedAt = startedAt
        self.historyID = historyID
        self.index = index
        markerID = UUID()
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
        pending = false
        forgetText()
    }

    /// 键盘收起：内存里的字换成摘要，下次弹出拿输入框和它比。unchecked：收起前这一下没比成（见 pending）。
    mutating func park(unchecked: Bool = false) {
        guard !left else { return }
        leaveIfMaybeSent()
        if left { return }
        if unchecked, seen != nil, !typed.isEmpty || deleted > 0 { pending = true }
        if let seen { digest = Self.digest(seen.text) }
        forgetText()
    }

    /// 键盘收起、退后台时：可能已经发出去了（AD1），或者认过的是空框、打的字（回车不算）比删的多却还没比到
    /// （#287 复审：发出后 0.15 秒内又打拼音、再退出，没比成），离开：不存空串的摘要，弹出时空框会和它对上、又认回帮回里。
    /// 在别的框里打的、删的不算，先退回到离开那一刻；和 check 一样拿删的字数比（#288 AF1：原来别的框里搜一下再收起也离开，
    /// 打一个字又删掉的收起时离开、比的时候却接着认；退后台没有这一条）。
    mutating func leaveIfMaybeSent() {
        guard !left else { return }
        dropAwayTyping(resume: false)
        if maybeSent || (seen?.isBlank == true && Self.visibleCount(typed) > deleted) { leave() }
    }

    private mutating func forgetText() {
        seen = nil
        typed = ""
        deleted = 0
        known = ""
        away = nil
        maybeSent = false
    }

    /// 经本键盘打进输入框的字。还没有认过的起点（seen 是 nil）时不用记：第一次看到的就是起点（X7），
    /// 对不上存盘摘要时说不准、也不拿这些字去配（Z5）。
    mutating func noteTyped(_ text: String) {
        guard !left, seen != nil else { return }
        typed += text
        if typed.utf8.count > Self.typedLimit { leave() }
    }

    /// 经本键盘删了 count 个字。
    mutating func noteDeleted(_ count: Int) {
        guard !left, seen != nil, count > 0 else { return }
        deleted &+= count
    }

    /// 看一眼输入框（光标前后两截）：还在帮回里返回 true，并记下这一次看到的。
    /// 说不准的（见 judge）返回 false，但不记离开，回到原来那段还接着认。
    /// cleared：系统说整个输入框都没有字（hasText 为 false），和「光标前后这一截是空的」分开（Z2）。
    mutating func check(_ field: Field, cleared: Bool = false) -> Bool {
        guard !left else { return false }
        guard let seen else {
            // 收起时没比成（pending）：认得是原来那个框、框里有字，就从这里接着认（Z5、AA3：弹出那一下正在打拼音、选着字的，
            // 留到第一次看到字的时候）。
            if pending, fieldConfirmed, !field.isBlank { return adopt(field) }
            // 存盘读回来的：要和收起时认过的一样（Y4）。对方 App 把整个框清空了算离开（Y12）；别的对不上说不准，
            // 不记死，之后对上了还接着认（Z5：原来收起时说不准、没比成的，弹出必定对不上，就永久离开了）。
            // 认不出是不是原来那个框时，空框不认（AA1：换了聊天的空框和帮回时的空框摘要一样）。
            if let digest {
                guard fieldConfirmed || !field.isBlank, Self.digest(field.text) == digest else {
                    if cleared, field.isBlank, fieldConfirmed { leave() }
                    return false
                }
                self.digest = nil
            } else if !fieldConfirmed {
                // 存盘读回来的、收起前还没看到过框（AA7）：认不出是不是原来那个框，不拿这个框当起点。
                return false
            }
            // 帮回这一版出来时看不到（打拼音、选中了字、键盘已经收起了）：第一次看到的就算起点，之前打的字都在里面了。
            return adopt(field)
        }
        if field == seen {
            // 帮回时框是空的、打的字（回车不算：单行框回车什么都不加）还没比到，整个框就是空的：可能是打完「好的」马上点了
            // 对方的发送键（AB4），也可能只是系统慢一拍。这一下不算在帮回里，但不离开、打的字也留着（AC1：原来按清空判、离开，
            // 空框里打第一个字、按回车都会永久离开）。真发出去了的，接着写下一句时跳过的字比删的多，说不准；系统慢的下一次就配上了。
            if cleared, field.isBlank, Self.visibleCount(typed) > deleted { maybeSent = true }
            // 可能已经发出去了：框还是空的不算在帮回里（AD1）。空框里删不动，删的字数照 AA5 不留着（AE1：原来在这里提前返回、
            // 没清零，之后重打的字靠它跳过发送前打的那些，又认回帮回里）；发送前打的字留着，系统慢一拍的下一次就是它们。
            if maybeSent {
                deleted = 0
                return false
            }
            // 打了又删回去（或删了又打回一样的），光标前没字时按了退格（删不动）：这一截都过去了，删的字数不留着
            // （AA5：留着的话之后「自己删光了」很容易就够数）。只删了字、框里还没变的是系统慢一拍（AB3：原来也清掉，
            // 下一次读到整框空了就当成对方清空、离开），打的比删的多的也是，都留着下次配。
            if deleted > 0, typed.count == deleted || (seen.before.isEmpty && typed.count < deleted) {
                typed = ""
                deleted = 0
            }
            return true
        }
        // 可能已经发出去了（AE1）：只有框里出现的正好是发送前打的那些字（从头按顺序、不跳过，回车不算）才是系统慢一拍，
        // 接着认。打了别的字、要靠删的字数跳过的、说不准的，都是发出去以后写的下一句，离开（原来按说不准算、不记死，
        // 「打了又删、重打」凑够删的字数就又认回帮回里）。
        if maybeSent {
            let change = Self.difference(from: seen.text, to: field.text)
            guard !field.isBlank, change.removed == 0, let rest = Self.consume(change.inserted, from: typed, skipping: 0) else {
                leave()
                return false
            }
            self.seen = field
            typed = rest
            deleted = 0
            maybeSent = false
            return true
        }
        switch Self.judge(seen: seen, field: field, typed: typed, deleted: deleted, known: known, cleared: cleared) {
        case .continues(let rest, let viewMoved):
            if viewMoved { remember(seen.text) }
            self.seen = field
            typed = rest
            deleted = 0
            maybeSent = false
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

    /// 键盘开着时系统这一次没给编号、框里有字，而帮回时那个框有编号：多半是换到了不给编号的框（搜索框之类，AB2）。
    /// 只认和认过的一模一样的（原来那截、这一轮认过的整段，AC4：原来按子串比，搜索框里打的一两个字在认过的段里出现过就算），
    /// 在那边打的字不拿来配；说不准，不记死。
    mutating func recognizes(_ field: Field) -> Bool {
        // 可能已经发出去了：认过的段也不认（AE1）。
        guard !left, !maybeSent, let seen else { return false }
        dropAwayTyping(resume: false)
        return field == seen || known.components(separatedBy: Self.separator).contains(field.text)
    }

    /// 键盘开着时换到了不给编号的框：记下这时打过、删过多少（AC3）。
    mutating func leftField() {
        guard !left, away == nil else { return }
        away = Away(typed: typed.count, deleted: deleted)
    }

    /// 在别的框里打的字、删的字不算帮回那个框的：退回到离开那一刻（AB2、AC3：原来整个清掉，离开前在帮回那个框里打了
    /// 还没比到的几个字也丢了，回来后解释不了、离开）。resume：回到了帮回那个框。
    mutating func dropAwayTyping(resume: Bool) {
        guard let away else { return }
        if typed.count > away.typed { typed = String(typed.prefix(away.typed)) }
        if deleted > away.deleted { deleted = away.deleted }
        if resume { self.away = nil }
    }

    /// 从这一截接着认：之前打的字、删的字都在里面了。
    private mutating func adopt(_ field: Field) -> Bool {
        seen = field
        digest = nil
        pending = false
        fieldConfirmed = true
        typed = ""
        deleted = 0
        away = nil
        maybeSent = false
        return true
    }

    /// 键盘重新弹出（系统多半新建了键盘，也可能隔了很久、换了 App）。
    /// 还是原来那个框（documentIdentifier 一样）就照常比。认不出是不是原来那个框的（编号换了，或者这一次没有编号，Z4），
    /// 框里得有字，并且正好是上次认过的（或者是上次认过的再加上后来打的），才接着算：空框、字变少了可能是换了聊天，
    /// 在新聊天里打的字不能当成回旧消息的「意思」。两次都有编号、又不一样，是换了框，离开（X8）；这一次没有编号的说不准，不记死。
    mutating func reappear(field: Field?, document: UUID?, cleared: Bool = false) -> Bool {
        guard !left else { return false }
        let sameField = document != nil && self.document == document
        fieldConfirmed = sameField
        if !sameField {
            guard let field, !field.isBlank, matchesExactly(field) else {
                if document != nil, self.document != nil { leave() }
                return false
            }
            // 对上了就认这个框：没有编号的也认，之后照常比，不再当成「收起那一下」一直不比（Z4）。
            self.document = document
            fieldConfirmed = true
        }
        // 收起时没比成（Z5）：还是原来那个框、框里有字，从这里接着认；这一下看不到字的，留到 check 第一次看到（AA3）。
        guard let field else { return true }
        return check(field, cleared: cleared)
    }

    /// 输入框正好是上次认过的（或上次认过的加上后来打的字）。
    private func matchesExactly(_ field: Field) -> Bool {
        if let seen {
            if field.text == seen.text { return true }
            guard field.text.count > seen.text.count, !typed.isEmpty else { return false }
            if case .continues = Self.judge(seen: seen, field: field, typed: typed, deleted: 0, known: "", cleared: false) { return true }
            return false
        }
        guard !pending else { return false }
        return digest.map { Self.digest(field.text) == $0 } ?? false
    }

    enum Judgement: Equatable {
        /// 还在帮回里：rest 是 typed 用剩下的（多出来那段之后打的字）；viewMoved：系统给的那一截整个换了，原来那截记进 known。
        case continues(rest: String, viewMoved: Bool)
        /// 说不准：系统给的整截换了，这期间打的字、删的字解释不了（挪了光标，也可能换了聊天）。
        case unsure
        /// 别的内容：粘贴进来的字、对方 App 清空了框。
        case other
    }

    /// 从 seen 变成 field 是怎么来的。
    static func judge(seen: Field, field: Field, typed: String, deleted: Int, known: String, cleared: Bool) -> Judgement {
        let o = seen.text, n = field.text
        if field.isBlank {
            if cleared {
                // 整个框都没字了：本键盘把原来的字和后来打的字都删光了，才还在帮回里（AA5：原来不管后来打的，
                // 帮回时框是空的、打完「好的」马上点对方的发送键，下一句也被当成意思；AA6：光标不在末尾时全选删除，
                // 原来要求光标后没字，被当成对方清空）。一个字都没删是对方 App 发送后清空了（Y12），按键盘回车发送也是这样
                // （Z2），之后在这个框写的是下一句，不是回这条的「意思」。删过一些、又不够数的说不准。
                // 原来是空框的：打的字没删光就是发出去了（AB4），离开。
                if deleted >= seen.text.count + visibleCount(typed) { return .continues(rest: "", viewMoved: false) }
                return deleted > 0 && !seen.isBlank ? .unsure : .other
            }
            // 框里别处还有字，只是光标前后这一截是空的：打了回车（换段后系统只给新的一段）、删到了段首。
            if typed.contains("\n") { return .continues(rest: afterNewline(typed), viewMoved: !o.isEmpty) }
            if deleted > 0 { return .continues(rest: "", viewMoved: !o.isEmpty) }
            return seen.isBlank ? .continues(rest: typed, viewMoved: false) : .unsure
        }
        let (head, tail, inserted, removed) = difference(from: o, to: n)
        // 原来那截整个不见了，又不是本键盘删的：系统换了一截给（挪了光标、换段、长输入框挤掉了前面），也可能换了聊天。
        let viewMoved = head == 0 && tail == 0 && !o.isEmpty && removed > deleted
        if inserted.isEmpty {
            // 只少了字：本键盘删的（退格、删选中的字）。
            if removed <= deleted { return .continues(rest: typed, viewMoved: false) }
            // 打了回车：换段后系统只给新的一段。
            if typed.contains("\n") { return .continues(rest: afterNewline(typed), viewMoved: true) }
            // 挪光标到认过的一段，系统只给那一段。
            if o.contains(n) || known.contains(n) { return .continues(rest: typed, viewMoved: true) }
            return .unsure
        }
        // 多出来的是这期间打的字（打字、选中后打字），中间删掉的字跳过（退格重打、标点连按、双空格句号、英文补全，Z1）。
        // 按顺序配：typed 是按顺序打的，先上屏的先出现（Y5）；系统慢一拍时剩下的下一次再配。
        // 少了的字要是本键盘删的（删选中的字、选中后打字都按选中的字数记）或者打过回车：不然多半是对方 App 发送清空了、
        // 接着打的是下一句（Z2；AA2：原来只拦首尾一个字都不同的，句尾「？」「吧」一样就放过了），不在这里认，下面都不认时说不准。
        // 中间跳过的字得是删掉的（删的字数减去这一次少了的原来的字）：没删过字却跳过了一截，是那一截发出去被清空了，
        // 接着打的是下一句（AA5：帮回时框是空的，打完「好的」马上点对方的发送键，没比到「好的」）。
        // 回车不算跳过（单行框回车什么都不加），打过回车的也拿最后一段去配（换段后系统只给新的一段，AB1：原来回车后
        // 接着打的字配不上，单行框里说不准、下一个字就离开了）。
        let budget = max(0, deleted - removed)
        let typedHere = consume(inserted, from: typed, skipping: budget)
            ?? (typed.contains("\n") ? consume(inserted, from: afterNewline(typed), skipping: budget) : nil)
        let removalExplained = removed <= deleted || typed.contains("\n")
        if removalExplained, let rest = typedHere { return .continues(rest: rest, viewMoved: viewMoved) }
        // 系统只给一截，往后打时前面被挤掉了（长输入框，X6）：field = 原来光标前那截挤掉前面几个字 + typed + 光标后原来的字。
        // 原来的字一个都不剩的不算（和发送清空后打下一句分不开）。
        if !typed.isEmpty, let range = n.range(of: typed, options: .backwards) {
            let lead = String(n[..<range.lowerBound]), after = String(n[range.upperBound...])
            if !lead.isEmpty || !after.isEmpty, o.hasSuffix(after), String(o.dropLast(after.count)).hasSuffix(lead) {
                return .continues(rest: "", viewMoved: true)
            }
        }
        // 本键盘删过字、没打字，光标后那截没变：系统给的光标前那截往回挪了（长输入框末尾退格，前面露出删掉的那么多字），
        // 或者段首退格把认过的上一段合了进来（Y6）。露出来的比删的多、又不是认过的：说不准（Z3：原来删过字就什么都认，
        // 挪到帮回前就有的一段退格、先退格再用对方的粘贴菜单粘进来、换了有草稿的聊天，都被当成还在帮回里）。
        if deleted > 0, typed.isEmpty, field.after == seen.after {
            for cut in 0...min(deleted, seen.before.count) {
                let core = String(seen.before.dropLast(cut))
                guard field.before.hasSuffix(core) else { continue }
                let shown = String(field.before.dropLast(core.count))
                if shown.count <= deleted || known.contains(shown) { return .continues(rest: "", viewMoved: true) }
                return .unsure
            }
        }
        // 挪光标回到这一轮认过的一段（系统换成了给那一段）。
        if known.contains(n) { return .continues(rest: typed, viewMoved: true) }
        // 整截换了：挪光标到了帮回前就有的另一段，或者换了聊天。说不准，先不算，也不记死（Y6、Z1）。
        // 多出来的是自己打的、少了的却说不清（AA2），或者要跳过的比删的多（AA5）：也说不准。
        if viewMoved || typedHere != nil || consume(inserted, from: typed) != nil { return .unsure }
        return .other
    }

    /// 从 old 变成 new：前面、后面一样的各有几个字，中间多出来的一段，少了几个原来的字。
    static func difference(from old: String, to new: String) -> (head: Int, tail: Int, inserted: String, removed: Int) {
        let old = Array(old), new = Array(new)
        var head = 0
        while head < old.count, head < new.count, old[head] == new[head] { head += 1 }
        var tail = 0
        while tail < old.count - head, tail < new.count - head, old[old.count - 1 - tail] == new[new.count - 1 - tail] { tail += 1 }
        return (head, tail, String(new[head..<(new.count - tail)]), old.count - head - tail)
    }

    /// text 能不能由 typed 按顺序挑出来（中间跳过的是删掉的字，最多跳过 budget 个，回车不算）：
    /// 能就返回 typed 里最后一个配上的字之后剩下的。
    static func consume(_ text: String, from typed: String, skipping budget: Int = .max) -> String? {
        var index = typed.startIndex
        var skipped = 0
        for character in text {
            guard let found = typed[index...].firstIndex(of: character) else { return nil }
            skipped += visibleCount(String(typed[index..<found]))
            if skipped > budget { return nil }
            index = typed.index(after: found)
        }
        return String(typed[index...])
    }

    /// 打的字里不是回车的有几个（单行框回车什么都不加，AC1）。
    static func visibleCount(_ typed: String) -> Int {
        typed.reduce(0) { $1 == "\n" ? $0 : $0 + 1 }
    }

    /// 最后一个回车之后打的字（回车之前的已经在上一段里了）。
    private static func afterNewline(_ typed: String) -> String {
        guard let newline = typed.lastIndex(of: "\n") else { return typed }
        return String(typed[typed.index(after: newline)...])
    }

    /// 看不到了的一截记进 known（只留最后 knownLimit 个字）。
    private mutating func remember(_ text: String) {
        guard !text.isEmpty, !known.contains(text) else { return }
        known += Self.separator + text
        if known.count > Self.knownLimit { known = String(known.suffix(Self.knownLimit)) }
    }

    private static let separator = "\u{1F}"

    /// 摘要：HMAC-SHA256，密钥只在本机钥匙串里（Z6）。原来是不加盐的 SHA-256，「好的」「改到周五」这样的短句、空串，
    /// 拿词典一个个算就能对出来。
    static func digest(_ text: String) -> String {
        let code = HMAC<SHA256>.authenticationCode(for: Data(text.utf8), using: ReplyTypingKey.current())
        return Data(code).map { String(format: "%02x", $0) }.joined()
    }
}

/// 帮回摘要的密钥（0.99 复审 #280 Z6）：随机 256 位，存在本机钥匙串（只在本机，不走 iCloud 钥匙串同步，换机恢复不过去），
/// 不和摘要放在一起：只拿到 App Group 里那条（比如在备份里）推不出字。整条记号删掉时（会话结束、新一次帮回、清除 AI 历史、
/// 撤回同意）它也删掉，下一次帮回换一把新的。
enum ReplyTypingKey {
    private static let account = "replyTyping.key"
    /// 这个进程里用的那把。钥匙串读不了、写不进（开机后还没解锁过、单元测试没有钥匙串）时也只在这个进程里用：
    /// 键盘进程换了以后摘要对不上，按「说不准」算（Z5），不会当成对上了。
    private static var cached: SymmetricKey?
    /// 键盘弹出时在后台先读好（AA11），和主线程分开用，加锁。
    private static let lock = NSLock()

    /// 这个进程已经读过钥匙串了（算摘要不用再等钥匙串）。
    static var isLoaded: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cached != nil
    }

    /// 删一次加一：在锁外读钥匙串的这段时间里被删过（新一次帮回换钥匙），读到的作废、重读。
    private static var generation = 0

    static func current() -> SymmetricKey {
        while true {
            lock.lock()
            if let cached {
                lock.unlock()
                return cached
            }
            let started = generation
            lock.unlock()
            // 钥匙串在锁外读（AB6）：后台正在读的时候，主线程问 isLoaded 不用等它。
            let stored = Keychain.localItem(account)
            var key = SymmetricKey(size: .bits256)
            var write = false
            if let value = stored.value, let data = Data(base64Encoded: value), data.count == 32 {
                key = SymmetricKey(data: data)
            } else {
                // 读不了的时候不写：钥匙串里可能有一把，现在只是读不到，写了会把它换掉。
                write = stored.readable
            }
            lock.lock()
            defer { lock.unlock() }
            guard generation == started else { continue }
            if let cached { return cached }
            if write { Keychain.setLocalItem(key.withUnsafeBytes { Data($0) }.base64EncodedString(), for: account) }
            cached = key
            return key
        }
    }

    static func remove() {
        lock.lock()
        defer { lock.unlock() }
        generation &+= 1
        cached = nil
        Keychain.removeLocalItem(account)
    }

    /// App Group 里的标记：查过钥匙串里有没有留下的密钥了。
    static let checkedKey = "replyTyping.keyChecked"

    /// 卸载 App 不删钥匙串：重装后第一次打开 App 时，盘上没有帮回的记号，留下的密钥就没用了，删掉（0.99 复审 #282 AA9）。
    /// 只做一次（AB8：每次启动都做的话，iPad 分屏时 App 刚看到「没有记号」，键盘那边新一次帮回写了钥匙和记号，
    /// 又被 App 删掉）。重装后 App Group 是新的，标记也没了；同意隐私政策要先打开 App，这之前键盘出不了帮回。
    static func removeIfUnused() {
        let defaults = SharedStorage.defaults
        guard !defaults.bool(forKey: checkedKey) else { return }
        if !ReplyTyping.stored { remove() }
        defaults.set(true, forKey: checkedKey)
    }
}

/// 存盘只存这些（Y1）：不存输入框的字（seen、typed、known），seen 换成摘要。
extension ReplyTyping: Codable {
    private enum CodingKeys: String, CodingKey {
        case startedAt, historyID, index, markerID, document, digest, pending, changeCount, left
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        startedAt = try c.decodeIfPresent(Date.self, forKey: .startedAt)
        historyID = try c.decodeIfPresent(String.self, forKey: .historyID)
        index = try c.decode(Int.self, forKey: .index)
        markerID = try c.decodeIfPresent(UUID.self, forKey: .markerID)
        document = try c.decodeIfPresent(UUID.self, forKey: .document)
        digest = try c.decodeIfPresent(String.self, forKey: .digest)
        pending = try c.decodeIfPresent(Bool.self, forKey: .pending) ?? false
        changeCount = try c.decodeIfPresent(Int.self, forKey: .changeCount)
        left = try c.decode(Bool.self, forKey: .left)
        // 存盘读回来的：要等弹出时认出是原来那个框（AA1）。
        fieldConfirmed = false
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(startedAt, forKey: .startedAt)
        try c.encodeIfPresent(historyID, forKey: .historyID)
        try c.encode(index, forKey: .index)
        try c.encodeIfPresent(markerID, forKey: .markerID)
        try c.encodeIfPresent(document, forKey: .document)
        try c.encodeIfPresent(left ? nil : (seen.map { Self.digest($0.text) } ?? digest), forKey: .digest)
        if pending, !left { try c.encode(true, forKey: .pending) }
        try c.encodeIfPresent(changeCount, forKey: .changeCount)
        try c.encode(left, forKey: .left)
    }
}

extension ReplyTyping {
    /// App Group 共享存储（SharedStorage.defaults）里的键。v1 存过字（0.99 开发中），读、删的时候顺手删掉（Z10）。
    static let key = "replyTyping.v2"
    private static let oldKey = "replyTyping.v1"

    /// 以下 Locked 方法与 SessionStore、PrivacyConsent 共用 history 锁，不重复加锁。
    static func loadLocked() -> ReplyTyping? {
        if SharedStorage.defaults.object(forKey: oldKey) != nil { SharedStorage.defaults.setAI(nil, forKey: oldKey) }
        guard let data = SharedStorage.defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(ReplyTyping.self, from: data)
    }

    /// 盘上有没有这一条（App 里清除 AI 历史、撤回同意时会删）。
    static var stored: Bool { SharedStorage.defaults.object(forKey: key) != nil }

    private static func currentLocked(for expected: EditSession? = nil) -> ReplyTyping? {
        guard let typing = loadLocked() else { return nil }
        guard PrivacyConsent.isAgreed, let session = SessionStore.loadLocked(), typing.belongs(to: session) else {
            // 旧版可能已留下一条没有对应会话的记号。
            clearLocked()
            return nil
        }
        if let expected, session != expected { return nil }
        return typing
    }

    static func load() -> ReplyTyping? {
        SharedPrivacyLock.history.withLock(or: nil) { currentLocked() }
    }

    private func matches(_ other: ReplyTyping?) -> Bool {
        guard let other else { return false }
        return markerID == other.markerID && index == other.index &&
            startedAt == other.startedAt && historyID == other.historyID
    }

    var isCurrent: Bool { matches(Self.load()) }

    /// 保存结果与开始记字之间，App 可能已清空、单删、撤回同意，另一键盘也可能已生成下一版。
    /// 在同一个临界区核对这次授权和实际存下的版本，通过后才能换密钥。
    static func start(_ typing: ReplyTyping, for session: EditSession, authorizationID: String?) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) {
            guard let authorizationID, PrivacyConsent.authorizationIDLocked == authorizationID,
                  typing.belongs(to: session), typing.index == session.currentIndex, session.currentIsReply,
                  SessionStore.loadLocked() == session, SharedStorage.defaults.beginAIWrite() else { return false }
            ReplyTypingKey.remove()
            return writeLocked(typing)
        }
    }

    /// 离开帮回、键盘收起或退后台时写回去。盘上那条已经删了（清除 AI 历史、撤回同意、会话结束），或者没有同意隐私政策时不写，
    /// 返回 false，键盘把内存里那份也丢掉（0.99 复审 #280 Z7：原来键盘没重建时，内存里那份在下次收起、退后台时又写回去）。
    @discardableResult
    static func update(_ typing: ReplyTyping, after result: EditSession? = nil, authorizationID: String? = nil) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) {
            // 非帮回结果也会把上一条记为离开。旧结果不能替后来的一条做这个决定。
            if result != nil {
                guard let authorizationID, PrivacyConsent.authorizationIDLocked == authorizationID else { return false }
            }
            guard typing.matches(currentLocked(for: result)) else { return false }
            return writeLocked(typing)
        }
    }

    private static func writeLocked(_ typing: ReplyTyping) -> Bool {
        guard let data = try? JSONEncoder().encode(typing) else { return false }
        SharedStorage.defaults.setAI(data, forKey: key)
        return true
    }

    /// 整条删（会话没了、清除 AI 历史、撤回同意），v1 和密钥一起删（Z10）。
    static func clearLocked() {
        if SharedStorage.defaults.object(forKey: oldKey) != nil { SharedStorage.defaults.setAI(nil, forKey: oldKey) }
        guard stored, SharedStorage.defaults.beginAIWrite() else { return }
        SharedStorage.defaults.setAI(nil, forKey: key)
        ReplyTypingKey.remove()
    }

    /// 这一条是不是这个会话的（不管哪一版）：不是就整条删（Y1）。
    func belongs(to session: EditSession) -> Bool {
        startedAt == session.startedAt && historyID == session.historyID
    }
}

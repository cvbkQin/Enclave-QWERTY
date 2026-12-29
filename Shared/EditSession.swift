import Foundation

/// 一次编辑会话：从一段原话或一句「帮我写」开始，之后每一轮生成一个新版本。
/// 存在共享存储里，键盘进程被系统回收后还能接着用。
struct EditSession: Codable, Equatable {
    enum Mode: String, Codable { case polish, write }

    var mode: Mode
    /// 润色模式：用户最初的原话。帮我写模式：第一句要求。
    var original: String
    var versions: [String] = []
    var currentIndex: Int = 0
    /// 帮我写模式的多轮对话（不含 system）。
    var conversation: [ChatMessage] = []
    /// 用户在卡片里手改后存下的版本序号，卡片上标「已改」。旧数据里没有这一项。
    var editedVersions: [Int]?
    /// 「识意」生成的版本序号，其中 answerVersions 是回答（不是可以直接发出去的正文）。卡片按它画边框颜色。旧数据里没有。
    var askVersions: [Int]?
    var answerVersions: [Int]?
    /// 「识意」每一版是哪句话、带着什么原文问的（按版本序号存），结果卡左边「⇄ 切换」换方式重做时用。旧数据里没有。
    var askSources: [String: AskSource]?
    /// 帮回写的版本（版本序号 → 对方的话、要求、想表达的意思）：卡头「回」小标和原话，历史页标「回」。0.96_12 起记。
    var replySources: [String: ReplySource]?
    /// 联网回答过的版本序号 → 服务商名字（「🌐 已联网 · Kimi」）。旧数据里没有。
    var searchedVersions: [String: String]?
    /// 历史记录（AIHistory）里这一轮的编号和开始时间。新开一轮时生成；旧数据里没有，就不进历史。
    var historyID: String? = UUID().uuidString
    /// 在发起请求前固定。第一次清空前为 nil，兼容还没有这个字段的旧会话。
    let historyGeneration: String?
    var startedAt: Date? = Date()
    /// 每一版用的风格和服务商（版本序号 → ），历史页显示。旧数据里没有。
    var versionInfo: [String: VersionInfo]?
    /// 替换 / 插入进输入框的版本序号 → "replaced" / "inserted"，历史页标「已替换」「已插入」。旧数据里没有。
    var usedVersions: [String: String]?
    /// 替换 / 插入的时间（版本序号 → ），历史详情时间线最后一步。0.95_7 起记。
    var usedTimes: [String: Date]?
    /// 用卡上的复制图标复制过的版本序号（0.99 复审 #276 U6）：自己粘贴发出去也算用过，之后识意、润色不再接着改它。
    /// 不进历史（历史只标替换、插入）。旧数据里没有。
    var copiedVersions: [String]?

    init(mode: Mode, original: String) {
        self.mode = mode
        self.original = original
        // 只在新建时取，解码旧会话不会给它现在的代号，也不会在锁内再次取锁。
        historyGeneration = SessionStore.generation()
    }

    struct VersionInfo: Codable, Equatable {
        var style: String?
        var provider: String?
        /// 下面几项 0.95_7 起记（历史详情的时间线），旧数据里没有。
        /// 这一版出来的时间。
        var at: Date?
        /// 怎么来的：见 VersionSource。存成字符串，以后加了新的种类旧版本也解得开。
        var source: String?
        /// 请求用了多久（毫秒）；手改的没有。
        var ms: Int?
        /// 手改的：改的是第几版（序号）。
        var editedFrom: Int?
        /// 问答联网：开始搜索的时间、是不是自动联网的（false：键盘上问了，你点了「允许」）。
        var searchAt: Date?
        var searchAuto: Bool?
    }

    /// VersionInfo.source 的取值。
    enum VersionSource {
        /// 点 ✨ 润色（同一风格重来也是这个；换了风格时历史页写「换成『X』」）。
        static let polish = "polish"
        /// 帮我写。
        static let write = "write"
        /// 按住 ✨ 识意 / 问答。
        static let ask = "ask"
        /// 结果卡「⇄ 切换」换方式重做。
        static let redo = "redo"
        /// 在卡片里手改。
        static let edit = "edit"
        /// 帮回：回复复制的那句话（用当前润色风格）。
        static let reply = "reply"
    }

    /// 帮回的一版回的是哪句话。request：识意框里的要求；meaning：输入框里自己打的字（想表达的意思）。
    struct ReplySource: Codable, Equatable {
        var message: String
        var request: String?
        var meaning: String?
    }

    /// 正在显示的这一版是帮回写的：回的那句话。
    var currentReplySource: ReplySource? { replySources?[String(currentIndex)] }
    var currentIsReply: Bool { currentReplySource != nil }

    /// 刚出的这一版是帮回写的。
    mutating func markReply(_ source: ReplySource) {
        replySources = (replySources ?? [:]).merging([String(currentIndex): source]) { $1 }
    }

    /// 帮回接在哪条会话后面：回的还是最近回过的那句（重写、加要求）就接着，回另一句话就新开一条，历史按这次的时间排。
    /// 不能只看输入框对不对得上：帮回时输入框多半空着，空的总算对得上，隔多久的帮回都会接到上一次的问答、润色后面
    ///（12-27 cvbk：22:25 的帮回出现在 21:11 那条问答里）。
    static func forReply(to message: String, original: String, current: EditSession?, again: Bool) -> EditSession {
        if let current, again || current.lastReplyMessage == message { return current }
        return EditSession(mode: .polish, original: original)
    }

    /// 最近一次帮回回的那句话。
    private var lastReplyMessage: String? {
        replySources?.max { (Int($0.key) ?? 0) < (Int($1.key) ?? 0) }?.value.message
    }

    /// 刚出的这一版是用哪个风格、哪家服务商生成的，怎么来的、用了多久。
    mutating func noteCurrent(style: String?, provider: String?, source: String? = nil, ms: Int? = nil,
                              searchAt: Date? = nil, searchAuto: Bool? = nil, at: Date = Date()) {
        let info = VersionInfo(style: style, provider: provider, at: at, source: source, ms: ms,
                               searchAt: searchAt, searchAuto: searchAuto)
        versionInfo = (versionInfo ?? [:]).merging([String(currentIndex): info]) { $1 }
    }

    /// 刚手改存下的这一版：改的是第几版。
    mutating func noteEdit(from index: Int, at: Date = Date()) {
        let info = VersionInfo(at: at, source: VersionSource.edit, editedFrom: index)
        versionInfo = (versionInfo ?? [:]).merging([String(currentIndex): info]) { $1 }
    }

    /// 正在显示的这版替换或插入进了输入框；撤销时 use 传 nil。
    mutating func markCurrentUsed(_ use: String?, at: Date = Date()) {
        var used = usedVersions ?? [:]
        used[String(currentIndex)] = use
        usedVersions = used
        var times = usedTimes ?? [:]
        times[String(currentIndex)] = use == nil ? nil : at
        usedTimes = times
    }

    /// 正在显示的这版替换或插入进过输入框（存在会话里，键盘重新弹出也在；撤销了就不算）。
    var currentUsed: Bool { usedVersions?[String(currentIndex)] != nil }

    /// 正在显示的这版用复制图标复制过。
    var currentCopied: Bool { copiedVersions?.contains(String(currentIndex)) ?? false }

    mutating func markCurrentCopied() {
        guard !currentCopied else { return }
        copiedVersions = (copiedVersions ?? []) + [String(currentIndex)]
    }

    /// 正在显示的回答是联网查过的：哪一家。
    var currentSearchedBy: String? { searchedVersions?[String(currentIndex)] }

    /// 「使用联网查询」的结果替换正在显示的这条回答，不另开一页。
    mutating func replaceCurrentAnswer(_ version: String, searchedBy provider: String) {
        guard versions.indices.contains(currentIndex) else { return }
        versions[currentIndex] = version
        editedVersions?.removeAll { $0 == currentIndex }
        searchedVersions = (searchedVersions ?? [:]).merging([String(currentIndex): provider]) { $1 }
        replySources?[String(currentIndex)] = nil
        // 换成了新的回答：复制、替换、插入的都是原来那段，不算用过（0.99 复审 #277 W12、#278 X9）。
        // 原来替换 / 插入的记录还留着，卡上看着是新的，识意追问却不带它，历史也标「已插入」。
        copiedVersions?.removeAll { $0 == String(currentIndex) }
        usedVersions?[String(currentIndex)] = nil
        usedTimes?[String(currentIndex)] = nil
    }

    mutating func markSearched(by provider: String) {
        searchedVersions = (searchedVersions ?? [:]).merging([String(currentIndex): provider]) { $1 }
    }

    struct AskSource: Codable, Equatable {
        var question: String
        var context: String
    }

    var currentAskSource: AskSource? { askSources?[String(currentIndex)] }

    var current: String? {
        versions.indices.contains(currentIndex) ? versions[currentIndex] : nil
    }

    /// 正在显示的是手改过的版本。
    var currentIsEdited: Bool { editedVersions?.contains(currentIndex) ?? false }

    mutating func append(_ version: String, edited: Bool = false) {
        versions.append(version)
        currentIndex = versions.count - 1
        if edited { editedVersions = (editedVersions ?? []) + [currentIndex] }
    }

    /// 正在显示的是「识意」的回答 / 「识意」改写的一版。
    var currentIsAnswer: Bool { answerVersions?.contains(currentIndex) ?? false }
    var currentIsAsk: Bool { askVersions?.contains(currentIndex) ?? false }

    /// 「识意」的结果：replacingLast 时顶掉最后一版（同一句换了方式重做），否则接在后面。
    mutating func appendAsk(_ version: String, answer: Bool, replacingLast: Bool, source: AskSource? = nil) {
        if replacingLast, !versions.isEmpty {
            let last = versions.count - 1
            versions[last] = version
            editedVersions?.removeAll { $0 == last }
            answerVersions?.removeAll { $0 == last }
            searchedVersions?[String(last)] = nil
            replySources?[String(last)] = nil
            currentIndex = last
        } else {
            versions.append(version)
            currentIndex = versions.count - 1
        }
        if !(askVersions ?? []).contains(currentIndex) { askVersions = (askVersions ?? []) + [currentIndex] }
        if answer { answerVersions = (answerVersions ?? []) + [currentIndex] }
        if let source { askSources = (askSources ?? [:]).merging([String(currentIndex): source]) { $1 } }
    }

    /// 输入框里的文字是否还是这次会话的内容：包含原话或任一版本。
    /// 发出消息后重新打字、换了聊天或输入框，文字对不上，这次会话就不该再参与。
    func belongs(to fieldText: String) -> Bool {
        let text = fieldText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return true }
        // 帮回时输入框里打的「我想说的意思」（0.99 复审 #276 U5）：帮回重写时不丢会话，输入框里留着这几个字；
        // 原来点一下输入框卡就变灰，键盘收起再弹出会话被丢、▲ 翻不回。只认整段一样（几个字的意思太短，包含就算会误认别的话）。
        if let meanings = replySources?.values.compactMap(\.meaning), !meanings.isEmpty {
            let content = CommandParser.parse(text).content
            if meanings.contains(where: { $0 == text || $0 == content }) { return true }
        }
        return ([original] + versions).contains { piece in
            let piece = piece.trimmingCharacters(in: .whitespacesAndNewlines)
            return !piece.isEmpty && text.contains(piece)
        }
    }

    /// 再润色、再问的时候，输入框里的字还算不算这次会话：算就接在同一条历史后面，不算就另开一条（KeyboardModel.dropSession）。
    /// 比 belongs 宽：除了原样包含原话或某一版，从某一版轻改出来的也算：去掉空白、标点、大小写后互相包含
    /// （只放进了一部分、或输入框只读到其中一段），或者只差几个字（编辑距离不超过较长那段的 1/5）。
    /// 不到 8 个字的只认原样包含，免得把别的话认成这一段。
    /// 11-30 cvbk：问答写了一段好评，放进输入框时标点变了一处，再润色成英文，历史里断成了两条。
    func continues(in fieldText: String) -> Bool {
        if belongs(to: fieldText) { return true }
        let text = Self.letters(fieldText)
        guard text.unicodeScalars.count >= Self.fuzzyMinLength else { return false }
        return ([original] + versions).contains { piece in
            let piece = Self.letters(piece)
            guard piece.unicodeScalars.count >= Self.fuzzyMinLength else { return false }
            return text.contains(piece) || piece.contains(text) || Self.nearlySame(text, piece)
        }
    }

    static let fuzzyMinLength = 8

    /// 只留字母、汉字和数字，英文转小写：比较时不管空格、换行、标点。
    static func letters(_ text: String) -> String {
        var kept = String.UnicodeScalarView()
        kept.append(contentsOf: text.lowercased().unicodeScalars.lazy.filter { CharacterSet.alphanumerics.contains($0) })
        return String(kept)
    }

    /// 两段（已经 letters 过的）字只差几个字：编辑距离不超过较长那段的 1/5。太长的不算（只在点键时算一次，也不让它慢）。
    static func nearlySame(_ a: String, _ b: String) -> Bool {
        let a = Array(a.unicodeScalars), b = Array(b.unicodeScalars)
        let limit = max(a.count, b.count) / 5
        guard limit > 0, abs(a.count - b.count) <= limit, a.count * b.count <= 1_000_000 else { return false }
        var previous = Array(0...b.count)
        var current = [Int](repeating: 0, count: b.count + 1)
        for i in 1...a.count {
            current[0] = i
            var rowMin = i
            for j in 1...b.count {
                let cost = a[i - 1] == b[j - 1] ? 0 : 1
                current[j] = min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                rowMin = min(rowMin, current[j])
            }
            // 这一行最小的都超了，后面只会更大。
            if rowMin > limit { return false }
            swap(&previous, &current)
        }
        return previous[b.count] <= limit
    }
}

enum SessionStore {
    private static let key = "session.v1"
    private static let revisionKey = "session.revision"
    private static let generationKey = "history.generation"
    private static let deletedKey = "history.deletedIDs"
    private static let unrecordedKey = "session.unrecorded"

    /// 开始生成时一起读取，等结果回来时两项都必须仍然一致。
    struct RequestContext {
        let authorizationID: String
        var permit: AIWithdrawal.Permit?
        fileprivate let revision: String?
        fileprivate let resultID = UUID().uuidString

        func permitsStartLocked(_ pending: EditSession) -> Bool {
            revision == SessionStore.revisionLocked && SessionStore.isValidLocked(pending)
        }
    }

    static func requestContext() -> RequestContext? { requestContext(permit: nil) }

    static func requestContext(permit: AIWithdrawal.Permit?) -> RequestContext? {
        SharedPrivacyLock.history.withLock(or: nil) {
            guard let authorizationID = PrivacyConsent.authorizationIDLocked, permit?.validLocked() != false else { return nil }
            return RequestContext(authorizationID: authorizationID, permit: permit, revision: revisionLocked)
        }
    }

    static var revisionLocked: String? {
        SharedStorage.defaults.object(forKey: revisionKey) as? String
    }

    /// 已存盘、还没写进历史的那一次（revision）。只有开着记录时存的才有，写成了就清掉（AIHistory.record、recover）。
    /// 不放进 EditSession：它的相等比较用来认是不是同一份结果。
    static var unrecordedRevision: String? {
        get { SharedStorage.defaults.object(forKey: unrecordedKey) as? String }
        set {
            if let newValue { SharedStorage.defaults.set(newValue, forKey: unrecordedKey) }
            else if unrecordedRevision != nil { SharedStorage.defaults.removeObject(forKey: unrecordedKey) }
        }
    }

    /// 每次清空都换一个代号，连第一版尚未返回、还没有落盘的会话也会失效。
    /// 取不到锁时给一个不会匹配存储的代号，禁止这次结果以后补写。
    static func generation() -> String? {
        SharedPrivacyLock.history.withLock(or: UUID().uuidString) {
            SharedPrivacyLock.field(generationKey) as? String
        }
    }

    static func isValid(_ session: EditSession) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) { isValidLocked(session) }
    }

    /// 以下 Locked 方法与 AIHistory 共用一把跨进程锁，不重复加锁。
    static func isValidLocked(_ session: EditSession) -> Bool {
        guard session.historyGeneration == (SharedPrivacyLock.field(generationKey) as? String) else { return false }
        guard let id = session.historyID else { return true }
        return (SharedPrivacyLock.field(deletedKey) as? [String])?.contains(id) != true
    }

    /// 单删只记被删的编号，不留原文，不影响其他会话。整批清空后旧编号已全部失效，无需再留。
    static func revokeLocked(id: String? = nil) {
        let defaults = SharedStorage.defaults
        if let id {
            var deleted = SharedPrivacyLock.field(deletedKey) as? [String] ?? []
            if !deleted.contains(id) {
                deleted.append(id)
                defaults.set(deleted, forKey: deletedKey)
            }
            guard storedLocked()?.historyID == id else { return }
        } else {
            defaults.set(UUID().uuidString, forKey: generationKey)
            defaults.removeObject(forKey: deletedKey)
        }
        removeLocked()
    }

    private static func removeLocked() {
        SharedStorage.defaults.removeObject(forKey: key)
        SharedStorage.defaults.removeObject(forKey: unrecordedKey)
        ReplyTyping.clearLocked()
    }

    private static func storedLocked() -> EditSession? {
        guard let data = SharedStorage.defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(EditSession.self, from: data)
    }

    static func loadLocked() -> EditSession? {
        guard let session = storedLocked(), isValidLocked(session) else { return nil }
        return session
    }

    static func load() -> EditSession? {
        SharedPrivacyLock.history.withLock(or: nil) { loadLocked() }
    }

    /// 键盘重唤时可能等过后台回调。只允许丢弃刚才读到的那一版，不清其他键盘的新结果。
    static func removeIfCurrent(_ session: EditSession) {
        SharedPrivacyLock.history.withLock {
            guard loadLocked() == session else { return }
            removeLocked()
        }
    }

    /// 生成结果不能借用重新同意后的授权，也不能覆盖等待期间另存的新会话或新版本。
    static func save(_ session: EditSession, request: RequestContext?) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) {
            guard let request, request.authorizationID == PrivacyConsent.authorizationIDLocked,
                  request.permit?.validLocked() != false, request.revision == revisionLocked else { return false }
            return saveLocked(session, stamp: request.permit?.stamp, resultID: request.resultID)
        }
    }

    /// 手动翻版、编辑、复制等仍沿用原会话规则，不要求重新获得 AI 授权。
    @discardableResult
    static func save(_ session: EditSession?) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) {
            guard let session else {
                removeLocked()
                return true
            }
            return saveLocked(session)
        }
    }

    /// 只消费这次已保存的结果。保存和展示之间可能已清空、换轮或撤回；
    /// 核验、记成功和发布卡片与这些操作串行。闭包不得等待或再次取 history 锁。
    static func deliver(_ session: EditSession, request: RequestContext?, _ publish: () -> Void) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) {
            guard let request, let saved = revisionLocked,
                  saved == request.resultID || saved.hasPrefix("ai:" + request.resultID + ":"),
                  request.authorizationID == PrivacyConsent.authorizationIDLocked,
                  request.permit?.validLocked() != false, isValidLocked(session), !Task.isCancelled else { return false }
            publish()
            return true
        }
    }

    // 会话及补写共用同一个版本值。普通编辑沿用旧 UUID，AI 结果只携带批次，不含地址或文本。
    static func permitsHistoryLocked(_ revision: String?) -> Bool {
        guard let revision, revision.hasPrefix("ai:") else { return true }
        guard let encoded = revision.split(separator: ":").last,
              let data = Data(base64Encoded: String(encoded)),
              let stamp = try? JSONDecoder().decode(AIWithdrawal.Stamp.self, from: data) else { return false }
        return stamp.validLocked && PrivacyConsent.isAgreed
    }

    private static func saveLocked(_ session: EditSession, stamp: AIWithdrawal.Stamp? = nil, resultID: String = UUID().uuidString) -> Bool {
        guard isValidLocked(session), let data = try? JSONEncoder().encode(session) else { return false }
        // 只有真正换掉存盘会话的这一端能清旧记号。另一端稍后丢弃内存副本时，
        // 当前会话可能已经又换过，不能再无条件删除记号和密钥。
        if let marker = ReplyTyping.loadLocked(), !marker.belongs(to: session) {
            ReplyTyping.clearLocked()
        }
        // 每次写入换代。删除时保留上次写入代号，避免从无到有再删除后误认没变过。
        // 清空和单删由 isValidLocked 另行核对，删掉无关旧记录不打断正在生成的第一版。
        var revision = resultID
        if let stamp {
            guard let encoded = try? JSONEncoder().encode(stamp) else { return false }
            revision = "ai:" + revision + ":" + encoded.base64EncodedString()
        }
        SharedStorage.defaults.set(revision, forKey: revisionKey)
        SharedStorage.defaults.set(data, forKey: key)
        AIHistory.record(session)
        return true
    }
}

/// 解析输入框里的「内容 // 要求」。
enum CommandParser {
    struct Command: Equatable {
        var content: String
        var instruction: String
    }

    /// 取最后一个不属于网址（前面不是 ":"）的 "//" 作为分隔符。
    static func parse(_ text: String) -> Command {
        var searchEnd = text.endIndex
        while let range = text.range(of: "//", options: .backwards, range: text.startIndex..<searchEnd) {
            let isURL = range.lowerBound > text.startIndex && text[text.index(before: range.lowerBound)] == ":"
            if !isURL {
                return Command(
                    content: text[..<range.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines),
                    instruction: text[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
                )
            }
            searchEnd = range.lowerBound
        }
        return Command(content: text.trimmingCharacters(in: .whitespacesAndNewlines), instruction: "")
    }
}

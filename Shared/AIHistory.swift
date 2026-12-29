import Foundation

/// 润色和问答的历史（第 48 条，效果图 design/ai-history/）：键盘每一轮 EditSession 记一条，App 的「历史」标签读。
/// 存在 App Group 里单独的文件（History/ai-history.json），只在本机，不上传。
/// 一轮还没结束也先记：会话每存一次（出了新版、手改、替换 / 插入）就把这一条更新成最新的样子，键盘被系统回收也不丢。
struct AIHistoryEntry: Codable, Identifiable, Equatable {
    /// reply：AI 帮回（T16）。0.96 以前的版本读不到这种记录。
    enum Kind: String, Codable { case polish, answer, reply }
    enum Use: String, Codable { case replaced, inserted }

    struct Version: Codable, Equatable {
        var text: String
        var edited = false
        var style: String?
        var provider: String?
        /// 联网回答过的：哪一家。
        var searchedBy: String?
        var use: Use?
        /// 时间线（0.95_7 起记，旧记录没有）：出来的时间、怎么来的（EditSession.VersionSource）、用时、
        /// 手改的是第几版、联网搜索的时间和是否自动、替换 / 插入的时间。
        var at: Date?
        var source: String?
        var ms: Int?
        var editedFrom: Int?
        var searchAt: Date?
        var searchAuto: Bool?
        var usedAt: Date?
        /// 帮回（T16）：第几轮（从 1 起，按方向重写、⌄ 多写一条都算新的一轮），这一轮的回复方向。
        var round: Int?
        var direction: String?
        /// 帮回（11-08 起记）：这一版的帮回风格 id、用润色改的那版的润色风格名。旧记录没有，还原时按 style 名字对。
        var styleID: String?
        var polish: String?
        /// 帮回并入润色（0.96_12 起）：这一版回的是哪句话（对方的话）、输入框里自己打的意思。要求记在 direction。
        var message: String?
        var meaning: String?
        /// 这一版是回答（问答、帮我写）。0.96_12 起记；旧记录按整条的种类算。
        var answer: Bool?

        /// 帮回写的一版（新旧记录都算）。认来源，也认记着对方的话（message 只从会话的帮回记录来）：
        /// 会话里标了帮回（markReply）、却没记来源的版本，历史里也要算帮回，「帮回」筛选里才找得到。
        var isReply: Bool { source == EditSession.VersionSource.reply || message != nil }
    }

    var id: String
    var kind: Kind
    var date: Date
    /// 润色：原文；问答：问题（帮我写：第一句要求）；帮回：对方的话。
    var original: String
    /// 问答一起发送的上下文（输入框里光标前的文字），没有就是空。
    var context: String
    var versions: [Version]

    /// 用过的那版（替换 / 插入了的，有几版就取最后一版）；没用就是 nil。
    var usedIndex: Int? { versions.lastIndex { $0.use != nil } }

    /// 列表上显示的那版：用过的那版，没用就最后一版。
    var shownIndex: Int { usedIndex ?? max(versions.count - 1, 0) }
    var shown: String { versions.indices.contains(shownIndex) ? versions[shownIndex].text : "" }
    var searched: Bool { versions.contains { $0.searchedBy != nil } }

    /// 更新前记的：每一版都没有时间，时间线不写每一步的时间。
    var isLegacy: Bool { !versions.contains { $0.at != nil } }

    /// 最后一步的时间（替换 / 插入，没有就最后一版出来的时间）。
    var endDate: Date? {
        (versions.compactMap(\.usedAt) + versions.compactMap(\.at)).max()
    }

    /// 同一条里，这份比另一份新：版本更多，或最后一步更晚。
    func isLater(than other: AIHistoryEntry) -> Bool {
        if versions.count != other.versions.count { return versions.count > other.versions.count }
        guard let end = endDate, let otherEnd = other.endDate else { return false }
        return end > otherEnd
    }

    /// 搜索：原文、上下文、所有版本，大小写不敏感。
    func matches(_ query: String) -> Bool {
        let query = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return true }
        return ([original, context] + versions.map(\.text)).contains { $0.localizedCaseInsensitiveContains(query) }
    }

    init(id: String, kind: Kind, date: Date, original: String, context: String, versions: [Version]) {
        self.id = id
        self.kind = kind
        self.date = date
        self.original = original
        self.context = context
        self.versions = versions
    }

    /// 有帮回写的版本：App 历史「帮回」筛选。
    var hasReply: Bool { kind == .reply || versions.contains(where: \.isReply) }

    /// 这一版是润色、问答还是帮回（历史页每版标「润 / 问 / 回」）。
    func versionKind(_ index: Int) -> Kind {
        guard versions.indices.contains(index) else { return kind }
        let version = versions[index]
        if version.isReply { return .reply }
        if let answer = version.answer { return answer ? .answer : .polish }
        return kind
    }

    /// 这一版换了润色风格：和前面最近一版用润色风格写的（润色、帮回）比，历史页写「换成『X』」。
    /// 中间隔着手改、识意的不影响；前面只有问答、帮我写（问答后接着润色，11-30）不算换，写「✨ 润色」。
    func switchedStyle(at index: Int) -> String? {
        let styled = [EditSession.VersionSource.polish, EditSession.VersionSource.reply]
        guard versions.indices.contains(index), let style = versions[index].style,
              let previous = versions[..<index].last(where: { styled.contains($0.source ?? "") })
        else { return nil }
        return previous.style == style ? nil : style
    }

    /// 这一版是不是回答：识意的回答按记的；帮我写会话里写出来的（帮我写、按要求改、识意）也算。
    /// 接在后面 ✨ 润色出来的不算（11-30：问答写的一段拿去润色，接在同一条里标「润」），手改的跟着改的那一版。
    static func isAnswer(_ index: Int, in session: EditSession) -> Bool {
        if session.answerVersions?.contains(index) ?? false { return true }
        guard session.mode == .write else { return false }
        let info = session.versionInfo?[String(index)]
        switch info?.source ?? "" {
        case EditSession.VersionSource.polish:
            return false
        case EditSession.VersionSource.edit:
            guard let from = info?.editedFrom, from < index else { return true }
            return isAnswer(from, in: session)
        default:
            return true
        }
    }

    /// 0.96_11 以前单独的帮回（一轮写几种帮回风格）记的：按轮显示。
    var isLegacyReply: Bool { kind == .reply && versions.contains { $0.round != nil } }

    /// 帮回写了几轮。
    var replyRounds: Int { versions.compactMap(\.round).max() ?? 0 }

    /// 由一轮会话生成。没出任何结果的不记（返回 nil）。
    init?(session: EditSession) {
        guard let id = session.historyID, !session.versions.isEmpty else { return nil }
        let answers = session.answerVersions ?? []
        let firstAnswer = answers.min()
        self.id = id
        // 第一版是帮回写的：这条记成帮回，原文是对方的话（帮回并入润色，后面润色、问答的版本接在同一条里）。
        let firstReply = session.replySources?["0"]
        kind = firstReply != nil ? .reply : (session.mode == .write || firstAnswer != nil ? .answer : .polish)
        date = session.startedAt ?? Date()
        let source = firstAnswer.flatMap { session.askSources?[String($0)] }
        original = firstReply?.message ?? source?.question ?? session.original
        context = firstReply == nil ? source?.context ?? "" : ""
        versions = session.versions.enumerated().map { index, text -> Version in
            let key = String(index)
            let info = session.versionInfo?[key]
            let reply = session.replySources?[key]
            var version = Version(text: text, edited: session.editedVersions?.contains(index) ?? false,
                           style: info?.style, provider: info?.provider,
                           searchedBy: session.searchedVersions?[key],
                           use: session.usedVersions?[key].flatMap(Use.init(rawValue:)),
                           at: info?.at, source: info?.source, ms: info?.ms, editedFrom: info?.editedFrom,
                           searchAt: info?.searchAt, searchAuto: info?.searchAuto, usedAt: session.usedTimes?[key])
            version.answer = Self.isAnswer(index, in: session)
            if let reply {
                version.message = reply.message
                version.meaning = reply.meaning
                version.direction = reply.request
            }
            return version
        }
    }
}

enum AIHistory {
    /// 保留时间：天数，0 是一直保留。
    enum Retention: Int, CaseIterable, Identifiable {
        case week = 7, month = 30, year = 365, forever = 0

        var id: Int { rawValue }

        var title: String {
            switch self {
            case .week: return L("7 天", "7 days", "7 日")
            case .month: return L("30 天", "30 days", "30 日")
            case .year: return L("1 年", "1 year", "1 年")
            case .forever: return L("一直保留", "Forever", "ずっと保存")
            }
        }
    }

    static let maxEntries = 1000
    private static let enabledKey = "history.enabled"
    private static let retentionKey = "history.retentionDays"
    /// 单删时原文件暂不可读或写入失败，只记编号。不能把不可读当成空库，也不能让旧行再次出现。
    private static let pendingKey = "history.pendingDeleteIDs"
    private static var pendingDeletes: [String] {
        SharedStorage.defaults.object(forKey: pendingKey) as? [String] ?? []
    }
    /// 队列只管进程内的先后。App 和键盘之间靠与 SessionStore 共用的文件锁串行读改写。
    private static let queue = DispatchQueue(label: "enclave.history")

    /// 「记录润色和问答」，默认开。
    static var isEnabled: Bool {
        get { SharedStorage.defaults.object(forKey: enabledKey) as? Bool ?? true }
        set {
            SharedPrivacyLock.history.enforce {
                SharedStorage.defaults.set(newValue, forKey: enabledKey)
                // 关掉以后再打开，也不补关掉之前漏的。
                if !newValue { SessionStore.unrecordedRevision = nil }
            }
        }
    }

    static var retention: Retention {
        get { Retention(rawValue: SharedStorage.defaults.object(forKey: retentionKey) as? Int ?? 30) ?? .month }
        set { SharedPrivacyLock.history.enforce { SharedStorage.defaults.set(newValue.rawValue, forKey: retentionKey) } }
    }

    static var fileURL: URL? {
        guard SharedStorage.isShared, let id = SharedStorage.appGroupID,
              let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else { return nil }
        return container.appendingPathComponent("History/ai-history.json")
    }

    /// 新的在前。读不到时只给列表空值，写入者不能拿这个值覆盖原文件。
    static func load() -> [AIHistoryEntry] { loadIfReadable() ?? [] }

    /// 读不到（拿不到锁、文件打不开）是 nil，和没有记录分开：历史页据此留着已经显示的。
    static func loadIfReadable() -> [AIHistoryEntry]? {
        #if ENCLAVE_AI_TRACE
        AITrace.historyLoad.emit()
        #endif
        return queue.sync { SharedPrivacyLock.history.withFileLock(or: nil) { read() } }
    }

    /// SessionStore 存下会话时在同一把锁里调。先记下「还没写」，再排队写文件：写之前键盘被系统结束，
    /// 或这一次没写成，之后由 recover 补上。
    static func record(_ session: EditSession) {
        guard isEnabled, let entry = AIHistoryEntry(session: session) else {
            SessionStore.unrecordedRevision = nil
            return
        }
        let revision = SessionStore.revisionLocked
        SessionStore.unrecordedRevision = revision
        enqueue(entry, session, revision)
    }

    private static func enqueue(_ entry: AIHistoryEntry, _ session: EditSession, _ revision: String?, recovering: Bool = false) {
        queue.async {
            SharedPrivacyLock.history.withLock { storeLocked(entry, session, revision, recovering: recovering) }
        }
    }

    /// 排队后 App 可能刚好删了这条或清空历史。必须在实际写文件时再核对原会话。
    /// recovering：补写。主 App 可能还没看到键盘最近存的会话，历史里已经有更新的就不动。
    private static func storeLocked(_ entry: AIHistoryEntry, _ session: EditSession, _ revision: String?,
                                    recovering: Bool = false) {
        guard isEnabled, SessionStore.isValidLocked(session), SessionStore.permitsHistoryLocked(revision) else { return }
        if let revision, revision != SessionStore.revisionLocked,
           SessionStore.loadLocked()?.historyID == session.historyID { return }
        guard var entries = read() else { return }
        if let index = entries.firstIndex(where: { $0.id == entry.id }) {
            if recovering, entries[index].isLater(than: entry) { return }
            entries[index] = entry
        } else {
            entries.insert(entry, at: 0)
        }
        // 期间又存了新的一次：那一次自己写，不能替它清掉。
        if write(pruned(entries)), SessionStore.unrecordedRevision == revision { SessionStore.unrecordedRevision = nil }
    }

    /// 存盘的会话还没写进历史：取出来补。存的时候关着记录、之后关过、已删或已清空的都不补。
    private static func unrecordedLocked() -> (entry: AIHistoryEntry, session: EditSession, revision: String)? {
        guard let revision = SessionStore.unrecordedRevision else { return nil }
        guard isEnabled else {
            SessionStore.unrecordedRevision = nil
            return nil
        }
        guard revision == SessionStore.revisionLocked, let session = SessionStore.loadLocked(),
              let entry = AIHistoryEntry(session: session) else { return nil }
        return (entry, session, revision)
    }

    /// 主 App 读历史之前调。
    static func recover() {
        queue.sync {
            SharedPrivacyLock.history.withLock {
                guard let missed = unrecordedLocked() else { return }
                storeLocked(missed.entry, missed.session, missed.revision, recovering: true)
            }
        }
    }

    /// 键盘弹出时、旧会话可能被丢掉之前调。先取出来，文件在后台写，不压在弹出路上。平时没有要补的，只读一个键。
    static func recoverLater() {
        guard SessionStore.unrecordedRevision != nil,
              let missed = SharedPrivacyLock.history.withLock(or: nil, { unrecordedLocked() }) else { return }
        enqueue(missed.entry, missed.session, missed.revision, recovering: true)
    }

    /// 返回删掉没有。记下编号就算：文件暂时写不进时，之后读取都会滤掉这一条，下次写成时去掉。
    @discardableResult
    static func delete(_ id: String) -> Bool {
        queue.sync {
            SharedPrivacyLock.history.change(fenceLegacy: true) {
                SessionStore.revokeLocked(id: id)
                let pending = pendingDeletes
                if !pending.contains(id) { SharedStorage.defaults.set(pending + [id], forKey: pendingKey) }
                guard let entries = read() else { return }
                write(entries)
            }
        }
    }

    /// 主动恢复的合并或替换规则仍由 App 提供。读取、合并和写回不能与清空或单删交错。
    static func restore(_ merge: ([AIHistoryEntry]) -> (entries: [AIHistoryEntry], added: Int)) -> Int {
        queue.sync {
            SharedPrivacyLock.history.withLock(or: 0) {
                guard let entries = read() else { return 0 }
                let result = merge(entries)
                guard write(Array(result.entries.sorted { $0.date > $1.date }.prefix(maxEntries))) else { return 0 }
                return result.added
            }
        }
    }

    /// 历史页、历史记录设置、隐私页走同一路径，同时撤销所有在途旧会话。
    /// 返回清掉没有：拿不到锁，或文件删不掉时是 false，记录都还在。
    @discardableResult
    static func clear() -> Bool {
        queue.sync {
            var removed = true
            let changed = SharedPrivacyLock.history.change(fenceLegacy: true) {
                SessionStore.revokeLocked()
                if let url = fileURL {
                    do {
                        try FileManager.default.removeItem(at: url)
                        SharedStorage.defaults.removeObject(forKey: pendingKey)
                    } catch CocoaError.fileNoSuchFile {
                        SharedStorage.defaults.removeObject(forKey: pendingKey)
                    } catch { removed = false }
                }
            }
            return changed && removed
        }
    }

    /// 打开历史页时按保留时间删一次过期的。
    static func prune() {
        queue.sync {
            SharedPrivacyLock.history.withLock {
                guard let entries = read() else { return }
                let kept = pruned(entries)
                if kept.count != entries.count || !pendingDeletes.isEmpty { write(kept) }
            }
        }
    }

    /// 超过保留时间的删掉，最多留 1,000 条（满了先删最早的）。
    static func pruned(_ entries: [AIHistoryEntry], now: Date = Date(), retention: Retention = retention) -> [AIHistoryEntry] {
        var kept = entries
        if retention != .forever {
            let cutoff = now.addingTimeInterval(-Double(retention.rawValue) * 86_400)
            kept.removeAll { $0.date < cutoff }
        }
        return Array(kept.sorted { $0.date > $1.date }.prefix(maxEntries))
    }

    /// 只有文件不存在才从空库开始。文件保护、权限或解码错误保留原文件，等待下次再读。
    private static func read() -> [AIHistoryEntry]? {
        guard let url = fileURL else {
            #if ENCLAVE_AI_TRACE
            AITrace.containerMissing.emit()
            #endif
            return nil
        }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        do {
            let entries = try decoder.decode([AIHistoryEntry].self, from: Data(contentsOf: url))
            #if ENCLAVE_AI_TRACE
            AITrace.decoded.emit()
            #endif
            let pending = Set(pendingDeletes)
            return pending.isEmpty ? entries : entries.filter { !pending.contains($0.id) }
        } catch CocoaError.fileReadNoSuchFile {
            #if ENCLAVE_AI_TRACE
            AITrace.missing.emit()
            #endif
            return []
        } catch {
            #if ENCLAVE_AI_TRACE
            (error is DecodingError ? AITrace.undecodable : .unreadable).emit()
            #endif
            return nil
        }
    }

    @discardableResult
    private static func write(_ entries: [AIHistoryEntry]) -> Bool {
        guard let url = fileURL else { return false }
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        do {
            let data = try encoder.encode(entries)
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            // 键盘没解锁时也要能写（锁屏下用键盘），文件保护放宽到第一次解锁后。
            try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            if !pendingDeletes.isEmpty { SharedStorage.defaults.removeObject(forKey: pendingKey) }
            return true
        } catch { return false }
    }
}

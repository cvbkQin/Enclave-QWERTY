import Foundation

/// RIME 拼音引擎（词库来自万象拼音）。词库由主 App 部署到共享目录，这里只加载。
/// 不是线程安全的：键盘里只通过 QueuedEngine 在它的串行队列上调用。
final class RimeEngine: InputEngine {
    static let shared = RimeEngine()

    private(set) var composition = ""
    private(set) var candidates: [String] = []
    private(set) var selections: [InputSelection] = []
    /// 分段选词后接着整句的剩下部分（见 select），排在候选第一个；Rime 自己的候选从 candidates[hintOffset] 开始。
    private var remainder: String?
    /// 候选能不能插 emoji：没有分段选过的词、首选不是整句剩下的部分（选首选就是整段上屏）。
    var offersEmoji: Bool { remainder == nil && selections.isEmpty }
    var usesNineKey: Bool { schema == RimeStore.nineKeySchemaID }

    /// 仅记当前组字中主动选定的完整单音。补打数字期间不生效，退回原样才恢复。
    private(set) var chosenSyllable: String?

    /// 只读当前方案最终菜单的输入范围。纠错词来自另一个会话，不能拿它的位置查原菜单。
    func canAttachEmoji(at index: Int, raw: String) -> Bool {
        guard session != 0, offersEmoji, candidates.indices.contains(index), index != correction?.index,
              let spelling = takeString(enclave_rime_complete_preedit(session, rimeIndex(index))) else { return false }
        return EmojiCandidate.matchesInput(raw, spelling: spelling, single: candidates[index].count == 1,
                                           nineKey: usesNineKey, doublePinyin: doublePinyin, mixFull: doublePinyinMixFull)
    }

    private var hintOffset: Int { remainder == nil ? 0 : 1 }
    /// 纠正词与同码重组共用一个插入位置，纠正词优先。
    private var correction: Insertion?
    /// 填了简码的键盘常用语（候选里的样子）：打简码时排第一，纠错不把它挤下去（九宫格 4739 会被猜成别的串）。
    private var priorityPhrases: Set<String> = []
    private struct Insertion {
        /// 在 candidates 里的位置。
        var index: Int
        var text: String
        /// Rime 原来候选里和它重复、被拿掉的那个的位置（Rime 自己的编号）。
        var removed: Int?
        /// 同码重组不改键，不能记作纠错或触发撤销纠错。
        var shown: PendingCorrection?
    }
    var pendingCorrection: PendingCorrection? { correction?.shown }
    /// 全键盘、九宫格各一个纠错器（词库自带的表没生成时为 nil，就不纠）。
    private lazy var letterCorrector: Corrector? = Corrector.bundled(nineKey: false)
    private lazy var digitCorrector: Corrector? = Corrector.bundled(nineKey: true)
    /// 双拼的纠错器：和全拼共用那份表，换方案时重建。
    private var pairCorrector: (scheme: DoublePinyin, corrector: Corrector?)?
    private var doublePinyinCorrector: Corrector? {
        guard let doublePinyin else { return nil }
        if let pairCorrector, pairCorrector.scheme == doublePinyin { return pairCorrector.corrector }
        let made = Corrector.bundled(nineKey: false, doublePinyin: doublePinyin)
        pairCorrector = (doublePinyin, made)
        return made
    }
    /// 纠错时用来问「改过的串打出什么」的第二个会话，不动用户正在打的那个。
    private var probe: UInt64 = 0
    private var probeSchema = ""
    private var englishSession: UInt64 = 0
    private var englishSchema = ""
    private var availableEnglish = Set<String>()
    /// 选纠正词时重输改过的串，这期间不再纠。
    private var correcting = false
    /// 主动选回原首选后，本次键盘会话不再提升同一串。只保留最近一次的进程内哈希。
    private var declinedContext: Int?
    /// 设置里的「自动纠错」开关（键盘弹出时从 CorrectionMemory 读）。
    static var correctsQwerty = true
    static var correctsNineKey = true
    /// 刚选了纠正的词上屏：原样按的键和上屏的字。紧接着按删除就撤回（见 KeyboardModel.undoCorrection）。
    private(set) var lastCorrection: CommittedCorrection?
    private var session: UInt64 = 0
    private var loadedVersion: String?
    private var schema = RimeStore.schemaID
    /// 加载的词库全键盘是双拼（App 里选了双拼部署的）：纠错层按键对纠（Corrector.doublePinyin）；也认全拼时分不清按的是哪种，不纠。
    private var doublePinyin: DoublePinyin?
    private var doublePinyinMixFull = false

    /// 每次按键只取够候选栏第一屏的数量，取得越多 Rime 要往后查得越深；滑到头或展开整页时再补到 candidateLimit。
    static let firstPage = 30
    static let candidateLimit = 150
    private static let backspaceKey: Int32 = 0xff08

    /// 准备好引擎并切到指定方案；词库没部署或读不到共享目录时返回 false。
    /// useShared：开了完全访问时用 App 部署到共享目录的词库（带模糊拼音）；否则用键盘自带的那份。
    func prepare(schema wanted: String, useShared: Bool) -> Bool {
        self.useShared = useShared
        prepareSteps = []
        defer { lastPrepareWork = prepareSteps.isEmpty ? "现成的" : prepareSteps.joined(separator: "、") }
        guard prepare() else { return false }
        if wanted != schema {
            prepareSteps.append("换方案")
            reset()
            guard enclave_rime_select_schema(session, wanted) else { return false }
            enclave_rime_set_option(session, "ascii_mode", false)
            schema = wanted
            warmUp()
        }
        return true
    }

    /// 最近一次 prepare(schema:) 做了什么（弹出记录用）：启动 / 重新加载词库、新建会话、换方案，都没做是「现成的」。
    private(set) var lastPrepareWork = ""
    private var prepareSteps: [String] = []

    /// 有没有能加载的词库（只看文件，不启动引擎），用来在引擎准备好之前先决定用不用拼音。
    static func hasDictionary(useShared: Bool) -> Bool {
        (useShared && RimeStore.isDeployed) || RimeStore.bundled != nil
    }

    /// 把常用词写入全拼、九宫格数字和九宫格拼音表。内容变了就重建会话，让引擎重新读。
    /// priority：填了简码的键盘常用语，权重高一点，同一个编码排在常用词前面。
    func updatePhrases(_ update: PhraseUpdate) {
        let entries = update.entries, priority = update.priority
        guard let (paths, version) = location() else { return }
        var changed = false
        let files = [
            ("enclave_phrase", CommonWordStore.phraseTable(entries, nineKey: false, priority: priority,
                                                           doublePinyin: DoublePinyin(versionString: version))),
            ("enclave_phrase_t9", CommonWordStore.phraseTable(entries, nineKey: true, priority: priority)),
            // 九宫格拼写栏显示常用词的拼音用（enclave_t9_preedit.lua 读）。
            // 同一个词有全拼和简码时只记第一个（全拼）。
            ("enclave_phrase_t9_pinyin", firstCodes(priority + entries).map { "\($0.text)\t\($0.code)" }.joined(separator: "\n") + "\n"),
        ]
        update.commit {
            priorityPhrases = Set(priority.map(\.text))
            for (name, table) in files {
                let url = paths.user.appendingPathComponent(name + ".txt")
                guard (try? String(contentsOf: url, encoding: .utf8)) != table else { continue }
                try? table.write(to: url, atomically: true, encoding: .utf8)
                changed = true
            }
        }
        if changed && session != 0 {
            enclave_rime_destroy_session(session)
            session = 0
            // 马上重建，免得下一个按键等它。
            _ = prepare()
        }
    }

    struct PhraseUpdate {
        let entries: [(text: String, code: String)]
        let priority: [(text: String, code: String)]
        let commit: (_ write: () -> Void) -> Void
    }

    private func firstCodes(_ entries: [(text: String, code: String)]) -> [(text: String, code: String)] {
        var seen = Set<String>()
        return entries.filter { seen.insert($0.text).inserted }
    }

    private var useShared = true
    /// 现在加载的是哪一份词库，调试时记下来。
    private(set) var source: String?

    private func location() -> (paths: RimeStore.Paths, version: String)? {
        if useShared, RimeStore.isDeployed, let version = RimeStore.deployedVersion, let paths = RimeStore.paths {
            return (paths, "shared:" + version)
        }
        return RimeStore.bundled.map { ($0.paths, "bundled:" + $0.version) }
    }

    private func prepare() -> Bool {
        guard let (paths, version) = location() else { return false }
        if loadedVersion != version {
            // App 重新部署过：重新加载新词库。
            if loadedVersion != nil {
                enclave_rime_finalize()
                session = 0
                probe = 0
                englishSession = 0
                englishSchema = ""
            }
            // 内测包自带整句模型：App 升级后包路径变了，先把用户目录里的链接指回来。
            if version.hasPrefix("shared:") { GrammarModel.linkBundled() }
            // 换了词库（App 重新部署过，或者开关完全访问时在共享和自带两份之间换）。
            prepareSteps.append(loadedVersion == nil ? "启动词库" : "重新加载词库")
            guard enclave_rime_start(paths.shared.path, paths.user.path, nil) else { return false }
            // 旧共享目录或旧随包版本缺少索引时，仍可照常使用中文主会话。
            let folder = (version.hasPrefix("shared:") ? paths.user : paths.shared).appendingPathComponent("build")
            availableEnglish = Set(["enclave_en", "enclave_en_t9"].filter { name in
                [name + ".schema.yaml", name + ".prism.bin", "enclave_en.table.bin"].allSatisfy {
                    FileManager.default.fileExists(atPath: folder.appendingPathComponent($0).path)
                }
            })
            loadedVersion = version
            doublePinyin = DoublePinyin(versionString: version)
            doublePinyinMixFull = DoublePinyin.mixesFull(versionString: version)
            source = version
        }
        if !enclave_rime_session_alive(session) {
            prepareSteps.append("新建会话")
            session = enclave_rime_create_session(schema)
            guard session != 0 else { return false }
            enclave_rime_set_option(session, "ascii_mode", false)
            warmUp()
        }
        return true
    }

    /// 按键时用：词库换没换在每次弹出时（prepare(schema:)）已经查过，这里只看会话还在不在，
    /// 不再每个键都读共享存储、查方案文件在不在。
    private func ensureSession() -> Bool {
        if loadedVersion != nil, session != 0, enclave_rime_session_alive(session) { return true }
        return prepare()
    }

    /// 新会话先拼一个字母再清掉：词典和方案在这时读进内存，用户的第一个键就不用等。
    private func warmUp() {
        enclave_rime_process_key(session, 0x6e, 0) // n
        enclave_rime_process_key(session, 0x69, 0) // i
        var buffer = [UnsafeMutablePointer<CChar>?](repeating: nil, count: Self.firstPage)
        let count = enclave_rime_get_candidates(session, &buffer, Self.firstPage)
        for index in 0..<count { free(buffer[index]) }
        enclave_rime_clear(session)
    }

    func input(_ letter: String) -> String? {
        remainder = nil
        lastCorrection = nil
        guard ensureSession() else { return letter }
        var handled = false
        for scalar in letter.unicodeScalars {
            handled = enclave_rime_process_key(session, Int32(scalar.value), 0) || handled
        }
        let commit = refresh()
        // 引擎不接的键（比如没在组字时的个别符号）原样上屏。
        if !handled && !isComposing { return (commit ?? "") + letter }
        return commit
    }

    func backspace() -> Bool {
        guard isComposing, session != 0 else { return false }
        remainder = nil
        // 分段选过词时，Rime 的删除先把最后选的词退回成拼音。
        enclave_rime_process_key(session, Self.backspaceKey, 0)
        _ = refresh()
        return true
    }

    /// 选了首选整句的开头一段（「天道酬勤」里选「天道」）时，Rime 会把剩下的输入当成新的一段重新组词，和前文无关；
    /// 这时把整句剩下的「酬勤」放在候选第一个，选它就照原来的整句上屏。
    func select(_ index: Int) -> String? {
        guard session != 0, index >= 0 else { return nil }
        if remainder != nil && index == 0 { return selectRemainder() }
        lastCorrection = nil
        if let correction, index == correction.index {
            if let shown = correction.shown { return selectCorrection(shown, text: correction.text) }
            // 原菜单已有的候选仍交给 Rime 学习。重组句没有对应下标，不能误选相邻词。
            if let source = correction.removed {
                enclave_rime_select_candidate(session, source)
                return refresh()
            }
            let text = correction.text
            reset()
            return text
        }
        // 纠正的词放在首选，却选了原样的首选（在第二位）：这个输入以后难纠一点。
        if let correction, correction.index == 0, index == 1 {
            if correction.shown != nil { CorrectionMemory.declined(rawInput) }
            else { declinedContext = rawInput.hashValue }
        }
        let top = candidates.first
        let chosen = candidates.indices.contains(index) ? candidates[index] : nil
        let rimeIndex = self.rimeIndex(index)
        remainder = nil
        enclave_rime_select_candidate(session, rimeIndex)
        let commit = refresh()
        if commit == nil, !composition.isEmpty, let top, let chosen, !chosen.isEmpty, top.count > chosen.count, top.hasPrefix(chosen) {
            let rest = String(top.dropFirst(chosen.count))
            if candidates.first != rest {
                remainder = rest
                candidates.insert(rest, at: 0)
            }
        }
        return commit
    }

    /// 选「整句剩下的部分」：在 Rime 的候选里一段段选出同样的字（先挑最长的），学词、上屏都照常走 Rime。
    /// 中途找不到对应的字就停下，已经选到的留着，剩下的照常显示候选。
    private func selectRemainder() -> String? {
        guard var rest = remainder else { return nil }
        remainder = nil
        _ = refresh()
        var commit = ""
        while !rest.isEmpty && !composition.isEmpty {
            loadMoreCandidates()
            let match = candidates.enumerated()
                .filter { !$0.element.isEmpty && rest.hasPrefix($0.element) && $0.offset != correction?.index }
                .max { $0.element.count < $1.element.count }
            guard let match else { break }
            enclave_rime_select_candidate(session, rimeIndex(match.offset))
            if let text = refresh() { commit += text }
            rest.removeFirst(match.element.count)
        }
        return commit.isEmpty ? nil : commit
    }

    /// 选了纠正词：把输入换成改过的串，在它的候选里选同样的字（Rime 照常学词、上屏）。
    private func selectCorrection(_ chosen: PendingCorrection, text: String) -> String? {
        let typed = rawInput
        CorrectionMemory.accepted(typed)
        correcting = true
        defer { correcting = false }
        replaceInput(chosen.corrected, keeping: [])
        loadMoreCandidates()
        guard let index = candidates.firstIndex(of: text) else { return nil }
        enclave_rime_select_candidate(session, index)
        let commit = refresh()
        if let commit, composition.isEmpty { lastCorrection = CommittedCorrection(typed: typed, text: commit) }
        return commit
    }

    /// 候选栏上的位置换成 Rime 自己的编号：扣掉前面插进去的整句剩余、纠正词，补上被拿掉的重复词。
    private func rimeIndex(_ index: Int) -> Int {
        var rime = index - hintOffset
        if let correction {
            if index > correction.index { rime -= 1 }
            if let removed = correction.removed, rime >= removed { rime += 1 }
        }
        return rime
    }

    func deleteCandidate(_ index: Int) -> Bool {
        guard session != 0, index >= hintOffset, candidates.indices.contains(index) else { return false }
        let source: Int
        if let correction, index == correction.index {
            guard correction.shown == nil, let removed = correction.removed else { return false }
            source = removed
        } else {
            source = rimeIndex(index)
        }
        let deleted = enclave_rime_delete_candidate(session, source)
        remainder = nil
        _ = refresh()
        return deleted
    }

    func commitComposition() -> String? {
        guard session != 0 else { return nil }
        // 九宫格的原始输入是数字：上屏输入框里显示的那串（按了的键一个一个字母），不是首选补全出来的整拼（bug #60）。
        let raw = schema == RimeStore.nineKeySchemaID
            ? NineKeySpelling.committed(composition: composition, raw: rawInput, from: selections.last?.end ?? 0)
            : takeString(enclave_rime_get_input(session))
        enclave_rime_clear(session)
        remainder = nil
        _ = refresh()
        return raw
    }

    var rawInput: String {
        guard session != 0 else { return "" }
        return takeString(enclave_rime_get_input(session)) ?? ""
    }

    func choosePinyin(_ raw: String, keeping kept: [InputSelection]) {
        let full = usesNineKey && kept.isEmpty && offersEmoji && EmojiCandidate.isFullChoice(raw, replacing: rawInput)
        replaceInput(raw, keeping: kept)
        if full, rawInput == raw { chosenSyllable = raw }
    }

    func replaceInput(_ raw: String, keeping kept: [InputSelection]) {
        chosenSyllable = nil
        guard session != 0 else { return }
        remainder = nil
        enclave_rime_clear(session)
        for scalar in raw.unicodeScalars {
            enclave_rime_process_key(session, Int32(scalar.value), 0)
        }
        _ = refresh(allowContext: kept.isEmpty)
        // 把分段选过的词按原来的位置再选一遍：同样的字、选完停在原来的位置（后面多了分词符也算）。
        for selection in kept {
            loadMoreCandidates()
            guard let index = candidates.indices.first(where: { candidates[$0] == selection.text && $0 != correction?.index }) else { break }
            enclave_rime_select_candidate(session, rimeIndex(index))
            _ = refresh()
            guard let last = selections.last, last.text == selection.text, last.end >= selection.end else { break }
        }
    }

    /// 键盘收起时关掉会话：用户词库（LevelDB 的 *.userdb）在 App Group 里，开着就一直锁着 LOCK 文件，
    /// 扩展被挂起时还锁着共享容器里的文件，系统会直接杀掉（0xDEAD10CC），下次在别的 App 里弹出时可能等不到我们、换成系统键盘。
    /// 会话一关，librime 里最后一个引用放掉，用户词库随之关闭、解锁；下次弹出时 prepare 再建会话。
    func closeSession() {
        closeEnglish()
        chosenSyllable = nil
        declinedContext = nil
        if session != 0 {
            enclave_rime_destroy_session(session)
            session = 0
        }
        if probe != 0 {
            enclave_rime_destroy_session(probe)
            probe = 0
        }
        correction = nil
        composition = ""
        candidates = []
        selections = []
        remainder = nil
    }

    func reset() {
        chosenSyllable = nil
        if session != 0 { enclave_rime_clear(session) }
        composition = ""
        candidates = []
        selections = []
        remainder = nil
        correction = nil
        lastCorrection = nil
    }

    /// 读出上屏文字、拼写和候选词。
    private func refresh(allowContext: Bool = true) -> String? {
        let commit = takeString(enclave_rime_get_commit(session))
        composition = takeString(enclave_rime_get_preedit(session)) ?? ""
        candidates = composition.isEmpty ? [] : fetchCandidates(from: 0, limit: Self.firstPage)
        selections = composition.isEmpty ? [] : readSelections()
        if let chosenSyllable, composition.isEmpty || !selections.isEmpty || !rawInput.hasPrefix(chosenSyllable) {
            self.chosenSyllable = nil
        }
        correction = nil
        if let remainder { candidates.insert(remainder, at: 0) } else {
            applyCorrection()
            if allowContext { applyContext() }
        }
        return commit
    }

    /// 输入像打错了：纠正的词插进候选（拼不成时放首选，拼得成但改一处像话得多时放第二位），按的键不改。
    /// 分段选过词、带分词符的不纠（Corrector 里也挡了分词符；九宫格选过拼音的，输入里有字母，也不纠）。
    private func applyCorrection() {
        guard !correcting, selections.isEmpty, let top = candidates.first, !priorityPhrases.contains(top) else { return }
        let nineKey = schema == RimeStore.nineKeySchemaID
        guard nineKey ? Self.correctsNineKey : (Self.correctsQwerty && !doublePinyinMixFull),
              let corrector = nineKey ? digitCorrector : doublePinyin != nil ? doublePinyinCorrector : letterCorrector else { return }
        let raw = rawInput
        guard !CorrectionMemory.isRejected(raw),
              let guess = corrector.guess(raw, extraMargin: CorrectionMemory.bias(raw), touches: TouchTrail.offsets(for: raw)) else { return }
        let probed = probeInput(guess.corrected)
        guard let merged = CorrectionMerge.merge(candidates, input: raw, guess: guess, correctedTop: probed?.top) else { return }
        candidates = merged.candidates
        let shown = PendingCorrection(typed: raw, corrected: guess.corrected, place: guess.place, reading: probed?.spelling ?? "")
        correction = Insertion(index: merged.index, text: candidates[merged.index], removed: merged.removed, shown: shown)
    }

    /// 复用纠错层的插入和去重下标。手选、分隔、纠错、常用语都优先。
    private func applyContext() {
        guard schema == RimeStore.nineKeySchemaID, !correcting, correction == nil,
              selections.isEmpty, let top = candidates.first, !priorityPhrases.contains(top) else { return }
        let raw = rawInput
        guard declinedContext == nil || raw.hashValue != declinedContext,
              let item = NineKeyContext.suggest(raw: raw, current: .init(spelling: composition, words: candidates),
                                                lookup: { probeMenu($0, limit: $1) }) else { return }
        let index = item.index
        let duplicate = candidates.firstIndex(of: item.text)
        if let duplicate { candidates.remove(at: duplicate) }
        candidates.insert(item.text, at: index)
        if index == 0 { composition = item.spelling }
        correction = Insertion(index: index, text: item.text, removed: duplicate, shown: nil)
    }

    private func probeMenu(_ input: String, limit: Int) -> NineKeyContext.Menu? {
        // 换过方案（全键盘 ↔ 九宫格）就换一个会话。
        if probe != 0, probeSchema != schema || !enclave_rime_session_alive(probe) {
            enclave_rime_destroy_session(probe)
            probe = 0
        }
        if probe == 0 {
            probe = enclave_rime_create_session(schema)
            guard probe != 0 else { return nil }
            probeSchema = schema
            enclave_rime_set_option(probe, "ascii_mode", false)
        }
        enclave_rime_clear(probe)
        for scalar in input.unicodeScalars {
            enclave_rime_process_key(probe, Int32(scalar.value), 0)
        }
        let spelling = takeString(enclave_rime_get_preedit(probe)) ?? ""
        var buffer = [UnsafeMutablePointer<CChar>?](repeating: nil, count: limit)
        let count = enclave_rime_get_candidates(probe, &buffer, limit)
        let words = buffer.prefix(count).compactMap { takeString($0) }
        enclave_rime_clear(probe)
        return NineKeyContext.Menu(spelling: spelling, words: words)
    }

    /// 在第二个会话里打一遍改过的串，看首选是什么、拼写是什么。
    private func probeInput(_ input: String) -> (top: String, spelling: String)? {
        guard let menu = probeMenu(input, limit: 1) else { return nil }
        let spelling = menu.spelling
        let top = menu.words.first
        return top.map { ($0, spelling) }
    }

    /// 两套方案共用的 enclave_t9_state.lua 写的：每行「结束位置<Tab>文字」。
    private func closeEnglish() {
        if englishSession != 0, enclave_rime_session_alive(englishSession) {
            enclave_rime_destroy_session(englishSession)
        }
        englishSession = 0
        englishSchema = ""
    }

    // 与纠错探针分开。只在引擎队列使用，不确认词条、不改主会话、不加入用户词典。
    func englishWords(_ raw: String, pinned: Set<String>, memory: WholeWord.Memory,
                      source: [String], attached: Set<Int>) -> WholeWord.Menu? {
        let first = candidates.first ?? ""
        guard offersEmoji, !composition.isEmpty, chosenSyllable == nil,
              !priorityPhrases.contains(first), !pinned.contains(first),
              let query = WholeWord.Query(raw: raw, nineKey: usesNineKey, scheme: doublePinyin) else { return nil }
        let desired = usesNineKey ? "enclave_en_t9" : "enclave_en"
        guard availableEnglish.contains(desired) else { return nil }
        if desired != englishSchema || !enclave_rime_session_alive(englishSession) {
            closeEnglish()
            englishSession = enclave_rime_create_session(nil)
            guard englishSession != 0, enclave_rime_select_schema(englishSession, desired) else {
                closeEnglish()
                return nil
            }
            englishSchema = desired
            enclave_rime_set_option(englishSession, "ascii_mode", false)
        }
        enclave_rime_clear(englishSession)
        defer { enclave_rime_clear(englishSession) }
        for key in query.lookup.utf8 {
            guard enclave_rime_process_key(englishSession, Int32(key), 0) else { return nil }
        }
        guard takeString(enclave_rime_get_input(englishSession)) == query.lookup else { return nil }
        // 993 表的最大同码组 15 项。给词表升级留余量，同时限制每键工作量。
        var buffer = [UnsafeMutablePointer<CChar>?](repeating: nil, count: 32)
        let n = enclave_rime_get_candidates(englishSession, &buffer, 32)
        let words = buffer.prefix(n).compactMap { takeString($0) }
        guard !words.isEmpty else { return nil }
        let protect = query.lookup.count <= 3 || correction != nil || raw.contains("'") ||
            (usesNineKey && raw.contains(where: \.isLetter)) ||
            WholeWord.protectChinese(raw: raw, spelling: composition, nineKey: usesNineKey,
                                     scheme: doublePinyin, first: first)
        return WholeWord.Menu(query: query, source: source, hits: words, score: memory[query.code],
                              protectFirst: protect, attached: attached)
    }

    private func readSelections() -> [InputSelection] {
        guard let value = takeString(enclave_rime_get_property(session, "enclave_selected")) else { return [] }
        return value.split(separator: "\n").compactMap { line in
            let parts = line.split(separator: "\t", maxSplits: 1)
            guard parts.count == 2, let end = Int(parts[0]) else { return nil }
            return InputSelection(end: end, text: String(parts[1]))
        }
    }

    /// 候选栏滑到头、展开整页时调用：在已经取到的后面接着取，一共到 candidateLimit 个。
    func loadMoreCandidates() {
        // 已经从 Rime 取了几个：扣掉插进去的整句剩余、纠正词，加回被拿掉的重复词。
        var loaded = candidates.count - hintOffset
        if let correction { loaded += (correction.removed == nil ? 0 : 1) - 1 }
        guard session != 0, !composition.isEmpty, loaded >= Self.firstPage, loaded < Self.candidateLimit else { return }
        let more = fetchCandidates(from: loaded, limit: Self.candidateLimit - loaded)
        // 纠正词在后面那页里又出现了：拿掉，留着它插进去的那个。
        if let correction, correction.removed == nil, let duplicate = more.firstIndex(of: correction.text) {
            var trimmed = more
            trimmed.remove(at: duplicate)
            self.correction?.removed = loaded + duplicate
            candidates += trimmed
        } else {
            candidates += more
        }
    }

    private func fetchCandidates(from start: Int, limit: Int) -> [String] {
        var buffer = [UnsafeMutablePointer<CChar>?](repeating: nil, count: limit)
        let count = enclave_rime_get_candidates_from(session, &buffer, start, limit)
        return (0..<count).compactMap { takeString(buffer[$0]) }
    }

    private func takeString(_ pointer: UnsafeMutablePointer<CChar>?) -> String? {
        guard let pointer else { return nil }
        defer { free(pointer) }
        return String(cString: pointer)
    }
}

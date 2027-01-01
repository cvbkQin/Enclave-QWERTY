import UIKit

extension KeyboardModel {
    var inParts: Bool { parts?.dedicated == true }

    // 仅在明确的入口、按下和松手时检查。拆字状态不参与 isComposing，避免被普通回车、标点、选词或 AI 提交。
    var canStartParts: Bool {
        UIDevice.current.userInterfaceIdiom == .phone && chineseMode && pinyinReady && layer == .letters
            && !practiceActive && !isComposing && !candidatesExpanded && !inParts && keysPanel == nil
            && cross == nil && alternates == nil && !helpWaiting
            && gate == nil && aiRow == nil && askMenu == nil && !askHoldShowing && !pinyinPopoverOpen && layoutMenu == nil
            && candidateMenu == nil && enterCross == nil && !trackpadActive && shift == .off
    }

    func partsAction(_ kind: KeyKind) -> Bool {
        switch kind {
        case .nine("8"): return showsNineKey && canStartParts
        case .letter("u"): return !showsNineKey && canStartParts
        default: return false
        }
    }

    var partsDocument: UUID? { (controller as? KeyboardViewController)?.partsDocument }
    var validPartsFocus: Bool {
        guard let view = controller as? KeyboardViewController, view.partsVisible else { return false }
        return partsHost == view.partsDocument
    }

    func invalidateParts(abandonInput: Bool = false) {
        partsEpoch &+= 1
        if cross?.options[.down] == "拆" { cross = nil }
        if alternates?.options.last == "拆" { alternates = nil }
        guard let old = parts else { return }
        parts = nil
        partsHost = nil
        candidatesExpanded = false
        closePinyinPickers()
        if abandonInput && !old.dedicated {
            // 旧输入框的拼写不能清到新框里。排队的结果只取走，不提交。
            if let queued = engine as? QueuedEngine, queued.pending > 0 { _ = queued.drain() }
            hasMarkedText = false
            lastMarkedText = ""
            engine.reset()
            syncEngine()
        }
    }

    func beginParallelParts() {
        guard !showsNineKey, doublePinyin == nil, canStartParts else { return }
        partsHost = partsDocument
        parts = CharacterParts(nine: false, scheme: nil, traditional: settings.traditionalOutput, dedicated: false)
    }

    func syncParallelParts() {
        guard let current = parts, !current.dedicated else { return }
        guard validPartsFocus, !showsNineKey, doublePinyin == nil, engine.selections.isEmpty,
              !composition.isEmpty, engine.rawInput.hasPrefix("u"),
              engine.rawInput.utf8.allSatisfy({ (97...122).contains($0) }) else {
            parts = nil
            return
        }
        let tail = String(engine.rawInput.dropFirst())
        var next = CharacterParts(nine: false, scheme: nil, traditional: settings.traditionalOutput, dedicated: false)
        next.type(tail)
        parts = next
    }

    var parallelParts: CharacterParts? {
        guard let query = parts, !query.dedicated, !composition.isEmpty,
              QueuedEngine.shared.pending == 0, engine.rawInput == "u" + query.raw else { return nil }
        return query
    }

    var partsSpaceDisabled: Bool {
        if inParts { return parts?.visible.isEmpty != false && parts?.filtered != true }
        return candidates.isEmpty && parallelParts?.visible.isEmpty == false
    }

    func startParts(from revision: UUID? = nil) {
        var raw = ""
        if let revision {
            guard let current = parallelParts, current.revision == revision, validPartsFocus else { return }
            let original = partsHost
            let epoch = partsEpoch
            raw = current.raw
            parts = nil
            engine.reset()
            syncEngine()
            guard epoch == partsEpoch, original == partsDocument else { return }
        } else {
            guard canStartParts else { return }
        }
        guard (controller as? KeyboardViewController)?.partsVisible == true else { return }
        dismissPredictions()
        closePinyinPickers()
        dismissCandidateMenu()
        closeCandidateUndo()
        quickEntryGeneration &+= 1
        partsEpoch &+= 1
        partsHost = partsDocument
        candidatesExpanded = false
        recentPick = nil
        recentCorrection = nil
        TouchTrail.clear()
        var next = CharacterParts(nine: showsNineKey, scheme: showsNineKey ? nil : doublePinyin,
                                  traditional: settings.traditionalOutput)
        next.type(raw)
        parts = next
        UIAccessibility.post(notification: .announcement, argument: PartsText.title + " " + PartsText.help(next))
    }

    func selectPartHit(_ hit: CharacterParts.Hit, revision: UUID) {
        guard let query = parts, let word = query.selected(hit, revision: revision),
              validPartsFocus, QueuedEngine.shared.pending == 0, keysPanel == nil,
              query.dedicated || parallelParts != nil, chineseMode, layer == .letters,
              query.nine == showsNineKey, query.nine || query.scheme == doublePinyin else { return }
        invalidateParts()
        if !query.dedicated { engine.reset() }
        TouchTrail.clear()
        // 明确点选的字形原样提交，既不走 Rime.select 也不经繁体转换或简码展开。
        commit(word)
        if !query.dedicated { syncEngine() }
        keyFeedback(for: .space)
    }

    func changeParts(_ revision: UUID, _ change: (inout CharacterParts) -> Void) {
        guard var next = parts, next.dedicated, next.revision == revision, validPartsFocus else { return }
        change(&next)
        parts = next
    }

    func handleParts(_ kind: KeyKind) -> Bool {
        guard var next = parts, next.dedicated else { return false }
        guard validPartsFocus else { invalidateParts(); return true }
        keyEventTime = nil
        switch kind {
        case .letter(let key): next.type(key)
        case .nine("'"): next.split()
        case .nine(let key): next.type(key)
        case .delete:
            let prior = next.displayKeys
            let oldCode = next.raw
            guard next.delete() else { invalidateParts(); return true }
            if oldCode == next.raw, prior != next.displayKeys, let old = zip(prior, next.displayKeys).first(where: { $0.0 != $0.1 }) {
                UIAccessibility.post(notification: .announcement, argument: L("已撤销 \(old.0)", "Removed \(old.0)", "\(old.0) を取り消しました"))
            }
        case .space:
            next.edit(0)
        case .returnKey:
            invalidateParts()
            return true
        case .emoticon:
            next = CharacterParts(nine: next.nine, scheme: next.scheme, traditional: next.traditional)
        case .layer, .toggleChinese, .quickWords, .emoji, .globe, .dismiss:
            invalidateParts()
            return false
        default: return true
        }
        parts = next
        return true
    }
}

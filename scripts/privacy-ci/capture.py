"""F02. Race the real clipboard capture entry points against manual reply."""
from clipboard import clipboard, history, run, section, source, swift

cases = swift[:swift.index("    static func main() async")]
controller = source("Keyboard/KeyboardViewController.swift")
capture = section(clipboard, "    func checkClipboard()", "    /// 剪贴板一栏收起")
save = section(clipboard, "    private func markClipboardSensitive", "    /// 系统说剪贴板里有文字")
panel = section(clipboard, "    func noteClipboardPanelLeft()", "\n    }") + "\n    }\n"
guards = section(history, "    static func hasNew(", "    /// 读剪贴板读到了什么")
guards += section(history, "    static func dropStaleCounts(", "\n    }") + "\n    }\n"
# Run the actual controller's clipboard lifecycle, including the window before
# viewDidDisappear (which may never run). Timers and UIKit stay out of the fixture.
appear = section(controller, "        keyboardHidden = false", "        let willStart")
shown = section(section(controller, "    override func viewDidAppear(", "        let wordsStart"),
                "        let lookedCount", "        startClipboardPoll(")
hide = section(controller, "        keyboardHidden = true", "        let count = Self.appearCount")
cleanup = section(section(controller, "    private func cleanUpAfterHiding", "        releaseEngine()"),
                  "        stopClipboardPoll()", "        model.cancelHelpWait()") + "        model.cancelHelpWait()\n"
cases = cases.replace("enum ClipboardHistory {", """enum ClipboardHistory {
    static var autoSaveActive = false
    static var autoSaveConsentAt: Date? = Date(timeIntervalSince1970: 1)
    static var refusedChangeCount: Int?, refusalToldChangeCount: Int?
    static var panelLeftAt: Date?
""" + guards)
cases = cases.replace("    func tapPastePrompt()", """
    var clipboardChecking: Int?
    var controller: KeyboardModel? { self }
    var clipboardPanelShowing = true
    var keyboardHidden = false
    var model: KeyboardModel { self }
    func refreshHelpCopy() {}
    func stopClipboardPoll() {}
    func showKeyboard() {
""" + appear + shown + """
        _ = lookedCount
    }
    func hideKeyboard() {
""" + hide + """
    }
    func cleanUpKeyboard() {
""" + cleanup + """
    }
    enum Animation { case easeOut(duration: Double) }
    func withAnimation(_ animation: Animation, _ body: () -> Void) { body() }
    func capture(_ auto: Bool) {
        if auto { autoSaveClipboard() } else { captureNewClipboard(auto: false) }
    }
""" + capture + save + panel + "    func tapPastePrompt()")
# #333 replaces the count-only in-flight state with an actual panel identity.
if "clipboardCapture.begin(" in capture:
    cases = source("Shared/ClipboardCapture.swift") + "\n" + cases.replace(
        "var clipboardChecking: Int?", "var clipboardCapture = ClipboardCapture()"
    ).replace("if auto { autoSaveClipboard()", "if !auto { _ = clipboardCapture.showColumn() }\n        if auto { autoSaveClipboard()")
run(cases + r'''
    static func nextTurn() async {
        await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
    }
    static func lifecycle() async {
        for event in ["hidden", "cleaned", "hidden-on-read", "off", "off-on-read",
                      "history-off", "history-off-on-read", "access-off", "access-off-on-read",
                      "regranted", "regranted-on-read"] {
            ClipboardHistory.autoSaveActive = true
            ClipboardHistory.autoSaveConsentAt = Date(timeIntervalSince1970: 1)
            let (m, board) = fresh()
            m.clipboardPanelShowing = false
            m.showKeyboard()
            precondition(board.callbacks.count == 1)
            let onRead = event.hasSuffix("-on-read")
            func revoke() {
                switch event {
                case "hidden", "hidden-on-read": m.hideKeyboard()
                case "cleaned": m.hideKeyboard(); m.cleanUpKeyboard()
                case "off", "off-on-read": ClipboardHistory.autoSaveActive = false
                case "history-off", "history-off-on-read": ClipboardHistory.isEnabled = false
                case "access-off", "access-off-on-read": m.hasFullAccess = false
                default:
                    ClipboardHistory.autoSaveActive = false
                    ClipboardHistory.autoSaveConsentAt = Date(timeIntervalSince1970: 2)
                    ClipboardHistory.autoSaveActive = true
                }
            }
            if onRead { board.onRead = revoke } else { revoke() }
            await board.finish()
            check("auto/" + event, m, board.reads == (onRead ? 1 : 0) && suppressed(m)
                  && ClipboardHistory.lastChangeCount == nil && m.notices.isEmpty)
            board.onRead = nil
            let reads = board.reads
            m.hasFullAccess = true
            ClipboardHistory.isEnabled = true
            ClipboardHistory.autoSaveConsentAt = Date(timeIntervalSince1970: 3)
            ClipboardHistory.autoSaveActive = true
            m.showKeyboard()
            await board.finish()
            check("auto/" + event + "/new", m, board.reads == reads + 1
                  && ClipboardHistory.saved == [board.value!] && ClipboardHistory.lastChangeCount == board.changeCount)
        }
        for auto in [true, false] {
            ClipboardHistory.autoSaveActive = auto
            let label = auto ? "auto" : "panel"
            let (m, board) = fresh()
            m.showKeyboard()
            if !auto { _ = m.clipboardColumnShown(); await nextTurn() }
            precondition(board.callbacks.count == 1)
            let old = board.callbacks.removeFirst()
            m.hideKeyboard()
            m.showKeyboard()
            if !auto { _ = m.clipboardColumnShown(); await nextTurn() }
            check(label + "/reopen-same-copy", m, board.callbacks.count == 1)
            // An old positive result must not mark the new request sensitive,
            // clear its pending state, or perform a read on its behalf.
            old(.success([.number]))
            await nextTurn()
            check(label + "/late-number", m, !m.clipboardSensitive && board.reads == 0 && suppressed(m))
            await board.finish()
            check(label + "/fresh-result", m, board.reads == 1 && ClipboardHistory.saved == [board.value!])
        }
        for event in ["hidden", "cleaned", "hidden-on-read", "closed-on-read", "auto-independent"] {
            let auto = event == "auto-independent"
            ClipboardHistory.autoSaveActive = auto
            let (m, board) = fresh()
            m.showKeyboard()
            _ = m.clipboardColumnShown()
            await nextTurn()
            precondition(board.callbacks.count == 1)
            switch event {
            case "hidden": m.hideKeyboard()
            case "cleaned": m.hideKeyboard(); m.cleanUpKeyboard()
            case "hidden-on-read": board.onRead = { m.hideKeyboard() }
            case "closed-on-read": board.onRead = { m.noteClipboardPanelLeft() }
            default: m.noteClipboardPanelLeft()
            }
            await board.finish()
            let expectedReads = auto || event.hasSuffix("-on-read") ? 1 : 0
            check("panel/" + event, m, board.reads == expectedReads
                  && (auto ? ClipboardHistory.saved == [board.value!] : suppressed(m) && ClipboardHistory.lastChangeCount == nil))
        }
        for event in ["denied", "digits", "already-handled"] {
            ClipboardHistory.autoSaveActive = true
            let (m, board) = fresh()
            m.showKeyboard()
            if event == "denied" { board.value = nil }
            if event == "digits" { board.value = "０００００１" }
            board.onRead = {
                if event == "already-handled" { ClipboardHistory.lastChangeCount = 1 }
                else { ClipboardHistory.autoSaveActive = false }
            }
            await board.finish()
            check("auto/stale-" + event, m, board.reads == 1 && suppressed(m) && !m.clipboardSensitive && m.notices.isEmpty)
        }
        for newAuto in [true, false] {
            ClipboardHistory.autoSaveActive = true
            ClipboardHistory.autoSaveConsentAt = Date(timeIntervalSince1970: 1)
            let (m, board) = fresh()
            m.showKeyboard()
            let old = board.callbacks.removeFirst()
            ClipboardHistory.autoSaveActive = false
            if newAuto {
                ClipboardHistory.autoSaveConsentAt = Date(timeIntervalSince1970: 2)
                ClipboardHistory.autoSaveActive = true
                m.autoSaveClipboard()
            } else {
                _ = m.clipboardColumnShown()
                await nextTurn()
            }
            old(.failure(UIPasteboard.Failure.unknown))
            await nextTurn()
            await board.finish()
            check(newAuto ? "auto/reconsent" : "auto/to-panel", m,
                  !m.clipboardSensitive && board.reads == 1 && ClipboardHistory.saved == [board.value!])
        }
        // SwiftUI may deliver the old view's onAppear while the keyboard
        // is hidden. Its next-turn callback cannot inspect the new keyboard.
        ClipboardHistory.autoSaveActive = false
        let (m, board) = fresh()
        m.hideKeyboard()
        _ = m.clipboardColumnShown()
        m.showKeyboard()
        await nextTurn()
        await board.finish()
        check("panel/stale-show", m, board.reads == 0 && suppressed(m))
        _ = m.clipboardColumnShown()
        await nextTurn()
        await board.finish()
        check("panel/current-show", m, board.reads == 1 && ClipboardHistory.saved == [board.value!])
    }
    static func main() async {
        for auto in [true, false] {
            ClipboardHistory.autoSaveActive = auto
            for kind in ["withdrawn", "revoked on read", "marked late"] {
                let (m, board) = fresh()
                m.capture(auto)
                if kind == "withdrawn" { m.hasFullAccess = false }
                if kind == "revoked on read" { board.onRead = { m.hasFullAccess = false } }
                if kind == "marked late" { board.types.append(ClipboardHistory.concealedTypes[0]) }
                await board.finish()
                check(kind, m, board.reads == (kind == "revoked on read" ? 1 : 0) && suppressed(m))
            }
            for kind in ["unavailable", "hidden", "number", "missed", "missingTypes", "ordinary"] {
                let (m, board) = fresh()
                let label = (auto ? "auto" : "panel") + "/" + kind
                if kind == "hidden" { board.types += [ClipboardHistory.concealedTypes[0]] }
                if kind == "missingTypes" { board.types = [] }
                if ["number", "missed"].contains(kind) { board.value = " １２３４５６ " }
                m.capture(auto)
                if kind != "ordinary" { m.startHelpReply() }
                if kind == "unavailable" { await board.finish(.failure(UIPasteboard.Failure.unknown)) }
                else if kind == "number" { await board.finish(.success([.number])) }
                else { await board.finish() }
                if kind == "ordinary" {
                    check(label, m, ClipboardHistory.saved == [board.value!] && board.reads == 1)
                    continue
                }
                check(label, m, suppressed(m) && ClipboardHistory.saved.isEmpty && m.clipItems.isEmpty
                      && m.clipboardSensitive && (kind == "missed" || board.reads == 0))
                m.tapPastePrompt()
                check(label + "/explicit", m, m.pastes == [board.value!] && ClipboardHistory.saved.isEmpty)
            }
        }
        print("F02 capture original \(total - failures)/\(total) passed")
        await lifecycle()
        print("F02 capture \(total - failures)/\(total) passed")
        if failures != 0 { exit(1) }
    }
}
''')

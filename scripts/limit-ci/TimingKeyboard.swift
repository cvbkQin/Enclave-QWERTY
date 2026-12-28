import UIKit
import os

let probe = Logger(subsystem: "app.limitprobe", category: "keyboard")

/// Writes once with the production code, then watches what the system says is in the field.
/// The field's own first characters say what to do, because they reach the keyboard in every kind of field:
/// 甲 replace, short; 乙 replace, long; 丙 insert, short; 丁 insert, long; 戊 replace a long text.
/// Then 春: keep reading. 秋: read only when the system reports a change, and at a few fixed times.
/// 夏 and 冬 read like 秋, and after 100 ms ask for the caret to move, by nothing (夏) or back and forth (冬): does that bring the truth?
@objc(KeyboardViewController)
final class KeyboardViewController: UIInputViewController {
    private lazy var model = KeyboardModel(controller: self)
    private var started = false, wrote = 0.0, last = "", slowest = 0.0

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemTeal
        view.heightAnchor.constraint(equalToConstant: 220).isActive = true
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !started else { return }
        started = true
        Task { @MainActor in await run() }
    }

    override func textDidChange(_ textInput: UITextInput?) {
        super.textDidChange(textInput)
        if wrote > 0 { look("textDidChange") }
    }

    override func selectionDidChange(_ textInput: UITextInput?) {
        super.selectionDidChange(textInput)
        if wrote > 0 { look("selectionDidChange") }
    }

    private func now() -> Double { CACurrentMediaTime() * 1000 }

    private func say(_ text: String) { probe.notice("PROBE keyboard \(text, privacy: .public)") }

    /// Logs what the keyboard sees, if it differs from the last look or if there is a reason to say it again.
    private func look(_ reason: String? = nil) {
        let start = now()
        let before = textDocumentProxy.documentContextBeforeInput ?? "", after = textDocumentProxy.documentContextAfterInput ?? ""
        let selected = textDocumentProxy.selectedText ?? ""
        slowest = max(slowest, now() - start)
        let seen = "count=\(before.count) before=\(before.suffix(12))| after=\(after.prefix(12))| selected=\(selected.prefix(12))|"
        guard seen != last || reason != nil else { return }
        last = seen
        say(String(format: "at=%.1f why=%@ ", start, reason ?? "change") + seen)
    }

    @MainActor private func run() async {
        await pause(1.5)
        var text = model.readField(remember: true).text
        for _ in 0..<30 where text.isEmpty {
            await pause(0.2)
            text = model.readField(remember: true).text
        }
        let ten = "一二三四五六七八九十"
        guard let step = text.first, text.count > 1 else { return say("no text") }
        let mode = Array(text)[1]
        look("start")
        switch step {
        case "甲": model.answer(ten)
        case "乙": model.answer(ten + "百")
        case "丙": model.answer("二三")
        case "丁": model.answer("二三四")
        case "戊": model.answer(String(repeating: ten, count: 11))
        default: return say("no step")
        }
        wrote = now()
        if step == "丙" || step == "丁" { model.insert() } else { model.replace() }
        say(String(format: "wrote=%.1f returned=%.1f", wrote, now()))
        look("returned")
        if mode == "春" {
            while now() - wrote < 2000 {
                look()
                await pause(0.004)
            }
        } else {
            for milliseconds in [50.0, 100, 200, 300, 500, 1000, 2000] {
                await pause(max(0, (wrote + milliseconds - now()) / 1000))
                look("\(Int(milliseconds))ms")
                guard milliseconds == 100, mode == "夏" || mode == "冬" else { continue }
                say("moves the caret")
                for offset in mode == "夏" ? [0] : [-1, 1] { textDocumentProxy.adjustTextPosition(byCharacterOffset: offset) }
            }
        }
        let use = model.resultUse.map { "\($0)" } ?? "none"
        say(String(format: "slowest read=%.1f use=%@ undo=%@", slowest, use, "\(model.canUndo)"))
        say("done")
    }

    private func pause(_ seconds: Double) async {
        try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
    }
}

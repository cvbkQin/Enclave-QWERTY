import UIKit
import os

let probe = Logger(subsystem: "app.limitprobe", category: "keyboard")

/// Runs the production replace, insert, undo and redo code (Production.swift, copied from KeyboardModel.swift
/// by run.py) against the real UITextDocumentProxy. The model's answer is a fixed string.
@objc(KeyboardViewController)
final class KeyboardViewController: UIInputViewController {
    private lazy var model = KeyboardModel(controller: self)
    private var started = false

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
        if started { model.refreshUndoState() }
    }

    @MainActor private func run() async {
        await pause(1.5)
        let scenario = textDocumentProxy.returnKeyType?.rawValue ?? -1
        let fits = "子丑寅卯辰巳午未申酉", over = fits + "戌"
        func note(_ step: String) {
            let use = model.resultUse.map { "\($0)" } ?? "none"
            probe.notice("PROBE \(scenario) keyboard step=\(step, privacy: .public) use=\(use, privacy: .public) undo=\(self.model.canUndo, privacy: .public) redo=\(self.model.canRedo, privacy: .public) quick=\(self.model.quick, privacy: .public)")
        }
        let read = model.readField(remember: true)
        probe.notice("PROBE \(scenario) keyboard read=\(read.text, privacy: .public)| selection=\(read.isSelection, privacy: .public)")
        note("start")
        switch scenario {
        case 0, 2: model.answer(over)
        case 1, 7: model.answer(fits)
        case 3: model.answer(fits, quickSource: read.text)
        case 4: model.answer(over, quickSource: read.text)
        case 5: model.answer("子丑寅")
        case 6, 11: model.answer("子丑寅卯辰巳")
        case 8: model.answer("子丑寅卯辰")
        case 9: model.answer("子丑")
        case 10: model.answer("子丑寅")
        default: return
        }
        if scenario >= 9 { model.insert() } else if scenario != 3, scenario != 4 { model.replace() }
        await pause(1)
        model.refreshUndoState()
        note(scenario >= 9 ? "insert" : "replace")
        if scenario == 7 || scenario == 8 {
            model.undo()
            await pause(1)
            model.refreshUndoState()
            note("undo")
            model.redo()
            await pause(1)
            model.refreshUndoState()
            note("redo")
        }
        probe.notice("PROBE \(scenario) keyboard done")
    }

    private func pause(_ seconds: Double) async {
        try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
    }
}

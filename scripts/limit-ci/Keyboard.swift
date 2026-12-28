import UIKit
import os

let probe = Logger(subsystem: "app.limitprobe", category: "keyboard")

/// Runs the production replace, insert, undo and redo code (Production.swift, copied from KeyboardModel.swift
/// by run.py) against the real UITextDocumentProxy. The model's answers are fixed strings in the scenario.
@objc(KeyboardViewController)
final class KeyboardViewController: UIInputViewController {
    /// The keyboard can come up again during a scenario. Only the first one plays it. (The system keeps the process for the next scenario.)
    private static var busy = false
    private lazy var model = KeyboardModel(controller: self)
    private var playing = false
    private var document: UUID?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemTeal
        view.heightAnchor.constraint(equalToConstant: 220).isActive = true
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !Self.busy else { return }
        Self.busy = true
        playing = true
        Task { @MainActor in
            await run()
            playing = false
            Self.busy = false
        }
    }

    // The same hooks as in the product: another field, a change in the field, the keyboard goes away.

    override func textDidChange(_ textInput: UITextInput?) {
        super.textDidChange(textInput)
        guard playing else { return }
        noteDocument()
        let before = textDocumentProxy.documentContextBeforeInput ?? ""
        probe.notice("PROBE \(self.model.number) keyboard sees \(before.count) \(before.suffix(2), privacy: .public) at \(self.model.ms())")
        model.refreshUndoState()
    }

    override func selectionDidChange(_ textInput: UITextInput?) {
        super.selectionDidChange(textInput)
        guard playing else { return }
        noteDocument()
        let before = textDocumentProxy.documentContextBeforeInput ?? ""
        probe.notice("PROBE \(self.model.number) keyboard sees \(before.count) \(before.suffix(2), privacy: .public) at \(self.model.ms())")
        model.refreshUndoState()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if playing { model.settleWrite() }
    }

    /// Nil while the keyboard goes away or changes to another field, which Swift's own bridging does not survive.
    /// Read the way KeyboardViewController does.
    private var hostDocument: UUID? {
        let name = NSSelectorFromString("documentIdentifier")
        guard textDocumentProxy.responds(to: name) else { return nil }
        return (textDocumentProxy.perform(name)?.takeUnretainedValue() as? NSUUID).map { $0 as UUID }
    }

    private func noteDocument() {
        let now = hostDocument
        if let document, document != now {
            probe.notice("PROBE \(self.model.number) keyboard another document")
            model.settleWrite()
        }
        document = now
    }

    @MainActor private func run() async {
        await pause(1.2)
        let proxy = textDocumentProxy
        let number = scenarioNumber(proxy.returnKeyType?.rawValue ?? 0, proxy.autocapitalizationType?.rawValue ?? 0,
                                    proxy.keyboardType?.rawValue ?? 0)
        guard let number, scenarios.indices.contains(number) else {
            probe.notice("PROBE - keyboard unknown scenario return=\(proxy.returnKeyType?.rawValue ?? -1) capitals=\(proxy.autocapitalizationType?.rawValue ?? -1) keyboard=\(proxy.keyboardType?.rawValue ?? -1)")
            return
        }
        document = hostDocument
        model.number = number
        note()
        for step in scenarios[number].steps {
            let parts = step.split(separator: " ", maxSplits: 1).map(String.init)
            let text = parts.count > 1 ? parts[1] : ""
            switch parts[0] {
            // A new request reads the field and ends the check of the last write; then the result is there.
            case "replace", "insert", "quick":
                model.settleWrite()
                let source = model.readField(remember: true).text
                if parts[0] == "quick" { model.beginQuickMode(source: source) }
                model.answer(text)
                if parts[0] == "replace" { model.replace(); probe.notice("PROBE \(number) keyboard wrote \(self.model.ms())") } else if parts[0] == "insert" { model.insert() }
            case "tap":
                if text == "replace" { model.replace() } else { model.insert() }
            case "type":
                model.settleWrite()
                proxy.insertText(text)
                model.noteHostTyped(text.count)
            case "undo": model.undo()
            case "redo": model.redo()
            case "wait": await pause(Double(text)!)
            case "note": note()
            default: fatalError(step)
            }
        }
        probe.notice("PROBE \(number) keyboard done")
    }

    /// What the person sees, as one line for run.py. `said` collects the notes shown since the last line.
    private func note() {
        model.refreshUndoState()
        let uses = model.shownUses.map { "\($0)" }.sorted().joined(separator: ","), mark = model.session?.usedVersions?["0"] ?? ""
        probe.notice("PROBE \(self.model.number) keyboard note use=\(uses, privacy: .public)| mark=\(mark, privacy: .public)| undo=\(self.model.canUndo, privacy: .public)| redo=\(self.model.canRedo, privacy: .public)| said=\(self.model.said.joined(separator: ","), privacy: .public)| quick=\(self.model.quick.joined(separator: ","), privacy: .public)|")
        model.said = []
        model.quick = []
    }

    private func pause(_ seconds: Double) async {
        try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
    }
}

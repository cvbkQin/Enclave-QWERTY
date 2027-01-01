import XCTest

/// The real App and its real keyboard, in another App with a field limited to 14 characters. The App's debug options
/// give the keyboard three made-up versions of a sentence, all longer than that. No AI, no key.
final class NoteTests: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: ProcessInfo.processInfo.environment["APP_BUNDLE"]!)
    private let host = XCUIApplication(bundleIdentifier: "app.limitshots.host")
    /// Language and look, set by shots.py for the whole device.
    private let device = ProcessInfo.processInfo.environment["SHOT"]!

    override func setUp() { continueAfterFailure = true }

    override func tearDown() { XCUIDevice.shared.orientation = .portrait }

    private func open(_ options: String) {
        app.launchArguments = ["-keyboardDebug", "qwerty,versions,\(options)"]
        app.launch()
        _ = app.wait(for: .runningForeground, timeout: 60)
        sleep(2)
        app.terminate()
        // The system can show its own keyboard while ours starts for the first time.
        for _ in 0..<3 {
            host.launch()
            if host.buttons["doc.on.doc"].waitForExistence(timeout: 12) { break }
        }
        sleep(1)
    }

    private func shot(_ name: String) {
        let item = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        item.name = "note-\(device)-\(name)"
        item.lifetime = .keepAlways
        add(item)
    }

    private func button(_ label: String) -> XCUIElement {
        host.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch
    }

    /// Taps the key on the result card and checks what the person is told.
    private func tap(_ label: String, says text: String, _ name: String) {
        let key = button(label)
        guard key.waitForExistence(timeout: 20) else {
            shot("missing-\(name)")
            return XCTFail("no key \(label)")
        }
        key.tap()
        let note = host.staticTexts[text]
        XCTAssertTrue(note.waitForExistence(timeout: 3), "\(name): the note does not appear")
        // The card must not turn grey, also not a moment later.
        sleep(1)
        shot(name)
        XCTAssertEqual(host.textFields["field"].value as? String, "那个明天的会我可能去不了")
        XCTAssertFalse(key.label.contains("已用过") || key.label.contains("used"), "\(name): the key is marked as used")
    }

    func testRefused() {
        open("key:wheel")
        tap("替换", says: "没能替换，原文没动，可能超过了字数上限", "tapped-replace")
        open("key:insert")
        tap("插入", says: "没能插入，输入框没变，可能超过了字数上限", "tapped-insert")
    }

    /// Every text, for its width.
    func testTexts() {
        for option in ["note:refused", "note:notInserted", "note:lost", "toast:undoRefused", "toast:redoRefused", "toast:fieldChanged"] {
            open(option)
            shot(String(option.split(separator: ":")[1]))
        }
    }

    func testLandscape() {
        open("note:refused,toast:undoRefused")
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(3)
        shot("landscape")
    }
}

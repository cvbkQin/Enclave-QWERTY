import XCTest

/// The real App and its real keyboard, in another App with a field limited to 10 characters. The App's debug options
/// give the keyboard three made-up versions of a sentence, all longer than that. No AI, no key.
final class NoteTests: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: ProcessInfo.processInfo.environment["APP_BUNDLE"]!)
    private let host = XCUIApplication(bundleIdentifier: "app.limitshots.host")
    private let replace = ["zh": "替换", "en": "Replace", "ja": "置き換え"], insert = ["zh": "插入", "en": "Insert", "ja": "挿入"]

    override func setUp() { continueAfterFailure = true }

    override func tearDown() { XCUIDevice.shared.orientation = .portrait }

    private func open(_ language: String, _ options: String) {
        app.launchArguments = ["-keyboardDebug", "qwerty,lang:\(language),versions,\(options)"]
        app.launch()
        _ = app.wait(for: .runningForeground, timeout: 60)
        sleep(2)
        app.terminate()
        host.launch()
        _ = host.textFields["field"].waitForExistence(timeout: 30)
        sleep(3)
    }

    private func shot(_ name: String) {
        let item = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        item.name = "note-\(name)"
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
            print("SCREEN \(host.debugDescription)")
            return XCTFail("no key \(label)")
        }
        key.tap()
        let note = host.staticTexts[text]
        XCTAssertTrue(note.waitForExistence(timeout: 3), "\(name): the note does not appear")
        shot(name)
        XCTAssertEqual(host.textFields["field"].value as? String, "明天开会去不了了")
        XCTAssertFalse(key.label.contains("已用过") || key.label.contains("used"), "\(name): the key is marked as used")
    }

    func testRefused() {
        open("zh", "key:wheel")
        tap("替换", says: "没能替换，原文没动，可能超过了字数上限", "refused-zh")
        open("zh", "key:insert")
        tap("插入", says: "没能插入，输入框没变，可能超过了字数上限", "insert-zh")
    }

    /// Every text in every language, for its width.
    func testTexts() {
        for language in ["zh", "en", "ja"] {
            for option in ["note:refused", "note:notInserted", "note:lost", "toast:undoRefused", "toast:redoRefused", "toast:fieldChanged"] {
                open(language, option)
                shot("\(language)-\(option.split(separator: ":")[1])")
            }
        }
    }

    func testLandscape() {
        for language in ["zh", "en", "ja"] {
            open(language, "note:refused,toast:undoRefused")
            XCUIDevice.shared.orientation = .landscapeLeft
            sleep(3)
            shot("landscape-\(language)")
            XCUIDevice.shared.orientation = .portrait
            sleep(1)
        }
    }

    /// The device is set to dark by shots.py.
    func testDark() {
        for option in ["note:refused", "toast:undoRefused"] {
            open("zh", option)
            shot("dark-\(option.split(separator: ":")[1])")
        }
    }
}

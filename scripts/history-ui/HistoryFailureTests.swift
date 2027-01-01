import XCTest

/// Taps through the real App while its history cannot be deleted. The runner shares the simulator's
/// disk, so it breaks the App Group folder directly and the App needs no test hook.
/// Uses only the App's own demo records (-historyDemo).
final class HistoryFailureTests: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: ProcessInfo.processInfo.environment["APP_BUNDLE"]!)
    private let group = URL(fileURLWithPath: ProcessInfo.processInfo.environment["GROUP_DIR"]!)
    private var lock: URL { group.appendingPathComponent(".history.lock") }
    private var folder: URL { group.appendingPathComponent("History") }
    private let files = FileManager.default
    private let row = "预算略超", other = "多云转小雨"

    override func setUp() {
        continueAfterFailure = false
        repair()
        try? files.removeItem(at: folder)
        XCUIDevice.shared.orientation = .portrait
        // -consentDemo also puts the App's own day and night setting back, which stays from one test to the next.
        launch(["-historyDemo", "-consentDemo", "two", "-appTab", "history"])
        XCTAssertTrue(record(row).waitForExistence(timeout: 30))
        app.terminate()
    }

    override func tearDown() {
        repair()
        app.terminate()
    }

    /// What is on screen at the first failure goes to the log.
    override func record(_ issue: XCTIssue) {
        for line in app.debugDescription.split(separator: "\n") where line.contains("label: '") {
            print("SCREEN", line.trimmingCharacters(in: .whitespaces))
        }
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = "stopped-" + name.filter(\.isLetter)
        picture.lifetime = .keepAlways
        add(picture)
        super.record(issue)
    }

    // MARK: Faults

    /// The App cannot take the history lock, so nothing is deleted.
    private func breakLock() {
        try? files.removeItem(at: lock)
        try! files.createDirectory(at: lock, withIntermediateDirectories: false)
    }

    /// The lock works, but the file cannot be removed.
    private func protectFile() {
        try! files.setAttributes([.posixPermissions: 0o500], ofItemAtPath: folder.path)
    }

    private func repair() {
        var isFolder: ObjCBool = false
        if files.fileExists(atPath: lock.path, isDirectory: &isFolder), isFolder.boolValue { try! files.removeItem(at: lock) }
        try? files.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.path)
    }

    // MARK: Steps

    private func launch(_ arguments: [String], language: String = "zh-Hans") {
        app.launchArguments = ["-privacy", "agree", "-setupGuide", "seen", "-tour", "seen",
                               "-AppleLanguages", "(\(language))"] + arguments
        app.launch()
    }

    private func openHistory(language: String = "zh-Hans", _ more: [String] = []) {
        launch(["-appTab", "history"] + more, language: language)
        XCTAssertTrue(record(row).waitForExistence(timeout: 30))
    }

    private func record(_ text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func clearFromMenu(menu: String = "筛选和更多", item: String = "清空全部历史", confirm: String = "清空") {
        app.buttons[menu].tap()
        XCTAssertTrue(app.buttons[item].waitForExistence(timeout: 5), "the menu did not open")
        app.buttons[item].tap()
        XCTAssertTrue(app.alerts.buttons[confirm].waitForExistence(timeout: 5), "nothing asked to confirm")
        app.alerts.buttons[confirm].tap()
    }

    @discardableResult
    private func expect(_ title: String, _ body: String, shot: String) -> XCUIElement {
        let alert = app.alerts[title]
        XCTAssertTrue(alert.waitForExistence(timeout: 5), "no alert \(title)")
        XCTAssertTrue(alert.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", body)).firstMatch.exists, "wrong text")
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = shot
        picture.lifetime = .keepAlways
        add(picture)
        return alert
    }

    private func waitGone(_ element: XCUIElement, _ message: String) {
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: element)
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 5), .completed, message)
    }

    private func assertRowsStay() {
        // Give a wrong removal animation time to finish.
        sleep(1)
        XCTAssertTrue(record(row).isHittable, "the row did not stay")
        XCTAssertTrue(record(other).exists, "another row is gone")
    }

    private let clearFailed = ("没能清空历史", "历史记录都还在。"), deleteFailed = ("没能删除这条记录", "这条记录还在历史里。")

    // MARK: Clear

    func testClearFromList() {
        openHistory()
        breakLock()
        clearFromMenu()
        expect(clearFailed.0, clearFailed.1, shot: "clear-list").buttons["再试一次"].tap()
        sleep(1)
        expect(clearFailed.0, clearFailed.1, shot: "clear-list-again")
        assertRowsStayBehindAlert()
        repair()
        app.alerts.buttons["再试一次"].tap()
        XCTAssertTrue(app.staticTexts["还没有记录"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.alerts.firstMatch.exists)
    }

    private func assertRowsStayBehindAlert() {
        XCTAssertTrue(record(row).exists, "the list was emptied behind the alert")
    }

    func testClearWithProtectedFile() {
        openHistory()
        protectFile()
        clearFromMenu()
        expect(clearFailed.0, clearFailed.1, shot: "clear-file").buttons["好"].tap()
        assertRowsStay()
    }

    func testClearFromSettingsAndReturn() {
        openHistory()
        app.buttons["筛选和更多"].tap()
        app.buttons["历史记录设置"].tap()
        breakLock()
        app.buttons["清空全部历史"].tap()
        app.alerts.buttons["清空"].tap()
        expect(clearFailed.0, clearFailed.1, shot: "clear-settings").buttons["好"].tap()
        // The list reads the file again when it returns. It must agree with the message.
        app.navigationBars.buttons.firstMatch.tap()
        assertRowsStay()
        // Same when the App comes back to the front.
        XCUIDevice.shared.press(.home)
        app.activate()
        assertRowsStay()
    }

    func testClearFromPrivacy() {
        launch(["-appPage", "privacy"])
        let clear = app.buttons["清除 AI 历史"]
        for _ in 0..<5 where !clear.exists || !clear.isHittable { app.swipeUp() }
        breakLock()
        clear.tap()
        XCTAssertTrue(app.alerts.buttons["清除"].waitForExistence(timeout: 5), "nothing asked to confirm")
        app.alerts.buttons["清除"].tap()
        expect(clearFailed.0, clearFailed.1, shot: "clear-privacy")
        XCTAssertFalse(app.staticTexts["已清除"].exists)
        app.alerts.buttons["好"].tap()
        XCTAssertTrue(clear.isEnabled, "the row says it is done")
        repair()
        clear.tap()
        XCTAssertTrue(app.alerts.buttons["清除"].waitForExistence(timeout: 5), "nothing asked to confirm")
        app.alerts.buttons["清除"].tap()
        let done = app.buttons.matching(NSPredicate(format: "label CONTAINS '清除 AI 历史' AND label CONTAINS '已清除'")).firstMatch
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        XCTAssertFalse(app.alerts.firstMatch.exists)
    }

    // MARK: Delete one

    func testDeleteBySwipe() {
        openHistory()
        breakLock()
        record(row).swipeLeft()
        app.buttons["删除"].tap()
        expect(deleteFailed.0, deleteFailed.1, shot: "delete-swipe").buttons["好"].tap()
        assertRowsStay()
        repair()
        record(row).swipeLeft()
        app.buttons["删除"].tap()
        waitGone(record(row), "a normal delete no longer works")
        XCTAssertTrue(record(other).exists)
        XCTAssertFalse(app.alerts.firstMatch.exists)
    }

    func testDeleteFromContextMenu() {
        openHistory()
        breakLock()
        record(row).press(forDuration: 1.5)
        app.buttons["删除"].tap()
        let alert = expect(deleteFailed.0, deleteFailed.1, shot: "delete-menu")
        repair()
        alert.buttons["再试一次"].tap()
        waitGone(record(row), "retry did not delete")
        XCTAssertTrue(record(other).exists)
    }

    func testDeleteFromDetail() {
        openHistory()
        record(row).tap()
        let delete = app.buttons["删除这条记录"]
        XCTAssertTrue(app.navigationBars.buttons.firstMatch.waitForExistence(timeout: 5))
        for _ in 0..<5 where !delete.exists || !delete.isHittable { app.swipeUp() }
        breakLock()
        delete.tap()
        app.alerts.buttons["删除"].tap()
        expect(deleteFailed.0, deleteFailed.1, shot: "delete-detail").buttons["好"].tap()
        sleep(1)
        XCTAssertTrue(delete.isHittable, "left the page although nothing was deleted")
        delete.tap()
        app.alerts.buttons["删除"].tap()
        let alert = expect(deleteFailed.0, deleteFailed.1, shot: "delete-detail-again")
        repair()
        alert.buttons["再试一次"].tap()
        XCTAssertTrue(record(other).waitForExistence(timeout: 5), "did not return to the list")
        XCTAssertFalse(record(row).exists)
    }

    // MARK: Languages, dark mode, large text

    /// XCUIDevice.appearance does not reach the App here, so these use the App's own setting (-consentDemo dark).
    private let dark = ["-consentDemo", "dark"]

    func testDark() {
        openHistory(dark)
        XCTAssertLessThan(brightness(), 80, "the page is not dark")
        breakLock()
        record(row).swipeLeft()
        app.buttons["删除"].tap()
        expect(deleteFailed.0, deleteFailed.1, shot: "delete-dark").buttons["好"].tap()
        clearFromMenu()
        expect(clearFailed.0, clearFailed.1, shot: "clear-dark").buttons["好"].tap()
        assertRowsStay()
    }

    func testPrivacyDark() {
        launch(["-appPage", "privacy"] + dark)
        let clear = app.buttons["清除 AI 历史"]
        for _ in 0..<5 where !clear.exists || !clear.isHittable { app.swipeUp() }
        XCTAssertLessThan(brightness(), 80, "the page is not dark")
        breakLock()
        clear.tap()
        XCTAssertTrue(app.alerts.buttons["清除"].waitForExistence(timeout: 5), "nothing asked to confirm")
        app.alerts.buttons["清除"].tap()
        expect(clearFailed.0, clearFailed.1, shot: "clear-privacy-dark")
    }

    func testEnglishDark() {
        openHistory(language: "en", dark)
        XCTAssertLessThan(brightness(), 80, "the page is not dark")
        breakLock()
        clearFromMenu(menu: "Filter and more", item: "Clear All History", confirm: "Clear")
        XCTAssertTrue(expect("Couldn't clear history", "Your history is still here.", shot: "english-dark").buttons["Try Again"].exists)
    }

    func testJapaneseLargeText() {
        openHistory(language: "ja", ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"])
        breakLock()
        clearFromMenu(menu: "絞り込みとその他", item: "履歴をすべて消去", confirm: "消去")
        XCTAssertTrue(expect("履歴を消去できませんでした", "履歴はまだ残っています。", shot: "japanese-large").buttons["もう一度試す"].exists)
    }

    func testContextNote() {
        openHistory()
        record("今天上海天气").tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS '输入框里的文字'")).firstMatch.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS '光标前的文字'")).firstMatch.exists)
    }
}

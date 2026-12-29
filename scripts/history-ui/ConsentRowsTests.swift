import XCTest

/// Taps through "AI sending" on the privacy page. Addresses are made up by the App's own -consentDemo.
final class ConsentRowsTests: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: ProcessInfo.processInfo.environment["APP_BUNDLE"]!)
    private let polish = "api.example.com", answer = "ask.example.net"

    override func setUp() {
        continueAfterFailure = false
        XCUIDevice.shared.orientation = .portrait
    }

    override func tearDown() {
        app.terminate()
    }

    /// What is on screen at the first failure goes to the log.
    override func record(_ issue: XCTIssue) {
        for line in app.debugDescription.split(separator: "\n") where line.contains("label: '") {
            print("SCREEN", line.trimmingCharacters(in: .whitespaces))
        }
        shot("stopped-" + name.filter(\.isLetter))
        super.record(issue)
    }

    private func shot(_ name: String) {
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = name
        picture.lifetime = .keepAlways
        add(picture)
    }

    /// Without a demo the App opens with what the last launch left.
    private func open(_ demo: String? = nil, language: String = "zh-Hans", _ more: [String] = []) {
        app.launchArguments = ["-privacy", "agree", "-setupGuide", "seen", "-tour", "seen", "-appPage", "privacy",
                               "-AppleLanguages", "(\(language))"] + (demo.map { ["-consentDemo", $0] } ?? []) + more
        app.launch()
    }

    private func text(_ label: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label == %@", label)).firstMatch
    }

    private func reach(_ element: XCUIElement) {
        for _ in 0..<8 where !element.exists || !element.isHittable { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(element.isHittable, "not on the page")
    }

    private func waitGone(_ element: XCUIElement) {
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: element)
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 5), .completed, "the row stayed")
    }

    private func decide(_ host: String?, revoke: Bool = true) {
        let confirm = app.buttons["withdrawal.confirm"]
        let cancel = app.buttons["withdrawal.cancel"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 8))
        XCTAssertTrue(cancel.exists)
        XCTAssertEqual(confirm.label, host == nil ? "撤回同意" : "撤回此地址的授权")
        XCTAssertEqual(cancel.label, "取消撤回")
        if let host { XCTAssertTrue(text(host).exists) }
        XCTAssertGreaterThanOrEqual(confirm.frame.height, 49.5)
        XCTAssertGreaterThanOrEqual(cancel.frame.height, 49.5)
        shot(host == nil ? "consent-confirm-global" : "consent-confirm-address")
        let choice = revoke ? confirm : cancel
        if !choice.isHittable { app.swipeUp() }
        choice.tap()
        waitGone(confirm)
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "withdrawal.result").firstMatch.waitForExistence(timeout: 5))
    }

    func testCancelAndReopen() {
        open("two")
        let withdraw = app.buttons["撤回 " + answer]
        reach(withdraw)
        withdraw.tap()
        XCTAssertTrue(app.buttons["withdrawal.cancel"].waitForExistence(timeout: 8))
        app.terminate()
        open()
        let resume = app.buttons["继续选择 " + answer]
        reach(resume)
        XCTAssertFalse(withdraw.exists)
        resume.tap()
        decide(answer, revoke: false)
        XCTAssertTrue(withdraw.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["撤回 " + polish].exists)
    }

    func testGlobalWithdrawal() {
        open("two")
        let withdraw = app.buttons["撤回同意"]
        reach(withdraw)
        withdraw.tap()
        decide(nil, revoke: false)
        XCTAssertTrue(withdraw.waitForExistence(timeout: 5))
        withdraw.tap()
        decide(nil)
        XCTAssertTrue(app.buttons["阅读并同意"].waitForExistence(timeout: 5))
        XCTAssertTrue(text("未同意 · 仅基础功能").exists)
        // 全局撤回不删除独立的地址许可。
        reach(app.buttons["撤回 " + polish])
        XCTAssertTrue(app.buttons["撤回 " + answer].exists)
    }

    func testWithdrawOneByOne() {
        open("two")
        let withdrawPolish = app.buttons["撤回 " + polish], withdrawAnswer = app.buttons["撤回 " + answer]
        reach(withdrawAnswer)
        // Only the last address has a date in data from older versions.
        XCTAssertTrue(text("用于润色").exists)
        XCTAssertTrue(text("用于问答 · 2026年12月20日同意").exists)
        XCTAssertLessThan(withdrawPolish.frame.minY, withdrawAnswer.frame.minY)
        XCTAssertGreaterThanOrEqual(withdrawPolish.frame.height, 43.5)
        XCTAssertGreaterThanOrEqual(withdrawPolish.frame.width, 43.5)
        shot("consent-two")
        // The address itself is not a button.
        text(polish).tap()
        XCTAssertTrue(withdrawPolish.exists)
        withdrawAnswer.tap()
        decide(answer)
        waitGone(withdrawAnswer)
        XCTAssertTrue(withdrawPolish.exists)
        XCTAssertFalse(app.alerts.firstMatch.exists)
        shot("consent-one-left")

        app.terminate()
        open()
        reach(withdrawPolish)
        XCTAssertFalse(withdrawAnswer.exists, "the withdrawn address is back")
        withdrawPolish.tap()
        decide(polish)
        XCTAssertTrue(text("没有已同意的地址").waitForExistence(timeout: 5))
        shot("consent-none")
    }

    func testWithdrawPolishKeepsAnswer() {
        open("two")
        let withdrawPolish = app.buttons["撤回 " + polish], withdrawAnswer = app.buttons["撤回 " + answer]
        reach(withdrawPolish)
        withdrawPolish.tap()
        decide(polish)
        waitGone(withdrawPolish)
        app.terminate()
        open()
        reach(withdrawAnswer)
        XCTAssertFalse(withdrawPolish.exists)
        XCTAssertTrue(text("用于问答 · 2026年12月20日同意").exists, "the date is gone")
    }

    func testOldAddress() {
        open("old")
        let old = app.buttons["撤回 old.example.org"], current = app.buttons["撤回 gateway.company-internal.example.com:8443"]
        reach(old)
        XCTAssertLessThan(current.frame.minY, old.frame.minY)
        XCTAssertTrue(text("用于润色和问答 · 2026年12月20日同意").exists)
        XCTAssertTrue(text("现在没在用").exists)
        shot("consent-old")
    }

    func testEnglishDark() {
        // XCUIDevice.appearance does not reach the App here, so the demo uses the App's own setting.
        open("dark", language: "en")
        reach(app.buttons["Withdraw " + answer])
        XCTAssertTrue(text("Used for Polish").exists)
        XCTAssertTrue(text("Used for Q&A · Dec 20, 2026").exists)
        XCTAssertLessThan(brightness(), 80, "the page is not dark")
        shot("consent-english-dark")
    }

    func testJapaneseLargeText() {
        open("old", language: "ja", ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"])
        let button = app.buttons["撤回 gateway.company-internal.example.com:8443"]
        reach(button)
        let detail = text("「整える」と「質問」で使用 · 2026年12月20日に許可")
        XCTAssertTrue(detail.exists)
        XCTAssertGreaterThanOrEqual(button.frame.minY, detail.frame.maxY - 1, "the button did not move below the address")
        shot("consent-japanese-large")
    }
}

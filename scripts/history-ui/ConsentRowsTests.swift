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

    // 原生 LabeledContent 在部分系统会把状态名与实际值合读为同一元素。
    private func policyStatus(_ value: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label == %@ OR label == %@", value, "状态、" + value)).firstMatch
    }

    private func reach(_ element: XCUIElement) {
        for _ in 0..<8 where !element.exists || !element.isHittable { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(element.isHittable, "not on the page")
    }

    private func waitGone(_ element: XCUIElement) {
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: element)
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 5), .completed, "the row stayed")
    }

    private let interfaces = "撤回全部 AI 接口授权"

    private func decide(policy: Bool = false, revoke: Bool = true) {
        let confirm = app.buttons["withdrawal.confirm"]
        let cancel = app.buttons["withdrawal.cancel"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 8))
        XCTAssertTrue(cancel.exists)
        XCTAssertEqual(confirm.label, policy ? "撤回同意" : interfaces)
        XCTAssertEqual(cancel.label, "取消撤回")
        if !policy { XCTAssertTrue(text("本机全部已授权地址（2 个）").exists) }
        // sheet 弹出动画期间整页有缩放，等待两个按钮达到设计高度后再记录触控区域。
        let fullSize = expectation(for: NSPredicate { _, _ in
            confirm.frame.height >= 49.5 && cancel.frame.height >= 49.5
        }, evaluatedWith: confirm)
        XCTAssertEqual(XCTWaiter.wait(for: [fullSize], timeout: 5), .completed)
        XCTAssertGreaterThanOrEqual(confirm.frame.height, 49.5)
        XCTAssertGreaterThanOrEqual(cancel.frame.height, 49.5)
        shot(policy ? "consent-confirm-global" : "consent-confirm-all")
        let choice = revoke ? confirm : cancel
        if !choice.isHittable { app.swipeUp() }
        choice.tap()
        waitGone(confirm)
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "withdrawal.result").firstMatch.waitForExistence(timeout: 5))
    }

    func testCancelAndReopen() {
        open("two")
        let withdraw = app.buttons[interfaces]
        reach(withdraw)
        withdraw.tap()
        XCTAssertTrue(app.buttons["withdrawal.cancel"].waitForExistence(timeout: 8))
        app.terminate()
        open()
        let resume = app.buttons["继续选择"]
        reach(resume)
        XCTAssertFalse(withdraw.exists)
        resume.tap()
        decide(revoke: false)
        XCTAssertTrue(withdraw.waitForExistence(timeout: 12))
        XCTAssertTrue(text(polish).exists && text(answer).exists)
        XCTAssertTrue(text("用于问答 · 2026年12月20日同意").exists)
    }

    func testGlobalWithdrawal() {
        open("two")
        let withdraw = app.buttons["撤回对隐私政策的同意"]
        reach(withdraw)
        withdraw.tap()
        decide(policy: true, revoke: false)
        XCTAssertTrue(withdraw.waitForExistence(timeout: 5))
        withdraw.tap()
        decide(policy: true)
        XCTAssertTrue(app.buttons["阅读并同意"].waitForExistence(timeout: 5))
        XCTAssertTrue(policyStatus("未同意 · 仅基础功能").exists)
        reach(text(polish))
        XCTAssertTrue(text(answer).exists)
    }

    func testWithdrawAllEndpoints() {
        open("two")
        let remove = app.buttons[interfaces]
        reach(remove)
        XCTAssertTrue(text("用于润色").exists)
        XCTAssertTrue(text("用于问答 · 2026年12月20日同意").exists)
        XCTAssertLessThan(text(polish).frame.minY, text(answer).frame.minY)
        XCTAssertGreaterThanOrEqual(remove.frame.height, 43.5)
        XCTAssertGreaterThanOrEqual(remove.frame.width, 43.5)
        XCTAssertFalse(app.buttons["撤回 " + polish].exists || app.buttons["撤回 " + answer].exists)
        shot("consent-two")
        text(polish).tap()
        XCTAssertFalse(app.buttons["withdrawal.confirm"].exists)
        remove.tap()
        decide()
        XCTAssertFalse(app.alerts.firstMatch.exists)
        XCTAssertTrue(policyStatus("已同意").exists)
        XCTAssertFalse(app.buttons["阅读并同意"].exists)
        XCTAssertTrue(text("没有已同意的地址").waitForExistence(timeout: 12))
        XCTAssertFalse(remove.exists)
        shot("consent-none")
        app.terminate()
        open()
        reach(text("没有已同意的地址"))
        XCTAssertFalse(text(answer).exists || text(polish).exists || remove.exists)
    }

    func testOldAddress() {
        open("old")
        let old = text("old.example.org"), current = text("gateway.company-internal.example.com:8443")
        reach(old)
        XCTAssertLessThan(current.frame.minY, old.frame.minY)
        XCTAssertTrue(text("用于润色和问答 · 2026年12月20日同意").exists)
        XCTAssertTrue(text("现在没在用").exists)
        shot("consent-old")
        let remove = app.buttons[interfaces]
        reach(remove)
        remove.tap()
        decide()
        app.terminate()
        open()
        reach(text("没有已同意的地址"))
        XCTAssertFalse(current.exists || old.exists)
    }

    func testEnglishDark() {
        // XCUIDevice.appearance does not reach the App here, so the demo uses the App's own setting.
        open("dark", language: "en")
        reach(app.buttons["Revoke All AI Endpoint Permissions"])
        XCTAssertTrue(text("Used for Polish").exists)
        XCTAssertTrue(text("Used for Q&A · Dec 20, 2026").exists)
        XCTAssertLessThan(brightness(), 80, "the page is not dark")
        shot("consent-english-dark")
    }

    func testJapaneseLargeText() {
        open("old", language: "ja", ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"])
        let button = app.buttons["すべての AI 送信先の許可を取り消す"]
        reach(button)
        let detail = text("「整える」と「質問」で使用 · 2026年12月20日に許可")
        XCTAssertTrue(detail.exists)
        XCTAssertGreaterThanOrEqual(button.frame.minY, detail.frame.maxY - 1, "the button did not move below the address")
        shot("consent-japanese-large")
    }
}

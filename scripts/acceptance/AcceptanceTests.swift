import XCTest

/// Uses the installed App and its keyboard the way a person would: taps keys in another App, then
/// looks in the App. An XCTest failure means the steps could not be carried out. What the product
/// did is recorded as a verdict, so that an old version can be expected to fail.
final class AcceptanceTests: XCTestCase {
    private static let environment = ProcessInfo.processInfo.environment
    private let app = XCUIApplication(bundleIdentifier: AcceptanceTests.environment["APP_BUNDLE"]!)
    private let host = XCUIApplication(bundleIdentifier: AcceptanceTests.environment["HOST_BUNDLE"]!)
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    private let group = URL(fileURLWithPath: AcceptanceTests.environment["GROUP_DIR"]!)

    override func setUp() { continueAfterFailure = false }

    // MARK: Evidence

    private func attach(_ name: String, _ text: String) {
        let item = XCTAttachment(string: text)
        item.name = name
        item.lifetime = .keepAlways
        add(item)
    }

    private func shot(_ name: String) {
        let item = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        item.name = "shot-" + name
        item.lifetime = .keepAlways
        add(item)
    }

    private func verdict(_ name: String, _ passed: Bool, _ detail: String) {
        attach("verdict-" + name, (passed ? "pass " : "fail ") + detail)
    }

    /// The labels on screen go to the log when a step cannot be carried out.
    override func record(_ issue: XCTIssue) {
        for (name, target) in [("host", host), ("app", app), ("system", springboard)] where target.state == .runningForeground {
            let lines = target.debugDescription.split(separator: "\n").filter { $0.contains("label: '") || $0.contains("identifier: '") }
            attach("tree-" + name, lines.map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: "\n"))
        }
        shot("stopped")
        super.record(issue)
    }

    // MARK: Keyboard

    /// Key caps are plain text. Suggestions are buttons, and one of them can be a single letter.
    private func key(_ label: String) -> XCUIElement {
        host.staticTexts.matching(NSPredicate(format: "label ==[c] %@", label)).firstMatch
    }

    private func labelled(_ text: String) -> XCUIElement {
        host.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// The keys are drawn under one touch layer, so tap where the letter is instead of asking the element.
    private func press(_ element: XCUIElement, _ name: String) {
        XCTAssertTrue(element.waitForExistence(timeout: 10), "no key \(name)")
        element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    private func type(_ word: String) {
        for letter in word { press(key(letter == " " ? "space" : String(letter)), String(letter)) }
    }

    /// Opens the test App with a text in the field and one ready to be copied.
    private func openHost(text: String = "", copy: String = "") {
        host.launchArguments = ["-text", text, "-copy", copy]
        host.launch()
    }

    private func focus(_ field: String) {
        host.textFields[field].tap()
        XCTAssertTrue(key("英").waitForExistence(timeout: 30), "the Enclave keyboard did not open")
    }

    private func useEnglish() {
        if !key("space").exists { press(key("英"), "中/英") }
        XCTAssertTrue(key("space").waitForExistence(timeout: 5), "still in Chinese")
    }

    private func closeKeyboard() {
        host.buttons["收起键盘"].tap()
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: key("英"))
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 10), .completed, "the keyboard stayed open")
    }

    /// The first request to an address asks for consent on the keyboard; the first read of a copied text asks for permission.
    private func waitForAnswer(_ answer: String) {
        let deadline = Date().addingTimeInterval(40)
        while Date() < deadline {
            if labelled(answer).exists { return }
            let agree = host.buttons.matching(NSPredicate(format: "label BEGINSWITH '同意'")).firstMatch
            if agree.exists { agree.tap() }
            let paste = springboard.buttons.matching(NSPredicate(format: "label IN {'允许粘贴', 'Allow Paste'}")).firstMatch
            if paste.exists { paste.tap() }
        }
        XCTFail("no answer \(answer)")
    }

    private func ask(_ question: String, answer: String, copy: String = "") {
        openHost(text: question, copy: copy)
        focus("normal")
        press(host.buttons["问答"], "问答")
        waitForAnswer(answer)
    }

    // MARK: History

    private struct Entry: Decodable {
        struct Version: Decodable { var text: String }
        var original: String
        var versions: [Version]
        var summary: String { "「\(original)」→ " + versions.map { "「\($0.text)」" }.joined(separator: "、") }
    }

    /// The records in the file the App and the keyboard share, newest first.
    private func records() -> [Entry] {
        guard let data = try? Data(contentsOf: group.appendingPathComponent("History/ai-history.json")) else { return [] }
        return (try? JSONDecoder().decode([Entry].self, from: data)) ?? []
    }

    private func openHistory(expecting answer: String, shot name: String) {
        app.launchArguments = ["-appTab", "history"]
        app.launch()
        _ = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", answer)).firstMatch.waitForExistence(timeout: 20)
        shot(name)
    }

    /// Rows that show the text, top one first.
    private func rows(_ texts: [String]) -> [String] {
        app.buttons.allElementsBoundByIndex.filter { row in texts.contains { row.label.contains($0) } }
            .sorted { $0.frame.minY < $1.frame.minY }.map(\.label)
    }

    // MARK: Steps

    func test0_FirstLaunch() {
        app.launch()
        let agree = app.buttons["同意"]
        XCTAssertTrue(agree.waitForExistence(timeout: 60), "no privacy page")
        shot("0-privacy")
        agree.tap()
        XCTAssertFalse(agree.waitForExistence(timeout: 3))
        shot("0-app")
        openHost()
        focus("normal")
        shot("0-keyboard")
        attach("tree-keyboard", host.debugDescription)
    }

    /// 1. Ask, clear the field, copy a new message, Help Reply: the new record stands alone on top.
    func test1_ReplyAfterClearingField() {
        let question = "北京到上海坐高铁要多久", answer = "大约四个半小时", message = "周末一起去爬山吗", reply = "好呀，周六上午可以"
        ask(question, answer: answer, copy: message)
        shot("1a-answer")
        host.textFields["normal"].buttons.firstMatch.tap()
        XCTAssertEqual(host.textFields["normal"].value as? String, "普通输入框", "the field is not empty")
        host.buttons["复制对方发来的话"].tap()
        let help = labelled("帮回刚复制的那句话")
        press(help, "帮回")
        waitForAnswer(reply)
        shot("1b-reply")
        closeKeyboard()
        openHistory(expecting: reply, shot: "1c-history")
        let shown = rows([question, message]), saved = records()
        let alone = saved.first.map { $0.original.contains(message) && $0.versions.count == 1 } ?? false
        let kept = saved.contains { $0.original.contains(question) && $0.versions.count == 1 }
        verdict("1-reply-alone", alone && kept && shown.count == 2 && shown[0].contains(message),
                "列表：\(shown)；文件：\(saved.map(\.summary))")
    }

    /// Types an unknown word twice, closes the keyboard, and starts it again in the plain field.
    private func teach(_ word: String, in field: String) {
        openHost()
        focus(field)
        useEnglish()
        type(word + " " + word + " ")
        shot("2-typed-\(word)")
        attach("typed-\(word)", "\(host.textFields[field].value ?? "")")
        closeKeyboard()
    }

    private func suggests(_ word: String) -> Bool {
        openHost()
        focus("normal")
        useEnglish()
        type(String(word.dropLast(2)))
        let found = host.buttons.matching(NSPredicate(format: "label ==[c] %@", word)).firstMatch.waitForExistence(timeout: 4)
        shot("2-suggest-\(word)")
        closeKeyboard()
        return found
    }

    private func setSuggestions(_ on: Bool) {
        app.launchArguments = ["-appPage", "keyboard"]
        app.launch()
        let toggle = app.switches.matching(NSPredicate(format: "label CONTAINS '单词补全和联想'")).firstMatch
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 20))
        for _ in 0..<12 where !toggle.isHittable { app.swipeUp() }
        XCTAssertTrue(toggle.exists, "no suggestion switch")
        if (toggle.value as? String == "1") != on { toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap() }
        XCTAssertEqual(toggle.value as? String, on ? "1" : "0")
        shot("2-switch-\(on ? "on" : "off")")
    }

    /// 2. Unknown words typed in an email field, or with suggestions off, never come back as a suggestion.
    func test2_WordsAreNotLearned() {
        // Without this the other two could pass because suggestions do not work here at all.
        teach("wuzzelby", in: "normal")
        XCTAssertTrue(suggests("wuzzelby"), "a word from the plain field is not suggested either")
        teach("zorvaneq", in: "email")
        let email = suggests("zorvaneq")
        verdict("2a-email", !email, email ? "普通输入框里出现了邮箱框打过的词" : "没有出现")
        setSuggestions(false)
        teach("quimblax", in: "normal")
        setSuggestions(true)
        let off = suggests("quimblax")
        verdict("2b-suggestions-off", !off, off ? "重新打开联想后出现了关闭时打的词" : "没有出现")
    }

    /// 3. Leaves as soon as the answer shows. The answer is in the history once.
    func test3_CloseRightAfterAnswer() {
        ask("水在多少度会沸腾", answer: "标准大气压下是一百摄氏度")
        let seen = Date()
        host.buttons["收起键盘"].tap()
        checkOnce("标准大气压下是一百摄氏度", "3a-close", after: seen)
    }

    func test4_LeaveRightAfterAnswer() {
        ask("一年有几个节气", answer: "一共有二十四个节气")
        let seen = Date()
        XCUIDevice.shared.press(.home)
        checkOnce("一共有二十四个节气", "3b-home", after: seen)
    }

    private func checkOnce(_ answer: String, _ name: String, after seen: Date) {
        let delay = String(format: "%.1f", Date().timeIntervalSince(seen))
        openHistory(expecting: answer, shot: name + "-history")
        let shown = rows([answer]), saved = records().filter { $0.versions.contains { $0.text.contains(answer) } }
        verdict(name, shown.count == 1 && saved.count == 1 && saved[0].versions.count == 1,
                "看到结果后 \(delay) 秒内离开；列表：\(shown)；文件：\(saved.map(\.summary))")
    }
}

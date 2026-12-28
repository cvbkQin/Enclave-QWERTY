import XCTest

/// Someone who agreed to the last privacy policy updates the App. Until they agree again, neither dictionary line is
/// asked for anything, and typing Pinyin works.
final class UpgradeTests: XCTestCase {
    private static let environment = ProcessInfo.processInfo.environment
    private let app = XCUIApplication(bundleIdentifier: UpgradeTests.environment["APP_BUNDLE"]!)
    private let host = XCUIApplication(bundleIdentifier: UpgradeTests.environment["HOST_BUNDLE"]!)
    private let local = ["-extDictBase", "http://localhost:8765/", "-extDictGitHubBase", "http://localhost:8766/", "-storefront", "USA"]

    override func setUp() { continueAfterFailure = false }

    private func shot(_ name: String) {
        let item = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        item.name = "shot-" + name
        item.lifetime = .keepAlways
        add(item)
    }

    override func record(_ issue: XCTIssue) {
        for (name, target) in [("host", host), ("app", app)] where target.state == .runningForeground {
            let item = XCTAttachment(string: target.debugDescription)
            item.name = "tree-" + name
            item.lifetime = .keepAlways
            add(item)
        }
        shot("stopped")
        super.record(issue)
    }

    private var requests: [String] {
        var text: String?
        let done = expectation(description: "log")
        URLSession.shared.dataTask(with: URL(string: "http://127.0.0.1:8770/log")!) { data, _, _ in
            text = data.map { String(decoding: $0, as: UTF8.self) }
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 15)
        XCTAssertNotNil(text)
        return (text ?? "").split(separator: "\n").map(String.init)
    }

    private func key(_ label: String) -> XCUIElement {
        host.staticTexts.matching(NSPredicate(format: "label ==[c] %@", label)).firstMatch
    }

    private func press(_ element: XCUIElement, _ name: String) {
        XCTAssertTrue(element.waitForExistence(timeout: 10), "no key \(name)")
        element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    private func openKeyboard() {
        host.textFields["normal"].tap()
        for _ in 0..<4 {
            if key("英").waitForExistence(timeout: 8) { return }
            let globe = host.buttons.matching(NSPredicate(format: "label IN {'下一个键盘', 'Next keyboard'}")).firstMatch
            if globe.exists { globe.tap() }
        }
        XCTFail("the Enclave keyboard did not open")
    }

    private func openApp(_ language: String) {
        app.launchArguments = local + ["-AppleLanguages", "(\(language))"]
        app.launch()
    }

    func test1_Upgrade() {
        // The page is there in every language.
        for (language, agree) in [("en", "Agree"), ("ja", "同意する"), ("zh-Hans", "同意")] {
            openApp(language)
            XCTAssertTrue(app.buttons[agree].waitForExistence(timeout: 60), "no privacy page")
            XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'GitHub'")).firstMatch.exists, "nothing about GitHub")
            shot("update-\(language)")
        }
        // Also long enough for the dictionaries that come with the App to be put in place.
        Thread.sleep(forTimeInterval: 90)
        XCTAssertEqual(requests, [])

        host.launchArguments = ["-text", ""]
        host.launch()
        openKeyboard()
        var typed = ""
        for _ in 0..<6 where typed != "你好" {
            for letter in "nihao" { press(key(String(letter)), String(letter)) }
            Thread.sleep(forTimeInterval: 1)
            shot("typing")
            // The space bar has no caption of its own in Chinese: it is in the middle of the bottom row.
            let row = key("英").frame.midY, width = host.frame.width
            host.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: width / 2, dy: row)).tap()
            Thread.sleep(forTimeInterval: 1)
            typed = host.textFields["normal"].value as? String ?? ""
            if typed == "你好" { break }
            print("typed", typed)
            host.textFields["normal"].buttons.firstMatch.tap()
            Thread.sleep(forTimeInterval: 15)
        }
        shot("typed")
        XCTAssertEqual(typed, "你好")
        XCTAssertEqual(requests, [])

        app.activate()
        let agree = app.buttons["同意"]
        XCTAssertTrue(agree.waitForExistence(timeout: 20), "the privacy page went away")
        agree.tap()
        let end = Date() + 30
        while requests.isEmpty, Date() < end { Thread.sleep(forTimeInterval: 1) }
        XCTAssertEqual(requests.first, "github catalog")
    }
}

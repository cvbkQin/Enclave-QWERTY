import XCTest

/// Someone who agreed to the last privacy policy updates the App. Until they agree again, neither dictionary line is
/// asked for anything, and typing Pinyin works.
final class UpgradeTests: XCTestCase {
    private static let environment = ProcessInfo.processInfo.environment
    private let app = XCUIApplication(bundleIdentifier: UpgradeTests.environment["APP_BUNDLE"]!)
    private let host = XCUIApplication(bundleIdentifier: UpgradeTests.environment["HOST_BUNDLE"]!)
    private let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences")
    private let local = ["-extDictBase", "http://localhost:8765/", "-extDictGitHubBase", "http://localhost:8766/", "-storefront", "USA"]

    override func setUp() { continueAfterFailure = false }

    private func shot(_ name: String) {
        let item = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        item.name = "shot-" + name
        item.lifetime = .keepAlways
        add(item)
    }

    override func record(_ issue: XCTIssue) {
        for (name, target) in [("host", host), ("app", app), ("settings", settings)] where target.state == .runningForeground {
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

    /// A row in Settings, by the start of its name. Each page is let in fully before the next tap.
    private func openSetting(_ name: String) {
        Thread.sleep(forTimeInterval: 2)
        let kinds = [XCUIElement.ElementType.button, .cell].map { settings.descendants(matching: $0) }
        let rows = kinds.map { $0.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch }
            + [settings.cells.containing(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch]
        for _ in 0..<6 {
            if let row = rows.first(where: { $0.exists && $0.isHittable }) {
                row.tap()
                return
            }
            settings.swipeUp()
        }
        XCTFail("no \(name) in Settings")
    }

    /// The keyboard reads the dictionaries the App has put in place only with full access.
    private func allowFullAccess() {
        settings.launch()
        for name in ["通用", "键盘", "键盘", "飞地"] { openSetting(name) }
        let access = settings.switches.matching(NSPredicate(format: "label CONTAINS '允许完全访问'")).firstMatch
        XCTAssertTrue(access.waitForExistence(timeout: 10), "no full access switch")
        if access.value as? String != "1" {
            access.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            let allow = settings.alerts.buttons["允许"]
            if allow.waitForExistence(timeout: 5) { allow.tap() }
        }
        XCTAssertEqual(access.value as? String, "1", "full access stayed off")
        settings.terminate()
    }

    func test1_Upgrade() {
        // The page is there in every language.
        for (language, agree) in [("en", "Agree"), ("ja", "同意する"), ("zh-Hans", "同意")] {
            openApp(language)
            XCTAssertTrue(app.buttons[agree].waitForExistence(timeout: 60), "no privacy page")
            XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'GitHub'")).firstMatch.exists, "nothing about GitHub")
            shot("update-\(language)")
        }
        allowFullAccess()
        app.activate()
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
            // The dictionaries may still be on their way, and that goes on only while the App is in front.
            app.activate()
            Thread.sleep(forTimeInterval: 40)
            host.activate()
            openKeyboard()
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

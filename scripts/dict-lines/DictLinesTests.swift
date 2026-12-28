import XCTest

/// Downloads a made-up dictionary from two local servers while one or both of them misbehave (lines.py).
final class DictLinesTests: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: ProcessInfo.processInfo.environment["APP_BUNDLE"]!)

    override func setUp() {
        continueAfterFailure = false
        control("reset", timeout: 200)
    }

    override func tearDown() {
        print("LOG", name, requests)
        app.terminate()
    }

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

    // MARK: the two servers

    @discardableResult
    private func control(_ path: String, timeout: TimeInterval = 60) -> String {
        var text: String?
        let done = expectation(description: path)
        var request = URLRequest(url: URL(string: "http://127.0.0.1:8770/" + path)!)
        request.timeoutInterval = timeout
        URLSession.shared.dataTask(with: request) { data, _, _ in
            text = data.map { String(decoding: $0, as: UTF8.self) }
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: timeout + 5)
        XCTAssertNotNil(text, "no answer: \(path)")
        return text ?? ""
    }

    private func set(_ line: String, _ values: String) { control("set?line=\(line)&\(values)") }
    private var requests: [String] { control("log").split(separator: "\n").map(String.init) }
    private var files: [String] { requests.filter { $0.hasSuffix("file") } }
    private var installed: String { control("installed") }

    private func waitUntil(_ timeout: TimeInterval, _ what: String, _ check: () -> Bool) {
        let end = Date() + timeout
        while !check() {
            guard Date() < end else { return XCTFail("still waiting: \(what); \(requests)") }
            Thread.sleep(forTimeInterval: 0.5)
        }
    }

    // MARK: the App

    private func open(_ page: String, mainland: Bool, privacy: String = "agree", _ more: [String] = []) {
        app.launchArguments = ["-privacy", privacy, "-setupGuide", "seen", "-tour", "seen", "-appPage", page,
                               "-storefront", mainland ? "CHN" : "USA", "-AppleLanguages", "(zh-Hans)",
                               "-extDictBase", "http://localhost:8765/", "-extDictGitHubBase", "http://localhost:8766/"] + more
        app.launch()
    }

    /// A swipe over the whole App can start on the tab bar and end on another tab.
    private func scroll() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35)))
    }

    private func tapDownload() {
        let button = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "下载（")).firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 30), "no download button")
        for _ in 0..<4 where !button.isHittable { scroll() }
        // The check at launch is over: only what follows is counted.
        Thread.sleep(forTimeInterval: 2)
        control("clear")
        button.tap()
    }

    private func checkNow() {
        let row = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "检查更新")).firstMatch
        for _ in 0..<6 where !row.exists || row.frame.maxY > app.frame.height * 0.85 { scroll() }
        XCTAssertTrue(row.exists, "no check button")
        control("clear")
        let button = app.buttons["检查更新"]
        if button.exists { button.tap() } else { row.coordinate(withNormalizedOffset: CGVector(dx: 0.88, dy: 0.5)).tap() }
    }

    private func errorShown(_ start: String) -> Bool {
        app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch.exists
    }

    // MARK: which line comes first

    func testMainlandUsesOurServerOnly() {
        open("ext:alpha", mainland: true)
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["cn file"])
    }

    func testElsewhereUsesGitHubOnly() {
        open("ext:alpha", mainland: false)
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["github file"])
    }

    func testNothingIsAskedWithoutConsent() {
        open("ext-hot", mainland: true, privacy: "basic")
        Thread.sleep(forTimeInterval: 12)
        XCTAssertEqual(requests, [])
        open("ext-hot", mainland: false, privacy: "basic")
        Thread.sleep(forTimeInterval: 12)
        XCTAssertEqual(requests, [])
    }

    private func turnAutoUpdateOff() {
        let toggle = app.switches.matching(NSPredicate(format: "label CONTAINS %@", "自动更新词库")).firstMatch
        XCTAssertTrue(app.navigationBars["热门词库"].waitForExistence(timeout: 30))
        _ = toggle.waitForExistence(timeout: 5)
        // A row under the tab bar counts as hittable, and the tap goes to the tab.
        for _ in 0..<6 where !toggle.exists || toggle.frame.maxY > app.frame.height * 0.85 { scroll() }
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        waitUntil(5, "auto update off") { toggle.value as? String == "0" }
    }

    /// The list on the phone is from our server, as after an upgrade, and nothing has refreshed it since.
    func testUpgradeAbroadAsksGitHubFirst() {
        open("ext-hot", mainland: true)
        waitUntil(30, "the list") { requests.contains("cn catalog") }
        turnAutoUpdateOff()
        open("ext:alpha", mainland: false)
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["github catalog", "github file"])
    }

    /// The sentence model from the mainland source reads our server's list, and dictionaries stay with GitHub.
    func testSentenceModelLeavesDictionariesAlone() {
        open("ext-hot", mainland: false)
        waitUntil(30, "the list") { requests.contains("github catalog") }
        turnAutoUpdateOff()
        set("cn", newer)
        open("pinyin", mainland: false, ["-grammar.line", "cn"])
        let start = app.buttons["下载"].firstMatch
        for _ in 0..<8 where !start.exists || start.frame.maxY > app.frame.height * 0.85 { scroll() }
        waitUntil(180, "the model can be downloaded") { start.isEnabled }
        control("clear")
        start.tap()
        waitUntil(20, "the model") { requests.contains("cn model") }
        XCTAssertEqual(requests, ["cn catalog", "cn model"])
        open("ext:alpha", mainland: false, ["-grammar.line", "cn"])
        tapDownload()
        waitUntil(20, "installed") { installed != "none" }
        XCTAssertEqual(installed, "2026-10-31")
        XCTAssertEqual(requests.filter { $0.hasPrefix("github") || $0.hasSuffix("file") }, ["github file"])
    }

    // MARK: switching

    func testListHangs() {
        set("cn", "catalog=hang")
        open("ext:alpha", mainland: true)
        let button = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "下载（")).firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 30), "the list did not come from the other line")
        XCTAssertEqual(requests.first, "cn catalog")
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["github file"])
    }

    func testDownloadStopsHalfway() {
        set("cn", "file=half")
        open("ext:alpha", mainland: true)
        tapDownload()
        waitUntil(40, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["cn file", "github catalog", "github file"])
        // The line that worked is asked first from now on.
        open("ext-hot", mainland: true)
        checkNow()
        waitUntil(20, "checked") { !requests.isEmpty }
        Thread.sleep(forTimeInterval: 3)
        XCTAssertFalse(requests.contains { $0.hasPrefix("cn") }, "\(requests)")
    }

    func testDamagedFile() {
        set("cn", "file=damaged")
        open("ext:alpha", mainland: true)
        tapDownload()
        waitUntil(30, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["cn file", "github catalog", "github file"])
    }

    func testRateLimitedByGitHub() {
        set("github", "file=429")
        open("ext:alpha", mainland: false)
        tapDownload()
        waitUntil(30, "installed") { installed == "2026-10-31" }
        XCTAssertEqual(requests, ["github file", "cn catalog", "cn file"])
    }

    func testBothFailOnceEach() {
        set("cn", "file=500")
        set("github", "file=damaged")
        open("ext:alpha", mainland: true)
        tapDownload()
        waitUntil(40, "the error") { errorShown("下载失败（HTTP 500）") }
        shot("end-bothFail")
        Thread.sleep(forTimeInterval: 12)
        XCTAssertEqual(requests, ["cn file", "github catalog", "github file"])
        XCTAssertEqual(installed, "none")
    }

    func testCancelWhileItHangs() {
        set("cn", "file=half")
        open("ext:alpha", mainland: true)
        tapDownload()
        let cancel = app.buttons["取消下载"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))
        cancel.tap()
        Thread.sleep(forTimeInterval: 14)
        XCTAssertEqual(requests, ["cn file"])
        XCTAssertEqual(installed, "none")
    }

    // MARK: updates

    private let newer = "version=2026-12-28&updated=2026-12-28T10:00:00%2B08:00"

    func testOlderLineDoesNotTakeTheDictionaryBack() {
        set("github", newer)
        open("ext:alpha", mainland: false)
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-12-28" }
        // GitHub is gone and our server has not caught up.
        set("github", "catalog=500&file=500")
        open("ext-hot", mainland: false)
        checkNow()
        waitUntil(20, "checked") { requests.contains("cn catalog") }
        Thread.sleep(forTimeInterval: 5)
        XCTAssertEqual(files, [])
        XCTAssertEqual(installed, "2026-12-28")
        XCTAssertFalse(errorShown("没连上服务器"))
    }

    func testUpdateComesFromTheOtherLine() {
        open("ext:alpha", mainland: true)
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-10-31" }
        app.terminate()
        set("cn", newer + "&file=half")
        set("github", newer)
        open("ext-hot", mainland: true)
        checkNow()
        waitUntil(40, "updated") { installed == "2026-12-28" }
        XCTAssertEqual(files, ["cn file", "github file"])
        XCTAssertFalse(errorShown("没连上服务器"))
    }

    func testOffline() {
        open("ext:alpha", mainland: true)
        tapDownload()
        waitUntil(20, "installed") { installed == "2026-10-31" }
        app.terminate()
        for line in ["cn", "github"] { set(line, "catalog=hang&file=hang") }
        control("clear")
        open("ext-hot", mainland: true)
        // Opening the page asks each of them once and gives up.
        waitUntil(40, "the page") { requests.count == 2 }
        Thread.sleep(forTimeInterval: 14)
        XCTAssertEqual(requests, ["cn catalog", "github catalog"])
        checkNow()
        waitUntil(40, "the failure") { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "没连上服务器")).firstMatch.exists }
        shot("end-offline")
        let asked = requests
        Thread.sleep(forTimeInterval: 10)
        XCTAssertEqual(requests, asked)
        XCTAssertEqual(asked, ["cn catalog", "github catalog"])
        XCTAssertEqual(files, [])
        XCTAssertEqual(installed, "2026-10-31")
    }
}

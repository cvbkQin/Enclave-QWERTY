import XCTest

/// 对齐清单第 99 条：热门词库自动更新的时间判断、按 sha256 判断更新、版本比大小、内置词库用哪一份、整句模型线路。
final class DictUpdatePolicyTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let day: TimeInterval = 86400

    func testDueEverySevenDays() {
        XCTAssertTrue(DictUpdatePolicy.isDue(now: now, lastCheck: nil, lastFailure: nil, enabled: true, agreed: true))
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: now - 6 * day, lastFailure: nil, enabled: true, agreed: true))
        XCTAssertTrue(DictUpdatePolicy.isDue(now: now, lastCheck: now - 7 * day, lastFailure: nil, enabled: true, agreed: true))
        // 关掉自动更新：不查。
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: nil, lastFailure: nil, enabled: false, agreed: true))
    }

    /// bug #56：同意隐私政策以前（第一次打开、仅使用基础功能、撤回同意）不自动查，到期了、从没查过也不查。
    func testNoAutoCheckBeforePrivacyConsent() {
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: nil, lastFailure: nil, enabled: true, agreed: false))
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: now - 30 * day, lastFailure: nil, enabled: true, agreed: false))
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: now - 8 * day, lastFailure: now - 2 * day, enabled: true, agreed: false))
        // 同意以后照 7 天的规矩。
        XCTAssertTrue(DictUpdatePolicy.isDue(now: now, lastCheck: nil, lastFailure: nil, enabled: true, agreed: true))
    }

    /// 复审 AM1：「自动更新词库」关着时打开热门词库页不拉清单；没同意隐私政策时也不拉。
    func testCatalogFetchOnOpenNeedsAutoUpdateAndConsent() {
        XCTAssertTrue(DictUpdatePolicy.fetchesCatalogOnOpen(agreed: true, autoUpdate: true))
        XCTAssertFalse(DictUpdatePolicy.fetchesCatalogOnOpen(agreed: true, autoUpdate: false))
        XCTAssertFalse(DictUpdatePolicy.fetchesCatalogOnOpen(agreed: false, autoUpdate: true))
        XCTAssertFalse(DictUpdatePolicy.fetchesCatalogOnOpen(agreed: false, autoUpdate: false))
    }

    func testFailureRetriesAfterOneDay() {
        // 到期了但刚失败过：1 天内不再试，过了 1 天再试（不等 7 天）。
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: now - 8 * day, lastFailure: now - 3600, enabled: true, agreed: true))
        XCTAssertTrue(DictUpdatePolicy.isDue(now: now, lastCheck: now - 8 * day, lastFailure: now - day, enabled: true, agreed: true))
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: nil, lastFailure: now - 3600, enabled: true, agreed: true))
        // 失败以后又成功过：失败那次不算了，照 7 天。
        XCTAssertFalse(DictUpdatePolicy.isDue(now: now, lastCheck: now - 3600, lastFailure: now - 2 * 3600, enabled: true, agreed: true))
    }

    func testNewerBySHAThenVersion() {
        // 两边都有 sha256：只看变没变，日期一样也算更新；日期新了但内容没变不算。
        XCTAssertTrue(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-10-31", localSHA: "def", localVersion: "2026-10-31"))
        XCTAssertFalse(DictUpdatePolicy.isNewer(remoteSHA: "ABC", remoteVersion: "2026-11-26", localSHA: "abc", localVersion: "2026-10-31"))
        // 老记录没有 sha256：按版本比。
        XCTAssertTrue(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-11-26", localSHA: nil, localVersion: "2026-10-31"))
        XCTAssertFalse(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-10-31", localSHA: nil, localVersion: "2026-10-31"))
    }

    func testSameDaySecondVersionIsNewer() {
        XCTAssertEqual(DictUpdatePolicy.compare("2026-11-26.2", "2026-11-26"), .orderedDescending)
        XCTAssertEqual(DictUpdatePolicy.compare("2026-11-26.10", "2026-11-26.2"), .orderedDescending)
        XCTAssertEqual(DictUpdatePolicy.compare("2026-11-27", "2026-11-26.3"), .orderedDescending)
        XCTAssertEqual(DictUpdatePolicy.compare("2026-11-26", "2026-11-26.1"), .orderedSame)
    }

    func testBuiltinUsesServerCopyOnlyWhenNewer() {
        XCTAssertTrue(DictUpdatePolicy.usesServerCopy(serverVersion: "2026-11-26", bundledVersion: "2026-10-31"))
        // App 升级后自带的更新了：回到自带的。
        XCTAssertFalse(DictUpdatePolicy.usesServerCopy(serverVersion: "2026-11-26", bundledVersion: "2026-12-05"))
        XCTAssertFalse(DictUpdatePolicy.usesServerCopy(serverVersion: "2026-11-26", bundledVersion: "2026-11-26"))
        XCTAssertFalse(DictUpdatePolicy.usesServerCopy(serverVersion: nil, bundledVersion: "2026-10-31"))
    }

    func testNewDictsAreMarkedOnlyAfterFirstVisit() {
        XCTAssertEqual(DictUpdatePolicy.newIDs(catalog: ["baike", "medical"], seen: nil), [])
        XCTAssertEqual(DictUpdatePolicy.newIDs(catalog: ["baike", "medical", "anime"], seen: ["baike", "medical"]), ["anime"])
    }

    func testGrammarLines() {
        XCTAssertEqual(GrammarLine.defaultLine(mainland: true), .cn)
        XCTAssertEqual(GrammarLine.defaultLine(mainland: false), .global)
        XCTAssertEqual(GrammarLine.allCases.first, .global)
        XCTAssertEqual(GrammarLine.cn.other, .global)
        XCTAssertTrue(GrammarLine.cn.verifiesSHA)
        XCTAssertFalse(GrammarLine.global.verifiesSHA)
        XCTAssertEqual(GrammarLine.cn.defaultURL.host, "enclavekb.cn")
        XCTAssertEqual(GrammarLine.global.defaultURL.host, "github.com")
    }

    /// PR #152 复核第 12 条：整句模型下完校验用开始下载时清单里的 sha256 和版本，下到一半清单换了新版也不误判。
    /// PR #153 复核 A：和现在清单的对上也收下（暂停期间服务器换了模型、续传时给了整个新文件），记现在的版本。
    func testGrammarChecksAgainstTheCatalogFromWhenItStarted() {
        let started = GrammarProgress(received: 0, expected: 400, line: .cn, sha256: "aaa", version: "2026-11-01")
        // 下载回调更新进度：开始时记下的照旧带着。
        let later = started.updated(received: 200, expected: 400, line: .cn)
        XCTAssertEqual(later.received, 200)
        XCTAssertEqual(later.sha256, "aaa")
        XCTAssertEqual(later.version, "2026-11-01")
        XCTAssertTrue(later.needsFileSHA(currentSHA: "bbb"))
        // 下完时清单已经换成新版，文件是开始时那份：收下，记开始时的版本。
        XCTAssertEqual(later.verdict(fileSHA: "AAA", currentSHA: "bbb", currentVersion: "2026-12-01"),
                       GrammarProgress.Verdict(ok: true, version: "2026-11-01"))
        // 文件是现在清单那份：也收下，记现在的版本。
        XCTAssertEqual(later.verdict(fileSHA: "bbb", currentSHA: "bbb", currentVersion: "2026-12-01"),
                       GrammarProgress.Verdict(ok: true, version: "2026-12-01"))
        // 两份都对不上、算不出来：不收。
        XCTAssertFalse(later.verdict(fileSHA: "ccc", currentSHA: "bbb", currentVersion: "2026-12-01").ok)
        XCTAssertFalse(later.verdict(fileSHA: nil, currentSHA: "bbb", currentVersion: "2026-12-01").ok)
        // 非中国大陆线路不校验 sha256，记开始时的版本。
        let global = GrammarProgress(received: 0, expected: 400, line: .global, sha256: "aaa", version: "v1")
        XCTAssertFalse(global.needsFileSHA(currentSHA: "bbb"))
        XCTAssertEqual(global.verdict(fileSHA: nil, currentSHA: "bbb", currentVersion: "v2"), GrammarProgress.Verdict(ok: true, version: "v1"))
    }

    /// 0.97 存的进度没有 sha256、版本：照样读得出来；续传时补记那时的清单（成对记，PR #153 复核小问题 4）；
    /// 一直没记上的，下完退回用那时的清单（和以前一样）。
    func testOldSavedGrammarProgressStillLoads() throws {
        let old = Data(#"{"received":1000,"expected":4000,"line":"cn"}"#.utf8)
        let progress = try JSONDecoder().decode(GrammarProgress.self, from: old)
        XCTAssertEqual(progress.received, 1000)
        XCTAssertEqual(progress.line, .cn)
        XCTAssertFalse(progress.recorded)
        XCTAssertEqual(progress.percent, 25)
        XCTAssertEqual(progress.verdict(fileSHA: "bbb", currentSHA: "bbb", currentVersion: "v2"), GrammarProgress.Verdict(ok: true, version: "v2"))
        XCTAssertFalse(progress.verdict(fileSHA: "aaa", currentSHA: "bbb", currentVersion: "v2").ok)
        // 清单里什么都没有：不校验（和以前一样）。
        XCTAssertFalse(progress.needsFileSHA(currentSHA: nil))
        XCTAssertTrue(progress.verdict(fileSHA: nil, currentSHA: nil, currentVersion: nil).ok)
        // 续传时补记；已经记过的不改。
        let resumed = progress.recordingIfMissing(sha256: "bbb", version: "v2")
        XCTAssertEqual(resumed.sha256, "bbb")
        XCTAssertEqual(resumed.version, "v2")
        XCTAssertEqual(resumed.recordingIfMissing(sha256: "ccc", version: "v3"), resumed)
        // 存了再读回来，记下的两项不丢。
        let saved = GrammarProgress(received: 5, expected: 10, line: .cn, sha256: "aaa", version: "v1")
        XCTAssertEqual(try JSONDecoder().decode(GrammarProgress.self, from: JSONEncoder().encode(saved)), saved)
    }

    // MARK: 整句模型续传数据（0.98_1 之后小问题 f）

    private func settle(_ hasData: Bool, started: Bool, error: Error) -> GrammarResume.Settle {
        GrammarResume.settle(hasData: hasData, started: started, keepUnstarted: GrammarResume.keepsUnstarted(after: error))
    }

    /// 收到过回应 / 没有 × 交回数据 / 没交回 × 断网 / 取消 / 别的错。
    func testResumeDataRules() {
        let offline = URLError(.notConnectedToInternet), cancelled = URLError(.cancelled)
        let other = URLError(.cannotDecodeContentData), file = CocoaError(.fileReadNoSuchFile)
        let errors: [Error] = [offline, cancelled, other, file]
        // 交回了数据：不管别的，存它。
        for error in errors {
            XCTAssertEqual(settle(true, started: true, error: error), .store)
            XCTAssertEqual(settle(true, started: false, error: error), .store)
        }
        // 没交回、收到过回应：旧数据已经被这个任务用掉，清掉。
        for error in errors {
            XCTAssertEqual(settle(false, started: true, error: error), .clear)
        }
        // 没交回、还没回应：断网、取消的留着旧数据接着续；别的错（包括不是 URLError 的）清掉，下次从头下。
        XCTAssertEqual(settle(false, started: false, error: offline), .keep)
        XCTAssertEqual(settle(false, started: false, error: cancelled), .keep)
        XCTAssertEqual(settle(false, started: false, error: other), .clear)
        XCTAssertEqual(settle(false, started: false, error: file), .clear)
        // 我们自己暂停：一律当成「还没回应就留着」。
        XCTAssertEqual(GrammarResume.settle(hasData: false, started: false, keepUnstarted: true), .keep)
        XCTAssertEqual(GrammarResume.settle(hasData: false, started: true, keepUnstarted: true), .clear)
    }

    /// 断网类：-997、证书类、临时拿不到也算；解码、文件类、不是 URLError 的不算（#159 收尾 2）。
    func testNetworkErrors() {
        let codes: [URLError.Code] = [.notConnectedToInternet, .networkConnectionLost, .timedOut, .backgroundSessionWasDisconnected,
                                      .secureConnectionFailed, .serverCertificateUntrusted, .cannotLoadFromNetwork, .resourceUnavailable]
        for code in codes {
            XCTAssertTrue(GrammarResume.isNetworkError(URLError(code)), "\(code)")
        }
        XCTAssertFalse(GrammarResume.isNetworkError(URLError(.cancelled)))
        XCTAssertFalse(GrammarResume.isNetworkError(URLError(.cannotDecodeContentData)))
        XCTAssertFalse(GrammarResume.isNetworkError(CocoaError(.fileReadNoSuchFile)))
        // 系统交回来的是 NSError（NSURLErrorDomain）：一样认得出。
        XCTAssertTrue(GrammarResume.isNetworkError(NSError(domain: NSURLErrorDomain, code: NSURLErrorTimedOut)))
    }

    /// 自动重试：URLError 试满 3 次为止；不是 URLError 的只在续传任务还没回应时再试一次（从头下）。
    func testRetryRules() {
        let file = CocoaError(.fileReadCorruptFile)
        XCTAssertTrue(GrammarResume.shouldRetry(after: URLError(.timedOut), retries: 0, maxRetries: 3, fromResume: false, started: true))
        XCTAssertTrue(GrammarResume.shouldRetry(after: URLError(.badServerResponse), retries: 2, maxRetries: 3, fromResume: false, started: true))
        XCTAssertFalse(GrammarResume.shouldRetry(after: URLError(.timedOut), retries: 3, maxRetries: 3, fromResume: false, started: false))
        XCTAssertTrue(GrammarResume.shouldRetry(after: file, retries: 0, maxRetries: 3, fromResume: true, started: false))
        XCTAssertFalse(GrammarResume.shouldRetry(after: file, retries: 0, maxRetries: 3, fromResume: true, started: true))
        XCTAssertFalse(GrammarResume.shouldRetry(after: file, retries: 0, maxRetries: 3, fromResume: false, started: false))
    }

    /// 任务的线路：没记的（0.97 建的）重开上报和接管都当成是这条线路的（小问题 d）。
    func testTaskLineMatching() {
        XCTAssertTrue(GrammarResume.taskMatches("cn", line: .cn))
        XCTAssertFalse(GrammarResume.taskMatches("global", line: .cn))
        XCTAssertTrue(GrammarResume.taskMatches(nil, line: .cn))
        XCTAssertTrue(GrammarResume.taskMatches(nil, line: .global))
    }

    /// 暂停那一刻回的状态：404、500 这类按 HTTP 失败报；200、206、跳转、还没回应的照常暂停（小问题 g、0.99 复审 N1、#270 复审 P7）。
    func testPausedHTTPFailure() {
        XCTAssertTrue(GrammarResume.isHTTPFailure(status: 404))
        XCTAssertTrue(GrammarResume.isHTTPFailure(status: 500))
        XCTAssertTrue(GrammarResume.isHTTPFailure(status: 416))
        XCTAssertTrue(GrammarResume.isHTTPFailure(status: 400))
        XCTAssertFalse(GrammarResume.isHTTPFailure(status: 200))
        XCTAssertFalse(GrammarResume.isHTTPFailure(status: 206))
        XCTAssertFalse(GrammarResume.isHTTPFailure(status: 302))
        XCTAssertFalse(GrammarResume.isHTTPFailure(status: 304))
        XCTAssertFalse(GrammarResume.isHTTPFailure(status: 100))
        XCTAssertFalse(GrammarResume.isHTTPFailure(status: nil))
    }

    /// 回前台排的卡住检查：中途没进过后台的算，进过的（不管隔了多久）不算（0.99 复审 N4、#270 复审 P6）。
    func testStallCheckSkipsAfterBackground() {
        XCTAssertTrue(GrammarResume.stallCheckValid(scheduledEntries: 0, currentEntries: 0))
        XCTAssertTrue(GrammarResume.stallCheckValid(scheduledEntries: 3, currentEntries: 3))
        XCTAssertFalse(GrammarResume.stallCheckValid(scheduledEntries: 3, currentEntries: 4))
        XCTAssertFalse(GrammarResume.stallCheckValid(scheduledEntries: 0, currentEntries: 2))
    }

    /// 0.99 审查 B1：自动更新下到一半撤回了同意。撤回时 privacyChanged 也取消了这次，两样都对时按撤回同意停（不算失败）。
    func testStepStopsOnRevokedConsent() {
        XCTAssertEqual(DictUpdatePolicy.step(agreed: false, cancelled: true), .stopWithoutConsent)
        XCTAssertEqual(DictUpdatePolicy.step(agreed: false, cancelled: false), .stopWithoutConsent)
        XCTAssertEqual(DictUpdatePolicy.step(agreed: true, cancelled: true), .cancelled)
        XCTAssertEqual(DictUpdatePolicy.step(agreed: true, cancelled: false), .go)
    }
}

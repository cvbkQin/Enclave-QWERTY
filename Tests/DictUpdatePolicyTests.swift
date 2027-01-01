import XCTest

/// 对齐清单第 99 条：热门词库自动更新的时间判断、按内容和版本判断更新、版本比大小、词库线路、内置词库用哪一份、整句模型线路。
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

    func testNewerNeedsChangedContentAndNewerVersion() {
        // 内容变了、版本更新：算更新。撤掉问题词以后词少了，也是新版本，照样收得到。
        XCTAssertTrue(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-12-28", localSHA: "def", localVersion: "2026-10-31"))
        XCTAssertTrue(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-12-28.2", localSHA: "def", localVersion: "2026-12-28"))
        // 日期新了但内容没变：不算。
        XCTAssertFalse(DictUpdatePolicy.isNewer(remoteSHA: "ABC", remoteVersion: "2026-11-26", localSHA: "abc", localVersion: "2026-10-31"))
        // 老记录没有 sha256：按版本比。
        XCTAssertTrue(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-11-26", localSHA: nil, localVersion: "2026-10-31"))
        XCTAssertFalse(DictUpdatePolicy.isNewer(remoteSHA: "abc", remoteVersion: "2026-10-31", localSHA: nil, localVersion: "2026-10-31"))
    }

    /// 两条线路一边先发、一边后发：来回换线路，新词库不会被旧清单换回去。
    func testSwitchingLinesNeverGoesBackToAnOlderDictionary() {
        let ahead = (sha: "new", version: "2026-12-28"), behind = (sha: "old", version: "2026-10-31")
        var local = behind
        var updates = 0
        for remote in [behind, ahead, behind, ahead, behind] {
            guard DictUpdatePolicy.isNewer(remoteSHA: remote.sha, remoteVersion: remote.version,
                                           localSHA: local.sha, localVersion: local.version) else { continue }
            local = remote
            updates += 1
        }
        XCTAssertEqual(local.sha, "new")
        XCTAssertEqual(updates, 1)
    }

    /// 两边版本号一样、内容却不一样：分不出谁新，都不换，留着已经装的那份；等哪边发了更新的版本号再更新。
    func testSameVersionWithDifferentContentIsNotAnUpdate() {
        for (remote, local) in [("a", "b"), ("b", "a")] {
            XCTAssertFalse(DictUpdatePolicy.isNewer(remoteSHA: remote, remoteVersion: "2026-12-28", localSHA: local, localVersion: "2026-12-28"))
        }
        XCTAssertTrue(DictUpdatePolicy.isNewer(remoteSHA: "c", remoteVersion: "2026-12-28.2", localSHA: "a", localVersion: "2026-12-28"))
    }

    /// 换线路时清单跟着换，但那边还没跟上（更旧）就留着手上的；同一条线路的照收。
    func testOlderCatalogFromTheOtherLineIsNotKept() {
        let old = "2026-12-06T09:45:36+08:00", new = "2026-12-28T10:00:00+08:00"
        XCTAssertFalse(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: old, current: new))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: new, current: old))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: new, current: new))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: true, updated: old, current: new))
        // 时区写法不同，比的是同一刻。
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: "2026-12-28T02:00:00Z", current: new))
        XCTAssertFalse(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: "2026-12-28T01:59:59Z", current: new))
        // App 自带的清单没写时间。
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: new, current: nil))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: nil, current: new))
    }

    func testCatalogTimesAcrossMidnightWithDifferentOffsets() {
        let current = "2026-12-28T18:45:00Z"
        let earlier = "2026-12-29T00:14:59+05:30"
        XCTAssertFalse(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: earlier, current: current))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: true, updated: earlier, current: current))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: "2026-12-29T00:15:00+05:30", current: current))
        XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: "2026-12-28T13:45:01-05:00", current: current))
    }

    func testCatalogWithUnparseableTimeIsAccepted() {
        let valid = "2026-12-28T18:45:00Z"
        for invalid in ["", "not-a-date"] {
            XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: invalid, current: valid))
            XCTAssertTrue(DictUpdatePolicy.acceptsCatalog(sameLine: false, updated: valid, current: invalid))
        }
    }

    /// 换到另一边下时，那边只有更旧的一份就不下。
    func testOtherLineCannotReplaceWithAnOlderFile() {
        XCTAssertFalse(DictUpdatePolicy.canReplace(version: "2026-10-31", wanted: "2026-12-28"))
        XCTAssertTrue(DictUpdatePolicy.canReplace(version: "2026-12-28", wanted: "2026-12-28"))
        XCTAssertTrue(DictUpdatePolicy.canReplace(version: "2026-12-28.2", wanted: "2026-12-28"))
    }

    func testDictLineOrder() {
        for byUser in [true, false] {
            XCTAssertEqual(DictLine.order(remembered: nil, mainland: true, byUser: byUser), [.cn, .github])
            XCTAssertEqual(DictLine.order(remembered: nil, mainland: false, byUser: byUser), [.github, .cn])
            // 上次成功的那边在前。
            XCTAssertEqual(DictLine.order(remembered: .github, mainland: true, byUser: byUser), [.github, .cn])
            XCTAssertEqual(DictLine.order(remembered: .cn, mainland: false, byUser: byUser), [.cn, .github])
        }
        // 成功的就是默认那边：不用记，换了商店地区还能跟着变。
        XCTAssertNil(DictLine.remembering(.cn, mainland: true))
        XCTAssertNil(DictLine.remembering(.github, mainland: false))
        XCTAssertEqual(DictLine.remembering(.github, mainland: true), .github)
        XCTAssertEqual(DictLine.remembering(.cn, mainland: false), .cn)
    }

    /// 从只有飞地服务器的旧版升级：没记过清单从哪来，海外用户点下载先拉 GitHub 的清单，大陆用户和以前一样直接下。
    func testUpgradeFromSingleLineVersion() {
        let source = DictLine.source(recorded: nil)
        XCTAssertEqual(source, .cn)
        XCTAssertFalse(DictLine.canUseList(from: source, order: DictLine.order(remembered: nil, mainland: false, byUser: true)))
        XCTAssertTrue(DictLine.canUseList(from: source, order: DictLine.order(remembered: nil, mainland: true, byUser: true)))
        // 拉过 GitHub 的清单以后就能直接下。
        XCTAssertTrue(DictLine.canUseList(from: DictLine.source(recorded: "github"), order: DictLine.order(remembered: nil, mainland: false, byUser: true)))
    }

    /// 选「中国大陆」线路下整句模型：词库在用 GitHub 的，清单和线路都不动；本来就用飞地服务器的和以前一样。
    func testGrammarDownloadKeepsTheDictionaryLine() {
        let abroad = DictLine.order(remembered: nil, mainland: false, byUser: true)
        let mainland = DictLine.order(remembered: nil, mainland: true, byUser: true)
        XCTAssertFalse(DictLine.grammarListServesDicts(source: .github, order: abroad))
        XCTAssertFalse(DictLine.grammarListServesDicts(source: .cn, order: abroad))
        XCTAssertFalse(DictLine.grammarListServesDicts(source: .github, order: mainland))
        XCTAssertTrue(DictLine.grammarListServesDicts(source: .cn, order: mainland))
    }

    /// 跑一遍换线路，返回连过哪几条、最后成功的是哪条。
    @MainActor
    private func tryLines(_ lines: [DictLine], mayGoOn: () -> Bool = { true },
                          _ answer: (DictLine) -> DictLine.Attempt<String>) async -> (tried: [DictLine], success: DictLine?) {
        var tried: [DictLine] = []
        let result = await DictLine.firstSuccess(lines, mayGoOn: mayGoOn) { line, hasOther -> DictLine.Attempt<String> in
            XCTAssertEqual(hasOther, line != lines.last)
            tried.append(line)
            return answer(line)
        }
        return (tried, result?.line)
    }

    @MainActor
    func testSwitchesOnceAndStops() async {
        let good = await tryLines([.cn, .github]) { _ in .success("x") }
        XCTAssertEqual(good.tried, [.cn])
        XCTAssertEqual(good.success, .cn)
        let switched = await tryLines([.cn, .github]) { $0 == .cn ? .tryOther : .success("x") }
        XCTAssertEqual(switched.tried, [.cn, .github])
        XCTAssertEqual(switched.success, .github)
        // 没网：两边各试一次就停。
        let offline = await tryLines([.github, .cn]) { _ in .tryOther }
        XCTAssertEqual(offline.tried, [.github, .cn])
        XCTAssertNil(offline.success)
        // 低数据模式、手机存不下：不换。
        let stopped = await tryLines([.cn, .github]) { _ in .stop }
        XCTAssertEqual(stopped.tried, [.cn])
        XCTAssertNil(stopped.success)
    }

    /// 没同意隐私政策：两边都不连。第一边试到一半撤回同意、被取消：不换另一边。
    @MainActor
    func testNoSwitchWithoutConsentOrAfterCancel() async {
        for start in [DictUpdatePolicy.step(agreed: false, cancelled: false), DictUpdatePolicy.step(agreed: true, cancelled: true)] {
            let none = await tryLines([.cn, .github], mayGoOn: { start == .go }) { _ in .success("x") }
            XCTAssertEqual(none.tried, [])
            XCTAssertNil(none.success)
        }
        var agreed = true
        let withdrawn = await tryLines([.cn, .github], mayGoOn: { agreed }) { _ in
            agreed = false
            return .tryOther
        }
        XCTAssertEqual(withdrawn.tried, [.cn])
        XCTAssertNil(withdrawn.success)
    }

    /// 一次自动更新：换过去以后剩下的接着用那边；连不上的不再试；两边都连不上就没有可试的了。
    func testDictLineRun() {
        var run = DictLineRun(startingWith: .cn, lines: [.cn, .github])
        XCTAssertEqual(run.candidates, [.cn, .github])
        run.succeeded(.github)
        XCTAssertEqual(run.candidates, [.github, .cn])
        run.markUnreachable(.cn)
        XCTAssertEqual(run.candidates, [.github])
        run.markUnreachable(.github)
        XCTAssertEqual(run.candidates, [])
        // 只有一条线路：和以前一样，一个没下成接着下下一个。
        var single = DictLineRun(startingWith: .cn, lines: [.cn])
        single.markUnreachable(.cn)
        XCTAssertEqual(single.candidates, [.cn])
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

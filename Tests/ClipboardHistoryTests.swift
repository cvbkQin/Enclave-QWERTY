import XCTest

/// 剪贴板记录（B1）：同样的不重复存、挪到最前；最多 20 条；24 小时后删掉。
final class ClipboardHistoryTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    func testInsertMovesDuplicateToFront() {
        var items: [ClipItem] = []
        items = ClipboardHistory.inserting("A", into: items, now: now.addingTimeInterval(-300))
        items = ClipboardHistory.inserting("B", into: items, now: now.addingTimeInterval(-200))
        items = ClipboardHistory.inserting("A", into: items, now: now)
        XCTAssertEqual(items.map(\.text), ["A", "B"])
        XCTAssertEqual(items[0].date, now)
    }

    func testKeepsAtMostTwenty() {
        var items: [ClipItem] = []
        for i in 0..<25 { items = ClipboardHistory.inserting("第 \(i) 条", into: items, now: now.addingTimeInterval(Double(i))) }
        XCTAssertEqual(items.count, 20)
        XCTAssertEqual(items.first?.text, "第 24 条")
        XCTAssertEqual(items.last?.text, "第 5 条")
    }

    func testDropsAfter24Hours() {
        let items = [ClipItem(text: "新", date: now.addingTimeInterval(-3600)),
                     ClipItem(text: "旧", date: now.addingTimeInterval(-25 * 3600))]
        XCTAssertEqual(ClipboardHistory.pruned(items, now: now).map(\.text), ["新"])
        // 插入时也顺手删掉过期的。
        XCTAssertEqual(ClipboardHistory.inserting("再来", into: items, now: now).map(\.text), ["再来", "新"])
    }

    // MARK: T97 点开就存、最多保存条数（design/clipboard-autosave）

    func testLimitKeepsNewestAndDropsOldest() {
        var items: [ClipItem] = []
        for i in 0..<12 { items = ClipboardHistory.inserting("第 \(i) 条", into: items, now: now.addingTimeInterval(Double(i)), limit: 10) }
        XCTAssertEqual(items.count, 10)
        XCTAssertEqual(items.first?.text, "第 11 条")
        XCTAssertEqual(items.last?.text, "第 2 条")
    }

    func testShrinkingLimitDeletesOldestAndGrowingKeepsAll() {
        let items = (0..<12).map { ClipItem(text: "第 \($0) 条", date: now.addingTimeInterval(Double($0))) }
        let shrunk = ClipboardHistory.trimmed(items, limit: 10)
        XCTAssertEqual(shrunk.count, 10)
        XCTAssertFalse(shrunk.contains { $0.text == "第 0 条" || $0.text == "第 1 条" })
        XCTAssertEqual(ClipboardHistory.trimmed(items, limit: 50).count, 12)
        XCTAssertEqual(ClipboardHistory.removedCount(current: 12, limit: 10), 2)
        XCTAssertEqual(ClipboardHistory.removedCount(current: 12, limit: 20), 0)
    }

    func testNewMarkOnlyAfterLeavingPanel() {
        let left = now.addingTimeInterval(-60)
        XCTAssertTrue(ClipboardHistory.isNew(ClipItem(text: "刚存", date: now), since: left))
        XCTAssertFalse(ClipboardHistory.isNew(ClipItem(text: "以前", date: left.addingTimeInterval(-1)), since: left))
    }

    func testConcealedPasswordsAreNotRead() {
        XCTAssertTrue(ClipboardHistory.isConcealed(types: ["public.utf8-plain-text", "org.nspasteboard.ConcealedType"]))
        XCTAssertFalse(ClipboardHistory.isConcealed(types: ["public.utf8-plain-text"]))
    }

    func testDoesNotCaptureWhenCollapsedOffOrUnchanged() {
        XCTAssertTrue(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 5, hasStrings: true, last: 4))
        // 剪贴板一栏收起：不读。
        XCTAssertFalse(ClipboardHistory.shouldCapture(enabled: true, columnVisible: false, changeCount: 5, hasStrings: true, last: 4))
        // 记录关着、没换过、不是文字：都不读。
        XCTAssertFalse(ClipboardHistory.shouldCapture(enabled: false, columnVisible: true, changeCount: 5, hasStrings: true, last: 4))
        XCTAssertFalse(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 5, hasStrings: true, last: 5))
        XCTAssertFalse(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 5, hasStrings: false, last: 4))
    }

    /// bug #51：「从其他 App 粘贴」设成「询问」时点了「不允许」，系统说有文字、读出来是 nil：算被拒，不当成看过。
    /// 空字符串是真的空（键盘导入设置后写 ""、别的 App 清空剪贴板）：算看过，不然每次都重读（PR #151 复核第 1 条）。
    func testNilReadWithStringsIsRefusedButEmptyStringIsSeen() {
        XCTAssertEqual(ClipboardHistory.readResult(hasStrings: true, string: nil), .refused)
        XCTAssertEqual(ClipboardHistory.readResult(hasStrings: true, string: ""), .empty)
        XCTAssertEqual(ClipboardHistory.readResult(hasStrings: true, string: "公司地址"), .text("公司地址"))
        XCTAssertEqual(ClipboardHistory.readResult(hasStrings: true, string: "公司地址").text, "公司地址")
        XCTAssertNil(ClipboardHistory.readResult(hasStrings: true, string: nil).text)
        // 不是文字（图片之类）：不去读，系统不弹提示。
        var didRead = false
        XCTAssertEqual(ClipboardHistory.readResult(hasStrings: false, string: { () -> String? in didRead = true; return "x" }()), .noText)
        XCTAssertFalse(didRead)
    }

    /// bug #51：自动保存读这一次读到空，之后弹出键盘不再自己读它（不然每次都问一遍）；新复制的照读。打开剪贴板一栏（不传 refused）照读。
    func testAutoSaveDoesNotAskAgainForARefusedCopy() {
        XCTAssertFalse(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 5, hasStrings: true, last: 4, refused: 5))
        XCTAssertTrue(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 6, hasStrings: true, last: 4, refused: 5))
        XCTAssertTrue(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 5, hasStrings: true, last: 4, refused: nil))
        XCTAssertTrue(ClipboardHistory.shouldCapture(enabled: true, columnVisible: true, changeCount: 5, hasStrings: true, last: 4))
    }

    /// 被拒的那次记录，记下一次看过时清掉：重启后 changeCount 从头算，留着的话以后碰巧同号的复制会被跳过（PR #151 复核第 7 条）。
    func testSeeingACopyClearsTheRefusedRecord() {
        let wasLast = ClipboardHistory.lastChangeCount, wasRefused = ClipboardHistory.refusedChangeCount
        defer { ClipboardHistory.lastChangeCount = wasLast; ClipboardHistory.refusedChangeCount = wasRefused }
        ClipboardHistory.refusedChangeCount = 5
        XCTAssertEqual(ClipboardHistory.refusedChangeCount, 5)
        ClipboardHistory.lastChangeCount = 6
        XCTAssertNil(ClipboardHistory.refusedChangeCount)
        XCTAssertEqual(ClipboardHistory.lastChangeCount, 6)
    }

    /// 重启过（看到比记下的号还小的 changeCount）：看过的、被拒的、提示过的号都作废；号更大（只是又复制了）时留着
    /// （PR #151 复审第 6 条、PR #153 复核小问题 2）。
    func testRebootDropsStaleCounts() {
        let wasLast = ClipboardHistory.lastChangeCount, wasRefused = ClipboardHistory.refusedChangeCount
        let wasTold = ClipboardHistory.refusalToldChangeCount
        defer {
            ClipboardHistory.lastChangeCount = wasLast
            ClipboardHistory.refusedChangeCount = wasRefused
            ClipboardHistory.refusalToldChangeCount = wasTold
        }
        ClipboardHistory.lastChangeCount = 40
        ClipboardHistory.refusedChangeCount = 50
        ClipboardHistory.refusalToldChangeCount = 50
        ClipboardHistory.dropStaleCounts(changeCount: 50)
        XCTAssertEqual(ClipboardHistory.lastChangeCount, 40)
        XCTAssertEqual(ClipboardHistory.refusedChangeCount, 50)
        XCTAssertEqual(ClipboardHistory.refusalToldChangeCount, 50)
        ClipboardHistory.dropStaleCounts(changeCount: 51)
        XCTAssertEqual(ClipboardHistory.refusedChangeCount, 50)
        ClipboardHistory.dropStaleCounts(changeCount: 3)
        XCTAssertNil(ClipboardHistory.lastChangeCount)
        XCTAssertNil(ClipboardHistory.refusedChangeCount)
        XCTAssertNil(ClipboardHistory.refusalToldChangeCount)
    }

    /// 被拒的提示写设置里显示的 App 名，不写死（PR #153 复核 C）：名字换成桩，三种语言里都只出现桩，不出现写死的名字
    /// （PR #153 复审小问题 4）。
    func testPasteDeniedTextUsesTheNameInSettings() {
        let was = Loc.setting, wasSystemOnly = Loc.followSystemOnly
        defer { Loc.setting = was; Loc.followSystemOnly = wasSystemOnly }
        Loc.followSystemOnly = false
        for language in [AppLanguage.zh, .en, .ja] {
            Loc.setting = language
            let denied = ClipboardHistory.pasteDenied(appName: "〈桩〉")
            XCTAssertTrue(denied.path.contains("〈桩〉"), "\(language)")
            XCTAssertFalse(denied.reason.isEmpty, "\(language)")
            XCTAssertEqual(denied.oneLine.components(separatedBy: "〈桩〉").count, 2, "\(language)")
            let text = denied.reason + denied.path
            XCTAssertFalse(text.contains("飞地输入法"), "\(language)")
            XCTAssertFalse(text.contains("Enclave"), "\(language)")
        }
        XCTAssertEqual(ClipboardHistory.pasteDenied, ClipboardHistory.pasteDenied(appName: Loc.nameInSettings))
    }

    /// 被拒时提示几次（PR #153 复核 D，02 定稿 12-06）：点的每次都提示；打开剪贴板一栏、自动保存同一次复制只提示一次；
    /// 自动保存另外一天最多一次。自动保存先提示过的，打开剪贴板一栏不再提示同一次复制。
    func testRefusalToastIsShownAtTheRightTimes() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai")!
        let morning = Date(timeIntervalSince1970: 1_796_000_000)  // 某天上午
        let evening = morning.addingTimeInterval(8 * 3600)
        let nextDay = morning.addingTimeInterval(24 * 3600)
        func tell(_ count: Int, _ source: ClipboardHistory.ReadSource, told: Int?, autoAt: Date?, now: Date) -> Bool {
            ClipboardHistory.shouldTellRefusal(changeCount: count, source: source, told: told, autoToldAt: autoAt, now: now, calendar: calendar)
        }
        // 点的：每次都提示，提示过也提示。
        XCTAssertTrue(tell(5, .tap, told: 5, autoAt: morning, now: morning))
        // 打开剪贴板一栏：同一次复制只提示一次。
        XCTAssertTrue(tell(5, .panel, told: nil, autoAt: nil, now: morning))
        XCTAssertFalse(tell(5, .panel, told: 5, autoAt: nil, now: morning))
        XCTAssertTrue(tell(6, .panel, told: 5, autoAt: morning, now: morning))
        // 自动保存：同一次复制只提示一次，一天最多一次。
        XCTAssertTrue(tell(5, .autoSave, told: nil, autoAt: nil, now: morning))
        XCTAssertFalse(tell(5, .autoSave, told: 5, autoAt: morning, now: nextDay))
        XCTAssertFalse(tell(6, .autoSave, told: 5, autoAt: morning, now: evening))
        XCTAssertTrue(tell(6, .autoSave, told: 5, autoAt: morning, now: nextDay))
    }

    func testConfigExportWithApiKeyIsNotKept() {
        XCTAssertTrue(SettingsStore.isExportString("  enclave-config:eyJ9"))
        XCTAssertFalse(SettingsStore.isExportString("普通的一段话 enclave-config:"))
    }

    // MARK: T97 方案 B「自动保存复制的内容」

    func testTurningHistoryOffAlsoTurnsAutoSaveOff() {
        let wasEnabled = ClipboardHistory.isEnabled, wasAuto = ClipboardHistory.autoSave
        defer { ClipboardHistory.isEnabled = wasEnabled; ClipboardHistory.autoSave = wasAuto }
        ClipboardHistory.isEnabled = true
        ClipboardHistory.autoSave = true
        XCTAssertTrue(ClipboardHistory.autoSaveActive)
        ClipboardHistory.isEnabled = false
        XCTAssertFalse(ClipboardHistory.autoSave)
        XCTAssertFalse(ClipboardHistory.autoSaveActive)
        // 再打开记录，自动保存还是关，要用户自己再开。
        ClipboardHistory.isEnabled = true
        XCTAssertFalse(ClipboardHistory.autoSave)
    }

    /// 对齐清单第 97 条：每次从关拨到开都弹卡（不看以前同意过没有，判断里没有 autoSaveConsentAt）；从开拨到关、本来就开着都不弹。
    func testConsentCardEveryTimeTurningOn() {
        XCTAssertTrue(ClipboardHistory.needsAutoSaveConsent(wasOn: false, turningOn: true))
        XCTAssertFalse(ClipboardHistory.needsAutoSaveConsent(wasOn: true, turningOn: false))
        XCTAssertFalse(ClipboardHistory.needsAutoSaveConsent(wasOn: true, turningOn: true))
        XCTAssertFalse(ClipboardHistory.needsAutoSaveConsent(wasOn: false, turningOn: false))
    }
}

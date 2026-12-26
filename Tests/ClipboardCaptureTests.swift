import XCTest

final class ClipboardCaptureTests: XCTestCase {
    func testLeaveAndReopenSameCopyBeforeTheCheckReturns() throws {
        var capture = ClipboardCapture()
        let first = capture.showColumn()
        let old = try XCTUnwrap(capture.begin(changeCount: 7, auto: false))
        capture.hideColumn(first)
        XCTAssertNil(capture.begin(changeCount: 7, auto: false))
        let second = capture.showColumn()
        XCTAssertNotEqual(first, second)
        let current = try XCTUnwrap(capture.begin(changeCount: 7, auto: false))
        capture.hideColumn(first)
        XCTAssertEqual(capture.visibleColumn, second)
        XCTAssertFalse(capture.finish(old, hasFullAccess: true, enabled: true, autoSaveActive: false))
        XCTAssertNil(capture.begin(changeCount: 7, auto: true))
        XCTAssertTrue(capture.finish(current, hasFullAccess: true, enabled: true, autoSaveActive: false))
        XCTAssertFalse(capture.finish(current, hasFullAccess: true, enabled: true, autoSaveActive: false))
    }

    func testTabCollapseOrResizeCancelsPendingManualReadEvenWithAutoSaveOn() throws {
        var capture = ClipboardCapture()
        _ = capture.showColumn()
        let request = try XCTUnwrap(capture.begin(changeCount: 7, auto: false))
        capture.hideColumn()
        XCTAssertNil(capture.visibleColumn)
        XCTAssertFalse(capture.finish(request, hasFullAccess: true, enabled: true, autoSaveActive: true))
    }

    func testNewCopySupersedesAnOlderCallback() throws {
        var capture = ClipboardCapture()
        _ = capture.showColumn()
        let old = try XCTUnwrap(capture.begin(changeCount: 2, auto: false))
        let current = try XCTUnwrap(capture.begin(changeCount: 3, auto: false))
        XCTAssertFalse(capture.finish(old, hasFullAccess: true, enabled: true, autoSaveActive: false))
        XCTAssertTrue(capture.finish(current, hasFullAccess: true, enabled: true, autoSaveActive: false))
    }

    func testRecheckAccessAndHistoryAtCompletion() throws {
        for auto in [true, false] {
            for (access, enabled) in [(false, true), (true, false)] {
                var capture = ClipboardCapture()
                _ = capture.showColumn()
                let request = try XCTUnwrap(capture.begin(changeCount: 3, auto: auto))
                XCTAssertFalse(capture.finish(request, hasFullAccess: access, enabled: enabled, autoSaveActive: true))
                XCTAssertNotNil(capture.begin(changeCount: 3, auto: auto))
            }
        }
    }

    func testAutoSaveIsIndependentAndDeduplicated() throws {
        for active in [true, false] {
            var capture = ClipboardCapture()
            let request = try XCTUnwrap(capture.begin(changeCount: 4, auto: true))
            _ = capture.showColumn()
            XCTAssertNil(capture.begin(changeCount: 4, auto: false))
            capture.hideColumn()
            XCTAssertEqual(capture.finish(request, hasFullAccess: true, enabled: true, autoSaveActive: active), active)
        }
    }
}

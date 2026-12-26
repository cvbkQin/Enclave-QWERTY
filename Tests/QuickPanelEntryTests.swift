import XCTest

final class QuickPanelEntryTests: XCTestCase {
    private func entry(phone: Bool = true, full: Bool = true, composing: Bool = false,
                       candidates: Bool = false, editing: Bool = false, expanded: Bool = false,
                       generation: UInt = 0) -> QuickPanelEntry? {
        QuickPanelEntry(phone: phone, fullKeyboard: full, composing: composing, candidatesExpanded: candidates,
                        editingCard: editing, expanded: expanded, generation: generation)
    }

    func testOnlyIdlePhoneFullKeyboard() {
        XCTAssertNotNil(entry())
        XCTAssertNil(entry(phone: false))
        XCTAssertNil(entry(full: false))
        XCTAssertNil(entry(composing: true))
        XCTAssertNil(entry(candidates: true))
        XCTAssertNil(entry(editing: true))
    }

    func testTapOpensAndSecondTapClosesWithoutReopening() throws {
        let closed = try XCTUnwrap(entry())
        let opened = try XCTUnwrap(entry(expanded: true))
        XCTAssertEqual(closed.action(current: closed, keyDown: false), .open)
        XCTAssertEqual(opened.action(current: opened, keyDown: false), .close)
        XCTAssertNil(closed.action(current: opened, keyDown: false))
        XCTAssertNil(opened.action(current: closed, keyDown: false))
    }

    func testReleaseAfterTypingIsIgnoredEvenAfterClearingComposition() throws {
        let before = try XCTUnwrap(entry())
        XCTAssertNil(before.action(current: before, keyDown: true))
        XCTAssertNil(before.action(current: entry(composing: true), keyDown: false))
        XCTAssertNil(before.action(current: entry(candidates: true), keyDown: false))
        let after = try XCTUnwrap(entry(generation: 1))
        XCTAssertNil(before.action(current: after, keyDown: false))
        XCTAssertEqual(after.action(current: after, keyDown: false), .open)
    }

    func testFadeOnlyOnANewNineToEnglishSwitch() {
        XCTAssertEqual(QuickPanelEntry.fadeDuration, 0.12)
        XCTAssertFalse(QuickPanelEntry.shouldFade(lastSwitch: nil, currentSwitch: 1, reduceMotion: false))
        XCTAssertFalse(QuickPanelEntry.shouldFade(lastSwitch: 0, currentSwitch: 0, reduceMotion: false))
        XCTAssertTrue(QuickPanelEntry.shouldFade(lastSwitch: 0, currentSwitch: 1, reduceMotion: false))
        XCTAssertFalse(QuickPanelEntry.shouldFade(lastSwitch: 1, currentSwitch: 1, reduceMotion: false))
        XCTAssertFalse(QuickPanelEntry.shouldFade(lastSwitch: 1, currentSwitch: 2, reduceMotion: true))
    }

    func testToolbarAndPredictionsKeepTheSamePosition() {
        let inset: CGFloat = 6.8
        let undo: CGFloat = 64
        let close: CGFloat = 54
        let padding = QuickPanelEntry.predictionPadding(inset: inset, undoWidth: undo, closeWidth: close)
        XCTAssertEqual(QuickPanelEntry.width, 58)
        XCTAssertEqual(QuickPanelEntry.gap, 5)
        XCTAssertEqual(padding + close, QuickPanelEntry.reservedWidth + inset + undo, accuracy: 0.001)
        for (width, remaining) in [(320.0, 143.4), (375.0, 198.4)] {
            let strip = CGFloat(width) - 2 * inset - 36 - QuickPanelEntry.reservedWidth - undo
            XCTAssertEqual(strip, CGFloat(remaining), accuracy: 0.001)
        }
    }
}

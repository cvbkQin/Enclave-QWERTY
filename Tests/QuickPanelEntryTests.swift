import XCTest

final class QuickPanelEntryTests: XCTestCase {
    private let pad = QuickPanelEntry.Placement.pad(floating: false, landscape: false, instruction: false)
    private let floating = QuickPanelEntry.Placement.pad(floating: true, landscape: false, instruction: false)

    private func entry(_ placement: QuickPanelEntry.Placement = .phone, full: Bool = true,
                       dedicated: Bool = false, composing: Bool = false,
                       candidates: Bool = false, editing: Bool = false, expanded: Bool = false,
                       generation: UInt = 0) -> QuickPanelEntry? {
        QuickPanelEntry(placement: placement, fullKeyboard: full, hasDedicatedKey: dedicated,
                        composing: composing, candidatesExpanded: candidates, editingCard: editing,
                        expanded: expanded, generation: generation)
    }

    func testOnlyFullKeyboardWithoutDedicatedKey() {
        for placement in [QuickPanelEntry.Placement.phone, pad, floating] {
            XCTAssertNotNil(entry(placement))
            XCTAssertNil(entry(placement, full: false))
            XCTAssertNil(entry(placement, dedicated: true))
            XCTAssertNil(entry(placement, composing: true))
            XCTAssertNil(entry(placement, candidates: true))
            XCTAssertNil(entry(placement, editing: true))
        }
    }

    func testPadReleaseAfterChangingKeyboardOrTargetIsIgnored() throws {
        let wide = QuickPanelEntry.Placement.pad(floating: false, landscape: true, instruction: false)
        let instruction = QuickPanelEntry.Placement.pad(floating: false, landscape: false, instruction: true)
        for layout in [pad, floating, wide, instruction] {
            for opened in [true, false] {
                let held = try XCTUnwrap(entry(layout, expanded: opened))
                XCTAssertEqual(held.action(current: held, keyDown: false), opened ? .close : .open)
                XCTAssertNil(held.action(current: held, keyDown: true))
                XCTAssertNil(held.action(current: nil, keyDown: false))
                XCTAssertNil(held.action(current: entry(layout, expanded: opened, generation: 1), keyDown: false))
                for next in [pad, floating, wide, instruction] where next != layout {
                    XCTAssertNil(held.action(current: entry(next, expanded: opened), keyDown: false))
                }
            }
        }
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

    private func checkPredictionCycle(_ placement: QuickPanelEntry.Placement) throws {
        for expanded in [false, true] {
            let held = try XCTUnwrap(entry(placement, expanded: expanded))
            let hidden = held.visible(predicting: true)
            XCTAssertNil(hidden)
            XCTAssertNil(held.action(current: hidden, keyDown: false))

            let next = try XCTUnwrap(entry(placement, expanded: expanded, generation: held.generation &+ 1))
            let restored = try XCTUnwrap(next.visible(predicting: false))
            XCTAssertNil(held.action(current: restored, keyDown: false))
            XCTAssertEqual(restored.action(current: restored, keyDown: false), expanded ? .close : .open)
        }
    }

    func testPredictionsRemoveBothOpenAndCloseActionsUntilFreshTap() throws {
        try checkPredictionCycle(.phone)
    }

    func testPadPredictionsHideTheEntryAndRejectHeldTouches() throws {
        for instruction in [false, true] {
            try checkPredictionCycle(.pad(floating: true, landscape: false, instruction: instruction))
            try checkPredictionCycle(.pad(floating: false, landscape: false, instruction: instruction))
            try checkPredictionCycle(.pad(floating: false, landscape: true, instruction: instruction))
        }
    }

    func testPhonePredictionsFreeTheStripAndRestoreTheToolbar() throws {
        let inset: CGFloat = 6.8
        let undo: CGFloat = 64
        let close: CGFloat = 54
        let button = try XCTUnwrap(entry())
        let padding = QuickPanelEntry.predictionPadding(inset: inset, undoWidth: undo, closeWidth: close)
        let extra = button.visible(predicting: true) == nil ? 0 : padding
        XCTAssertEqual(QuickPanelEntry.width, 58)
        XCTAssertEqual(QuickPanelEntry.gap, 5)
        XCTAssertEqual(extra, 0)
        XCTAssertEqual(button.visible(predicting: false), button)
        XCTAssertEqual(padding + close, QuickPanelEntry.reservedWidth + inset + undo, accuracy: 0.001)
        for (width, remaining) in [(320.0, 143.4), (375.0, 198.4)] {
            let strip = CGFloat(width) - 2 * inset - 36 - QuickPanelEntry.reservedWidth - undo
            XCTAssertEqual(strip, CGFloat(remaining), accuracy: 0.001)
        }
    }

    func testPadEntryKeepsToolbarPositionButReservesNoPredictionSpace() throws {
        let samples: [(width: CGFloat, inset: CGFloat, x: CGFloat, strip: CGFloat)] = [
            (320, 6.8, 186.2, 143.4), (499, 6.8, 365.2, 322.4),
            (500, 6, 367, 325), (500, 8, 365, 321), (820, 6, 687, 645)
        ]
        for sample in samples {
            let placement = QuickPanelEntry.Placement.pad(floating: sample.width < 500,
                                                          landscape: sample.inset == 8, instruction: false)
            let button = try XCTUnwrap(entry(placement))
            let trailing = sample.inset + 64 + QuickPanelEntry.reservedWidth
            let extra = button.visible(predicting: true) == nil ? 0 :
                QuickPanelEntry.predictionPadding(inset: sample.inset, undoWidth: 64, closeWidth: 54)
            XCTAssertEqual(sample.width - trailing, sample.x, accuracy: 0.001)
            XCTAssertEqual(extra, 0)
            XCTAssertEqual(button.visible(predicting: false), button)
            XCTAssertEqual(sample.x - 36 - sample.inset, sample.strip, accuracy: 0.001)
        }
    }
}

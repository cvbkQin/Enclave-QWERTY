import XCTest

final class PadKeyboardPolicyTests: XCTestCase {
    func testDigitKeypadUsesFourRowsEvenInFiveRowArea() {
        // PK1、PK2 和 PK19（九键切全宽英文）的竖、横按键区。
        let sizes: [(CGFloat, CGFloat)] = [(229, 43), (259, 49), (287, 43), (325, 49), (208, 37), (231, 42)]
        for (height, bottomKey) in sizes {
            let rows = PadKeyboardPolicy.DigitRows(height: height, top: 6, bottom: 6, gap: 8, bottomKeyHeight: bottomKey)
            XCTAssertEqual(rows.last, bottomKey + 8)
            XCTAssertGreaterThan(rows.pitch, rows.last)
            let bottom = 2 + rows.pitch * 3 + rows.height(row: 3, rows: 1)
            XCTAssertEqual(bottom, height - 2, accuracy: 0.001)
            XCTAssertEqual(2 + rows.pitch * 2 + rows.height(row: 2, rows: 2), bottom, accuracy: 0.001)
            // 底边上 10pt 现在在实际键帽内，不能依赖按键间隙的最近键回退。
            XCTAssertLessThan(bottom - rows.last + 4, height - 10)
            XCTAssertGreaterThan(bottom - 4, height - 10)
        }
    }

    func testTemporaryZeroHeightDuringResize() {
        let rows = PadKeyboardPolicy.DigitRows(height: 0, top: 6, bottom: 6, gap: 8, bottomKeyHeight: 49)
        XCTAssertEqual(rows.pitch, 0)
        XCTAssertEqual(rows.last, 0)
    }

    func testOnlyEnteringFullWidthNineGridClosesTheExpandedGrid() {
        XCTAssertTrue(PadKeyboardPolicy.collapseCandidates(wasFullWidth: false, fullWidth: true, nineGrid: true))
        XCTAssertFalse(PadKeyboardPolicy.collapseCandidates(wasFullWidth: false, fullWidth: true, nineGrid: false))
        XCTAssertFalse(PadKeyboardPolicy.collapseCandidates(wasFullWidth: true, fullWidth: true, nineGrid: true))
        XCTAssertFalse(PadKeyboardPolicy.collapseCandidates(wasFullWidth: true, fullWidth: false, nineGrid: true))
        XCTAssertFalse(PadKeyboardPolicy.collapseCandidates(wasFullWidth: false, fullWidth: false, nineGrid: true))
    }
}

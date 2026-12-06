import XCTest

#if DEBUG
/// 性能基准的布局记录（R10）：只有当前布局还是基准切过去的那个时，才把记录里的当作原来的布局。
final class BenchLayoutTests: XCTestCase {
    override func tearDown() {
        KeyboardDebug.clearBenchLayout()
        super.tearDown()
    }

    func testOriginalOnlyWhileStillOnBenchLayout() {
        KeyboardDebug.saveBenchLayouts(.init(original: .qwerty, current: .nineKey))
        // 还停在基准切过去的九宫格：原来的是全键盘。
        XCTAssertEqual(KeyboardDebug.benchOriginalLayout(current: .nineKey), .qwerty)
        // 用户后来自己换成了全键盘：记录不算，不改回。
        XCTAssertNil(KeyboardDebug.benchOriginalLayout(current: .qwerty))
    }

    func testRoundTripAndClear() {
        KeyboardDebug.saveBenchLayouts(.init(original: .nineKey, current: .qwerty))
        XCTAssertEqual(KeyboardDebug.savedBenchLayouts, .init(original: .nineKey, current: .qwerty))
        KeyboardDebug.clearBenchLayout()
        XCTAssertNil(KeyboardDebug.savedBenchLayouts)
    }

    func testUserLayoutChangeClearsRecord() {
        // 用户自己换布局（九宫格 → 全键盘 → 九宫格）：记录删掉，换回九宫格以后不会再被当成基准留下的（复核 8）。
        KeyboardDebug.saveBenchLayouts(.init(original: .qwerty, current: .nineKey))
        KeyboardDebug.layoutChangedByUser()
        XCTAssertNil(KeyboardDebug.benchOriginalLayout(current: .nineKey))
    }

    func testOldFormatIsDropped() {
        // 上一版存的是「布局|写入时间」：读不懂，当作没有，并删掉。
        SharedStorage.defaults.set("nineKey|1765000000.0", forKey: KeyboardDebug.benchLayoutKey)
        XCTAssertNil(KeyboardDebug.savedBenchLayouts)
        XCTAssertNil(SharedStorage.defaults.object(forKey: KeyboardDebug.benchLayoutKey))
    }
}
#endif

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

    func testOldFormatIsDropped() {
        // 上一版存的是「布局|写入时间」：读不懂，当作没有，并删掉。
        SharedStorage.defaults.set("nineKey|1765000000.0", forKey: KeyboardDebug.benchLayoutKey)
        XCTAssertNil(KeyboardDebug.savedBenchLayouts)
        XCTAssertNil(SharedStorage.defaults.object(forKey: KeyboardDebug.benchLayoutKey))
    }
}
#endif

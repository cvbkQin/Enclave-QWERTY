import CoreGraphics
import XCTest

/// 长按空格移光标（第 61 条）：手指走多远挪一个字要稳，起步、回头要快，停住不来回跳。
final class TrackpadCursorTests: XCTestCase {
    /// 匀速划 frames 帧（120Hz），返回每次挪了字时手指的位置和挪了几个。
    @discardableResult
    private func drag(_ cursor: inout TrackpadCursor, from x0: CGFloat, at t0: TimeInterval,
                      speed: CGFloat, frames: Int) -> [(x: CGFloat, steps: Int)] {
        var moves: [(x: CGFloat, steps: Int)] = []
        for i in 1...frames {
            let x = x0 + speed * CGFloat(i) / 120
            let steps = cursor.move(to: x, at: t0 + Double(i) / 120)
            if steps != 0 { moves.append((x, steps)) }
        }
        return moves
    }

    func testStepWidth() {
        XCTAssertEqual(TrackpadCursor.stepWidth(speed: 0), 10)
        XCTAssertEqual(TrackpadCursor.stepWidth(speed: 360), 7)
        XCTAssertEqual(TrackpadCursor.stepWidth(speed: 720), 4)
        XCTAssertEqual(TrackpadCursor.stepWidth(speed: 5000), 4)
    }

    /// 慢慢匀速划：一次挪一个字，每个字划的距离一样。
    func testSlowDragStepsEvenly() {
        var cursor = TrackpadCursor(x: 0, time: 0)
        let moves = drag(&cursor, from: 0, at: 0, speed: 60, frames: 120)
        XCTAssertEqual(moves.map { $0.steps }, [1, 1, 1, 1, 1, 1])
        XCTAssertEqual(cursor.moved, 6)
        let gaps = zip(moves.dropFirst(), moves).map { pair in pair.0.x - pair.1.x }
        for gap in gaps { XCTAssertEqual(gap, 9.5, accuracy: 0.6) }
    }

    /// 起步不用划满一格（10pt），八成左右就挪。
    func testFirstMoveBeforeFullStep() {
        var cursor = TrackpadCursor(x: 0, time: 0)
        let moves = drag(&cursor, from: 0, at: 0, speed: 30, frames: 60)
        XCTAssertLessThan(moves.first?.x ?? .infinity, 9)
    }

    /// 刚挪完一个字就往回划：六七 pt 就退回来（原来要先走完这一格剩下的再走一整格，十几 pt）。
    func testReverseRightAfterStep() {
        var cursor = TrackpadCursor(x: 0, time: 0)
        var x: CGFloat = 0, t: TimeInterval = 0
        while true {
            x += 0.5; t += 1.0 / 120
            if cursor.move(to: x, at: t) != 0 { break }
        }
        let turn = x
        var back: Int = 0
        while back == 0 && turn - x < 20 {
            x -= 0.5; t += 1.0 / 120
            back = cursor.move(to: x, at: t)
        }
        XCTAssertEqual(back, -1)
        XCTAssertLessThan(turn - x, 7.5)
        XCTAssertEqual(cursor.moved, 0)
    }

    /// 停住时手指左右抖几 pt：光标不来回跳。
    func testTremorWhileHoldingDoesNotJitter() {
        for amplitude: CGFloat in [2, 3, 4] {
            var cursor = TrackpadCursor(x: 0, time: 0)
            var x: CGFloat = 0, t: TimeInterval = 0
            while true {
                x += 0.5; t += 1.0 / 120
                if cursor.move(to: x, at: t) != 0 { break }
            }
            let rest = x
            for k in 0..<120 {
                t += 1.0 / 120
                let steps = cursor.move(to: rest + (k.isMultiple(of: 2) ? amplitude : -amplitude), at: t)
                XCTAssertEqual(steps, 0, "抖 \(amplitude)pt 第 \(k) 下")
            }
            XCTAssertEqual(cursor.moved, 1)
        }
    }

    /// 慢慢划了 7pt 还没挪，忽然来一下很快的触摸（隔 1 毫秒走 2pt）：只挪一个字，
    /// 不把前面慢慢划的那段也按快的算、一下跳两个字（原来 9pt ÷ 4pt 跳两个）。
    func testSuddenFastSampleDoesNotDoubleJump() {
        var cursor = TrackpadCursor(x: 0, time: 0)
        let moves = drag(&cursor, from: 0, at: 0, speed: 30, frames: 28)
        XCTAssertTrue(moves.isEmpty)
        XCTAssertEqual(cursor.move(to: 9, at: 28.0 / 120 + 0.001), 1)
    }

    /// 快划每个字只要 4pt 左右，长距离不用来回搓；慢划每个字 10pt 左右，好对准。
    func testFastDragCoversMoreText() {
        var fast = TrackpadCursor(x: 0, time: 0)
        drag(&fast, from: 0, at: 0, speed: 900, frames: 36)
        var slow = TrackpadCursor(x: 0, time: 0)
        drag(&slow, from: 0, at: 0, speed: 60, frames: 540)
        XCTAssertGreaterThanOrEqual(fast.moved, 55)
        XCTAssertLessThanOrEqual(slow.moved, 30)
    }

    /// 两次触摸时间一样：不除以零，距离照算。
    func testSameTimestamp() {
        var cursor = TrackpadCursor(x: 0, time: 1)
        XCTAssertEqual(cursor.move(to: 9, at: 1), 1)
        XCTAssertEqual(cursor.velocity, 0)
    }

    /// 返回的挪动加起来就是 moved。
    func testMovedMatchesReturnedSteps() {
        var cursor = TrackpadCursor(x: 0, time: 0)
        var total = 0
        var x: CGFloat = 0
        for i in 1...600 {
            x += 12 * sin(CGFloat(i) / 20)
            total += cursor.move(to: x, at: Double(i) / 120)
        }
        XCTAssertEqual(total, cursor.moved)
    }
}

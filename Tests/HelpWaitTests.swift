import XCTest

/// 帮回加要求（对齐清单第 94 条，design/help-reply/again）：再点帮回用这一版的原话、开新的一句先等 1.5 秒、等待条的节奏。
final class HelpWaitTests: XCTestCase {
    private let source = EditSession.ReplySource(message: "这份方案明天能交吗？", request: nil, meaning: nil)

    /// HR1 第 2 条：卡展开、卡上是帮回写的一版、没有新的待回复制：回这一版的原话，不读剪贴板。
    func testReplyAgainUsesRecordedMessage() {
        XCTAssertEqual(HelpWait.againSource(expanded: true, pending: false, current: source)?.message, "这份方案明天能交吗？")
        // 中间又复制了别的话：读剪贴板，回新的那句。
        XCTAssertNil(HelpWait.againSource(expanded: true, pending: true, current: source))
        // 卡收着、卡上不是帮回写的一版：照常读剪贴板。
        XCTAssertNil(HelpWait.againSource(expanded: false, pending: false, current: source))
        XCTAssertNil(HelpWait.againSource(expanded: true, pending: false, current: nil))
    }

    /// HW1 第 1 条：开新的一句、识意框空着才等；再点帮回重写、已经写了要求都马上回。
    func testWaitsOnlyForNewMessageWithoutRequest() {
        XCTAssertTrue(HelpWait.waitsBeforeReply(again: false, request: ""))
        XCTAssertTrue(HelpWait.waitsBeforeReply(again: false, request: "  \n"))
        XCTAssertFalse(HelpWait.waitsBeforeReply(again: false, request: "说周五下午三点"))
        XCTAssertFalse(HelpWait.waitsBeforeReply(again: true, request: ""))
    }

    /// bug #65：卡上是帮回写的一版、识意框写了要求，点识意「确认」或识意回车也是帮回重写，不再改写要求本身。
    func testRequestOnHelpReplyRewritesTheReply() {
        func rewrites(reply: Bool = true, live: Bool = true, pending: Bool = false, available: Bool = true,
                      request: String = "晚上5点去", cardEditAppends: Bool = false) -> Bool {
            HelpWait.requestRewritesReply(currentIsReply: reply, live: live, pending: pending, available: available, request: request,
                                          cardEditAppends: cardEditAppends)
        }
        XCTAssertTrue(rewrites())
        // 没写要求（空白也算没写）：照常识意（框里没话本来也点不了）。
        XCTAssertFalse(rewrites(request: " \n"))
        // 卡上是润色、改写、问答的一版：照常识意。
        XCTAssertFalse(rewrites(reply: false))
        // 正在改卡、改完会记成新的一版（不是帮回写的）：照常识意，改的是手改的那一版。
        XCTAssertFalse(rewrites(cardEditAppends: true))
        // 0.99 复审 #275 T2–T4：卡变灰了、这一版用过了、卡上是已停止的回答或出错信息：照常识意。
        XCTAssertFalse(rewrites(live: false))
        // T5：润色关了、用不了（帮回走润色接口，bug #34）：不经帮回绕过去。
        XCTAssertFalse(rewrites(available: false))
        // 用户 12-14 定 U3：又复制了对方的新一句（帮回键重新亮起），离开帮回。
        XCTAssertFalse(rewrites(pending: true))
    }

    /// 0.99 复审 #275 T1：写了要求点识意、点润色接着改卡上这一版：有新的待回复制也回这一版的原话，不读剪贴板。
    func testRewriteOnCardKeepsRecordedMessageWhenNewCopyPending() {
        XCTAssertEqual(HelpWait.againSource(expanded: true, pending: true, current: source, onCard: true)?.message, "这份方案明天能交吗？")
        XCTAssertNil(HelpWait.againSource(expanded: false, pending: true, current: source, onCard: true))
        XCTAssertNil(HelpWait.againSource(expanded: true, pending: true, current: nil, onCard: true))
    }

    /// 二之三第 1 条：1.5 秒，0.75 秒走到 68%，1.125 秒 90%，1.5 秒刚好碰到右边，之后不再走。
    func testBrushSlowsNearTheEndAndLandsAtOneAndAHalfSeconds() {
        XCTAssertEqual(HelpWait.duration, 1.5)
        XCTAssertEqual(HelpWait.progress(elapsed: 0), 0)
        XCTAssertEqual(HelpWait.progress(elapsed: 0.75), 0.68, accuracy: 0.01)
        XCTAssertEqual(HelpWait.progress(elapsed: 1.125), 0.90, accuracy: 0.01)
        XCTAssertEqual(HelpWait.progress(elapsed: 1.5), 1)
        XCTAssertEqual(HelpWait.progress(elapsed: 3), 1)
        // 前快后慢：最后 1/4 时间只走 10% 左右。
        let early = HelpWait.progress(elapsed: 0.375), late = 1 - HelpWait.progress(elapsed: 1.125)
        XCTAssertGreaterThan(early, late * 3)
    }

    /// 打断时记下笔刷走到哪儿，往回收从这里算。
    func testInterruptKeepsWhereTheBrushStopped() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        var wait = HelpWait(message: "Hey, when and where are we meeting on Friday?", changeCount: 5, fromPin: true, startedAt: start)
        XCTAssertFalse(wait.interrupted)
        XCTAssertNil(wait.interruptProgress)
        wait.interruptedAt = start.addingTimeInterval(0.75)
        XCTAssertTrue(wait.interrupted)
        XCTAssertEqual(wait.interruptProgress ?? 0, 0.68, accuracy: 0.01)
    }

    func testCubicBezierEndsAndMonotonic() {
        for curve in [CubicBezier.brush, CubicBezier.retract, CubicBezier.flashOut] {
            XCTAssertEqual(curve.value(at: 0), 0)
            XCTAssertEqual(curve.value(at: 1), 1)
            var last = 0.0
            for i in 1...20 {
                let v = curve.value(at: Double(i) / 20)
                XCTAssertGreaterThanOrEqual(v, last)
                last = v
            }
        }
    }
}

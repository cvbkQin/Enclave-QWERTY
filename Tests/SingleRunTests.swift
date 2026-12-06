import XCTest

/// bug #50（0.98 审查 R2）：热门词库自动检查正在跑时点「检查更新」「重试」，自动那次因为低数据模式没下（这里的结果 false），
/// 要等它跑完再按手动跑一次，不能直接拿它的结果。自动那次下完了（true），手动的就用它的结果（PR #151 复核第 5 条）。
/// 其余情况照旧：在跑的时候再来一次，用那次的结果。
@MainActor
final class SingleRunTests: XCTestCase {
    /// 结果是 false（自动的没下）才按手动重跑。
    nonisolated private static func rerun(_ result: Bool) -> Bool { !result }

    /// 能卡住的活：open 之前一直等着。
    @MainActor
    private final class Gate {
        private var isOpen = false
        private var waiters: [CheckedContinuation<Void, Never>] = []

        func wait() async {
            if isOpen { return }
            await withCheckedContinuation { waiters.append($0) }
        }

        func open() {
            isOpen = true
            waiters.forEach { $0.resume() }
            waiters = []
        }
    }

    /// 记下哪几次真的跑了。
    @MainActor
    private final class Log {
        var calls: [String] = []
    }

    /// 让已经排上的任务都走到它们第一个等待的地方。
    private func settle() async {
        for _ in 0..<50 { await Task.yield() }
    }

    func testManualWhileAutoRunningRunsAgainAfterIt() async {
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let log = Log()
        let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return false } }
        await settle()
        let manual = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        await settle()
        // 自动的还没跑完：手动的在等，还没开跑。
        XCTAssertEqual(log.calls, ["auto"])
        gate.open()
        let autoResult = await auto.value
        let manualResult = await manual.value
        XCTAssertFalse(autoResult)
        // 手动的拿到的是自己那次的结果，不是自动那次的。
        XCTAssertTrue(manualResult)
        XCTAssertEqual(log.calls, ["auto", "manual"])
        XCTAssertFalse(runs.isRunning)
    }

    func testSeveralManualsWhileAutoRunningRunOnce() async {
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let log = Log()
        let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return false } }
        await settle()
        let first = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        let second = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        await settle()
        gate.open()
        _ = await auto.value
        let firstResult = await first.value
        let secondResult = await second.value
        XCTAssertTrue(firstResult)
        XCTAssertTrue(secondResult)
        XCTAssertEqual(log.calls, ["auto", "manual"])
        XCTAssertFalse(runs.isRunning)
    }

    func testManualWhileAutoSucceedsUsesItsResult() async {
        // 自动那次下完了（true）：手动的不再多拉一次清单，用它的结果。
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let log = Log()
        let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return true } }
        await settle()
        let manual = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return false } }
        await settle()
        gate.open()
        _ = await auto.value
        let manualResult = await manual.value
        XCTAssertTrue(manualResult)
        XCTAssertEqual(log.calls, ["auto"])
        XCTAssertFalse(runs.isRunning)
    }

    func testCancelAlsoStopsTheWaitingManualRerun() async {
        // 后台刷新时间到了（cancel）：等着的手动请求拿被停下那次的结果，不再接着跑（PR #151 复核第 4 条）。
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let log = Log()
        let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return !Task.isCancelled } }
        await settle()
        let manual = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        await settle()
        runs.cancel()
        gate.open()
        let autoResult = await auto.value
        let manualResult = await manual.value
        XCTAssertFalse(autoResult)
        XCTAssertFalse(manualResult)
        XCTAssertEqual(log.calls, ["auto"])
        XCTAssertFalse(runs.isRunning)
        // 停下以后再点：照常跑。
        let again = await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("again"); return true }
        XCTAssertTrue(again)
        XCTAssertEqual(log.calls, ["auto", "again"])
    }

    func testOtherOverlapsShareTheRunningResult() async {
        // 自动碰上自动、手动碰上手动、自动碰上手动：都只跑一次，第二个拿第一个的结果。
        for (firstManual, secondManual) in [(false, false), (true, true), (true, false)] {
            let runs = SingleRun<Bool>()
            let gate = Gate()
            let log = Log()
            let first = Task { await runs.run(manual: firstManual, rerunForManual: Self.rerun) { log.calls.append("first"); await gate.wait(); return true } }
            await settle()
            let second = Task { await runs.run(manual: secondManual, rerunForManual: Self.rerun) { log.calls.append("second"); return false } }
            await settle()
            gate.open()
            let firstResult = await first.value
            let secondResult = await second.value
            XCTAssertTrue(firstResult)
            XCTAssertTrue(secondResult, "first manual \(firstManual), second manual \(secondManual)")
            XCTAssertEqual(log.calls, ["first"], "first manual \(firstManual), second manual \(secondManual)")
            XCTAssertFalse(runs.isRunning)
        }
    }

    func testRunsAgainAfterFinishing() async {
        // 跑完以后再来：照常再跑。
        let runs = SingleRun<Bool>()
        let log = Log()
        let first = await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("one"); return false }
        let second = await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("two"); return true }
        XCTAssertFalse(first)
        XCTAssertTrue(second)
        XCTAssertEqual(log.calls, ["one", "two"])
    }

    func testCancelReachesTheRunningBody() async {
        // 后台刷新时间到了（DictAutoUpdate.cancel）：正在跑的那次看得到取消。
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let run = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { await gate.wait(); return !Task.isCancelled } }
        await settle()
        runs.cancel()
        gate.open()
        let result = await run.value
        XCTAssertFalse(result)
    }
}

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

    /// 等到条件成立（最多约 5 秒）：系统忙的时候任务排上得慢，固定让出几次不一定够。
    private func waitUntil(file: StaticString = #filePath, line: UInt = #line, _ condition: () -> Bool) async {
        var tries = 0
        while !condition(), tries < 5000 {
            try? await Task.sleep(nanoseconds: 1_000_000)
            tries += 1
        }
        XCTAssertTrue(condition(), "等了 5 秒还没排上", file: file, line: line)
    }

    func testManualWhileAutoRunningRunsAgainAfterIt() async {
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let log = Log()
        let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return false } }
        await waitUntil { runs.isRunning }
        let manual = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        await waitUntil { runs.waiting == 1 }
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
        await waitUntil { runs.isRunning }
        let first = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        let second = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        await waitUntil { runs.waiting == 2 }
        gate.open()
        _ = await auto.value
        let firstResult = await first.value
        let secondResult = await second.value
        XCTAssertTrue(firstResult)
        XCTAssertTrue(secondResult)
        XCTAssertEqual(log.calls, ["auto", "manual"])
        XCTAssertFalse(runs.isRunning)
    }

    /// 几个手动请求等着同一次自动的：跑完后谁先醒、隔多久醒看系统调度。后醒的醒来时，先醒的那次重跑可能已经跑完了，
    /// 也只能用它的结果，不能再跑一次（CI 偶发 ["auto", "manual", "manual"]，12-09 07 报）。多来几轮，让各种先后都碰上。
    func testManualRerunSharedHoweverLateOthersWake() async {
        for round in 0..<100 {
            let runs = SingleRun<Bool>()
            let gate = Gate()
            let log = Log()
            let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return false } }
            await waitUntil { runs.isRunning }
            let manuals = (0..<4).map { _ in
                Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
            }
            await waitUntil { runs.waiting == 4 }
            gate.open()
            _ = await auto.value
            for manual in manuals {
                let result = await manual.value
                XCTAssertTrue(result, "round \(round)")
            }
            XCTAssertEqual(log.calls, ["auto", "manual"], "round \(round)")
            XCTAssertFalse(runs.isRunning)
        }
    }

    func testManualWhileAutoSucceedsUsesItsResult() async {
        // 自动那次下完了（true）：手动的不再多拉一次清单，用它的结果。
        let runs = SingleRun<Bool>()
        let gate = Gate()
        let log = Log()
        let auto = Task { await runs.run(manual: false, rerunForManual: Self.rerun) { log.calls.append("auto"); await gate.wait(); return true } }
        await waitUntil { runs.isRunning }
        let manual = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return false } }
        await waitUntil { runs.waiting == 1 }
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
        await waitUntil { runs.isRunning }
        let manual = Task { await runs.run(manual: true, rerunForManual: Self.rerun) { log.calls.append("manual"); return true } }
        await waitUntil { runs.waiting == 1 }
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
            await waitUntil { runs.isRunning }
            let second = Task { await runs.run(manual: secondManual, rerunForManual: Self.rerun) { log.calls.append("second"); return false } }
            await waitUntil { runs.waiting == 1 }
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
        await waitUntil { runs.isRunning }
        runs.cancel()
        gate.open()
        let result = await run.value
        XCTAssertFalse(result)
    }
}

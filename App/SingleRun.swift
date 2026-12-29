import Foundation

/// 同一时间只跑一次的活（热门词库自动更新的「查一次、有新版就下」）：在跑的时候又来一次，等那次跑完、用那次的结果。
/// 例外：在跑的是自动检查、这次是手动点的「检查更新」「重试」，自动那次跑完以后，rerunForManual 说它的结果对手动的不算数
/// （低数据模式下自动的只查不下，DictAutoUpdate.perform），就按手动再跑一次。原来直接拿它的结果，手动点了什么都没下（bug #50，0.98 审查 R2）。
/// 自动那次已经下完或者已经失败，手动的就用它的结果，不再多拉一次清单（PR #151 复核第 5 条）。
/// 等着的手动请求有好几个时只多跑一次：先醒的那个开跑，其余的跟着它，不管醒得多晚（重跑记在 rerun 里）。纯逻辑，单元测试用（SingleRunTests）。
@MainActor
final class SingleRun<Value: Sendable> {
    private struct Current {
        let id: Int
        let manual: Bool
        let task: Task<Value, Never>
    }

    private var current: Current?
    private var nextID = 0
    /// cancel() 一次加一：等着的请求醒来看到变了，就不再按手动重跑（PR #151 复核第 4 条）。
    private var cancels = 0
    /// 自动的那次（after 是它的 id）跑完后按手动重跑的那一次：等着同一次自动的手动请求都用它。
    /// 好几个请求等着同一个任务时，跑完后谁先醒、隔多久醒看系统调度：后醒的那个醒来时，先醒的那次重跑可能已经跑完、
    /// current 已经清掉，原来它就当没在跑、又跑一次（CI 偶发 ["auto", "manual", "manual"]，12-09 07 报）。
    private var rerun: (after: Int, task: Task<Value, Never>)?

    /// 有没有正在跑的。
    var isRunning: Bool { current != nil }
    /// 在等正在跑的那次的请求有几个（单元测试用：确认后来的请求都排上了再放行）。
    private(set) var waiting = 0

    func run(manual: Bool, rerunForManual: @escaping @MainActor (Value) -> Bool,
             _ body: @escaping @MainActor () async -> Value) async -> Value {
        if let running = current {
            let cancelsBefore = cancels
            waiting += 1
            let result = await running.task.value
            waiting -= 1
            guard manual, !running.manual, cancels == cancelsBefore, rerunForManual(result) else { return result }
            if let rerun, rerun.after == running.id { return await rerun.task.value }
            // 自动的跑完了（current 在它自己的任务里就清掉了，这里不会又等到它）：按手动的再来一次。
            // 包成一个任务记下来，后醒的直接等它的结果；这期间又有别的开跑了，就和刚来的请求一样等那次。
            let task = Task { @MainActor [self] in await self.run(manual: true, rerunForManual: rerunForManual, body) }
            rerun = (running.id, task)
            return await task.value
        }
        nextID += 1
        let id = nextID
        let task = Task { @MainActor [weak self] () -> Value in
            let result = await body()
            // 在任务里清：等着的请求一醒来看到的就是「没在跑」，不会再等一遍已经跑完的这次。
            if self?.current?.id == id { self?.current = nil }
            return result
        }
        current = Current(id: id, manual: manual, task: task)
        return await task.value
    }

    /// 停下正在跑的那次（后台刷新时间到了）。等着它的请求拿它的结果，不再接着按手动重跑，免得停不干净。
    func cancel() {
        guard let current else { return }
        cancels += 1
        current.task.cancel()
    }
}

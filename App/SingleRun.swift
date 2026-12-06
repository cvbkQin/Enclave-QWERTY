import Foundation

/// 同一时间只跑一次的活（热门词库自动更新的「查一次、有新版就下」）：在跑的时候又来一次，等那次跑完、用那次的结果。
/// 例外：在跑的是自动检查、这次是手动点的「检查更新」「重试」，自动那次跑完以后，rerunForManual 说它的结果对手动的不算数
/// （低数据模式下自动的只查不下，DictAutoUpdate.perform），就按手动再跑一次。原来直接拿它的结果，手动点了什么都没下（bug #50，0.98 审查 R2）。
/// 自动那次已经下完或者已经失败，手动的就用它的结果，不再多拉一次清单（PR #151 复核第 5 条）。
/// 等着的手动请求有好几个时只多跑一次：先轮到的那个开跑，其余的跟着它。纯逻辑，单元测试用（SingleRunTests）。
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

    /// 有没有正在跑的。
    var isRunning: Bool { current != nil }

    func run(manual: Bool, rerunForManual: (Value) -> Bool, _ body: @escaping @MainActor () async -> Value) async -> Value {
        if let running = current {
            let cancelsBefore = cancels
            let result = await running.task.value
            guard manual, !running.manual, cancels == cancelsBefore, rerunForManual(result) else { return result }
            // 自动的跑完了（current 在它自己的任务里就清掉了，这里不会又等到它）：按手动的再来一次。
            return await run(manual: true, rerunForManual: rerunForManual, body)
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

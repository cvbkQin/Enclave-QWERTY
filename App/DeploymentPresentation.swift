import Foundation

/// 两张卡和两个入口共用的判定。只消费已确认的状态，不启动任务或用时间推断结果。
struct DeploymentPresentation {
    enum DictionaryState: Equatable {
        case checking, waiting, running, longWait, interrupted, failed, ready
    }

    enum ModelState: Equatable {
        case absent, downloading, paused, retrying, downloadFailed, verificationFailed
        case verifying, awaitingForeground, awaitingDeployment, deploying(verified: Bool)
        case retained, enabled, off
    }

    let dictionary: DictionaryState
    let model: ModelState
    let blocked: Bool

    enum Heading { case stage, recovering, applyingLatest }

    static func heading(_ trace: RimeDeployment, continuing: Bool) -> Heading {
        if trace.recovering { return .recovering }
        return continuing ? .applyingLatest : .stage
    }

    static func active(trace: RimeDeployment?, longWaiting: Bool, now: Date = Date()) -> DictionaryState {
        guard let trace, trace.running else { return .checking }
        return longWaiting || trace.isLongWait(at: now) ? .longWait : .running
    }

    static func stopped(trace: RimeDeployment?, interruption: RimeDeployment?) -> DictionaryState {
        guard let trace, trace.running, trace.recovering, trace == interruption else { return .failed }
        return .interrupted
    }

    static func savedModel(dictionary: DictionaryState, enabled: Bool, step: GrammarModel.InstallationStep?,
                           matchesPublished: Bool, installFailed: Bool, verified: @autoclosure () -> Bool) -> ModelState {
        if step == .verifying { return .verifying }
        guard enabled else { return .off }
        if dictionary == .failed || dictionary == .interrupted { return .retained }
        if dictionary == .running || dictionary == .longWait {
            return step == .deploying ? .deploying(verified: verified()) : .awaitingDeployment
        }
        if installFailed { return .retained }
        if step == .awaitingForeground { return .awaitingForeground }
        guard dictionary == .ready, step == nil, matchesPublished else { return .awaitingDeployment }
        return .enabled
    }

    /// 部署、收尾与接续之间没有可以安全改变配置的窗口。
    private var modelBusy: Bool {
        switch model {
        case .downloading, .retrying, .verifying, .awaitingDeployment, .awaitingForeground, .deploying: return true
        default: return false
        }
    }

    var canChangeModel: Bool {
        guard !blocked, dictionary == .ready || dictionary == .failed || dictionary == .interrupted else { return false }
        return !modelBusy || model == .downloading || model == .retrying
    }

    /// 首次下载只写暂存文件，可以与不带模型的基础部署并行。换线重下、更新和重试不能走这条路径。
    var canStartFirstDownload: Bool {
        model == .absent && !blocked && (canChangeModel || dictionary == .running || dictionary == .longWait)
    }

    var canStartDeployment: Bool { canChangeModel && !modelBusy }
    var canApplyPending: Bool { dictionary == .waiting && !blocked && !modelBusy }

    var canRetry: Bool { canStartDeployment && (dictionary == .failed || dictionary == .interrupted) }
    var canMaintain: Bool { canStartDeployment && dictionary == .ready }

    var baseOnly: Bool {
        switch model {
        case .absent, .off, .enabled: return false
        default: return true
        }
    }

    enum Summary: Equatable {
        case dictionary(DictionaryState), model(ModelState)
    }

    var summary: Summary {
        if dictionary == .failed || dictionary == .interrupted { return .dictionary(dictionary) }
        switch model {
        case .downloadFailed, .verificationFailed, .retained: return .model(model)
        default: break
        }
        if dictionary == .longWait || dictionary == .running { return .dictionary(dictionary) }
        return baseOnly ? .model(model) : .dictionary(dictionary)
    }

    /// 清单大小和旧请求的总量都不能当作当前响应的长度。
    static func fraction(received: Int64, reported: Int64?) -> Double? {
        guard let reported, reported > 0, received >= 0, received <= reported else { return nil }
        return Double(received) / Double(reported)
    }
}

/// 只显示经过的步骤。重复的前后台打点不重置本步，复用产物时无需补出编译步骤。
struct DeploymentTimeline {
    enum Step: Equatable {
        case files, dictionaries, engine, build, publish

        init?(_ stage: RimeDeployment.Stage) {
            switch stage {
            case .preparing: self = .files
            case .dictionaries: self = .dictionaries
            case .waitingForEngine, .startingEngine: self = .engine
            case .compiling, .finishingEngine: self = .build
            case .validating, .publishing: self = .publish
            // 失败也会收尾。不能因此把失败阶段标成已完成。
            case .finishing, .done, .failed: return nil
            }
        }
    }

    struct Row: Equatable {
        enum Status { case complete, current, failed, pending }
        let step: Step
        let status: Status
        let seconds: Int?
    }

    let total: Int?
    let current: Int?
    let rows: [Row]

    init(_ trace: RimeDeployment, at now: Date, interrupted: Bool = false) {
        let end = trace.running && !interrupted ? now : trace.events.last?.at ?? now
        var previous = trace.startedAt
        var valid = true
        var steps: [(step: Step, start: Date?)] = []
        var stage: RimeDeployment.Stage?
        var stageStart: Date?
        for (index, event) in trace.events.enumerated() {
            if event.at.timeIntervalSince(previous) < 0 { valid = false }
            previous = event.at
            guard event.stage != stage else { continue }
            stage = event.stage
            // 事件环最多保留 48 个点，最早可见的事件未必是该步的起点。
            let start = index == 0 && event.at != trace.startedAt ? nil : event.at
            stageStart = start
            if let step = Step(event.stage), step != steps.last?.step {
                steps.append((step, start))
            }
        }
        func seconds(_ start: Date?, _ finish: Date?) -> Int? {
            guard valid, let start, let finish else { return nil }
            let delta = finish.timeIntervalSince(start)
            guard delta.isFinite, delta >= 0, delta < Double(Int.max) else { return nil }
            return Int(delta)
        }
        if end.timeIntervalSince(previous) < 0 { valid = false }
        total = interrupted ? nil : seconds(trace.startedAt, end)
        current = trace.running && !interrupted ? seconds(stageStart, end) : nil
        var result: [Row] = []
        for (index, item) in steps.enumerated() {
            let last = index == steps.count - 1
            let failed = last && (interrupted || trace.stage == .failed)
            let status: Row.Status = failed ? .failed : last && trace.running ? .current : .complete
            let finish = last ? (interrupted ? nil : end) : steps[index + 1].start
            result.append(Row(step: item.step, status: status, seconds: seconds(item.start, finish)))
        }
        if !interrupted && (stage == .compiling || stage == .finishingEngine) {
            result.append(Row(step: .publish, status: .pending, seconds: nil))
        }
        rows = result
    }
}

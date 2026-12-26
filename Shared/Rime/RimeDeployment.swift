import Foundation

/// 只记固定阶段和时间，不记方案版本（可能含导入词库编号）、路径、输入或系统错误文本。
struct RimeDeployment: Codable, Equatable {
    enum Stage: String, Codable {
        case preparing, dictionaries, waitingForEngine, startingEngine, compiling
        case finishingEngine, validating, publishing, finishing, done, failed
    }

    struct Event: Codable, Equatable {
        let stage: Stage
        let at: Date
        let foreground: Bool
    }

    let round: Int
    let startedAt: Date
    let recovering: Bool
    private(set) var events: [Event] = []

    init(round: Int, foreground: Bool, recovering: Bool = false, at date: Date = Date()) {
        self.round = round
        self.startedAt = date
        self.recovering = recovering
        record(.preparing, foreground: foreground, at: date)
    }

    var stage: Stage { events.last?.stage ?? .preparing }
    var running: Bool { stage != .done && stage != .failed }

    mutating func record(_ stage: Stage, foreground: Bool, at date: Date = Date()) {
        guard running, events.last?.stage != stage || events.last?.foreground != foreground else { return }
        if events.count == 48 { events.removeFirst() }
        events.append(Event(stage: stage, at: date, foreground: foreground))
    }

    func elapsed(at date: Date = Date()) -> TimeInterval {
        max(0, (running ? date : events.last?.at ?? date).timeIntervalSince(startedAt))
    }

    /// 只作提醒。引擎没有可安全取消编译的接口，等原调用返回前不释放执行权。
    static let longWait: TimeInterval = 120
    func isLongWait(at date: Date = Date()) -> Bool { running && elapsed(at: date) >= Self.longWait }
}

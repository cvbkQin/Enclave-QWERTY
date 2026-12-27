// Synthetic faults for history_loss.py. No real app group, user content or model.
/// Forces one ordering or one short failure after the result has been accepted.
enum Loss {
    private static let thread = "test.t147.loss"
    private static let never = DispatchSemaphore(value: 0)
    private static var quotaUnconfirmed = false
    /// Ordinary refreshes fail, on the history writer's thread or while the quota is written.
    static var denied: Bool { scenario == "refreshFails" && onHistoryThread || quotaUnconfirmed }
    /// The App's latest change has not reached this process.
    static var stale: Bool { scenario == "staleVersion" && onHistoryThread }
    private static var onHistoryThread: Bool { Thread.current.threadDictionary[thread] != nil }

    static func inHistory() {
        switch scenario {
        case "suspended": never.wait() // The extension is stopped before the queue gets a turn.
        case "countFails": precondition(Ordering.counted.wait(timeout: .now() + 5) == .success)
        case "appChange": app(scenario)
        case "refreshFails", "sideWrite", "staleVersion": Thread.current.threadDictionary[thread] = true
        default: break
        }
    }

    /// Quota values reached the store, but refreshing it fails until the count is finished.
    static func afterSet(_ key: String) {
        if scenario == "countFails", key == "aiAccess.usesCount" { quotaUnconfirmed = true }
    }

    static func afterCount() { quotaUnconfirmed = false }

    /// The trial reminder is written without the lock when a keyboard appears.
    static func afterRead() {
        if scenario == "sideWrite", onHistoryThread {
            Thread.current.threadDictionary.removeObject(forKey: thread)
            AIAccess.markReminderShown()
        }
    }
}

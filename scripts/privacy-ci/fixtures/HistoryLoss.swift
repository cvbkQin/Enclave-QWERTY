// Synthetic faults for history_loss.py. No real app group, user content or model.
/// Forces one ordering or one short failure after the result has been accepted.
enum Loss {
    private static let thread = "test.t147.loss"
    private static let never = DispatchSemaphore(value: 0)
    /// The pinned preference domain cannot be read for a moment.
    static var exactDenied = false
    /// Both ordinary refreshes fail, on the history writer's thread only.
    static var denied: Bool { scenario == "refreshFails" && onHistoryThread }
    private static var onHistoryThread: Bool { Thread.current.threadDictionary[thread] != nil }

    static func inHistory() {
        switch scenario {
        case "suspended": never.wait() // The extension is stopped before the queue gets a turn.
        case "countFails": precondition(Ordering.counted.wait(timeout: .now() + 5) == .success)
        case "refreshFails", "sideWrite": Thread.current.threadDictionary[thread] = true
        default: break
        }
    }

    /// Quota values reached the store, but the check that follows cannot confirm them.
    static func afterSet(_ key: String) {
        if scenario == "countFails", key == "aiAccess.usesCount" { exactDenied = true }
    }

    static func afterCount() { exactDenied = false }

    /// The trial reminder is written without the lock when a keyboard appears.
    static func afterExactRead() -> Bool {
        if scenario == "sideWrite", onHistoryThread {
            Thread.current.threadDictionary.removeObject(forKey: thread)
            AIAccess.markReminderShown()
        }
        return true
    }
}

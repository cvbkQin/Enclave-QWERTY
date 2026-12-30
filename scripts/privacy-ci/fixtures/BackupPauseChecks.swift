// 仅隔离偏好、内存本机标志和合成发送，沿用实际键盘入口、申请/交付许可和会话保存。
publishes = true
let first = "a.invalid", second = "b.invalid"
let routesAndReads = [("polish", 32), ("ask", 32), ("center", 32), ("wait", 48), ("independent", 32)]
for (action, originalReads) in routesAndReads {
    let route = action == "independent" ? "ask" : action
    for event in ["daily", "retryOnce", "backup", "confirm", "cancel", "stale", "noBackupThenRetry"] {
        let m = fresh(route)
        if action == "independent" {
            SettingsStore.stored.separateAnswer = true
            SettingsStore.stored.answerBaseURL = "https://" + second
            ConsentStore.grant(second, retaining: first)
            m.reload()
        }
        let target = action == "independent" ? second : first
        let permit = AIWithdrawal.capture([target])!
        let request = SessionStore.requestContext(permit: permit)!
        let original = ConsentStore.records
        let policy = PrivacyConsent.agreedVersion
        let before = AIWithdrawal.read()!
        Keychain.reads = 0
        Keychain.writes = 0
        publicationAttempt = 0
        if event == "daily" {
            await m.dispatch(route)
            check(LLMClient.calls.count == 1 && AIAccess.uses == 1 && Keychain.reads <= originalReads &&
                  Keychain.writes == 0 && publicationAttempt == 0, m, action, event)
            print("T149 daily", action, "reads", Keychain.reads, "writes", Keychain.writes)
            continue
        }
        let retry = event == "retryOnce" || event == "noBackupThenRetry"
        failedAttempts = retry ? 1 : 2
        Keychain.writable = event != "noBackupThenRetry"
        let oldView = SharedStorage.defaults.values
        var outcome: AIWithdrawal.Result = .changed
        Role.app {
            AIWithdrawal.hold(.interfaces)
            outcome = AIWithdrawal.pause(.interfaces, expected: before)
            AIWithdrawal.release(.interfaces) // 重开后没有发起者的进程内状态。
        }
        let persisted = AIWithdrawal.read()?.interfaces?.phase == .choosing
        let saved = SharedStorage.defaults.values
        if event == "stale" { SharedStorage.defaults.values = oldView }
        var deliveries = 0
        _ = permit.perform(at: target) { deliveries += 1 }
        let oldBlocked = !permit.valid && !SessionStore.save(EditSession(mode: .polish, original: "late"), request: request)
        await m.dispatch(route)
        let appBlocked = AIWithdrawal.appPermit("https://" + target) == nil
        let stopped = deliveries == 0 && appBlocked && oldBlocked && LLMClient.calls.isEmpty &&
            BuiltinAPI.debits == 0 && AIAccess.uses == 0 && AIHistory.records == 0
        let verified: Bool
        if case .verified = outcome { verified = true } else { verified = false }
        check(stopped && publicationAttempt == 2 && Keychain.writes == 1 && verified == retry && persisted == retry &&
              (retry || (outcome == .notSaved && Keychain.pending != nil)) &&
              PrivacyConsent.isAgreed && PrivacyConsent.agreedVersion == policy && original == ConsentStore.records,
              m, action, event)
        SharedStorage.defaults.values = saved
        if !stopped { continue }

        // 备用标志不触发通用重置。只有原范围的暂停真正发布后才可完成或取消。
        Role.app {
            precondition(!SharedPrivacyLock.history.recover { fatalError("unexpected reset") })
            if !retry {
                guard case .verified = AIWithdrawal.pause(.interfaces, expected: before) else { fatalError("retry") }
            }
            let choice = AIWithdrawal.Choice(.interfaces, in: AIWithdrawal.read()!)!
            let confirm = event == "confirm"
            guard case .verified = AIWithdrawal.finish(choice, withdraw: confirm) else { fatalError("finish") }
            precondition(AIWithdrawal.finish(choice, withdraw: !confirm) == .changed)
            precondition(PrivacyConsent.isAgreed && ConsentStore.records == (confirm ? [] : original))
            if confirm { ConsentStore.grant(target) }
        }
        check(Keychain.pending == nil && !permit.valid && AIWithdrawal.capture([target]) != nil &&
              LLMClient.calls.isEmpty && ConsentStore.isConsented(target), m, action, "restored-\(event)")
    }
}
print("T149 backup pause \(checks - failures)/\(checks)")
// 读不到、格式异常和原通用中断均不得被识别为新的备用暂停，也不能被它覆盖。
for value in [nil, UUID().uuidString, "ai-pause-v1:interfaces:bad", "ai-pause-v1:other:" + UUID().uuidString] {
    _ = fresh("polish")
    let original = AIWithdrawal.read()!
    let permit = AIWithdrawal.capture([first])!
    Keychain.pending = value
    Keychain.readable = value != nil
    Keychain.writes = 0
    Role.app { precondition(AIWithdrawal.pause(.interfaces, expected: original) == .unknown) }
    precondition(AIWithdrawal.read() == nil && !permit.valid && !SharedPrivacyLock.history.isCurrent)
    precondition(Keychain.writes == 0 && Keychain.pending == value)
}
print("T149 backup marker isolation 4/4")
exit(failures == 0 ? 0 : 1)

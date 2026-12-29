// 真实暂停与最终决定，只有内存偏好、临时目录和计数闭包。无网络或系统钥匙串。
var publicationAttempt = 0, failPublication = -1, loseAck = -1
publishes = true
let host = "a.invalid"
func pauseAll() -> AIWithdrawal.Choice {
    var choice: AIWithdrawal.Choice?
    Role.app {
        let initial = AIWithdrawal.read()!
        guard case .verified(let next) = AIWithdrawal.pause(.all, expected: initial),
              let ticket = AIWithdrawal.Choice(.all, in: next) else { fatalError("pause not verified") }
        choice = ticket
    }
    return choice!
}
for route in ["polish", "ask", "center", "wait"] {
    for event in ["confirm", "cancel", "reopen", "frozen", "stale", "before", "after", "grant"] {
        let model = fresh(route)
        let defaults = SharedStorage.defaults
        let permit = AIWithdrawal.capture([host], needsConsent: true)!
        let appPermit = AIWithdrawal.appPermit("https://a.invalid/v1")!
        let pending = EditSession(mode: .polish, original: "测试")
        let request = SessionStore.requestContext(permit: permit)!
        let old = defaults.values
        var deliveries = 0
        if event == "before" { precondition(permit.perform(at: host) { deliveries += 1 }) }
        let choice = pauseAll()
        let paused = defaults.values
        precondition(AIWithdrawal.read()?.global?.phase == .choosing)
        precondition(!permit.valid && !appPermit.valid && AIWithdrawal.appPermit("https://a.invalid/v1") == nil)
        if event == "frozen" {
            defaults.values = old
            precondition(AIWithdrawal.read() == nil && !permit.valid)
        }
        await model.dispatch(route)
        precondition(LLMClient.calls.isEmpty && AIHistory.records == 0 && BuiltinAPI.debits == 0)
        defaults.values = paused
        if event == "grant" {
            PrivacyConsent.agree()
            precondition(AIWithdrawal.read()?.global?.phase == .choosing)
        }
        Role.app {
            let current = AIWithdrawal.Choice(.all, in: AIWithdrawal.read()!)!
            let ticket = event == "reopen" ? current : choice
            let withdraw = event == "confirm"
            guard case .verified(let state) = AIWithdrawal.finish(ticket, withdraw: withdraw) else { fatalError("finish") }
            precondition(state.global?.phase == (withdraw ? .withdrawn : .restored))
            precondition(PrivacyConsent.isAgreed != withdraw)
            precondition(AIWithdrawal.finish(ticket, withdraw: !withdraw) == .changed)
            if withdraw { PrivacyConsent.agree() }
        }
        if event == "stale" {
            let later = pauseAll()
            Role.app {
                precondition(AIWithdrawal.finish(choice, withdraw: false) == .changed)
                guard case .verified = AIWithdrawal.finish(later, withdraw: false) else { fatalError("newer choice") }
            }
        }
        // 完成、重授或取消都不替暂停前的检查续权。
        precondition(!permit.perform(at: host) { deliveries += 1 })
        precondition(!appPermit.perform(at: host) { deliveries += 1 })
        precondition(deliveries == (event == "before" ? 1 : 0))
        precondition(!SessionStore.save(pending, request: request) && AIHistory.records == 0)
        precondition(!permit.stamp.validLocked)
        model.dismissGate()
        await model.dispatch(route)
        check(AIAccess.uses == 1 && UsageStats.success == 1 && BuiltinAPI.debits == 1 && AIHistory.records == 1 && LLMClient.calls.count == 1, model, route, event)
    }
}
// 同主机不同显式端口、完全独立、共用地址、未使用的地址，均走生产锁和授权。
for second in ["a.invalid:8443", "b.invalid"] {
    for event in ["cancel", "reopen", "withdraw", "globalCancel", "globalWithdraw", "frozen", "changed"] {
        for route in ["polish", "ask", "center", "wait"] {
            let model = fresh(route)
            SettingsStore.stored.separateAnswer = true
            SettingsStore.stored.answerBaseURL = "https://" + second
            ConsentStore.grant(second, retaining: host)
            model.reload()
            let d = SharedStorage.defaults, old = d.values
            let a = AIWithdrawal.capture([host], needsConsent: true)!
            let b = AIWithdrawal.capture([second], needsConsent: true)!
            let both = AIWithdrawal.capture([host, second], needsConsent: true)!
            let app = AIWithdrawal.appPermit("https://a.invalid/v1")!
            let scope = AIWithdrawal.Scope.address(host)
            var selection: AIWithdrawal.Choice!
            Role.app {
                guard case .verified(let paused) = AIWithdrawal.pause(scope, expected: AIWithdrawal.read()!) else {
                    fatalError("missing verified address pause")
                }
                selection = AIWithdrawal.Choice(scope, in: paused)
            }
            let saved = d.values
            if event == "frozen" {
                d.values = old
                precondition(!a.valid && !both.valid && !b.valid && AIWithdrawal.read() == nil)
                d.values = saved
            }
            precondition(!a.valid && !both.valid && b.valid && !app.valid && PrivacyConsent.isAgreed)
            precondition(!a.perform(at: host) { fatalError("stale main") })
            precondition(!both.perform(at: second) { fatalError("handoff") })
            precondition(!b.perform(at: host) { fatalError("retarget") })
            var calls = 0
            precondition(b.perform(at: second) { calls += 1 } && calls == 1)
            await model.dispatch(route)
            let independent = route == "ask"
            let expected = independent ? 1 : 0
            check(LLMClient.calls.count == expected && AIAccess.uses == expected && AIHistory.records == expected
                  && BuiltinAPI.debits == expected, model, route, event)
            if event.hasPrefix("global") {
                let global = pauseAll()
                Role.app {
                    precondition(AIWithdrawal.finish(selection, withdraw: false) == .changed)
                    guard case .verified = AIWithdrawal.finish(global, withdraw: event == "globalWithdraw") else {
                        fatalError("global finish")
                    }
                    if event == "globalWithdraw" { PrivacyConsent.agree() }
                    precondition(AIWithdrawal.finish(selection, withdraw: false) == .changed)
                }
                precondition(!b.valid && AIWithdrawal.capture([second], needsConsent: true) != nil)
                precondition(AIWithdrawal.capture([host], needsConsent: true) == nil)
            }
            if event == "changed" {
                Role.app { SharedPrivacyLock.history.change { PrivacyConsent.invalidateRequestsLocked() } }
                Role.app { precondition(AIWithdrawal.finish(selection, withdraw: false) == .changed) }
            }
            Role.app {
                let current = AIWithdrawal.Choice(scope, in: AIWithdrawal.read()!)!
                guard case .verified = AIWithdrawal.finish(current, withdraw: event == "withdraw") else {
                    fatalError("address finish")
                }
                precondition(AIWithdrawal.finish(current, withdraw: false) == .changed)
                if event == "withdraw" {
                    precondition(!ConsentStore.isConsented(host) && AIWithdrawal.appPermit("https://a.invalid") == nil)
                    ConsentStore.grant(host, retaining: second)
                }
            }
            precondition(!a.valid && !both.valid && !app.valid && ConsentStore.isConsented(second))
            precondition(AIWithdrawal.capture([host], needsConsent: true) != nil)
            if !event.hasPrefix("global") && event != "changed" { precondition(b.valid) }
        }
    }
}
// 丢失回执、最后提交失败或首次失败。没有可见信号的负对照绝不计作已阻断。
var noSignal = 0
for scope in [AIWithdrawal.Scope.all, .address(host)] {
    for event in ["missing", "lostPause", "lostWithdraw", "lostCancel", "failedChoice", "failedWithdraw", "failedCancel"] {
        let m = fresh("polish")
        let old = AIWithdrawal.capture([host], needsConsent: true)!
        publicationAttempt = 0
        failPublication = event == "missing" ? 1 : event == "failedChoice" ? 2 : event.hasPrefix("failed") ? 3 : -1
        loseAck = event == "lostPause" ? 1 : event.hasPrefix("lost") ? 3 : -1
        let initial = AIWithdrawal.read()!
        Role.app {
            AIWithdrawal.hold(scope)
            let first = AIWithdrawal.pause(scope, expected: initial)
            if event == "missing" {
                precondition(first == .notSaved && AIWithdrawal.read() == initial && !old.valid)
                // 模拟一个从未收到任何变化的独立读取者，仅观察是否仍能发起。
                AIWithdrawal.release(scope)
                if old.perform(at: host, { noSignal += 1 }) { precondition(noSignal > 0) }
                return
            }
            if event == "lostPause" {
                precondition(first == .unknown)
                AIWithdrawal.release(scope)
            } else {
                guard case .verified = first else { fatalError("pause") }
            }
            let choice = AIWithdrawal.Choice(scope, in: AIWithdrawal.read()!)!
            let withdrawing = !event.hasSuffix("Cancel")
            let outcome = AIWithdrawal.finish(choice, withdraw: withdrawing)
            if event.hasPrefix("failed") {
                precondition(outcome == .notSaved && !old.valid)
                let current = AIWithdrawal.read()!
                if event != "failedChoice" {
                    precondition(current[scope]?.phase == (withdrawing ? .withdrawing : .restoring))
                    precondition(AIWithdrawal.finish(choice, withdraw: !withdrawing) == .changed)
                } else {
                    precondition(current[scope]?.phase == .choosing)
                }
                guard case .verified = AIWithdrawal.finish(choice, withdraw: withdrawing) else { fatalError("retry") }
            } else if event != "lostPause" {
                precondition(outcome == .unknown)
            }
            precondition(AIWithdrawal.read()?[scope]?.phase == (withdrawing ? .withdrawn : .restored))
            precondition(!old.valid && !old.perform(at: host) { fatalError("old request") })
            precondition(AIWithdrawal.capture([host], needsConsent: true) == nil ? withdrawing : !withdrawing)
        }
        if event != "missing" { check(LLMClient.calls.isEmpty && AIAccess.uses == 0, m, "decision", event) }
    }
}
print("T149 withdrawal \(checks - failures)/\(checks); no-signal residual allowed \(noSignal)/2 (excluded)")
exit(failures == 0 ? 0 : 1)

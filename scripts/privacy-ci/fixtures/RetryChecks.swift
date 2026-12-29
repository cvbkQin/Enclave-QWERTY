publishes = true
for route in ["polish", "ask", "center", "wait"] {
    for event in ["normal", "429", "503", "partial", "denied", "cancel", "access", "privacy", "regrant",
                  "address", "change", "clear", "lateAddress", "independent", "independentChange", "addressAgain", "withdrawOther", "replacedBeforeRetry"] {
        let m = fresh(route)
        let independent = event.hasPrefix("independent")
        if independent && route != "ask" { continue }
        if independent {
            SettingsStore.stored.separateAnswer = true
            SettingsStore.stored.answerBaseURL = "https://b.invalid"
            ConsentStore.grant("b.invalid", retaining: "a.invalid")
            m.reload()
        }
        if event == "withdrawOther" { ConsentStore.grant("other.invalid", retaining: "a.invalid") }
        LLMClient.mode = event
        var waited = false
        LLMClient.inBackoff = {
            waited = true
            Role.app {
                switch event {
                case "withdrawOther": ConsentStore.revoke("other.invalid")
                case "replacedBeforeRetry":
                    PrivacyConsent.revoke()
                    PrivacyConsent.agree()
                case "privacy": PrivacyConsent.revoke()
                case "regrant": PrivacyConsent.revoke(); PrivacyConsent.agree()
                case "address": ConsentStore.revoke("a.invalid")
                case "addressAgain": ConsentStore.revoke("a.invalid"); ConsentStore.grant("a.invalid")
                case "clear": SharedPrivacyLock.history.change { SessionStore.revokeLocked() }
                case "access": m.controller?.hasFullAccess = false
                case "cancel": m.stop()
                case "change": SharedPrivacyLock.history.change { SettingsStore.stored.baseURL = "https://c.invalid" }
                case "independentChange": SharedPrivacyLock.history.change { SettingsStore.stored.answerBaseURL = "https://c.invalid" }
                default: break
                }
            }
        }
        await m.dispatch(route)
        let ok = ["normal", "429", "503", "independent", "withdrawOther"].contains(event)
        let attempts = ok || event == "lateAddress" ? 2 : 1
        let expected = Array(repeating: independent ? "https://b.invalid" : "https://a.invalid/v1", count: attempts)
        check(waited == !["partial", "denied"].contains(event) && LLMClient.calls == expected
              && BuiltinAPI.debits == 1 && AIAccess.uses == (ok ? 1 : 0) && AIHistory.records == (ok ? 1 : 0)
              && (m.session?.current != nil) == ok && !m.isRunning, m, route, event)
        LLMClient.inBackoff = nil
    }
}
// 旧按钮和帮回等待不得借用重新授予的许可。
for revoked in [true, false] {
    let waiting = fresh("wait")
    waiting.tap("wait")
    await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
    let didWait = waiting.helpWait != nil
    if revoked { Role.app { PrivacyConsent.revoke(); PrivacyConsent.agree() } }
    LLMClient.mode = "first"
    waiting.runHelpWait()
    await waiting.task?.value
    check(didWait && LLMClient.calls.count == (revoked ? 0 : 1), waiting, "wait", "old generation")
    let failed = fresh("polish")
    LLMClient.mode = "denied"
    await failed.dispatch("polish")
    if revoked { Role.app { PrivacyConsent.revoke(); PrivacyConsent.agree() } }
    LLMClient.mode = "first"
    failed.retryLastRun()
    await failed.task?.value
    check(LLMClient.calls.count == (revoked ? 1 : 2), failed, "retry", "old generation")
}
print("T149 transport \(checks - failures)/\(checks)")
exit(failures == 0 ? 0 : 1)

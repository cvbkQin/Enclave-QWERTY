// T149 新口径。空地址名单不能给主 App 放行，自动识意先用 A，只有转交才问 B。
publishes = true
let primary = "a.invalid", secondary = "b.invalid:8443"
for action in ["polish", "ask", "wait", "center", "independent"] {
    let route = action == "independent" ? "ask" : action
    let m = fresh(route)
    SettingsStore.stored.separateAnswer = ["center", "independent"].contains(action)
    SettingsStore.stored.answerBaseURL = "https://" + secondary
    ConsentStore.grant(secondary, retaining: primary)
    let policy = PrivacyConsent.agreedVersion
    let original = AIWithdrawal.capture([primary])!
    Role.app { ConsentStore.revoke() }
    m.reload()
    check(PrivacyConsent.isAgreed && PrivacyConsent.agreedVersion == policy && ConsentStore.records.isEmpty
          && !original.valid, m, action, "all removed")
    check(AIWithdrawal.appPermit("https://a.invalid/v1") == nil, m, action, "empty app permit")
    await m.dispatch(route)
    check(LLMClient.calls.isEmpty && m.gate != nil, m, action, "ask first")
    m.acceptConsent()
    if route == "wait" {
        await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
        if m.helpWait != nil { m.runHelpWait() }
    }
    await m.task?.value
    let requested = action == "independent" ? secondary : primary
    check(ConsentStore.records.map(\.endpoint) == [requested] && LLMClient.calls.count == 1 && m.gate == nil,
          m, action, "only actual address")
}
for event in ["allow", "cancel", "same", "revoke", "switched", "sameHostOtherPort"] {
    let m = fresh("center")
    let target = event == "same" ? primary : event == "sameHostOtherPort" ? primary + ":9443" : secondary
    SettingsStore.stored.separateAnswer = true
    SettingsStore.stored.answerBaseURL = "https://" + target
    m.reload()
    LLMClient.output = "问答\n合成结果"
    m.tap("center")
    if event != "same" {
        for _ in 0..<1000 where m.gate == nil && m.isRunning {
            try? await Task.sleep(nanoseconds: 1_000_000)
        }
        precondition(m.handoffConsent && m.gate == .consent(endpoint: target, previous: nil, purpose: .answer))
        precondition(LLMClient.calls == [SettingsStore.stored.baseURL] && !ConsentStore.isConsented(target))
        switch event {
        case "cancel": m.dismissGate()
        case "revoke":
            Role.app { ConsentStore.revoke() }
            m.acceptConsent()
        case "switched":
            SettingsStore.stored.answerBaseURL = "https://elsewhere.invalid"
            m.acceptConsent()
        default: m.acceptConsent(); m.acceptConsent()
        }
    }
    await m.task?.value
    let success = ["allow", "same", "sameHostOtherPort"].contains(event)
    let expected = [SettingsStore.stored.baseURL] + (success ? ["https://" + target] : [])
    check(LLMClient.calls == expected && ConsentStore.isConsented(target) == success
          && AIHistory.records == (success ? 1 : 0) && AIAccess.uses == (success ? 1 : 0)
          && ConsentStore.isConsented(primary) == (event != "revoke"), m, "handoff", event)
}
print("T149 all endpoints \(checks - failures)/\(checks)")
exit(failures == 0 ? 0 : 1)

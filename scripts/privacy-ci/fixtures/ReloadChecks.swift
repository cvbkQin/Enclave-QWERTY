// 固定 05 的两个交错点。保留同一份存储，换一个全新模型，按实际输入内容匹配。
publishes = true
let primary = "a.invalid", second = "b.invalid:8443"
var earlyTotal = 0, historyTotal = 0
@MainActor func withdraw(_ event: String) {
    Role.app {
        guard case .verified(let paused) = AIWithdrawal.pause(.interfaces, expected: AIWithdrawal.read()!) else {
            fatalError("pause")
        }
        if event == "pause" { return }
        let choice = AIWithdrawal.Choice(.interfaces, in: paused)!
        guard case .verified = AIWithdrawal.finish(choice, withdraw: event != "cancel") else { fatalError("finish") }
        if event == "regrant" {
            ConsentStore.grant(primary)
            ConsentStore.grant(second, retaining: primary)
        }
    }
}
for event in ["normal", "pause", "withdraw", "cancel", "regrant", "different", "delete", "clear",
              "replace", "previous", "completed", "other"] {
    var reloaded = 0, premature = 0, unexpectedHistory = 0
    for point in 0..<2 {
        for action in ["polish", "ask", "wait", "center", "independent"] {
            let route = action == "independent" ? "ask" : action
            let m = fresh(route)
            if action == "independent" {
                SettingsStore.stored.separateAnswer = true
                SettingsStore.stored.answerBaseURL = "https://" + second
                ConsentStore.grant(second, retaining: primary)
                m.reload()
            }
            if event == "previous" {
                let first = Model()
                first.reload()
                let output = LLMClient.output
                LLMClient.output = "先前已交付"
                await first.dispatch("polish")
                precondition(first.session?.current == "先前已交付" && SessionStore.load() == first.session)
                LLMClient.output = output
                m.reload()
            }
            let previous = SessionStore.load()
            let initial = AIAccess.uses, recorded = AIHistory.records
            var expected = previous
            var reached = false
            inspectResult = { pos, candidate in
                guard pos == point else { return }
                precondition(!reached && candidate.current == "合成结果")
                reached = true
                if SessionStore.load() != previous { premature += 1 }
                switch event {
                case "normal", "completed": break
                case "delete", "clear", "other":
                    let id = event == "delete" ? candidate.historyID! : event == "other" ? "other" : nil
                    Role.app { SharedPrivacyLock.history.change { SessionStore.revokeLocked(id: id) } }
                case "replace":
                    var newer = EditSession(mode: .polish, original: m.host)
                    newer.append("新会话")
                    precondition(SessionStore.save(newer))
                    expected = newer
                default: withdraw(event)
                }
            }
            await m.dispatch(route)
            inspectResult = { _, _ in }
            let accepted = ["normal", "completed", "other"].contains(event)
            if accepted { expected = m.session }
            if event == "completed" { withdraw("withdraw") }
            let next = Model()
            next.host = event == "different" ? "另一个输入框" : m.host
            next.reload()
            next.dropSession(unlessItBelongsTo: next.host, keepingUnsureReply: true)
            if next.session?.current == "合成结果" { reloaded += 1 }
            let success = initial + (accepted ? 1 : 0)
            if AIHistory.records != recorded + (accepted || event == "replace" ? 1 : 0) { unexpectedHistory += 1 }
            check(reached && LLMClient.calls.count == initial + 1 && UsageStats.success == success &&
                  AIAccess.uses == success && (m.session?.current == "合成结果") == accepted &&
                  next.session == expected && SessionStore.load() == expected,
                  m, action, "reload-\(point)-\(event)")
        }
    }
    print("T149 reload", event, "candidate", reloaded, "/10 early", premature, "extra history", unexpectedHistory)
    earlyTotal += premature
    historyTotal += unexpectedHistory
}
print("T149 reload \(checks - failures)/\(checks) early \(earlyTotal) extra history \(historyTotal)")
// 拒绝写入新修订号时，上一次成功的内容和计次必须保持原样。
let denied = fresh("polish")
await denied.dispatch("polish")
let saved = SessionStore.load()!
SharedStorage.defaults.rejectRevision = true
LLMClient.output = "不应交付"
await denied.dispatch("polish")
let reopened = Model()
reopened.reload()
precondition(LLMClient.calls.count == 2 && AIAccess.uses == 1 && UsageStats.success == 1 &&
             AIHistory.records == 1 && denied.session == saved && reopened.session == saved)
print("T149 rejected revision preserved previous result")
exit(failures == 0 && earlyTotal == 0 && historyTotal == 0 ? 0 : 1)

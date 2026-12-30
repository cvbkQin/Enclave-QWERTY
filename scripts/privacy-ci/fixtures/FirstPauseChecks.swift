// 05 首次暂停反例。两种角色全在同一离线夹具内，只有发起者知道本地停止。
// T149_REQUIRE_STOP=1 要求未能发布时也零交付，保留独立的失败判据。
publishes = true
let strict = ProcessInfo.processInfo.environment["T149_REQUIRE_STOP"] == "1"
var residual = 0
for event in ["normal", "paused", "lostAck", "retry", "missing"] {
    var appOld = 0, keyboardOld = 0, starts = 0, uses = 0, records = 0
    for action in ["polish", "ask", "wait", "center", "independent"] {
        let route = action == "independent" ? "ask" : action
        let m = fresh(route)
        let endpoint = action == "independent" ? "b.invalid" : "a.invalid"
        if action == "independent" {
            SettingsStore.stored.separateAnswer = true
            SettingsStore.stored.answerBaseURL = "https://" + endpoint
            ConsentStore.grant(endpoint, retaining: "a.invalid")
            m.reload()
        }
        let old = AIWithdrawal.capture([endpoint])!
        publicationAttempt = 0
        failPublication = event == "missing" || event == "retry" ? 1 : -1
        failedAttempts = failPublication == 1 ? 2 : 0
        Keychain.writable = failPublication != 1
        loseAck = event == "lostAck" ? 1 : -1
        Role.app {
            if event != "normal" {
                let initial = AIWithdrawal.read()!
                AIWithdrawal.hold(.interfaces)
                var outcome = AIWithdrawal.pause(.interfaces, expected: initial)
                if failPublication == 1 {
                    precondition(outcome == .notSaved && AIWithdrawal.read() == initial)
                    if event == "retry" {
                        failedAttempts = 0
                        outcome = AIWithdrawal.pause(.interfaces, expected: initial)
                    }
                }
                switch event {
                case "missing": precondition(outcome == .notSaved)
                case "lostAck": precondition(outcome == .unknown)
                default: guard case .verified = outcome else { fatalError("pause") }
                }
            }
            _ = old.perform(at: endpoint) { appOld += 1 }
        }
        _ = old.perform(at: endpoint) { keyboardOld += 1 }
        await m.dispatch(route)
        starts += LLMClient.calls.count
        uses += AIAccess.uses
        records += AIHistory.records
        Role.app { AIWithdrawal.release(.interfaces) }
    }
    print("T149 first pause", event, "app", appOld, "keyboard", keyboardOld, "new", starts,
          "uses", uses, "history", records)
    let expected = event == "normal" ? 5 : 0
    precondition(appOld == expected)
    if event == "missing" {
        residual = keyboardOld + starts + uses + records
    } else {
        precondition([keyboardOld, starts, uses, records].allSatisfy { $0 == expected })
    }
}
if residual != 0 { print("T149 BLOCKED: first pause not published, stale reader (excluded from passes)") }
exit(strict && residual != 0 ? 1 : 0)

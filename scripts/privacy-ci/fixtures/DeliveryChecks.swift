// 沿用许可核验前、核验后两个时点。此时应只能看到先前已成功保存的会话。
publishes = true
for event in ["normal", "pause", "clear", "replace", "other"] {
    for point in 0..<2 {
        for route in ["polish", "ask", "wait", "center"] {
            let model = fresh(route)
            var previous = EditSession(mode: .polish, original: model.host)
            previous.append("先前结果")
            precondition(SessionStore.save(previous))
            var reached = false
            boundary = { position in
                guard position == point else { return }
                precondition(!reached && SessionStore.load()?.current != nil)
                precondition(SessionStore.load() == previous)
                reached = true
                Role.app {
                    switch event {
                    case "pause":
                        let state = AIWithdrawal.read()!
                        guard case .verified = AIWithdrawal.pause(.interfaces, expected: state) else { fatalError("pause") }
                    case "clear": SharedPrivacyLock.history.change { SessionStore.revokeLocked() }
                    case "replace":
                        var newer = EditSession(mode: .polish, original: "replacement")
                        newer.append("new")
                        precondition(SessionStore.save(newer))
                    case "other": SharedPrivacyLock.history.change { SessionStore.revokeLocked(id: "other") }
                    default: break
                    }
                }
            }
            await model.dispatch(route)
            let expected = event == "normal" || event == "other" ? 1 : 0
            check(reached && LLMClient.calls.count == 1 && UsageStats.success == expected &&
                  AIAccess.uses == expected && (model.session?.current == "合成结果") == (expected == 1),
                  model, route, "after-save-\(point)-\(event)")
            boundary = { _ in }
        }
    }
}
print("T149 delivery \(checks - failures)/\(checks)")
exit(failures == 0 ? 0 : 1)

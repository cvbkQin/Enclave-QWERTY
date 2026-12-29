// Retain the transport loop, the model, and the actual flock. No real device storage.
let files = FileManager.default
let cases = ["polish", "ask", "wait", "center", "separate"]
let scratch = SharedStorage.folder
func accessMode(_ file: URL, _ mode: Int) {
    try! files.setAttributes([.posixPermissions: mode], ofItemAtPath: file.path)
}
func simulate(_ event: String, endpoint: String) {
    let d = SharedStorage.defaults, old = SharedStorage.defaults.values
    let denied = event.hasPrefix("full") || event.hasPrefix("timer")
    let broken = event == "fullLock"
    if denied {
        if broken {
            try! files.removeItem(at: lockFile)
            try! files.createDirectory(at: lockFile, withIntermediateDirectories: false)
        } else { accessMode(lockFile, 0o400) }
        if files.fileExists(atPath: versionFile.path) { accessMode(versionFile, 0o400) }
        accessMode(scratch, 0o500)
    }
    Role.app {
        switch event {
        case "normal", "domainNil": break
        case "otherDelete":
            SharedPrivacyLock.history.change { SessionStore.revokeLocked(id: "other") }
        case "returnAddress", "timerRegrant":
            ConsentStore.revoke(endpoint)
            ConsentStore.grant(endpoint, retaining: endpoint == "a.invalid" ? "b.invalid" : "a.invalid")
        case "fullAddress", "fullAddressRecover", "mixedAddress", "timerAddress", "saveAddress":
            ConsentStore.revoke(endpoint)
            precondition(!ConsentStore.isConsented(endpoint))
        default:
            PrivacyConsent.revoke()
            precondition(!PrivacyConsent.isAgreed)
        }
        if denied {
            accessMode(scratch, 0o700)
            if broken { try! files.removeItem(at: lockFile) }
            else { accessMode(lockFile, 0o600) }
            if files.fileExists(atPath: versionFile.path) { accessMode(versionFile, 0o600) }
            if event.hasSuffix("Recover") || broken {
                _ = SharedPrivacyLock.history.recover {
                    PrivacyConsent.resetLocked()
                    ConsentStore.revokeLocked()
                    SessionStore.revokeLocked()
                }
            }
        }
    }
    if denied { d.values = old }
    if event.hasPrefix("mixed") {
        let new = d.values
        d.values = old
        for key in ["history.stateVersion", "history.completedVersion"] { d.values[key] = new[key] }
        d.snapshot = d.values
    }
    if event == "domainNil" { d.noDomain = true }
}
let realSleep = CommandLine.arguments[2] == "sleep"
let events = realSleep ? ["timer", "timerRecover", "timerAddress", "timerRegrant", "otherDelete", "normal"] :
    ["normal", "domainNil", "full", "fullRecover", "fullAddress", "fullAddressRecover", "fullLock",
     "mixed", "mixedAddress", "returnAddress", "saveAddress"]
for start in realSleep ? ["published"] : ["none", "legacy", "published"] {
    let prior = checks, errors = failures
    for route in cases {
        for event in events {
            let independent = route == "separate"
            let endpoint = independent ? "b.invalid" : "a.invalid"
            let action = independent ? "ask" : route
            publishes = start == "published"
            let model = fresh(action)
            if independent {
                SettingsStore.stored.separateAnswer = true
                SettingsStore.stored.answerBaseURL = "https://b.invalid"
                ConsentStore.grant(endpoint, retaining: "a.invalid")
                model.reload()
            }
            let d = SharedStorage.defaults
            d.syncOK = false
            if start == "legacy" {
                let v = UUID().uuidString
                try Data(v.utf8).write(to: versionFile)
                d.set(v, forKey: "history.stateVersion")
            }
            let deadline = Date()
            var fired = false
            let change: @MainActor () -> Void = {
                simulate(event, endpoint: endpoint)
                fired = true
            }
            LLMClient.mode = realSleep ? "sleep" : "first"
            LLMClient.onStream = nil
            if realSleep {
                LLMClient.onStream = { DispatchQueue.main.asyncAfter(deadline: .now() + 0.13) { change() } }
            } else if event == "returnAddress" { LLMClient.onStream = change }
            else if event == "saveAddress" { beforeCommit = change }
            else { change() }
            await model.dispatch(action)
            let sent = realSleep || ["normal", "domainNil", "returnAddress", "saveAddress"].contains(event)
            let ok = ["normal", "domainNil", "otherDelete"].contains(event)
            let attempts = realSleep && ok ? 2 : (sent ? 1 : 0)
            let expected = Array(repeating: independent ? "https://b.invalid" : "https://a.invalid/v1", count: attempts)
            check(fired && LLMClient.calls == expected && BuiltinAPI.debits == (sent ? 1 : 0)
                  && AIAccess.uses == (ok ? 1 : 0) && AIHistory.records == (ok ? 1 : 0)
                  && (model.session?.current != nil) == ok && (!realSleep || Date().timeIntervalSince(deadline) > 1.4),
                  model, route, start + "-" + event)
            beforeCommit = nil
            try? files.removeItem(at: lockFile)
            try? files.removeItem(at: scratch.appendingPathComponent(".history.interrupted"))
        }
    }
    print("T149 review", realSleep ? "1.5s" : start, checks - prior - failures + errors, "/", checks - prior)
}
exit(failures == 0 ? 0 : 1)

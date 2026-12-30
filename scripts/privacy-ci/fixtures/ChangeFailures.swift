let files = FileManager.default
for route in ["polish", "ask", "wait", "center"] {
    for event in ["normal", "legacy", "stale", "known", "first", "noLock", "noLockKnown",
                  "noLockFirst", "noPublish", "noDelete", "address", "mixed", "mixedAddress", "fresh"] {
        publishes = ["known", "noLockKnown", "noDelete", "address", "normal", "mixed", "mixedAddress"].contains(event)
        let m = fresh(route)
        let d = SharedStorage.defaults
        d.syncOK = false
        let old = d.values
        if event != "legacy" { Role.app { _ = SharedPrivacyLock.history.recover { PrivacyConsent.resetLocked() } } }
        let blocked = ["known", "first", "address", "noDelete"].contains(event)
        let noLock = event.hasPrefix("noLock")
        let noVersion = event == "noPublish" || event == "noLockFirst"
        if noLock {
            try files.removeItem(at: lockFile)
            try files.createDirectory(at: lockFile, withIntermediateDirectories: false)
        }
        if noVersion {
            try files.createDirectory(at: versionFile, withIntermediateDirectories: false)
        }
        let previous = try? Data(contentsOf: versionFile)
        if blocked { try files.setAttributes([.posixPermissions: 0o500], ofItemAtPath: SharedStorage.folder.path) }
        if !["normal", "legacy"].contains(event) {
            Role.app {
                if event == "address" || event == "mixedAddress" { ConsentStore.revoke("a.invalid") }
                else { PrivacyConsent.revoke() }
            }
            if event == "address" || event == "mixedAddress" { precondition(!ConsentStore.isConsented("a.invalid")) }
            else { precondition(d.integer(forKey: "privacy.agreedVersion") == 0) }
            let current = d.values
            d.values = old
            if event == "mixed" || event == "mixedAddress" {
                d.values["history.stateVersion"] = current["history.stateVersion"]
            }
            if event == "fresh" {
                d.values = current
                Role.app { PrivacyConsent.agree() }
            }
        }
        if blocked {
            precondition((try? Data(contentsOf: versionFile)) == previous)
            try files.setAttributes([.posixPermissions: 0o700], ofItemAtPath: SharedStorage.folder.path)
        }
        if noVersion { try? files.removeItem(at: versionFile) }
        if noLock { try files.removeItem(at: lockFile) }
        await m.dispatch(route)
        let accepted = ["normal", "legacy", "fresh"].contains(event)
        let count = accepted ? 1 : 0
        check(LLMClient.calls.count == count && BuiltinAPI.debits == count && AIAccess.uses == count
              && AIHistory.records == count && (m.session?.current != nil) == accepted, m, route, event)
        // Separate installations must not inherit each other's lock contents.
        try? files.removeItem(at: lockFile)
        try? files.removeItem(at: SharedStorage.folder.appendingPathComponent(".history.interrupted"))
    }
}
print("T149 publication \(checks - failures)/\(checks)")
let baseline = checks, errors = failures
for route in ["polish", "ask", "wait", "center"] {
    for event in ["bothPrivacy", "bothAddress", "bothGeneration", "missingDomain", "readOnlyAll", "afterInterruption"] {
        publishes = true
        let m = fresh(route)
        let d = SharedStorage.defaults
        d.syncOK = false
        let old = d.values
        let versionBefore = try Data(contentsOf: versionFile)
        if event == "readOnlyAll" {
            for f in [lockFile, versionFile] { try files.setAttributes([.posixPermissions: 0o400], ofItemAtPath: f.path) }
            try files.setAttributes([.posixPermissions: 0o500], ofItemAtPath: SharedStorage.folder.path)
            Role.app(unseen: true) { PrivacyConsent.revoke() }
        } else if event == "afterInterruption" {
            try files.removeItem(at: lockFile)
            try files.createDirectory(at: lockFile, withIntermediateDirectories: false)
            Role.app { PrivacyConsent.revoke() }
            try files.removeItem(at: lockFile)
            Role.app {
                precondition(SharedPrivacyLock.history.recover { PrivacyConsent.resetLocked(); ConsentStore.revokeLocked() })
                precondition(!PrivacyConsent.isAgreed)
                PrivacyConsent.agree()
                ConsentStore.grant("a.invalid")
            }
        } else if event == "missingDomain" {
            d.snapshot = [:]
            Role.app { _ = SharedPrivacyLock.history.recover { fatalError("transient read reset valid permission") } }
        } else {
            Role.app {
                if event == "bothAddress" { ConsentStore.revoke("a.invalid") }
                else if event == "bothGeneration" { SharedPrivacyLock.history.change { SessionStore.revokeLocked() } }
                else { PrivacyConsent.revoke() }
            }
            d.snapshot = d.values
            d.values = old
            for key in ["history.stateVersion", "history.completedVersion"] { d.values[key] = d.snapshot?[key] }
        }
        await m.dispatch(route)
        let n = event == "afterInterruption" ? 1 : 0
        check(LLMClient.calls.count == n && AIAccess.uses == n && BuiltinAPI.debits == n, m, route, event)
        if event == "readOnlyAll" {
            try files.setAttributes([.posixPermissions: 0o700], ofItemAtPath: SharedStorage.folder.path)
            for f in [lockFile, versionFile] { try files.setAttributes([.posixPermissions: 0o600], ofItemAtPath: f.path) }
        }
        if event == "missingDomain" {
            d.snapshot = nil
            m.dismissGate()
            await m.dispatch(route)
            check(LLMClient.calls.count == 1 && (try? Data(contentsOf: versionFile)) == versionBefore, m, route, "domain restored")
        }
    }
}
print("T149 publication edges \(checks - baseline - failures + errors)/\(checks - baseline)")
exit(failures == 0 ? 0 : 1)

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
    }
}
print("T149 publication \(checks - failures)/\(checks)")
exit(failures == 0 ? 0 : 1)

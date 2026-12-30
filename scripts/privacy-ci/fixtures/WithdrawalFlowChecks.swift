// 主 App 的真实确认状态模型，替身仅计数词库停止动作。
@MainActor final class AppRouter {
    var stoppedDownloads = 0
    func finishWithdrawal() { stoppedDownloads += 1 }
}

@MainActor func settle(_ flow: WithdrawalFlow) async {
    for _ in 0..<3000 where flow.busy != nil { try? await Task.sleep(nanoseconds: 1_000_000) }
    precondition(flow.busy == nil)
}

publishes = true
var passed = 0
for scope in [AIWithdrawal.Scope.all, .interfaces] {
    for event in ["normal", "dismiss", "failedPause", "lostPause", "lostCancel", "lostWithdraw",
                  "failedCancel", "failedWithdraw", "double", "stale", "vanished"] {
        _ = fresh("polish")
        Role.keyboard = false
        let router = AppRouter(), flow = WithdrawalFlow()
        publicationAttempt = 0
        failPublication = event == "failedPause" ? 1 : event.hasPrefix("failed") ? 3 : -1
        failedAttempts = event == "failedPause" ? 2 : 0
        Keychain.writable = event != "failedPause"
        loseAck = event == "lostPause" ? 1 : event.hasPrefix("lost") ? 3 : -1
        flow.enter()
        flow.perform(.pause, scope: scope, router: router)
        if event == "dismiss" { flow.leave() }
        await settle(flow)
        if event == "failedPause" {
            precondition(flow.sheet == nil && flow.issues[scope] == .unsaved && router.stoppedDownloads == 0)
            failedAttempts = 0
            flow.perform(.pause, scope: scope, router: router)
            await settle(flow)
        }
        if event == "lostPause" {
            precondition(flow.sheet == nil && flow.issues[scope] == .unknown(.pause))
            let before = publicationAttempt
            flow.perform(.check, scope: scope, router: router)
            await settle(flow)
            precondition(publicationAttempt == before && router.stoppedDownloads == 0)
            flow.review(scope)
        }
        if event == "dismiss" {
            precondition(flow.sheet == nil)
            flow.enter()
            flow.review(scope)
        }
        let first = flow.sheet!
        let revoke = !event.hasSuffix("Cancel")
        if event == "vanished" {
            let saved = SharedStorage.defaults.values
            SharedStorage.defaults.values["history.completedVersion"] = "missing"
            flow.validate(first)
            precondition(flow.sheet == nil && flow.issues[scope] == .changed)
            SharedStorage.defaults.values = saved
            flow.decide(first, withdraw: false, router: router)
            flow.decide(first, withdraw: true, router: router)
            precondition(flow.busy == nil)
            flow.perform(.check, scope: scope, router: router)
            await settle(flow)
            flow.review(scope)
            precondition(first.id != flow.sheet?.id)
        }
        if event == "stale" {
            flow.leave()
            flow.enter()
            flow.review(scope)
            precondition(first.id != flow.sheet?.id)
            flow.decide(first, withdraw: false, router: router)
            precondition(flow.busy == nil && flow.sheet != nil)
        }
        flow.decide(flow.sheet!, withdraw: revoke, router: router)
        flow.decide(first, withdraw: !revoke, router: router)
        await settle(flow)
        if event == "lostWithdraw" || event == "lostCancel" {
            precondition(flow.issues[scope] != nil && flow.result == nil)
            let before = publicationAttempt
            flow.perform(.check, scope: scope, router: router)
            await settle(flow)
            precondition(before == publicationAttempt)
        }
        if event == "failedWithdraw" || event == "failedCancel" {
            precondition(flow.issues[scope] == .incomplete(first.choice, revoke))
            flow.perform(.finish(first.choice, revoke), scope: scope, router: router)
            await settle(flow)
        }
        precondition(flow.result?.withdrawn == revoke && flow.issues[scope] == nil && flow.sheet == nil)
        precondition(router.stoppedDownloads == (scope == .all && revoke ? 1 : 0))
        precondition(PrivacyConsent.isAgreed == (scope != .all || !revoke))
        precondition(ConsentStore.records.isEmpty == (scope == .interfaces && revoke))
        Role.keyboard = true
        passed += 1
    }
}
print("T149 withdrawal flow", passed, "passed")

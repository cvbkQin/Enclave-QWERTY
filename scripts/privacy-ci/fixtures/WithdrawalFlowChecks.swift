// 主 App 的真实确认状态模型，替身仅计数词库停止动作。
@MainActor final class AppRouter {
    var privacyAgreed = true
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
        if scope == .all {
            precondition(flow.policyOutcome == (revoke ? WithdrawalCopy.withdrawn : WithdrawalCopy.restoredAll))
        } else {
            precondition(flow.policyOutcome == nil)
        }
        precondition(router.stoppedDownloads == (scope == .all && revoke ? 1 : 0))
        precondition(PrivacyConsent.isAgreed == (scope != .all || !revoke))
        precondition(ConsentStore.records.isEmpty == (scope == .interfaces && revoke))
        Role.keyboard = true
        passed += 1
    }
}
print("T149 withdrawal flow", passed, "passed")

// 仅保存备用保护时重建页面。保留政策、词库资格、历史和原来的授权集合。
var reserveChecks = 0
for scope in [AIWithdrawal.Scope.interfaces, .all] {
    for event in ["cancel", "confirm", "lost", "cleanup", "otherScope", "empty"] {
        _ = fresh("polish")
        Role.keyboard = false
        let router = AppRouter(), first = WithdrawalFlow()
        if event == "empty" { ConsentStore.revoke() }
        let original = ConsentStore.records
        var prior = EditSession(mode: .polish, original: "synthetic")
        prior.append("delivered")
        precondition(SessionStore.save(prior))
        let policy = PrivacyConsent.agreedVersion
        let old = AIWithdrawal.appPermit("https://a.invalid")
        let stamp = AIWithdrawal.read()!.stamp
        publicationAttempt = 0
        failPublication = -1
        failedAttempts = 2
        loseAck = -1
        first.enter()
        first.perform(.pause, scope: scope, router: router)
        await settle(first)
        precondition(first.issues[scope] == .unsaved && first.sheet == nil && publicationAttempt == 2)
        first.leave()
        AIWithdrawal.release(scope)
        let reserve = Keychain.pending
        precondition(reserve != nil && AIWithdrawal.read()?.block == .unknown)
        precondition(!SharedPrivacyLock.history.recover { fatalError("must preserve policy") })
        precondition(PrivacyConsent.isAgreed && PrivacyConsent.agreedVersion == policy)
        precondition(AIWithdrawal.appPermit("https://a.invalid") == nil && old?.valid != true)
        ConsentStore.grant("b.invalid", expecting: stamp)
        precondition(ConsentStore.records == original && SessionStore.load() == prior)
        let reopened = WithdrawalFlow()
        reopened.enter()
        precondition(reopened.issues[scope] == .unsaved && reopened.sheet == nil)
        if event == "otherScope", scope == .interfaces {
            guard case .verified(let state) = AIWithdrawal.pause(.all, expected: AIWithdrawal.read()!) else { fatalError() }
            let global = AIWithdrawal.Choice(.all, in: state)!
            guard case .verified = AIWithdrawal.finish(global, withdraw: false) else { fatalError() }
            precondition(Keychain.pending == reserve && AIWithdrawal.appPermit("https://a.invalid") == nil)
            reopened.enter()
        }
        if event == "lost" { loseAck = publicationAttempt + 1 }
        reopened.perform(.pause, scope: scope, router: router)
        await settle(reopened)
        if event == "lost" {
            precondition(reopened.issues[scope] == .unknown(.pause) && reopened.sheet == nil)
            reopened.perform(.check, scope: scope, router: router)
            await settle(reopened)
            reopened.review(scope)
        }
        guard let sheet = reopened.sheet else { fatalError("no fresh sheet") }
        if event == "cleanup" { Keychain.removable = false }
        let withdraw = event == "confirm"
        reopened.decide(sheet, withdraw: withdraw, router: router)
        await settle(reopened)
        if event == "cleanup" {
            precondition(Keychain.pending == reserve && reopened.result == nil && old?.valid != true)
            Keychain.removable = true
            reopened.perform(.check, scope: scope, router: router)
            await settle(reopened)
            precondition(reopened.issues[scope] == .incomplete(sheet.choice, false))
            reopened.perform(.finish(sheet.choice, false), scope: scope, router: router)
            await settle(reopened)
        }
        let policyOff = withdraw && scope == .all
        precondition(reopened.result?.withdrawn == withdraw && Keychain.pending == nil)
        precondition(old?.valid != true && PrivacyConsent.isAgreed != policyOff)
        precondition(ConsentStore.records == (withdraw && !policyOff ? [] : original))
        precondition(SessionStore.load() == prior && router.stoppedDownloads == (policyOff ? 1 : 0))
        precondition(LLMClient.calls.isEmpty && AIAccess.uses == 0)
        Role.keyboard = true
        reserveChecks += 1
    }
}
print("T149 reserve flow", reserveChecks, "passed")

// 取消政策撤回后，只有接口状态也允许时才能宣告恢复。覆盖原页面及重建页面。
var crossChecks = 0, wrongRestores = 0
for scenario in ["reserve", "unsaved", "choosing", "withdrawn", "normal"] {
    for reopen in [false, true] {
        if reopen && scenario == "unsaved" { continue } // 完全未保存且重开后无新信息，仍由 FirstPauseChecks 单列。
        _ = fresh("polish")
        Role.keyboard = false
        let router = AppRouter(), start = WithdrawalFlow()
        let target = "https://a.invalid"
        let original = ConsentStore.records
        publicationAttempt = 0
        failPublication = -1
        loseAck = -1
        failedAttempts = ["reserve", "unsaved"].contains(scenario) ? 2 : 0
        Keychain.writable = scenario != "unsaved"
        start.enter()
        if scenario != "normal" {
            start.perform(.pause, scope: .interfaces, router: router)
            await settle(start)
            if scenario == "withdrawn" {
                start.decide(start.sheet!, withdraw: true, router: router)
                await settle(start)
                precondition(start.result?.withdrawn == true && ConsentStore.records.isEmpty)
            }
            if scenario == "choosing" { start.leave(); start.enter() }
        }
        let hold = Keychain.pending
        if scenario == "reserve" { precondition(hold != nil) }
        if reopen {
            start.leave()
            AIWithdrawal.release(.interfaces)
        }
        let flow = reopen ? WithdrawalFlow() : start
        flow.enter()
        flow.perform(.pause, scope: .all, router: router)
        await settle(flow)
        flow.decide(flow.sheet!, withdraw: false, router: router)
        await settle(flow)
        let reads = Keychain.reads
        let title = flow.policyOutcome
        precondition(Keychain.reads == reads)
        let expected: String? = scenario == "normal" ? WithdrawalCopy.restoredAll
            : scenario == "choosing" ? WithdrawalCopy.paused : nil
        if title != expected {
            print("unexpected policy outcome", scenario, reopen, "restored", title == WithdrawalCopy.restoredAll)
            wrongRestores += 1
        }
        precondition(flow.state?.global?.phase == .restored && PrivacyConsent.isAgreed)
        precondition((AIWithdrawal.appPermit(target) != nil) == (scenario == "normal"))
        if scenario != "unsaved" {
            Role.keyboard = true
            precondition((AIWithdrawal.capture(["a.invalid"]) != nil) == (scenario == "normal"))
            Role.keyboard = false
        }
        precondition(Keychain.pending == hold && router.stoppedDownloads == 0)
        precondition(ConsentStore.records == (scenario == "withdrawn" ? [] : original))
        if scenario == "reserve" || scenario == "unsaved" {
            precondition(flow.issues[.interfaces] == .unsaved && flow.sheet == nil)
        }
        precondition(LLMClient.calls.isEmpty && AIHistory.records == 0 && AIAccess.uses == 0)
        AIWithdrawal.release(.interfaces)
        Role.keyboard = true
        crossChecks += 1
    }
}
print("T149 cross-scope", crossChecks - wrongRestores, "/", crossChecks)
if wrongRestores > 0 { exit(1) }

// 待核对时上下两处使用一致的结论。分别在原页面和同一流程重新进入后取消政策撤回。
var pendingChecks = 0, conflicts = 0
for event in ["pause", "changed", "withdrawIntent", "restoreIntent", "withdrawn", "restored"] {
    for reenter in [false, true] {
        for verifyPolicy in [false, true] {
            _ = fresh("polish")
            Role.keyboard = false
            let router = AppRouter(), flow = WithdrawalFlow()
            publicationAttempt = 0
            failPublication = -1
            failedAttempts = 0
            loseAck = event == "pause" ? 1 : event.hasSuffix("Intent") ? 2 : 3
            flow.enter()
            flow.perform(.pause, scope: .interfaces, router: router)
            await settle(flow)
            if event == "changed" {
                let saved = SharedStorage.defaults.values
                let sheet = flow.sheet!
                SharedStorage.defaults.values["history.completedVersion"] = "missing"
                flow.validate(sheet)
                precondition(flow.sheet == nil && flow.issues[.interfaces] == .changed)
                SharedStorage.defaults.values = saved
            } else if event != "pause" {
                flow.decide(flow.sheet!, withdraw: event.hasPrefix("withdraw"), router: router)
                await settle(flow)
            }
            let problem = flow.issues[.interfaces]
            precondition(problem != nil && flow.sheet == nil)
            if reenter { flow.leave(); flow.enter() }
            loseAck = verifyPolicy ? publicationAttempt + 3 : -1
            flow.perform(.pause, scope: .all, router: router)
            await settle(flow)
            flow.decide(flow.sheet!, withdraw: false, router: router)
            await settle(flow)
            if verifyPolicy {
                precondition(flow.issues[.all] != nil && flow.result == nil)
                flow.perform(.check, scope: .all, router: router)
                await settle(flow)
            }
            precondition(flow.state?.global?.phase == .restored && flow.issues[.all] == nil)
            precondition(flow.issues[.interfaces] == problem && flow.sheet == nil)
            let reads = Keychain.reads
            let (label, detail, button) = interfaceHints(flow)
            precondition(button == WithdrawalCopy.recheck && label != nil && label != WithdrawalCopy.paused)
            precondition(detail == (event == "changed" ? WithdrawalCopy.invalid : WithdrawalCopy.risk))
            if flow.policyOutcome != nil { conflicts += 1 }
            precondition(Keychain.reads == reads)
            let before = publicationAttempt
            flow.perform(.check, scope: .interfaces, router: router)
            await settle(flow)
            precondition(publicationAttempt == before && flow.policyOutcome == nil)
            if event != "withdrawn" && event != "restored" {
                let followUp = event == "withdrawIntent" ? WithdrawalCopy.retryWithdraw :
                    event == "restoreIntent" ? WithdrawalCopy.retryRestore : WithdrawalCopy.review
                let (next, _, action) = interfaceHints(flow)
                precondition(next == WithdrawalCopy.paused && action == followUp)
            }
            precondition(PrivacyConsent.isAgreed && router.stoppedDownloads == 0)
            precondition(LLMClient.calls.isEmpty && AIAccess.uses == 0 && AIHistory.records == 0)
            precondition((AIWithdrawal.appPermit("https://a.invalid") != nil) == (event == "restored"))
            Role.keyboard = true
            precondition((AIWithdrawal.capture(["a.invalid"]) != nil) == (event == "restored"))
            pendingChecks += 1
        }
    }
}
print("T149 pending status", pendingChecks - conflicts, "/", pendingChecks)
if conflicts > 0 { exit(1) }

// 明确未保存后再次进入，当前不可读应先核对。实际点击页面提取的命令，不能提前写入。
var unreadableCases = 0, unreadableFailures = 0
for scope in [AIWithdrawal.Scope.interfaces, .all] {
    for backup in [false, true] {
        for event in ["same", "stillUnreadable", "previous", "choosing", "withdrawing", "restoring", "withdrawn", "restored"] {
            _ = fresh("polish")
            Role.keyboard = false
            let router = AppRouter(), flow = WithdrawalFlow()
            publicationAttempt = 0
            failPublication = -1
            loseAck = -1
            if event == "previous" {
                // 上一次已经取消过，本次写入失败后仍读到那一次的终态，不代表本次已恢复。
                failedAttempts = 0
                guard case .verified(let state) = AIWithdrawal.pause(scope, expected: AIWithdrawal.read()!),
                      case .verified = AIWithdrawal.finish(AIWithdrawal.Choice(scope, in: state)!, withdraw: false)
                    else { fatalError("prior decision") }
                publicationAttempt = 0
            }
            failedAttempts = 2
            Keychain.writable = backup
            flow.enter()
            flow.perform(.pause, scope: scope, router: router)
            await settle(flow)
            precondition(flow.issues[scope] == .unsaved && (Keychain.pending != nil) == backup)
            precondition(withdrawalControl(flow, scope, router).button == WithdrawalCopy.retryPause)
            flow.leave()
            Keychain.readable = false
            flow.enter()
            precondition(flow.state == nil && flow.sheet == nil)
            router.privacyAgreed = false
            precondition((withdrawalControl(flow, scope, router).tap == nil) == (scope == .interfaces))
            router.privacyAgreed = true
            let row = withdrawalControl(flow, scope, router)
            let correctAction = row.label == WithdrawalCopy.changed && row.detail == WithdrawalCopy.invalid &&
                row.button == WithdrawalCopy.recheck && row.tap != nil
            failedAttempts = 0
            if event != "stillUnreadable" { Keychain.readable = true }
            let finished = event == "withdrawn" || event == "restored"
            if finished || ["choosing", "withdrawing", "restoring"].contains(event) {
                // 页面尚未核对时，另一份有效操作已经发布了更新的暂停或用户选择。
                guard case .verified(let state) = AIWithdrawal.pause(scope, expected: AIWithdrawal.read()!)
                    else { fatalError("new pause") }
                if event != "choosing" {
                    let choice = AIWithdrawal.Choice(scope, in: state)!
                    if !finished { failPublication = publicationAttempt + 2 }
                    let decision = AIWithdrawal.finish(choice, withdraw: event.hasPrefix("withdraw"))
                    if finished {
                        guard case .verified = decision else { fatalError("new decision") }
                    } else {
                        precondition(decision == .notSaved)
                    }
                }
            }
            let writes = publicationAttempt, marker = Keychain.pending, markerWrites = Keychain.writes
            row.tap?()
            let checking = flow.status == WithdrawalCopy.checking
            await settle(flow)
            if event == "stillUnreadable" {
                let again = withdrawalControl(flow, scope, router)
                precondition(flow.state == nil && again.button == WithdrawalCopy.recheck)
                Keychain.readable = true
                again.tap?()
                await settle(flow)
            }
            let next = withdrawalControl(flow, scope, router)
            let expected: String
            switch event {
            case "choosing": expected = WithdrawalCopy.review
            case "withdrawing": expected = WithdrawalCopy.retryWithdraw
            case "restoring": expected = WithdrawalCopy.retryRestore
            default: expected = WithdrawalCopy.retryPause
            }
            precondition(publicationAttempt == writes && Keychain.pending == marker && Keychain.writes == markerWrites)
            precondition(flow.sheet == nil && flow.result == nil && router.stoppedDownloads == 0)
            precondition(PrivacyConsent.isAgreed == !(scope == .all && event == "withdrawn"))
            precondition(ConsentStore.records.isEmpty == (scope == .interfaces && event == "withdrawn"))
            precondition(LLMClient.calls.isEmpty && AIAccess.uses == 0 && AIHistory.records == 0)
            let correctNext = finished
                ? flow.issues[scope] == nil && flow.currentChoice(scope) == nil && next.button != WithdrawalCopy.retryPause
                : next.button == expected && next.tap != nil
            if !correctAction || !checking || !correctNext {
                print("wrong retry", scope, backup, event, "check", correctAction && checking, "next", correctNext)
                unreadableFailures += 1
            } else if !finished && expected == WithdrawalCopy.retryPause {
                precondition(AIWithdrawal.locallyStopped)
                next.tap?()
                await settle(flow)
                precondition(flow.sheet?.choice.scope == scope && publicationAttempt == writes + 1)
            } else if !finished {
                next.tap?()
                await settle(flow)
                if event == "choosing" {
                    precondition(flow.sheet?.choice.scope == scope && publicationAttempt == writes)
                } else {
                    precondition(flow.result?.withdrawn == (event == "withdrawing"))
                }
            }
            AIWithdrawal.release(scope)
            Role.keyboard = true
            unreadableCases += 1
        }
    }
}
print("T149 retry after unreadable", unreadableCases - unreadableFailures, "/", unreadableCases)
if unreadableFailures > 0 { exit(1) }

// 核对刚读到新的政策撤回终态。原路由可能尚未获知，不能借用旧缓存显示同意或允许操作。
var cacheFailures = 0, cacheChecks = 0
for backup in [false, true] {
    for stale in [false, true] {
        _ = fresh("polish")
        Role.keyboard = false
        let router = AppRouter(), flow = WithdrawalFlow()
        publicationAttempt = 0
        failPublication = -1
        failedAttempts = 2
        loseAck = -1
        Keychain.writable = backup
        flow.enter()
        flow.perform(.pause, scope: .all, router: router)
        await settle(flow)
        precondition(flow.issues[.all] == .unsaved)
        flow.leave()
        Keychain.readable = false
        flow.enter()
        let first = withdrawalControl(flow, .all, router)
        precondition(first.button == WithdrawalCopy.recheck && first.tap != nil)
        precondition(policyPage(flow, router) == (WithdrawalCopy.needsCheck, false, true))
        Keychain.readable = true
        failedAttempts = 0
        guard case .verified(let state) = AIWithdrawal.pause(.all, expected: AIWithdrawal.read()!),
              case .verified = AIWithdrawal.finish(AIWithdrawal.Choice(.all, in: state)!, withdraw: true)
        else { fatalError("separate policy withdrawal") }
        router.privacyAgreed = stale
        let writes = publicationAttempt, markers = Keychain.writes
        first.tap?()
        await settle(flow)
        precondition(!PrivacyConsent.isAgreed && flow.state?.global?.phase == .withdrawn && flow.issues[.all] == nil)
        let reads = Keychain.reads
        let page = policyPage(flow, router)
        let disabled = withdrawalControl(flow, .interfaces, router).tap == nil
        if page != (WithdrawalCopy.basic, false, false) || !disabled {
            cacheFailures += 1
            print("stale policy display", backup, stale, page.version, page.withdraw, disabled)
        }
        precondition(Keychain.reads == reads && publicationAttempt == writes && Keychain.writes == markers)
        precondition(router.privacyAgreed == stale && router.stoppedDownloads == 0 && flow.result == nil)
        precondition(AIWithdrawal.appPermit("https://a.invalid") == nil && LLMClient.calls.isEmpty)
        // 新的明确同意在重新读取后才反映在页面上。
        PrivacyConsent.agree()
        router.privacyAgreed = true
        flow.enter()
        let agreed = policyPage(flow, router)
        precondition(agreed.version && agreed.withdraw && agreed.summary == L("已同意", "Agreed", "同意済み"))
        precondition(withdrawalControl(flow, .interfaces, router).tap != nil)
        precondition(LLMClient.calls.isEmpty && AIAccess.uses == 0 && AIHistory.records == 0)
        Role.keyboard = true
        cacheChecks += 1
    }
}
print("T149 policy display", cacheChecks - cacheFailures, "/", cacheChecks)
if cacheFailures > 0 { exit(1) }

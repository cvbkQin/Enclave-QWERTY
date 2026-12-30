// 授权变化在保存会话之后、历史队列真正写入之前。使用隔离套件与合成记录。
let action = ProcessInfo.processInfo.environment["T149_CASE"]!
let host = "example.invalid", other = "example.invalid:8443"
PrivacyConsent.agree()
ConsentStore.grant(host)
ConsentStore.grant(other, retaining: host)
let scope: AIWithdrawal.Scope = action.contains("global") ? .all : .interfaces
let endpoints: Set<String> = action.contains("joint") ? [host, other] : action.contains("independentB") ? [other] : [host]
// 任一路暂停都让旧请求的延迟写入作废。
let permit = AIWithdrawal.capture(endpoints)!
let pending = SessionStore.requestContext(permit: permit)!
var session = EditSession(mode: .polish, original: "sample")
session.append("synthetic")
var barrier = AIHistory.pauseWrites()
var deliveries = 0
precondition(SessionStore.save(session, request: pending, publish: { deliveries += 1 }))
precondition(deliveries == 1)
let later = SessionStore.requestContext(permit: permit)!
var rejected = session
rejected.append("never delivered")
if action.contains("recover") {
    SharedStorage.reachable = false
    barrier.signal()
    _ = AIHistory.load()
    SharedStorage.reachable = true
    precondition(SessionStore.unrecordedRevision != nil)
    barrier = AIHistory.pauseWrites()
    AIHistory.recoverLater()
}
if action.contains("backup") {
    // 沿用原授权快照，只有本机的备用标志可见。
    Keychain.pending = "ai-pause-v1:\(scope.rawValue):\(UUID().uuidString)"
    precondition(PrivacyConsent.isAgreed && !permit.valid)
} else {
    guard case .verified(let state) = AIWithdrawal.pause(scope, expected: AIWithdrawal.read()!) else { fatalError("pause") }
    if !action.contains("pending") {
        let choice = AIWithdrawal.Choice(scope, in: state)!
        guard case .verified = AIWithdrawal.finish(choice, withdraw: action.contains("confirm")) else { fatalError("finish") }
    }
}
barrier.signal()
let count = AIHistory.load().count
precondition(count == 0)
// 已交付的会话仍可用。迟到的下一版不许覆盖它，也不能留下可供恢复的旧结果。
precondition(!SessionStore.save(rejected, request: later, publish: { deliveries += 1 }))
precondition(deliveries == 1 && SessionStore.load() == session)
AIHistory.recoverLater()
AIHistory.recover()
precondition(AIHistory.load().count == count && SessionStore.load() == session)
print("T149 delayed write", action, "passed")

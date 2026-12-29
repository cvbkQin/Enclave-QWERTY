// 授权变化在保存会话之后、历史队列真正写入之前。使用隔离套件与合成记录。
let action = ProcessInfo.processInfo.environment["T149_CASE"]!
let host = "example.invalid", other = "example.invalid:8443"
PrivacyConsent.agree()
ConsentStore.grant(host)
ConsentStore.grant(other, retaining: host)
let scope: AIWithdrawal.Scope = action.contains("global") ? .all : .address(host)
let endpoints: Set<String> = action.contains("joint") ? [host, other] : action.contains("independentB") ? [other] : [host]
let independent = endpoints == [other] && scope != .all
let permit = AIWithdrawal.capture(endpoints, needsConsent: true)!
let pending = SessionStore.requestContext(permit: permit)!
var session = EditSession(mode: .polish, original: "sample")
session.append("synthetic")
var barrier = AIHistory.pauseWrites()
precondition(SessionStore.save(session, request: pending))
if action.contains("recover") {
    SharedStorage.reachable = false
    barrier.signal()
    _ = AIHistory.load()
    SharedStorage.reachable = true
    precondition(SessionStore.unrecordedRevision != nil)
    barrier = AIHistory.pauseWrites()
    AIHistory.recoverLater()
}
guard case .verified(let state) = AIWithdrawal.pause(scope, expected: AIWithdrawal.read()!) else { fatalError("pause") }
if !action.contains("pending") {
    let choice = AIWithdrawal.Choice(scope, in: state)!
    guard case .verified = AIWithdrawal.finish(choice, withdraw: action.contains("confirm")) else { fatalError("finish") }
}
barrier.signal()
let count = AIHistory.load().count
precondition(count == (independent ? 1 : 0))
AIHistory.recover()
precondition(AIHistory.load().count == count)
print("T149 delayed write", action, "passed")

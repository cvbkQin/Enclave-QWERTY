#if ENCLAVE_AI_TRACE
import Darwin
import os

/// T147 直装开发版。只接受枚举，不能传入文本、标识、路径或错误对象。
/// 不访问共享容器、偏好、诊断文件或网络。码表见 scripts/privacy-ci/T147.md。
enum AITrace: String {
    case localOnly = "C01", containerMissing = "C02", locked = "C03", invalidFile = "C04"
    case syncFailed = "D01", versionUnsaved = "D02", mismatch = "D03", verified = "D04"
    case historyLoad = "H01", decoded = "H02", missing = "H03", unreadable = "H04"
    case undecodable = "H05", historyPublished = "H06"
    case polish = "K01", answer = "K02", reply = "K03", automatic = "K04", waitEnded = "K05"
    case checking = "G01", gated = "G02", entered = "G03", unavailable = "G04"
    case authorized = "G05", noContext = "G06", context = "G07", recheckDenied = "G08"
    case task = "R01", stream = "R02", transport = "R03", headers = "R04"
    case result = "R05", empty = "R06", cancelled = "R07", failed = "R08"
    case saving = "S01", rejected = "S02", saved = "S03", assigned = "S04"
    case placeholder = "V01", waiting = "V02", running = "V03", card = "V04", other = "V05"

    private static let logger = Logger(subsystem: "app.enclave", category: "EnclaveAITrigger147")
    private static let enabled = BuiltinAPI.isDevBuild && !BuiltinAPI.isInternalBuild && !BuiltinAPI.isPublicBuild

    func emit() {
        let saved = errno
        defer { errno = saved }
        guard Self.enabled else { return }
        Self.logger.info("T147 \(rawValue, privacy: .public)")
    }

    /// 只在相应系统调用失败的分支立即取 errno，保留原值供既有回退逻辑使用。
    enum Fault: String {
        case open = "E01", openReadOnly = "E02", stat = "E03", flock = "E04"

        func emit() {
            let saved = errno
            defer { errno = saved }
            guard AITrace.enabled else { return }
            AITrace.logger.info("T147 \(rawValue, privacy: .public) \(saved, privacy: .public)")
        }
    }
}
#endif

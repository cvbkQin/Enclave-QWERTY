enum LLMError: Error {
    case notConfigured, timeout(firstData: Bool), http(Int, String)
    var errorDescription: String? { "fixture" }
}
// FAILURE
    static func detail(_ error: Error, provider: String) -> String { "fixture" }
    func title(provider: String) -> String { "fixture" }
}
struct LLMClient {
    var permit: AIWithdrawal.Permit?
    var settings: EnclaveSettings, apiKey: String?, webSearch = false
    static var calls = [String](), messages = [ChatMessage](), output = "", mode = ""
    static var onStream: (() -> Void)?, inBackoff: (() -> Void)?
    static var onSecond: (() -> Void)?
    private func streamOnce(_ messages: [ChatMessage], onText: @escaping @Sendable (String) -> Void) async throws {
        try await MainActor.run {
            Self.calls.append(settings.baseURL)
            if Self.calls.count == 1 { Self.onStream?() }
            if Self.mode == "first" { onText(Self.output); return }
            if Self.calls.count == 1 {
                switch Self.mode {
                case "partial": onText("partial")
                case "denied": throw LLMError.http(401, "")
                case "429": throw LLMError.http(429, "")
                case "503": throw LLMError.http(503, "")
                default: break
                }
                throw URLError(.timedOut)
            }
            if Self.mode == "lateAddress" { Role.app { ConsentStore.revoke("a.invalid") } }
            Self.onSecond?()
            onText(Self.output)
        }
    }
    // LOOP
}

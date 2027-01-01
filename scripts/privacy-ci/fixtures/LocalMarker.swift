// Simulates only the independent random revocation marker. Never links Security.
extension Keychain {
    static var pending: String?
    static var reads = 0, writes = 0
    static var readable = true, writable = true, removable = true
    static func localItem(_ account: String) -> (value: String?, readable: Bool) {
        reads += 1
        return (readable ? pending : nil, readable)
    }
    @discardableResult
    static func setLocalItem(_ value: String, for account: String) -> Bool {
        writes += 1
        let parts = value.split(separator: ":")
        precondition(UUID(uuidString: value) != nil ||
                     (parts.count == 3 && parts[0] == "ai-pause-v1" &&
                      ["all", "interfaces"].contains(parts[1]) && UUID(uuidString: String(parts[2])) != nil))
        if writable { pending = value }
        return writable
    }
    static func removeLocalItem(_ account: String) {
        if removable { pending = nil }
    }
}

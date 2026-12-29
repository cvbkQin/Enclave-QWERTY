// Simulates only the independent random revocation marker. Never links Security.
extension Keychain {
    static var pending: String?
    static var readable = true, writable = true, removable = true
    static func localItem(_ account: String) -> (value: String?, readable: Bool) {
        (readable ? pending : nil, readable)
    }
    @discardableResult
    static func setLocalItem(_ value: String, for account: String) -> Bool {
        precondition(UUID(uuidString: value) != nil)
        if writable { pending = value }
        return writable
    }
    static func removeLocalItem(_ account: String) {
        if removable { pending = nil }
    }
}

import Foundation

/// 发送前的同意记录：按接口地址（域名加端口）记一条。只改模型名或 API Key 不用重新同意，换了地址要再问。
enum ConsentStore {
    private static let endpointKey = "consent.endpoint"
    private static let dateKey = "consent.date"

    /// 接口地址里的域名和端口，比如 api.deepseek.com、192.168.1.20:11434。
    static func endpoint(of baseURL: String) -> String? {
        let trimmed = baseURL.trimmingCharacters(in: .whitespaces)
        guard let url = URL(string: trimmed.contains("://") ? trimmed : "https://" + trimmed),
              let host = url.host, !host.isEmpty else { return nil }
        return url.port.map { "\(host):\($0)" } ?? host
    }

    /// 一个已同意的地址。旧版只记了最近一次的时间，别的地址没有就是 nil，不拿别的时间代替。
    struct Record: Equatable {
        let endpoint: String
        let date: Date?
    }

    /// 润色和问答可以是两个接口：同意过的地址都记着，先同意的在前。
    private static let endpointsKey = "consent.endpoints"
    /// 每个地址各自的同意时间。endpointKey、dateKey 照旧写最近同意的那个，旧版也读得懂。
    private static let datesKey = "consent.dates"

    /// 最近同意的那个。单独撤回过一个、之后还没同意过别的，就是 nil。
    private static var latest: String? { SharedPrivacyLock.field(endpointKey) as? String }

    static var records: [Record] {
        let legacy = SharedStorage.defaults.stringArray(forKey: endpointsKey)
        var endpoints = legacy ?? SharedPrivacyLock.field(endpointsKey) as? [String] ?? []
        if let latest, !endpoints.contains(latest) { endpoints.append(latest) }
        var dates = SharedStorage.defaults.object(forKey: datesKey) as? [String: Date] ?? [:]
        if let latest, let date = SharedStorage.defaults.object(forKey: dateKey) as? Date { dates[latest] = date }
        return endpoints.map { Record(endpoint: $0, date: dates[$0]) }
    }

    static func isConsented(_ endpoint: String) -> Bool {
        records.contains { $0.endpoint == endpoint }
    }

    /// 要确认的地址是从哪个换来的，确认卡写「原来是……」。inUse 是另一路正在用的地址，不算。
    /// 刚撤回过的是重新确认，不是换地址。
    static func replaced(besides inUse: String?) -> String? {
        guard latest != nil else { return nil }
        return records.last { $0.endpoint != inUse }?.endpoint
    }

    static func grant(_ endpoint: String, retaining paired: String? = nil, expecting stamp: AIWithdrawal.Stamp? = nil) {
        SharedPrivacyLock.history.change(granting: true) {
            guard let state = AIWithdrawal.stateLocked, state.global?.phase.paused != true,
                  state.interfaces?.phase.paused != true, stamp == nil || stamp == state.stamp else { return }
            if stamp != nil && (state.block != nil || PrivacyConsent.agreedVersion < PrivacyConsent.currentVersion) { return }
            let retained = records.filter { $0.endpoint != endpoint }
            let survivors = paired.flatMap { paired in retained.first { $0.endpoint == paired } }.map { [$0] }
                ?? Array(retained.suffix(1))
            // 独立问答连续换址时，保留当前仍获准的主接口，反之亦然。不能替另一路授予新同意。
            let now = Date()
            SharedStorage.defaults.set(endpoint, forKey: endpointKey)
            SharedStorage.defaults.set(now, forKey: dateKey)
            // 只留润色、问答最近用的两个，换了地址的旧地址要重新确认。
            save(survivors + [Record(endpoint: endpoint, date: now)])
        }
    }

    private static func save(_ records: [Record]) {
        SharedStorage.defaults.set(records.map(\.endpoint), forKey: endpointsKey)
        let dates = records.compactMap { record in record.date.map { (record.endpoint, $0) } }
        SharedStorage.defaults.set(Dictionary(dates, uniquingKeysWith: { $1 }), forKey: datesKey)
    }

    /// 兼容旧版的单地址失效与回归样本。隐私页只通过 AIWithdrawal 清除全部地址。
    static func revoke(_ endpoint: String) {
        SharedPrivacyLock.history.enforce {
            let kept = records.filter { $0.endpoint != endpoint }
            clearLocked()
            if !kept.isEmpty { save(kept) }
        }
    }

    static func revoke() {
        SharedPrivacyLock.history.enforce { revokeLocked() }
    }

    static func revokeLocked() {
        PrivacyConsent.invalidateRequestsLocked()
        clearLocked()
    }

    static func clearLocked() {
        for key in [endpointKey, dateKey, endpointsKey, datesKey] { SharedStorage.defaults.removeObject(forKey: key) }
    }
    #if DEBUG
    /// 旧版留下的样子：地址都在，时间只有最近那个的。
    static func seedLegacyForTesting(_ endpoints: [String], date: Date?) {
        revoke()
        SharedPrivacyLock.history.change {
            guard let last = endpoints.last else { return }
            SharedStorage.defaults.set(last, forKey: endpointKey)
            SharedStorage.defaults.set(endpoints, forKey: endpointsKey)
            if let date { SharedStorage.defaults.set(date, forKey: dateKey) }
        }
    }
    #endif
}

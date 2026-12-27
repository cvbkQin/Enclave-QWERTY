import Foundation

/// 设置 › 隐私 ›「AI 发送」的一行：一个仍有效的地址、现在用在哪里、哪天同意的。
struct ConsentRow: Equatable, Identifiable {
    enum Use { case polish, answer, both, unused }

    let endpoint: String
    let date: Date?
    let use: Use

    var id: String { endpoint }

    /// 在用的排前面（润色、问答），没在用的在后面。
    static func rows(_ records: [ConsentStore.Record], settings: EnclaveSettings) -> [ConsentRow] {
        let polish = ConsentStore.endpoint(of: settings.baseURL)
        // 单独设了问答接口但还没填好时，问答不会改用润色的地址。
        let answer = settings.separateAnswer && !settings.usesAnswerEndpoint ? nil : ConsentStore.endpoint(of: settings.forAnswers.baseURL)
        let rows = records.map { record in
            let use: Use = switch (record.endpoint == polish, record.endpoint == answer) {
            case (true, true): .both
            case (true, false): .polish
            case (false, true): .answer
            case (false, false): .unused
            }
            return ConsentRow(endpoint: record.endpoint, date: record.date, use: use)
        }
        return rows.filter { $0.use == .polish || $0.use == .both } + rows.filter { $0.use == .answer } + rows.filter { $0.use == .unused }
    }

    /// 「用于问答 · 2026年12月20日同意」。没记下时间的只写用途。
    var detail: String {
        let purpose = switch use {
        case .polish: L("用于润色", "Used for Polish", "「整える」で使用")
        case .answer: L("用于问答", "Used for Q&A", "「質問」で使用")
        case .both: L("用于润色和问答", "Used for Polish and Q&A", "「整える」と「質問」で使用")
        case .unused: L("现在没在用", "Not in use", "現在は未使用")
        }
        guard let date else { return purpose }
        let formatter = DateFormatter()
        formatter.locale = Loc.locale
        formatter.dateStyle = Loc.current == .en ? .medium : .long
        let day = formatter.string(from: date)
        return purpose + " · " + L("\(day)同意", day, "\(day)に許可")
    }
}

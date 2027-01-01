import Foundation

/// 热门词库自动更新、整句模型下载线路的判断（对齐清单第 99 条，specs/整句模型下载与热门词库自动更新-方案.md 二、三）。
/// 只放纯逻辑（单测在 Tests/DictUpdatePolicyTests.swift），联网、存文件在 App 的 DictAutoUpdate.swift、GrammarDownloader.swift。
enum DictUpdatePolicy {
    /// 自动检查的间隔：7 天。
    static let interval: TimeInterval = 7 * 86400
    /// 检查失败（没网、服务器出错）不算一次检查，过 1 天再试。
    static let retryAfterFailure: TimeInterval = 86400

    /// 该不该自动查一次：同意了隐私政策；开关开着；上次成功检查满 7 天（从没查过也算）；上次失败的话要过 1 天。
    /// 同意前（第一次打开还没点「同意并继续」、选了「仅使用基础功能」、撤回了同意）不自动查：自动查会连 enclavekb.cn
    /// 拉词库清单，大陆检测会判为未经同意收集（bug #56）。用户自己点「检查更新」照旧能拉；打开热门词库页拉不拉见 fetchesCatalogOnOpen。
    static func isDue(now: Date, lastCheck: Date?, lastFailure: Date?, enabled: Bool, agreed: Bool) -> Bool {
        guard enabled, agreed else { return false }
        if let lastFailure, now.timeIntervalSince(lastFailure) < retryAfterFailure,
           lastCheck.map({ lastFailure.isAfter($0) }) ?? true {
            return false
        }
        guard let lastCheck else { return true }
        return now.timeIntervalSince(lastCheck) >= interval
    }

    /// 打开热门词库页、游戏词库页时拉不拉清单：同意了隐私政策、「自动更新词库」开着才拉（复审 AM1，05 定）。
    /// 关着时只在点「检查更新」、下载词库、下载「中国大陆」线路的整句模型时才连服务器，页面用上次拉到的清单显示。
    static func fetchesCatalogOnOpen(agreed: Bool, autoUpdate: Bool) -> Bool {
        agreed && autoUpdate
    }

    /// 自动更新下到一半，下一个词库之前看一次（0.99 审查 B1）。
    enum Step: Equatable {
        case go
        /// 撤回了隐私同意：停下，不再连网，不算失败（不记失败、不显示「没连上服务器」）。
        case stopWithoutConsent
        /// 被取消了（后台刷新时间到了）：停下，算失败，1 天后再试。
        case cancelled
    }

    /// 先看同意：撤回同意时 DictAutoUpdate.privacyChanged 也会取消正在跑的那次，两样都对时按撤回同意算。
    static func step(agreed: Bool, cancelled: Bool) -> Step {
        if !agreed { return .stopWithoutConsent }
        return cancelled ? .cancelled : .go
    }

    /// 服务器上的这一份是不是新的：sha256 一样就不是（内容没变）；不一样再看版本，版本更新的才算。
    /// 两条线路（DictLine）可能一边先发、一边后发：只看 sha256 变没变的话，换到还没更新的那边会把新词库换回旧的，再换回来又更新一次。
    /// 版本一样、sha256 不一样的也不算：分不出谁新，收下就会在两边来回换。build-ext-dicts.py 内容一变就写新版本，
    /// 撤掉问题词、退回以前的内容也一样，所以正常更新都收得到。
    static func isNewer(remoteSHA: String?, remoteVersion: String, localSHA: String?, localVersion: String) -> Bool {
        if let remote = remoteSHA?.lowercased(), !remote.isEmpty, let local = localSHA?.lowercased(), remote == local { return false }
        return compare(remoteVersion, localVersion) == .orderedDescending
    }

    /// 刚拉到的清单要不要换掉手上那份：同一条线路的照收；另一条线路的比手上的旧（那边还没跟上）就不换，页面不会退回旧清单。
    /// 任何一边没写生成时间（老清单、App 自带的）时照收。
    static func acceptsCatalog(sameLine: Bool, updated: String?, current: String?) -> Bool {
        guard !sameLine, let updated, let current else { return true }
        let formatter = ISO8601DateFormatter()
        guard let new = formatter.date(from: updated), let old = formatter.date(from: current) else { return true }
        return !new.isBefore(old)
    }

    /// 换线路以后，那边清单里的这一份能不能代替原来要下的：不比原来要下的旧才行。
    static func canReplace(version: String, wanted: String) -> Bool {
        compare(version, wanted) != .orderedAscending
    }

    /// 版本比大小：日期部分按字符串，「.2」「.3」这种同一天的序号按数字。
    static func compare(_ a: String, _ b: String) -> ComparisonResult {
        func split(_ v: String) -> (String, Int) {
            let parts = v.split(separator: ".", maxSplits: 1).map(String.init)
            return (parts.first ?? "", parts.count > 1 ? Int(parts[1]) ?? 0 : 1)
        }
        let (da, na) = split(a), (db, nb) = split(b)
        if da != db { return da < db ? .orderedAscending : .orderedDescending }
        if na != nb { return na < nb ? .orderedAscending : .orderedDescending }
        return .orderedSame
    }

    /// 内置词库用哪一份：服务器下的那份比 App 自带的新才用它（App 升级后自带的更新了，就回到自带的）。
    static func usesServerCopy(serverVersion: String?, bundledVersion: String?) -> Bool {
        guard let serverVersion, !serverVersion.isEmpty else { return false }
        guard let bundledVersion, !bundledVersion.isEmpty else { return true }
        return compare(serverVersion, bundledVersion) == .orderedDescending
    }

    /// 服务器新加的词库（「可以下载」里标「新」）：清单里有、以前没看到过的。第一次（还没记过）不标。
    static func newIDs(catalog: [String], seen: Set<String>?) -> Set<String> {
        guard let seen else { return [] }
        return Set(catalog).subtracting(seen)
    }
}

/// 热门词库的两条下载线路：飞地服务器 enclavekb.cn 和 GitHub。整句模型的线路是另一套（GrammarLine），互不影响。
/// 一边没响应、下到一半卡住、文件校验不对时自动换另一边，两边各试一次就停；清单和词库从同一边拿。
/// 上次成功的那边下次先用，不测速。
enum DictLine: String, CaseIterable {
    case cn, github

    /// 还能换另一边时，这么久没收到数据就换。
    static let stallTimeout: TimeInterval = 8

    /// 默认按 App Store 地区：大陆店面先用飞地服务器，其他先用 GitHub。
    static func defaultLine(mainland: Bool) -> DictLine { mainland ? .cn : .github }

    /// 能不能换到另一边。byUser：用户点的「检查更新」「下载」；自动更新、打开热门词库页时自己拉清单都算 false。
    /// 现在都能换。以后要限制哪种情况不换（比如大陆的自动更新不连 GitHub），只改这里。
    static func maySwitch(byUser: Bool, mainland: Bool) -> Bool { true }

    /// 先试哪边、再试哪边。remembered 是上次成功的那边（没有就按地区）。
    static func order(remembered: DictLine?, mainland: Bool, byUser: Bool) -> [DictLine] {
        let preferred = defaultLine(mainland: mainland)
        guard maySwitch(byUser: byUser, mainland: mainland) else { return [preferred] }
        return order(startingWith: remembered ?? preferred)
    }

    static func order(startingWith first: DictLine) -> [DictLine] {
        [first] + allCases.filter { $0 != first }
    }

    /// 成功以后记什么：和按地区默认的一样就不记，以后换了商店地区还能跟着变。
    static func remembering(_ success: DictLine, mainland: Bool) -> DictLine? {
        success == defaultLine(mainland: mainland) ? nil : success
    }

    /// 手上的清单是从哪条线路拿的。没记过的是只有飞地服务器的旧版留下的，或者还没拉过。
    static func source(recorded: String?) -> DictLine { recorded.flatMap(DictLine.init(rawValue:)) ?? .cn }

    /// 点「下载」能不能直接照手上的清单下：是从该先用的那条线路拿的才行，不然先拉那边的清单。
    static func canUseList(from source: DictLine, order: [DictLine]) -> Bool { source == order.first }

    /// 下整句模型前从飞地服务器拉的清单能不能顺便当词库的清单：词库本来就在用飞地服务器才行，不然只取整句模型那一段。
    static func grammarListServesDicts(source: DictLine, order: [DictLine]) -> Bool {
        source == .cn && order.first == .cn
    }

    /// 试一条线路的结果。
    enum Attempt<Value> {
        case success(Value)
        /// 这边不行，换另一边。
        case tryOther
        /// 不换：低数据模式、被取消、手机存不下，换了也一样。
        case stop
    }

    /// 按顺序每条线路最多试一次，成功就停，都不行返回 nil。每次连网之前先看 mayGoOn（撤回同意、被取消了就不再连）。
    /// attempt 的第二个参数是后面还有没有别的线路可换。
    @MainActor
    static func firstSuccess<Value>(_ lines: [DictLine], mayGoOn: () -> Bool,
                                    attempt: (DictLine, Bool) async -> Attempt<Value>) async -> (line: DictLine, value: Value)? {
        for (index, line) in lines.enumerated() {
            guard mayGoOn() else { return nil }
            switch await attempt(line, index < lines.count - 1) {
            case .success(let value): return (line, value)
            case .tryOther: continue
            case .stop: return nil
            }
        }
        return nil
    }
}

/// 一次自动更新里两条线路的情况：换过去以后剩下的词库接着用那边；连不上的那边这次不再试，两边都连不上就整个停下。
struct DictLineRun {
    private let lines: [DictLine]
    private var unreachable: Set<DictLine> = []

    /// 现在用的那边。
    private(set) var current: DictLine

    /// lines：这次能用的线路（DictLine.order）。
    init(startingWith first: DictLine, lines: [DictLine]) {
        self.lines = lines
        current = first
    }

    /// 下一个词库依次试哪几条。
    var candidates: [DictLine] {
        DictLine.order(startingWith: current).filter { lines.contains($0) && !unreachable.contains($0) }
    }

    mutating func succeeded(_ line: DictLine) { current = line }

    /// 只有一条线路时不记：和以前一样，一个没下成接着下下一个。
    mutating func markUnreachable(_ line: DictLine) {
        if lines.count > 1 { unreachable.insert(line) }
    }
}

/// 整句模型的两条下载线路（DU1）：非中国大陆（万象 GitHub）排第一，中国大陆（飞地服务器 enclavekb.cn）第二。
enum GrammarLine: String, CaseIterable, Codable, Identifiable {
    case global, cn

    var id: String { rawValue }

    /// 默认按 App Store 地区：大陆店面默认中国大陆，其他默认非中国大陆。
    static func defaultLine(mainland: Bool) -> GrammarLine { mainland ? .cn : .global }

    /// catalog.json 的 grammar.urls 里的键。
    var catalogKey: String { rawValue }

    var defaultURL: URL {
        switch self {
        case .global: return URL(string: "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/wanxiang-lts-zh-hans.gram")!
        case .cn: return URL(string: "https://enclavekb.cn/grammar/wanxiang-lts-zh-hans.gram")!
        }
    }

    var other: GrammarLine { self == .global ? .cn : .global }

    /// sha256 只在大陆线路上校验：GitHub 那份会被万象随时更新（方案二之 4）。
    var verifiesSHA: Bool { self == .cn }
}

/// 整句模型下载的进度：已下 / 总共和用的哪条线路，跨 App 重启保留（GrammarDownloader 存在 UserDefaults）。
/// sha256、version 是开始下载时清单里的，下完拿它们校验、记版本。下载要好几分钟，原来拿下完那一刻的清单校验，
/// 中途清单刷新成新版本的话，下对了的旧文件也被判成「不完整」（PR #152 复核第 12 条）。
/// 两项成对记、成对用（PR #153 复核小问题 4）。0.97 存的进度没有这两项，续传时补记那时的清单。
struct GrammarProgress: Codable, Equatable {
    var received: Int64
    var expected: Int64
    var line: GrammarLine
    var sha256: String?
    var version: String?

    var fraction: Double { Double(received) / Double(max(expected, 1)) }
    var percent: Int { min(100, Int(fraction * 100)) }

    /// 下载回调里更新已下 / 总共、线路：开始时记下的 sha256、版本照旧带着。
    func updated(received: Int64, expected: Int64, line: GrammarLine) -> GrammarProgress {
        var next = self
        next.received = received
        next.expected = expected
        next.line = line
        return next
    }

    /// 开始时记下了没有（两项成对记）。
    var recorded: Bool { sha256 != nil || version != nil }

    /// 没记过就记下这一份清单的：0.97 存的进度续传时，从这次续传起算（PR #153 复核小问题 4）。
    func recordingIfMissing(sha256: String?, version: String?) -> GrammarProgress {
        guard !recorded else { return self }
        var next = self
        next.sha256 = sha256
        next.version = version
        return next
    }

    /// 下完认不认、记哪个版本。
    struct Verdict: Equatable {
        var ok: Bool
        var version: String?
    }

    /// 要不要算下下来的文件的 sha256（只有大陆线路校验，而且手里有能比的）。
    func needsFileSHA(currentSHA: String?) -> Bool {
        line.verifiesSHA && (startSHA != nil || currentSHA != nil)
    }

    /// 下完校验（只有大陆线路校验 sha256），currentSHA、currentVersion 是现在清单里的：
    /// - 和开始时记下的对上：收下，记开始时的版本（中途清单换了也不误判，PR #152 复核第 12 条）。
    /// - 对不上、但和现在清单的对上：也收下，记现在清单的版本。大陆线路文件名不变，暂停期间服务器换了模型，
    ///   点「继续」时服务器给的是整个新文件（PR #153 复核 A）。
    /// - 两份都没有：不校验（和以前一样）。没记过的只有现在清单那一份。
    func verdict(fileSHA: String?, currentSHA: String?, currentVersion: String?) -> Verdict {
        let startVersion = recorded ? version : currentVersion
        guard needsFileSHA(currentSHA: currentSHA) else { return Verdict(ok: true, version: startVersion) }
        let file = fileSHA?.lowercased()
        if let startSHA, file == startSHA.lowercased() { return Verdict(ok: true, version: startVersion) }
        if let currentSHA, file == currentSHA.lowercased() { return Verdict(ok: true, version: currentVersion) }
        return Verdict(ok: false, version: nil)
    }

    private var startSHA: String? { recorded ? sha256 : nil }
}

/// 整句模型续传数据、自动重试、接管任务的规则（GrammarDownloader 用）。#159 几轮来回改的都是这些，挪到这里补单测
/// （Tests/DictUpdatePolicyTests.swift），以后改不会回退（0.98_1 之后小问题 f）。
enum GrammarResume {
    /// 任务结束时续传数据怎么办。
    enum Settle: Equatable {
        /// 存这次交回的。
        case store
        /// 清掉，下一次从头下。
        case clear
        /// 留着原来的。
        case keep
    }

    /// 任务结束时怎么处理续传数据（#159 三看定的规则，不管 iOS 实际怎么表现都安全）：
    /// - 交回了数据：存它。
    /// - 没交回、任务收到过服务器回应：旧的续传数据 D1 已经被它用掉，清掉。
    /// - 没交回、还没收到回应：keepUnstarted 时（取消的：我们自己暂停、前台重建、被系统取消；断网类错误）留着 D1，
    ///   接着能从 45% 续；别的错误（包括不是 URLError 的）清掉 D1，下一次从头下。D1 坏了（临时文件被系统清掉、
    ///   数据解不开）时，拿它建的任务一开始就出这种错，最多白试一次就自己恢复，不会一直拿同一份坏数据失败。
    static func settle(hasData: Bool, started: Bool, keepUnstarted: Bool) -> Settle {
        if hasData { return .store }
        return started || !keepUnstarted ? .clear : .keep
    }

    /// 出了这个错、还没收到回应时，旧的续传数据留不留：取消的和断网类的留。
    static func keepsUnstarted(after error: Error) -> Bool {
        (error as? URLError)?.code == .cancelled || isNetworkError(error)
    }

    /// 断网类错误：换个时间、换个网络就可能好，不说明续传数据坏了。
    /// 后台下载服务重启（-997）、酒店机场 Wi-Fi 的登录页（证书不对）、临时拿不到资源也算：续传数据没坏，不该清掉从 0 重下；
    /// 续传数据真坏了时报的是文件类错误，不会被这几种误留（#159 收尾 2）。
    static func isNetworkError(_ error: Error) -> Bool {
        guard let code = (error as? URLError)?.code else { return false }
        return [.notConnectedToInternet, .networkConnectionLost, .timedOut, .cannotConnectToHost, .cannotFindHost,
                .dnsLookupFailed, .internationalRoamingOff, .dataNotAllowed, .callIsActive,
                .backgroundSessionWasDisconnected, .secureConnectionFailed, .serverCertificateHasBadDate,
                .serverCertificateUntrusted, .serverCertificateHasUnknownRoot, .serverCertificateNotYetValid,
                .cannotLoadFromNetwork, .resourceUnavailable].contains(code)
    }

    /// 出错以后要不要自动再试：没试满 maxRetries 次，而且是网络类的错（URLError），或者是拿续传数据建的任务还没收到回应
    /// 就出了别的错（续传数据已经清掉，这次从头下，#159 三看 1）。
    static func shouldRetry(after error: Error, retries: Int, maxRetries: Int, fromResume: Bool, started: Bool) -> Bool {
        retries < maxRetries && (error is URLError || (fromResume && !started))
    }

    /// 任务是不是这条线路的（taskDescription 记着线路）。没记的是 0.97 建的，当成是：重开时报上来的续传数据照收，
    /// 接管也照接管，两处用同一个判断（#159 收尾 4，0.98_1 之后小问题 d）。
    static func taskMatches(_ description: String?, line: GrammarLine) -> Bool {
        description.map { $0 == line.rawValue } ?? true
    }

    /// 回到前台后等几秒再看任务卡没卡住（让挂起期间积压的回调送到，#159 复审 2）。中途又进过后台的那次不算
    /// （GrammarDownloader 按进后台的次数比，0.98_1 之后小问题 b、0.99 复审 N4）。
    static let stallCheckDelay: TimeInterval = 3

    /// 排好的卡住检查还算不算：排的时候和执行的时候，App 进后台的次数一样才算（中途又切走、挂起过的那次不算，
    /// 下次回到前台会重新排；不按过了几秒，挂起不久就回来、主线程忙得慢了一点都不会判错，0.99 复审 N4、#270 复审 P6）。
    static func stallCheckValid(scheduledEntries: Int, currentEntries: Int) -> Bool {
        scheduledEntries == currentEntries
    }

    /// 暂停那一刻服务器回的是不是 200、206 以外的状态（404 这类）：是的话按 HTTP 失败报，不停在续不上的「已暂停」
    /// （下完了走 didFinishDownloadingTo，0.98_1 之后小问题 g；响应头到了、正文还没到就被取消的走 didCompleteWithError，0.99 复审 N1）。
    /// 只算 400 以上：还没收到回应的（nil）、跳转（global 线路开头有 302，暂停时 task.response 可能还是它）不算（#270 复审 P7）。
    static func isHTTPFailure(status: Int?) -> Bool {
        status.map { $0 >= 400 } ?? false
    }
}

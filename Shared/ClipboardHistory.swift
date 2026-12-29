import Foundation

/// 剪贴板记录（B1，CB1–CB4，对齐清单第 56 条；T97 点开就存，design/clipboard-autosave）：键盘「常用 › 剪贴板」里你复制过的文字。
/// 点开剪贴板一栏时才读系统剪贴板：有新复制的文字就存成第一条，不粘贴；判断有没有新内容只看 changeCount 和 hasStrings，不读内容。
/// 密码管理器复制的密码（条目带隐藏标记）、纯数字（detectPatterns）不读不存。
/// 存在 App Group 的文件里，只在本机：最多 N 条（10 / 20 / 50 / 100，默认 20），超过 24 小时自动删除。不备份、不同步、不上传。
struct ClipItem: Codable, Identifiable, Equatable {
    var id = UUID()
    var text: String
    var date: Date
}

enum ClipboardHistory {
    /// 「最多保存条数」能选的几档（cvbk 11-25），默认 20（同以前）。
    static let limitOptions = [10, 20, 50, 100]
    static let defaultLimit = 20
    static let lifetime: TimeInterval = 24 * 3600
    private static let enabledKey = "clipboard.history.enabled"
    private static let changeCountKey = "clipboard.lastChangeCount"
    private static let limitKey = "clipboard.maxCount"
    private static let leftPanelKey = "clipboard.panelLeftAt"
    private static let autoSaveKey = "clipboard.autoSave"
    private static let consentKey = "clipboard.autoSave.consentAt"
    private static let refusedKey = "clipboard.refusedChangeCount"
    private static let refusalToldKey = "clipboard.refusalToldChangeCount"
    private static let autoRefusalToldKey = "clipboard.autoRefusalToldAt"
    /// App 和键盘都会写这个文件，按顺序来。
    private static let queue = DispatchQueue(label: "enclave.clipboard")

    /// 「剪贴板记录」开关，默认开。关掉时已有的一起删掉。
    static var isEnabled: Bool {
        get { SharedStorage.defaults.object(forKey: enabledKey) as? Bool ?? true }
        set {
            SharedStorage.defaults.set(newValue, forKey: enabledKey)
            if !newValue {
                clear()
                // 记录关了，自动保存也跟着关；再打开记录，自动保存还是关，要用户自己再开（CA3 ④）。
                autoSave = false
            }
        }
    }

    /// 「自动保存复制的内容」（T97 方案 B，CA2、CA3）：键盘显示时一发现新复制的文字就读出来存。默认关，新装、升级都是关。
    static var autoSave: Bool {
        get { SharedStorage.defaults.bool(forKey: autoSaveKey) }
        set { SharedStorage.defaults.set(newValue, forKey: autoSaveKey) }
    }

    /// 自动保存真的在运行：开关开着，剪贴板记录也开着。
    static var autoSaveActive: Bool { isEnabled && autoSave }

    /// 最近一次在确认卡上点「开启」的时间（本机），作为同意的记录；每次从关拨到开都弹卡，点「开启」就更新成这一次（对齐清单第 97 条）。
    static var autoSaveConsentAt: Date? {
        get { (SharedStorage.defaults.object(forKey: consentKey) as? Double).map { Date(timeIntervalSince1970: $0) } }
        set {
            if let newValue {
                SharedStorage.defaults.set(newValue.timeIntervalSince1970, forKey: consentKey)
            } else {
                SharedStorage.defaults.removeObject(forKey: consentKey)
            }
        }
    }

    /// 拨自动保存开关时要不要先弹确认卡（cvbk 11-26 08:26，对齐清单第 97 条）：每次从关拨到开都弹，不看以前同意过没有；从开拨到关不弹。
    static func needsAutoSaveConsent(wasOn: Bool, turningOn: Bool) -> Bool { turningOn && !wasOn }

    /// 最多保存条数：App 设、键盘读同一个值；只在本机，不同步、不备份。存的值不在几档里时按 20。
    static var maxItems: Int {
        let stored = SharedStorage.defaults.integer(forKey: limitKey)
        return limitOptions.contains(stored) ? stored : defaultLimit
    }

    /// 改最多保存条数：改小时顺手删掉最早的几条（App 里先确认过）。
    static func setMaxItems(_ value: Int) {
        guard limitOptions.contains(value) else { return }
        SharedStorage.defaults.set(value, forKey: limitKey)
        queue.sync {
            let items = read()
            let kept = trimmed(items, limit: value)
            if kept.count != items.count { write(kept) }
        }
    }

    /// 改成 limit 条会删掉几条（App 的确认框用）。
    static func removedCount(current: Int, limit: Int) -> Int { max(0, current - limit) }

    /// 上次离开「常用 / 剪贴板」面板的时间：之后存进来的记录在键盘里标「新」。各个 App 里的键盘共用。
    static var panelLeftAt: Date? {
        get {
            let value = SharedStorage.defaults.double(forKey: leftPanelKey)
            return value > 0 ? Date(timeIntervalSince1970: value) : nil
        }
        set {
            if let newValue {
                SharedStorage.defaults.set(newValue.timeIntervalSince1970, forKey: leftPanelKey)
            } else {
                SharedStorage.defaults.removeObject(forKey: leftPanelKey)
            }
        }
    }

    /// 上次看过（存过、粘贴过、或者自己写进剪贴板）时系统剪贴板的 changeCount；没有记录时为 nil。
    /// 记新的一次时顺手清掉 refusedChangeCount：看过的总是剪贴板现在的这一次，被拒的那次已经看过或者被盖掉了，
    /// 留着的话重启后 changeCount 从头算，以后碰巧同号的复制会被自动保存跳过（PR #151 复核第 7 条）。
    static var lastChangeCount: Int? {
        get { SharedStorage.defaults.object(forKey: changeCountKey) as? Int }
        set {
            SharedStorage.defaults.set(newValue, forKey: changeCountKey)
            if newValue != nil, refusedChangeCount != nil { refusedChangeCount = nil }
        }
    }

    /// 上次读剪贴板被拒时的 changeCount（bug #51）：系统说里面有文字，读出来却是 nil，「从其他 App 粘贴」设成「询问」时
    /// 点了「不允许」就是这样。这一次复制不算看过（不记 lastChangeCount），打开剪贴板一栏、点提示行照样读；
    /// 自动保存不再自己去读它，不然每次弹出键盘都问一遍。记下一次看过（lastChangeCount）时清掉。
    static var refusedChangeCount: Int? {
        get { SharedStorage.defaults.object(forKey: refusedKey) as? Int }
        set { SharedStorage.defaults.set(newValue, forKey: refusedKey) }
    }

    /// 读剪贴板被拒、已经提示过「没有粘贴权限」的 changeCount：打开剪贴板一栏、自动保存读的，同一次复制只提示一次。
    /// 和 refusedChangeCount 分开记：原来拿它判断，自动保存先读过、记成被拒，打开剪贴板一栏就再也不提示了（PR #153 复核 D）。
    static var refusalToldChangeCount: Int? {
        get { SharedStorage.defaults.object(forKey: refusalToldKey) as? Int }
        set { SharedStorage.defaults.set(newValue, forKey: refusalToldKey) }
    }

    /// 自动保存读剪贴板被拒、上次提示的时间：一天最多提示一次（02 定稿 12-06）。
    static var autoRefusalToldAt: Date? {
        get { (SharedStorage.defaults.object(forKey: autoRefusalToldKey) as? Double).map { Date(timeIntervalSince1970: $0) } }
        set { SharedStorage.defaults.set(newValue?.timeIntervalSince1970, forKey: autoRefusalToldKey) }
    }

    /// 谁读的剪贴板。
    enum ReadSource {
        /// 点提示行、点帮回键：人点的。
        case tap
        /// 剪贴板一栏露出来时自己读的。
        case panel
        /// 「自动保存复制的内容」读的。
        case autoSave
    }

    /// 读剪贴板被拒时要不要提示「没有粘贴权限」（PR #153 复核 D，02 定稿 12-06）：点提示行、帮回键每次都提示；
    /// 打开剪贴板一栏、自动保存读的，同一次复制只提示一次；自动保存的另外一天最多一次。
    static func shouldTellRefusal(changeCount: Int, source: ReadSource, told: Int?, autoToldAt: Date?, now: Date,
                                  calendar: Calendar = .current) -> Bool {
        if source == .tap { return true }
        guard changeCount != told else { return false }
        guard source == .autoSave, let autoToldAt else { return true }
        return !calendar.isDate(autoToldAt, inSameDayAs: now)
    }

    /// 有没有新复制的内容：changeCount 变了，而且里面有文字。不读内容，系统不弹提示。
    static func hasNew(changeCount: Int, hasStrings: Bool) -> Bool {
        hasStrings && changeCount != lastChangeCount
    }

    /// 点开剪贴板时读不读：记录开着、剪贴板一栏露出来（没收起成竖条）、有新复制的文字，三条都满足才读。
    /// 自动保存另外传 refused（refusedChangeCount）：这一次复制读过一次、读出 nil（被拒），就不再自己读（bug #51）。
    /// 读出空字符串不算被拒，算看过（PR #151 复核第 1 条）。
    static func shouldCapture(enabled: Bool, columnVisible: Bool, changeCount: Int, hasStrings: Bool, last: Int?,
                              refused: Int? = nil) -> Bool {
        enabled && columnVisible && hasStrings && changeCount != last && changeCount != refused
    }

    /// 读剪贴板读到了什么（bug #51）。
    enum ReadResult: Equatable {
        /// 读到文字。
        case text(String)
        /// 系统说有文字（hasStrings），读出来却是 nil：「从其他 App 粘贴」设成「拒绝」，或者「询问」时点了「不允许」。这一次不算看过。
        case refused
        /// 空字符串（键盘导入设置后写的 ""、别的 App 清空剪贴板）：算看过，没什么可粘贴的。
        case empty
        /// 没有文字（图片之类）：不读，算看过。
        case noText

        var text: String? {
            if case .text(let value) = self { return value }
            return nil
        }
    }

    /// 先看 hasStrings（不读内容，系统不弹提示），有文字才读 string（「询问」时系统这时弹「允许粘贴」）。
    /// 只有读出 nil 才算被拒。剪贴板本来就可能是空字符串（键盘导入设置后会写 ""，别的 App 清空剪贴板也一样），
    /// 当成被拒的话永远算不上看过：每次打开剪贴板一栏都重读、「询问」时每次都弹，帮回键点了也没反应（PR #151 复核第 1 条）。
    static func readResult(hasStrings: Bool, string: @autoclosure () -> String?) -> ReadResult {
        guard hasStrings else { return .noText }
        guard let value = string() else { return .refused }
        return value.isEmpty ? .empty : .text(value)
    }

    /// 重启后 changeCount 从头算（PR #151 复审第 6 条）：看到比记下的号还小的 changeCount，说明重启过，记下的号作废。
    /// 看过的号（lastChangeCount）也一样（PR #153 复核小问题 2）：不清的话，重启后正好复制到同一个号的那次会被当成看过、不存。
    /// 重启后正好复制到同一个号、中间键盘一次都没弹出过的话还会认错。不用开机时间：那要在隐私清单里另外申报。
    static func dropStaleCounts(changeCount: Int) {
        if let last = lastChangeCount, changeCount < last { lastChangeCount = nil }
        if let refused = refusedChangeCount, changeCount < refused { refusedChangeCount = nil }
        if let told = refusalToldChangeCount, changeCount < told { refusalToldChangeCount = nil }
    }

    /// 读剪贴板被拒时的提示：上行原因，下行系统设置里改的那一项（02 定稿 12-06，design/paste-toast/说明.md）。
    /// 原来一行，iPhone 是中文、App 选英文或日文时 App 名是较宽的「飞地输入法」，375 宽上缩到 0.8 还放不下，
    /// 正好截掉要改的那一项（PR #153 复审第 1 条），所以分两行，不缩短文字。
    /// App 名写设置里显示的名字（Loc.nameInSettings，跟 iPhone 的语言），不写死（bug #36 那类错误，PR #153 复核 C）。
    /// 设置项和选项照 iOS 27.2 系统原文（Preferences.framework PSSystemPolicy.strings PASTE_BETWEEN_APPS、_ALLOW）：
    /// Paste from Other Apps / Allow，ほかのアプリからペースト / 許可，从其他App粘贴 / 允许（中文照项目惯例在 App 两边加空格）。
    /// 路径分隔照 App 里已有的路径写「›」（U+203A）。日文上行用「貼り付け」，和键盘里别的提示一致；下行「ペースト」是系统原文。
    struct PasteDenied: Equatable {
        let reason: String
        let path: String
        /// 一行的写法：导入配置被拒时出错卡里用（那里放得下多行，不用分开）。
        var oneLine: String { reason + L("：", ". ", "：") + path }
    }

    static var pasteDenied: PasteDenied { pasteDenied(appName: Loc.nameInSettings) }

    /// appName 单独传进来，单元测试换成桩，查各语言版本里没有写死的 App 名（PR #153 复审小问题 4）。
    static func pasteDenied(appName: String) -> PasteDenied {
        PasteDenied(reason: L("没有粘贴权限", "Paste not allowed", "貼り付けできません"),
                    path: L("设置 › \(appName) › 从其他 App 粘贴 › 允许",
                            "Settings › \(appName) › Paste from Other Apps › Allow",
                            "設定 › \(appName) › ほかのアプリからペースト › 許可"))
    }

    /// 密码管理器复制的密码等：条目类型带这些标记时不读不存（只看类型，不读内容，系统不弹提示）。
    static let concealedTypes = ["org.nspasteboard.ConcealedType", "org.nspasteboard.TransientType", "com.agilebits.onepassword"]

    static func isConcealed(types: [String]) -> Bool {
        types.contains { concealedTypes.contains($0) }
    }

    /// 系统未识别的纯数字（含全角数字），读出后仍不能存入记录或交给帮回。
    static func isPureNumber(_ text: String) -> Bool {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return !value.isEmpty && value.unicodeScalars.allSatisfy { CharacterSet.decimalDigits.contains($0) }
    }

    /// 键盘里标「新」：上次离开面板以后存进来的。
    static func isNew(_ item: ClipItem, since: Date) -> Bool {
        item.date > since
    }

    static var fileURL: URL? {
        guard SharedStorage.isShared, let id = SharedStorage.appGroupID,
              let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else { return nil }
        return container.appendingPathComponent("Clipboard/history.json")
    }

    /// 新的在前，读的时候顺手删掉过期的。
    static func load(now: Date = Date()) -> [ClipItem] {
        queue.sync {
            let items = read()
            let kept = pruned(items, now: now)
            if kept.count != items.count { write(kept) }
            return kept
        }
    }

    static var count: Int { load().count }

    /// 存一条放在最前；和已有的一条相同时不重复存，把那条挪到最前（时间换成现在）。关着开关时不存。
    @discardableResult
    static func add(_ text: String, now: Date = Date()) -> [ClipItem] {
        // 「复制配置」那段带 API Key，不进记录（点开就存、自动保存都会读到它）。
        guard isEnabled, !text.isEmpty, !SettingsStore.isExportString(text) else { return load(now: now) }
        return queue.sync {
            let items = inserting(text, into: read(), now: now)
            write(items)
            return items
        }
    }

    static func remove(_ id: UUID) {
        queue.sync { write(read().filter { $0.id != id }) }
    }

    static func clear() {
        queue.sync {
            if let url = fileURL { try? FileManager.default.removeItem(at: url) }
        }
    }

    // MARK: - 纯逻辑（单元测试用）

    static func inserting(_ text: String, into items: [ClipItem], now: Date, limit: Int? = nil) -> [ClipItem] {
        let cap = limit ?? maxItems
        var list = pruned(items, now: now, limit: cap)
        if let index = list.firstIndex(where: { $0.text == text }) {
            var item = list.remove(at: index)
            item.date = now
            list.insert(item, at: 0)
        } else {
            list.insert(ClipItem(text: text, date: now), at: 0)
        }
        return Array(list.prefix(cap))
    }

    static func pruned(_ items: [ClipItem], now: Date, limit: Int? = nil) -> [ClipItem] {
        let cutoff = now.addingTimeInterval(-lifetime)
        return trimmed(items.filter { $0.date > cutoff }, limit: limit ?? maxItems)
    }

    /// 新的在前，只留 limit 条：超过就删掉最早的。
    static func trimmed(_ items: [ClipItem], limit: Int) -> [ClipItem] {
        Array(items.sorted { $0.date > $1.date }.prefix(limit))
    }

    /// 列表右上角的时间：刚刚 / N 分钟前 / N 小时前。
    static func age(_ date: Date, now: Date = Date()) -> String {
        let seconds = max(0, now.timeIntervalSince(date))
        if seconds < 60 { return L("刚刚", "Just now", "たった今") }
        let minutes = Int(seconds / 60)
        if minutes < 60 { return L("\(minutes) 分钟前", "\(minutes) min ago", "\(minutes) 分前") }
        let hours = minutes / 60
        return L("\(hours) 小时前", "\(hours) hr ago", "\(hours) 時間前")
    }

    private static func read() -> [ClipItem] {
        guard let url = fileURL, let data = try? Data(contentsOf: url) else { return [] }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return (try? decoder.decode([ClipItem].self, from: data)) ?? []
    }

    private static func write(_ items: [ClipItem]) {
        guard let url = fileURL else { return }
        if items.isEmpty {
            try? FileManager.default.removeItem(at: url)
            return
        }
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        guard let data = try? encoder.encode(items) else { return }
        try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        // 锁屏下也可能用键盘：文件保护放宽到第一次解锁后。
        try? data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
}

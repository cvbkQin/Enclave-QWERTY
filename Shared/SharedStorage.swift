import Foundation

/// 主 App 和键盘扩展之间的共享存储。
/// App Group 可用时两边共用同一份数据；不可用时（比如免费签名没拿到 App Group）
/// 各自退回到自己的存储，需要用「复制配置 / 从剪贴板导入」同步。
enum SharedStorage {
    static let appGroupID: String? = {
        guard let id = Bundle.main.object(forInfoDictionaryKey: "EnclaveAppGroup") as? String,
              !id.isEmpty, !id.contains("$(") else { return nil }
        return id
    }()

    /// App Group 是否真的生效（有 entitlement 且系统分配了共享容器）。
    static let isShared: Bool = {
        guard let id = appGroupID else { return false }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) != nil
    }()

    static let defaults: UserDefaults = {
        if isShared, let id = appGroupID, let shared = UserDefaults(suiteName: id) {
            return shared
        }
        return .standard
    }()

    /// 「复制配置」「从剪贴板导入配置」：只在 App Group 不可用（免费签名）时才需要；开发版一直显示方便测试。
    static var usesClipboardConfig: Bool {
        #if DEBUG
        return true
        #else
        return !isShared
        #endif
    }

    /// 钥匙串访问组：App Group 生效时用它让两个 target 共享 API key。
    static var keychainAccessGroup: String? { isShared ? appGroupID : nil }
}

/// 调试用：主 App 用启动参数写入，键盘出现时读取，直接进入某个界面状态，方便在模拟器里截图。
enum KeyboardDebug {
    static let key = "debug.keyboardState"

    /// 用户自己换了布局（键盘里的布局菜单、App 设置、功能介绍页）：Debug 下删掉性能基准留下的布局记录，
    /// 免得用户九宫格 → 全键盘 → 九宫格换回来以后，记录又对上、被改回全键盘（复核 8）。Release 里什么都不做。
    static func layoutChangedByUser() {
        #if DEBUG
        clearBenchLayout()
        #endif
    }

    #if DEBUG
    /// 性能基准的布局记录（KeyboardBench 写，正常跑完自己删）：「开始前的布局|基准现在切到的布局」。
    /// 基准中途被打断（Ctrl-C、超时、引擎卡住）时键盘来不及切回，run-bench.sh 收尾时不带 bench 启动一次 App，App 按它改回去。
    /// 只有当前布局还是基准切过去的那个时才改回（或下次跑时当作「原来的布局」）：用户后来自己换过就不动
    /// （自己换布局时也会删掉这条记录），记录放多久都不会把九宫格错当成原来的布局。
    static let benchLayoutKey = "debug.benchRestoreLayout"

    struct BenchLayouts: Equatable {
        /// 基准开始前的布局。
        let original: KeyboardLayout
        /// 基准最后切到的布局。
        let current: KeyboardLayout
    }

    static func saveBenchLayouts(_ layouts: BenchLayouts) {
        SharedStorage.defaults.set("\(layouts.original.rawValue)|\(layouts.current.rawValue)", forKey: benchLayoutKey)
    }

    /// 读不懂的（比如老格式「布局|时间」）当作没有，顺手删掉。
    static var savedBenchLayouts: BenchLayouts? {
        guard let text = SharedStorage.defaults.string(forKey: benchLayoutKey) else { return nil }
        let parts = text.split(separator: "|").map(String.init)
        guard parts.count == 2, let original = KeyboardLayout(rawValue: parts[0]), let current = KeyboardLayout(rawValue: parts[1]) else {
            clearBenchLayout()
            return nil
        }
        return BenchLayouts(original: original, current: current)
    }

    /// 当前布局还是基准切过去的那个时，基准开始前的布局；用户后来自己换过就是 nil。
    static func benchOriginalLayout(current layout: KeyboardLayout) -> KeyboardLayout? {
        guard let saved = savedBenchLayouts, saved.current == layout else { return nil }
        return saved.original
    }

    static func clearBenchLayout() {
        SharedStorage.defaults.removeObject(forKey: benchLayoutKey)
    }

    /// App 启动时（不带 bench）调：上次基准被打断留下的布局改回去（用户后来自己换过就不动），记录删掉。
    static func restoreLayoutAfterBench() {
        guard SharedStorage.defaults.object(forKey: benchLayoutKey) != nil else { return }
        var settings = SettingsStore.load()
        let original = benchOriginalLayout(current: settings.keyboardLayout)
        clearBenchLayout()
        guard let original, original != settings.keyboardLayout else { return }
        settings.keyboardLayout = original
        SettingsStore.save(settings)
    }
    #endif

    /// 例如 ["expanded", "nine", "compose:nihao"]。
    static var options: [String] {
        #if DEBUG
        return (SharedStorage.defaults.string(forKey: key) ?? "")
            .split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
        #else
        return []
        #endif
    }
}

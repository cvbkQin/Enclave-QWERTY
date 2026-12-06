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

    /// 性能基准开跑前的键盘布局（KeyboardBench 写，正常跑完自己删）。基准中途被打断（Ctrl-C、超时、引擎卡住）时
    /// 键盘来不及切回，run-bench.sh 收尾时不带 bench 启动一次 App，App 按它把布局改回去。
    /// 存成「布局|写入时间」：超过一小时的当作上次收尾没成功留下的，只删掉、不改回（不然会把用户后来自己换的布局改掉）。
    static let benchLayoutKey = "debug.benchRestoreLayout"

    #if DEBUG
    private static let benchLayoutMaxAge: TimeInterval = 3600

    static func saveBenchLayout(_ layout: KeyboardLayout) {
        SharedStorage.defaults.set("\(layout.rawValue)|\(Date().timeIntervalSince1970)", forKey: benchLayoutKey)
    }

    /// 一小时内存的才算；旧的顺手删掉。
    static var savedBenchLayout: KeyboardLayout? {
        guard let text = SharedStorage.defaults.string(forKey: benchLayoutKey) else { return nil }
        let parts = text.split(separator: "|").map(String.init)
        guard parts.count == 2, let at = TimeInterval(parts[1]), Date().timeIntervalSince1970 - at < benchLayoutMaxAge,
              let layout = KeyboardLayout(rawValue: parts[0]) else {
            clearBenchLayout()
            return nil
        }
        return layout
    }

    static func clearBenchLayout() {
        SharedStorage.defaults.removeObject(forKey: benchLayoutKey)
    }

    /// App 启动时（不带 bench）调：上次基准被打断留下的布局改回去。
    static func restoreLayoutAfterBench() {
        guard let layout = savedBenchLayout else { return }
        clearBenchLayout()
        var settings = SettingsStore.load()
        guard settings.keyboardLayout != layout else { return }
        settings.keyboardLayout = layout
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

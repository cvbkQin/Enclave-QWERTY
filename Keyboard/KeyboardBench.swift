#if DEBUG
import Foundation
import os
import QuartzCore

/// 打字性能基准（debug 选项 bench，只在 Debug 编译里有）：模拟器上由 scripts/bench/run-bench.sh 拉起。
/// 同一组整句（和 memtest 一样）先在全键盘上、再在九宫格上一个键一个键地打，每个键走和手指按键同一条路：
/// perform(.letter / .nine) → feedEngine → 后台引擎 inputLater → applyEngineResults（上屏、纠错、候选菜单、刷新候选）
/// → 下一轮主循环界面画完时 TypingStats.record。耗时就取 record 收到的那个数（「拼音词库」页统计的也是它）：
/// - key：从交给引擎到界面按新候选画完；
/// - engine：其中引擎自己算的时间。
/// 不含系统把触摸送到键盘那一段（KeyTouchView 之前）。一个键的结果回来、界面画完，才按下一个键。
/// 每组 3 遍，第一遍是热身（第一句单独记冷启动耗时），后两遍算中位数、P95。内存每个键看一次，记峰值。
/// 全键盘那组：没部署双拼时打全拼；部署了双拼时按部署的方案打双拼编码，记在 doublePinyin 开头的字段里（全拼那组没法测）。
/// 输入框里和真打字一样只有带下划线的拼音；每句打完清掉，不选词、不上屏、不学词，几次跑的条件一样。
/// 结果：系统日志一行「ENCLAVE_BENCH_RESULT {json}」（脚本从 log stream 里取，不要求完全访问），
/// 有共享容器时另写 Library/Diagnostics/bench.json。
/// 一启动就先打一行「ENCLAVE_BENCH_HELLO <键盘的 bundle id>」：脚本据此几秒内就知道弹出来的是不是这次装的键盘。
extension KeyboardModel {
    private static var benchStarted = false
    private static var bench: BenchRun?
    private static var benchWatchdog: DispatchWorkItem?
    /// 要测的几组，按顺序跑；跑到第几组。
    private static var benchGroups: [BenchGroup] = []
    private static var benchGroupIndex = 0
    /// 每组测完的字段，最后合成一份结果。
    private static var benchReport: [String: Any] = [:]
    private static var benchNotes: [String] = []
    /// 开始前的布局：跑完（或出错）切回这个。
    private static var benchRestoreLayout: KeyboardLayout?
    private static let benchLog = Logger(subsystem: "app.enclave.keyboard", category: "Bench")

    /// 音节之间用空格隔开：全拼去掉空格，双拼逐个音节换成两键编码，九宫格逐个字母换成数字键。
    static let benchSyllables = [
        "wo xiang qu gong si shang ban", "jin tian tian qi zhen hao", "wo men yi qi qu chi fan ba",
        "zhe ge wen ti wo men ming tian zai tao lun", "ta zuo tian wan shang mei you hui jia",
        "qing bang wo cha yi xia huo che piao", "zhe jian shi qing bi wo xiang de yao fu za",
        "ni kan jian wo de shou ji le ma", "xia wu san dian zai hui yi shi kai hui", "zhe ge xiang mu de jin du bi jiao man",
    ]
    /// 全拼整句（memtest 也用这组）。
    static let benchSentences = benchSyllables.map { $0.replacingOccurrences(of: " ", with: "") }
    private static let benchRounds = 3

    /// 九宫格上字母在哪个数字键（2 = abc … 9 = wxyz）。
    private static let nineKeyDigit: [Character: String] = {
        var map: [Character: String] = [:]
        for (digit, letters) in KeyLayout.nineKeyLetters where digit != "'" {
            for letter in letters.lowercased() { map[letter] = digit }
        }
        return map
    }()

    /// 每个进程只跑一次。先全键盘、再九宫格，跑完（或出错）切回原来的布局。
    func startBenchmark() {
        guard !Self.benchStarted else { return }
        Self.benchStarted = true
        let bundle = Bundle.main.bundleIdentifier ?? "?"
        Self.benchLog.notice("ENCLAVE_BENCH_HELLO \(bundle, privacy: .public)")
        Self.benchRestoreLayout = settings.keyboardLayout
        Self.benchGroups = [.fullPinyin, .nineKey]
        Self.benchGroupIndex = 0
        Self.benchReport = [:]
        Self.benchNotes = []
        Self.benchReport["memStartMB"] = Self.round2(TypingStats.footprintMB() ?? -1)
        startBenchGroup()
    }

    /// 切到这一组的布局，等 Rime 真正启动完（engineReadyAt，不只是词库文件在）再开始，冷启动的加载时间不算进第一句；最多等 60 秒。
    private func startBenchGroup(waited: Int = 0) {
        let layout = Self.benchGroups[Self.benchGroupIndex].layout
        if waited == 0, settings.keyboardLayout != layout {
            // 换布局会重新准备引擎：等这一次准备完。
            engineReadyAt = nil
            setLayout(layout)
        }
        let ready = pinyinReady && engineReadyAt != nil && engine === QueuedEngine.shared
        let onLayout = layout == .nineKey ? showsNineKey : !showsNineKey
        guard ready, chineseMode, onLayout, layer == .letters else {
            if waited >= 120 { return benchFailed(ready ? "not chinese \(layout.rawValue) letters" : "engine not ready (\(layout.rawValue))") }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in self?.startBenchGroup(waited: waited + 1) }
            return
        }
        // 全键盘：装了双拼方案时全拼打不出这些字，改按部署的方案打双拼编码，单独记一组。
        if case .fullPinyin = Self.benchGroups[Self.benchGroupIndex], let scheme = doublePinyin {
            Self.benchGroups[Self.benchGroupIndex] = .doublePinyin(scheme)
            Self.benchNotes.append("double pinyin deployed (\(scheme.rawValue)): qwerty full pinyin skipped")
        }
        let group = Self.benchGroups[Self.benchGroupIndex]
        guard let keys = group.keys(Self.benchSyllables) else { return benchFailed("no key sequence for \(group.prefix)") }
        Self.bench = BenchRun(keys: keys, startMB: TypingStats.footprintMB() ?? -1)
        TypingStats.benchObserver = { [weak self] total, engine in self?.benchKeyShown(totalMs: total, engineMs: engine) }
        // 先等界面稳定一下再开始。
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.benchNextKey() }
    }

    /// 按下一个键。
    private func benchNextKey() {
        guard var run = Self.bench else { return }
        guard run.round < Self.benchRounds else { return finishBenchGroup(run) }
        if run.key == 0 { run.sentenceStart = CACurrentMediaTime() }
        let kind = run.keys[run.sentence][run.key]
        Self.bench = run
        if shift != .off { shift = .off }
        // 等不到这个键的结果：多半引擎卡住或键盘被收起了，报错收尾，不让脚本干等。
        // 每组第一个键多给一些时间（引擎刚启动，预热可能还没做完）。
        let watchdog = DispatchWorkItem { [weak self] in
            if let self { self.benchFailed("key timeout") } else { Self.benchLog.notice("ENCLAVE_BENCH_RESULT {\"error\":\"keyboard released\"}") }
        }
        Self.benchWatchdog = watchdog
        let first = run.round == 0 && run.sentence == 0 && run.key == 0
        DispatchQueue.main.asyncAfter(deadline: .now() + (first ? 15 : 3), execute: watchdog)
        keyEventTime = CACurrentMediaTime()
        perform(kind)
    }

    /// 这个键的候选已经画出来了（TypingStats.record 交过来的耗时）。
    private func benchKeyShown(totalMs: Double, engineMs: Double) {
        guard var run = Self.bench else { return }
        Self.benchWatchdog?.cancel()
        if let memory = TypingStats.footprintMB() { run.peakMB = max(run.peakMB, memory) }
        if run.round > 0 {
            run.keyMs.append(totalMs)
            run.engineMs.append(engineMs)
        }
        run.key += 1
        if run.key == run.keys[run.sentence].count {
            if run.round == 0 && run.sentence == 0 { run.coldSentenceMs = (CACurrentMediaTime() - run.sentenceStart) * 1000 }
            if run.round == Self.benchRounds - 1 { run.firstCandidates.append(candidates.first ?? "") }
            // 整句清掉：不选词、不上屏，词库不学这句，下一次跑条件一样。
            QueuedEngine.shared.reset()
            syncEngine()
            run.key = 0
            run.sentence += 1
            if run.sentence == run.keys.count {
                run.sentence = 0
                run.round += 1
            }
        }
        Self.bench = run
        DispatchQueue.main.async { [weak self] in self?.benchNextKey() }
    }

    /// 出错收尾：先写日志（引擎卡住时下面的 reset 会一直等，日志得先出去），再清拼音、切回原来的布局。
    private func benchFailed(_ reason: String) {
        Self.benchLog.notice("ENCLAVE_BENCH_RESULT {\"error\":\"\(reason, privacy: .public)\"}")
        Self.bench = nil
        TypingStats.benchObserver = nil
        QueuedEngine.shared.reset()
        syncEngine()
        restoreBenchLayout()
    }

    private func restoreBenchLayout() {
        guard let layout = Self.benchRestoreLayout else { return }
        Self.benchRestoreLayout = nil
        if settings.keyboardLayout != layout { setLayout(layout) }
    }

    /// 一组打完：记下这组的字段，接着下一组；都打完了出结果。
    private func finishBenchGroup(_ run: BenchRun) {
        Self.bench = nil
        TypingStats.benchObserver = nil
        let group = Self.benchGroups[Self.benchGroupIndex]
        let keys = run.keyMs.sorted(), engines = run.engineMs.sorted()
        // 全拼那组沿用老字段名（keyMedianMs …），和以前的基线能比；别的组加前缀（nineKeyMedianMs …）。
        let fields: [(String, Any)] = [
            (group.field("keys", "Keys"), keys.count),
            (group.field("keyMedianMs", "MedianMs"), Self.round2(Self.percentile(keys, 0.5))),
            (group.field("keyP95Ms", "P95Ms"), Self.round2(Self.percentile(keys, 0.95))),
            (group.field("keyMaxMs", "MaxMs"), Self.round2(keys.last ?? 0)),
            (group.field("engineMedianMs", "EngineMedianMs"), Self.round2(Self.percentile(engines, 0.5))),
            (group.field("engineP95Ms", "EngineP95Ms"), Self.round2(Self.percentile(engines, 0.95))),
            (group.field("coldSentenceMs", "ColdSentenceMs"), Self.round2(run.coldSentenceMs)),
            (group.field("memPeakMB", "MemPeakMB"), Self.round2(run.peakMB)),
            (group.field("firstCandidates", "FirstCandidates"), run.firstCandidates),
        ]
        for (key, value) in fields { Self.benchReport[key] = value }
        if case .doublePinyin(let scheme) = group { Self.benchReport["doublePinyinScheme"] = scheme.rawValue }
        Self.benchGroupIndex += 1
        if Self.benchGroupIndex < Self.benchGroups.count {
            // 清掉上一组留下的拼音，再切下一组。
            QueuedEngine.shared.reset()
            syncEngine()
            DispatchQueue.main.async { [weak self] in self?.startBenchGroup() }
            return
        }
        finishBenchmark()
    }

    private func finishBenchmark() {
        defer { restoreBenchLayout() }
        let info = Bundle.main.infoDictionary ?? [:]
        var report = Self.benchReport
        report["date"] = ISO8601DateFormatter().string(from: Date())
        report["version"] = info["CFBundleShortVersionString"] as? String ?? ""
        report["build"] = info["CFBundleVersion"] as? String ?? ""
        report["bundle"] = Bundle.main.bundleIdentifier ?? ""
        report["device"] = ProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] ?? "device"
        report["layouts"] = Self.benchGroups.map(\.prefix)
        report["model"] = TypingStats.modelInUse
        report["memEndMB"] = Self.round2(TypingStats.footprintMB() ?? -1)
        if !Self.benchNotes.isEmpty { report["notes"] = Self.benchNotes }
        guard let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]),
              let line = String(data: data, encoding: .utf8) else { return }
        Self.benchLog.notice("ENCLAVE_BENCH_RESULT \(line, privacy: .public)")
        if let group = SharedStorage.appGroupID.flatMap({ FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }) {
            let out = group.appendingPathComponent("Library/Diagnostics", isDirectory: true)
            try? FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
            try? data.write(to: out.appendingPathComponent("bench.json"))
        }
    }

    private static func percentile(_ sorted: [Double], _ p: Double) -> Double {
        guard !sorted.isEmpty else { return 0 }
        return sorted[min(sorted.count - 1, Int(Double(sorted.count - 1) * p + 0.5))]
    }

    private static func round2(_ value: Double) -> Double { (value * 100).rounded() / 100 }

    /// 基准的一组：全键盘全拼、全键盘双拼、九宫格。
    enum BenchGroup {
        case fullPinyin
        case doublePinyin(DoublePinyin)
        case nineKey

        var layout: KeyboardLayout {
            if case .nineKey = self { return .nineKey }
            return .qwerty
        }

        /// 结果里的字段前缀、layouts 里的名字。
        var prefix: String {
            switch self {
            case .fullPinyin: return "qwerty"
            case .doublePinyin: return "doublePinyin"
            case .nineKey: return "nineKey"
            }
        }

        /// 全拼用老字段名，别的组用「前缀 + 后缀」。
        func field(_ legacy: String, _ suffix: String) -> String {
            if case .fullPinyin = self { return legacy }
            return prefix + suffix
        }

        /// 每句要按的键；有音节换不出编码时为 nil。
        func keys(_ sentences: [String]) -> [[KeyKind]]? {
            var result: [[KeyKind]] = []
            for sentence in sentences {
                let syllables = sentence.split(separator: " ").map(String.init)
                let letters: String
                switch self {
                case .fullPinyin, .nineKey: letters = syllables.joined()
                case .doublePinyin(let scheme):
                    let codes = syllables.compactMap { scheme.code(for: $0) }
                    guard codes.count == syllables.count else { return nil }
                    letters = codes.joined()
                }
                if case .nineKey = self {
                    let digits = letters.compactMap { KeyboardModel.nineKeyDigit[$0] }
                    guard digits.count == letters.count else { return nil }
                    result.append(digits.map { KeyKind.nine($0) })
                } else {
                    result.append(letters.map { KeyKind.letter(String($0)) })
                }
            }
            return result
        }
    }
}

/// 基准一组跑到哪了、记下的数。
struct BenchRun {
    /// 每句要按的键。
    let keys: [[KeyKind]]
    var round = 0
    var sentence = 0
    var key = 0
    var sentenceStart: CFTimeInterval = 0
    var keyMs: [Double] = []
    var engineMs: [Double] = []
    var coldSentenceMs: Double = 0
    var peakMB: Double
    var firstCandidates: [String] = []

    init(keys: [[KeyKind]], startMB: Double) {
        self.keys = keys
        peakMB = startMB
    }
}
#endif

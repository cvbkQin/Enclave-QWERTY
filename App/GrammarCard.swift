import SwiftUI

/// 下卡只描述模型文件和本轮是否采用它。部署阶段、用时和重试归上卡。
struct GrammarCard: View {
    @EnvironmentObject private var router: AppRouter
    @ObservedObject private var grammar = GrammarDownloader.shared
    @Environment(\.scenePhase) private var scenePhase
    @State private var visible = false
    @State private var requestedFocus = false
    @AccessibilityFocusState private var focused: Bool
    @ObservedObject private var catalog = ExtDictStore.shared
    let state: DeploymentPresentation
    let feedback: () -> Void
    @Binding var confirmDelete: Bool

    var body: some View {
        DashCard {
            DictionaryCardHeader(icon: "sparkles", title: L("整句模型", "Sentence model", "文章モデル"), note: "CC BY 4.0")
            if GrammarModel.isBundled {
                bundled
            } else {
                VStack(alignment: .leading, spacing: 12) { content }
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .onAppear { visible = true }
        .onDisappear { visible = false }
        .onChange(of: state.model) { _ in
            guard visible, scenePhase == .active, UIAccessibility.isVoiceOverRunning else { return }
            if requestedFocus {
                requestedFocus = false
                focused = true
            } else if !GrammarModel.isBundled {
                UIAccessibility.post(notification: .announcement, argument: badge.title)
            }
        }
    }

    private var canAct: Bool {
        let live = DeploymentStatus.shared.snapshot
        return live.canChangeModel && live.model == state.model
    }

    private var canStartFirstDownload: Bool {
        guard state.model == .absent, !grammar.switchRestarts, !GrammarModel.isInstalled else { return false }
        return DeploymentStatus.shared.snapshot.canStartFirstDownload
    }

    /// 下载、继续下载、重试、更新：没同意隐私政策时不连网（GitHub、飞地服务器两条线路都算），
    /// 弹和热门词库一样的「先同意隐私政策」（bug #56，05 定）。已经下好的模型照常能用。
    private func download() {
        guard (state.model == .absent ? canStartFirstDownload : canAct), state.model != .downloading, state.model != .retrying,
              router.allowsDictNetwork() else { return }
        requestedFocus = UIAccessibility.isVoiceOverRunning
        grammar.download()
    }

    /// 换线路：要从头下的（下载中、暂停、失败）和「下载」一样，没同意时先弹「先同意」，进度、续传数据都不动；
    /// 还没开始下的只是换个选择，不连网（0.99 审查清单 27）。
    private func switchLine(to line: GrammarLine) {
        guard (state.model == .absent ? canStartFirstDownload : canAct), line != grammar.line else { return }
        if grammar.switchRestarts, !router.allowsDictNetwork() { return }
        grammar.switchLine(to: line)
    }

    private var toggle: some View {
        Toggle(L("使用整句模型", "Use sentence model", "文章モデルを使う"),
               isOn: Binding(get: { grammar.enabled }, set: { value in
                   guard canAct else { return }
                   grammar.setEnabled(value)
               }))
            .tint(AppColor.purple)
            .disabled(!state.canChangeModel)
    }

    @ViewBuilder private var bundled: some View {
        header(bytes: GrammarModel.installedSize, badge: grammar.enabled ? .bundled : .bundledOff)
        toggle
        Text(L("内测版已自带整句模型，不用下载，也不能删除。不想用可以停用。",
               "The beta includes the model. You can turn it off, but it can't be deleted.",
               "ベータ版には文章モデルが内蔵されています。削除はできませんが、オフにできます。"))
            .font(.footnote).foregroundStyle(.secondary)
    }

    private var badge: GrammarBadge.Kind { .model(state.model) }

    @ViewBuilder private var content: some View {
        switch state.model {
        case .absent:
            header(value: L("约 ", "~", "約 ") + megabytes(grammar.expectedSize), unit: "MB", badge: badge)
            Text(L("按词和词常在一起出现的统计挑出最通顺的整句，整句打完首选更准。完全在本机运行，不联网。",
                   "Picks the most natural sentence from statistics of which words go together, so whole sentences come out right more often. Runs fully on this \(DeviceName.current), offline.",
                   "語と語のつながりの統計から自然な文を選ぶので、文をまとめて入力したときの第一候補が正確になります。すべて端末内で動作し、通信しません。"))
                .font(.footnote).foregroundStyle(.secondary)
            linePicker(showsNote: false)
            Button(L("下载", "Download", "ダウンロード")) { download() }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(!state.canStartFirstDownload)

        case .downloading, .retrying, .paused:
            transfer
            if case .retrying(let attempt, let at) = grammar.phase {
                RetryCountdown(attempt: attempt, at: at)
            }
            if state.model == .downloading {
                Text(L("切到别的 App 也会接着下", "Keeps downloading if you switch apps", "ほかのアプリに切り替えても続きます"))
                    .font(.footnote).foregroundStyle(.secondary)
            }
            linePicker(showsNote: true)
            if state.model == .paused {
                Button(L("继续下载", "Resume", "再開")) { download() }
                    .buttonStyle(PrimaryButtonStyle())
                    .disabled(!state.canChangeModel)
            } else {
                Button(L("暂停", "Pause", "一時停止")) {
                    switch grammar.state {
                    case .downloading, .retrying: grammar.pause()
                    default: break
                    }
                }
                .buttonStyle(SoftPurpleButtonStyle())
            }

        case .downloadFailed, .verificationFailed:
            transfer
            if case .failed(let message) = grammar.phase {
                Text(message).font(.footnote).foregroundStyle(badge.text)
            }
            linePicker(showsNote: true)
            Button(state.model == .verificationFailed
                   ? L("重新下载", "Download again", "再ダウンロード")
                   : L("重试下载", "Retry download", "ダウンロードを再試行")) { download() }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(!state.canChangeModel)

        case .verifying:
            header(bytes: grammar.progress?.received, badge: badge)
            Text(L("正在检查下载的文件，校验通过后会自动部署。",
                   "Checking the downloaded file. Installation starts automatically once it passes.",
                   "ダウンロードしたファイルを検証中です。完了後に自動でインストールします。"))
                .font(.subheadline).foregroundStyle(.secondary)
            Button(L("反馈问题", "Report a problem", "問題を報告"), action: feedback)
                .buttonStyle(SoftPurpleButtonStyle())

        case .awaitingForeground, .awaitingDeployment, .deploying, .retained:
            header(bytes: GrammarModel.installedSize, badge: badge)
            Text(installationText).font(.subheadline).foregroundStyle(.secondary)

        case .enabled, .off:
            header(bytes: GrammarModel.installedSize, badge: badge)
            installed
        }
    }

    private var installationText: String {
        switch state.model {
        case .awaitingForeground:
            return L("回到飞地后会自动开始部署。", "Return to Enclave to start installation automatically.", "アプリに戻ると自動的にインストールが始まります。")
        case .retained:
            if state.canRetry {
                return L("文件已保留，在上方重试部署即可。", "The file is saved. Retry installation above.", "ファイルは保存されています。上のカードから再試行できます。")
            }
            return L("文件已保留，部署尚未完成。", "The file is saved. Installation hasn't finished.", "ファイルは保存されています。インストールは未完了です。")
        case .deploying:
            return L("部署完成后自动启用，无需重新下载。", "It will turn on after installation. No need to download again.", "インストール後に自動で有効になります。再ダウンロードは不要です。")
        default:
            if state.dictionary == .running || state.dictionary == .longWait {
                return L("当前任务结束后会自动加入词库。", "The model will be added after the current task finishes.", "現在の処理が終わると自動で辞書に追加されます。")
            }
            return L("正在准备部署。", "Preparing to install.", "インストールを準備中です。")
        }
    }

    @ViewBuilder private var installed: some View {
        if let version = grammar.updateVersion {
            updateBar(version)
        }
        toggle
        VStack(alignment: .leading, spacing: 6) {
            if let source = downloadedText {
                Text(source)
            }
            Text(grammar.enabled
                 ? L("长句一次打对的更多，键盘内存会多用一些。", "Whole sentences come out right more often; the keyboard uses a little more memory.", "長い文が一度で正しく出やすくなります。キーボードのメモリ使用は少し増えます。")
                 : L("关掉后模型留着，随时再打开。", "The model stays on your \(DeviceName.current); turn it back on any time.", "オフにしてもモデルは残り、いつでもオンに戻せます。"))
        }
        .font(.footnote).foregroundStyle(.secondary)
        Button(L("删除模型", "Delete model", "モデルを削除"), role: .destructive) {
            if canAct { confirmDelete = true }
        }
        .font(.subheadline.weight(.semibold))
        .buttonStyle(.plain)
        .foregroundStyle(.red)
        .frame(minHeight: 44)
        .disabled(!state.canChangeModel)
    }

    /// ⑧ 有新版本：只提示，点「更新」才下（391 MB 太大），装好前旧模型照常用。
    private func updateBar(_ version: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: "arrow.triangle.2.circlepath").font(.system(size: 15, weight: .semibold)).foregroundStyle(AppColor.purple)
            VStack(alignment: .leading, spacing: 2) {
                Text(L("有新版本（\(ExtDictStore.versionText(version))）", "New version (\(ExtDictStore.versionText(version)))", "新しい版（\(ExtDictStore.versionText(version))）"))
                    .font(.system(size: 15, weight: .semibold))
                Text(L("约 \(megabytes(grammar.expectedSize)) MB，不会自动下载", "About \(megabytes(grammar.expectedSize)) MB; not downloaded automatically", "約 \(megabytes(grammar.expectedSize)) MB、自動ではダウンロードしません"))
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            Button(L("更新", "Update", "更新")) { download() }
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .background(Capsule().fill(AppColor.purple))
                .buttonStyle(.plain)
                .disabled(!state.canChangeModel)
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(AppColor.softFill))
    }

    // MARK: 部件

    private func header(bytes: Int64?, badge: GrammarBadge.Kind) -> some View {
        header(value: bytes.flatMap { $0 > 0 ? megabytes($0) : nil }, unit: "MB", badge: badge)
    }

    @ViewBuilder private func header(value: String?, unit: String, badge: GrammarBadge.Kind) -> some View {
        Group {
            if let value {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) {
                        DashBigNumber(value: value, unit: unit).fixedSize()
                        GrammarBadge(kind: badge).fixedSize()
                    }
                    VStack(alignment: .leading, spacing: 8) {
                        DashBigNumber(value: value, unit: unit)
                        GrammarBadge(kind: badge)
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(badge.title + " · " + value + (unit == "%" ? "%" : " " + unit))
            } else {
                GrammarBadge(kind: badge)
            }
        }
        .accessibilityFocused($focused)
    }

    @ViewBuilder private var transfer: some View {
        let progress = grammar.progress
        let received = progress?.received ?? 0
        let source = GrammarDownloader.lineName(progress?.line ?? grammar.line)
        let total = grammar.reportedTotal
        if state.model == .downloading, let total,
           let fraction = DeploymentPresentation.fraction(received: received, reported: total) {
            header(value: "\(Int(fraction * 100))", unit: "%", badge: badge)
            GrammarBar(fraction: fraction, color: badge.text)
            Text("\(megabytes(received)) / \(megabytes(total)) MB · " + source)
                .font(.footnote.monospacedDigit()).foregroundStyle(.secondary)
        } else {
            header(value: nil, unit: "", badge: badge)
            if progress != nil {
                let amount = received.formatted(.byteCount(style: .file).locale(Loc.locale))
                Text(L("已接收 \(amount)", "Received \(amount)", "\(amount) 受信済み") + " · " + source)
                    .font(.footnote.monospacedDigit()).foregroundStyle(.secondary)
            }
        }
    }

    /// 「非中国大陆线路 · 11月26日下载」。
    private var downloadedText: String? {
        guard let line = GrammarModel.downloadedLine else { return nil }
        guard let date = GrammarModel.downloadedAt else { return GrammarDownloader.lineName(line) }
        return GrammarDownloader.lineName(line) + " · " + L("\(Loc.monthDay(date))下载", "downloaded \(Loc.monthDay(date))", "\(Loc.monthDay(date))にダウンロード")
    }

    private func megabytes(_ bytes: Int64) -> String {
        "\(Int((Double(bytes) / 1_000_000).rounded()))"
    }

    /// 「下载线路」两段选择；有进度时下面一行灰字「换线路要从头下」。
    private func linePicker(showsNote: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(L("下载线路", "Download source", "ダウンロード元")).font(.footnote).foregroundStyle(.secondary)
            LinePicker(selection: grammar.line) { switchLine(to: $0) }
                .disabled(!(state.canChangeModel || state.canStartFirstDownload))
            if showsNote {
                Text(L("换线路要从头下", "Switching starts over", "切り替えると最初から"))
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
    }
}

// MARK: - 小标签

/// 两张卡共用。静态图标避免把耗时误解为仍在推进。
struct GrammarBadge: View {
    enum Kind {
        case notDownloaded, downloading, paused, retrying, failed, verificationFailed, verifying
        case waiting, verified, downloaded, enabled, off, bundled, bundledOff
        case longWait, interrupted, deploymentFailed, ready, baseReady

        static func model(_ state: DeploymentPresentation.ModelState) -> Self {
            switch state {
            case .absent: return .notDownloaded
            case .downloading: return .downloading
            case .paused: return .paused
            case .retrying: return .retrying
            case .downloadFailed: return .failed
            case .verificationFailed: return .verificationFailed
            case .verifying: return .verifying
            case .awaitingForeground, .awaitingDeployment: return .waiting
            case .deploying(let verified): return verified ? .verified : .downloaded
            case .retained: return .downloaded
            case .enabled: return .enabled
            case .off: return .off
            }
        }

        var title: String {
            switch self {
            case .notDownloaded: return L("未下载", "Not downloaded", "未ダウンロード")
            case .downloading: return L("正在下载", "Downloading", "ダウンロード中")
            case .paused: return L("已暂停", "Paused", "一時停止中")
            case .retrying: return L("网络中断", "Connection lost", "接続が切れました")
            case .failed: return L("下载失败", "Download failed", "ダウンロード失敗")
            case .verificationFailed: return L("校验失败", "Verification failed", "検証失敗")
            case .verifying: return L("正在校验", "Verifying", "検証中")
            case .waiting: return L("等待部署", "Waiting to install", "インストール待ち")
            case .verified: return L("已校验", "Verified", "検証済み")
            case .downloaded: return L("已下载", "Downloaded", "ダウンロード済み")
            case .enabled: return L("已启用", "Enabled", "有効")
            case .off: return L("已关闭", "Off", "オフ")
            case .bundled: return L("已内置", "Built in", "内蔵")
            case .bundledOff: return L("已内置 · 已关闭", "Built in · Off", "内蔵 · オフ")
            case .longWait: return L("用时较长", "Taking longer", "時間がかかっています")
            case .interrupted: return L("上次部署中断", "Installation interrupted", "前回のインストールが中断")
            case .deploymentFailed: return L("部署失败", "Installation failed", "インストール失敗")
            case .ready: return L("已就绪", "Ready", "準備完了")
            case .baseReady: return L("基础词库已就绪", "Base dictionary ready", "基本辞書の準備完了")
            }
        }

        var icon: String {
            switch self {
            case .notDownloaded, .downloading: return "arrow.down.to.line"
            case .paused, .interrupted: return "pause.circle"
            case .retrying: return "wifi.exclamationmark"
            case .failed, .verificationFailed, .deploymentFailed: return "exclamationmark.circle"
            case .waiting, .longWait: return "clock"
            case .verifying: return "doc.text.magnifyingglass"
            case .off, .bundledOff: return "minus.circle"
            case .downloaded, .bundled: return "tray.full"
            default: return "checkmark.circle.fill"
            }
        }

        var text: Color {
            switch self {
            case .notDownloaded, .paused, .off, .bundledOff: return .secondary
            case .downloading, .verifying, .waiting, .downloaded, .bundled: return AppColor.purple
            case .retrying, .longWait, .interrupted: return Color(light: 0xA45300, dark: 0xFFB340)
            case .failed, .verificationFailed, .deploymentFailed: return Color(light: 0xC70014, dark: 0xFF7570)
            case .verified, .enabled, .ready, .baseReady: return Color(light: 0x187137, dark: 0x47DB70)
            }
        }

        var fill: Color {
            switch self {
            case .notDownloaded, .paused, .off, .bundledOff: return Color(.systemGray5)
            case .retrying, .longWait, .interrupted: return Color(hex: 0xFF9F0A).opacity(0.16)
            case .failed, .verificationFailed, .deploymentFailed: return Color(hex: 0xFF3B30).opacity(0.12)
            case .verified, .enabled, .ready, .baseReady: return Color(hex: 0x34C759).opacity(0.15)
            default: return AppColor.purple.opacity(0.12)
            }
        }
    }

    let kind: Kind
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: kind.icon).accessibilityHidden(true)
            Text(kind.title)
        }
        .font(.caption.weight(.semibold))
        .foregroundStyle(contrast == .increased ? Color.primary : kind.text)
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .frame(minHeight: 24)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(kind.fill))
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityElement(children: .combine)
    }
}

/// 进度条：高 6、圆角 3，颜色跟标签走。
private struct GrammarBar: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let fraction: Double
    let color: Color

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(Color(.systemGray5))
                Capsule().fill(color).frame(width: proxy.size.width * min(max(fraction, 0), 1))
            }
        }
        .frame(height: 6)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.25), value: fraction)
        .accessibilityHidden(true)
    }
}

/// 重试中：倒计时小圈「8 秒后自动重试（第 2 次，共 3 次）」，一秒一跳。
private struct RetryCountdown: View {
    let attempt: Int
    let at: Date

    var body: some View {
        DeploymentClock { now in
            let total = pow(2, Double(attempt))
            let left = max(0, Int(at.timeIntervalSince(now).rounded(.up)))
            HStack(spacing: 6) {
                ZStack {
                    Circle().stroke(GrammarBadge.Kind.retrying.fill, lineWidth: 2)
                    Circle().trim(from: 0, to: Double(left) / total)
                        .stroke(GrammarBadge.Kind.retrying.text, style: StrokeStyle(lineWidth: 2, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                }
                .frame(width: 13, height: 13)
                Text(L("\(left) 秒后自动重试（第 \(attempt) 次，共 \(GrammarDownloader.maxRetries) 次）",
                       "Retrying in \(left) s (try \(attempt) of \(GrammarDownloader.maxRetries))",
                       "\(left) 秒後に自動で再試行（\(GrammarDownloader.maxRetries) 回中 \(attempt) 回目）"))
                    .font(.footnote.weight(.medium)).monospacedDigit()
                    .foregroundStyle(GrammarBadge.Kind.retrying.text)
            }
        }
    }
}

/// 两段选择，每段两行。选中的那段白底（深色 #636366）带淡阴影。
private struct LinePicker: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let selection: GrammarLine
    let choose: (GrammarLine) -> Void

    var body: some View {
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 2)) : AnyLayout(HStackLayout(spacing: 2))
        layout {
            ForEach(GrammarLine.allCases) { line in
                let selected = line == selection
                Button { choose(line) } label: {
                    VStack(spacing: 1) {
                        Text(title(line)).font(.subheadline.weight(selected ? .semibold : .regular))
                        Text(subtitle(line)).font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    .foregroundStyle(selected ? Color.primary : Color.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(
                        RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .fill(selected ? Color(light: 0xFFFFFF, dark: 0x636366) : .clear)
                            .shadow(color: .black.opacity(selected ? 0.08 : 0), radius: 3, y: 1)
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(title(line) + L("，", ", ", "、") + subtitle(line))
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
        .padding(2)
        .background(RoundedRectangle(cornerRadius: 11, style: .continuous).fill(Color(.tertiarySystemFill)))
    }

    private func title(_ line: GrammarLine) -> String {
        switch line {
        case .global: return L("非中国大陆", "Outside Mainland China", "中国本土以外")
        case .cn: return L("中国大陆", "Mainland China", "中国本土")
        }
    }

    private func subtitle(_ line: GrammarLine) -> String {
        switch line {
        case .global: return L("万象 GitHub", "Wanxiang GitHub", "万象 GitHub")
        case .cn: return L("飞地服务器", "Enclave server", "Enclave サーバー")
        }
    }
}

/// 浅紫整条按钮：「暂停」「换到…线路下载」。
struct SoftPurpleButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.semibold))
            .foregroundStyle(AppColor.purple.opacity(isEnabled ? 1 : 0.4))
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(AppColor.softFill.opacity(configuration.isPressed ? 0.7 : 1)))
    }
}

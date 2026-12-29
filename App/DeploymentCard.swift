import SwiftUI
import UIKit

private extension RimeDeployment.Stage {
    var title: String {
        switch self {
        case .preparing: return L("正在准备文件", "Preparing files", "ファイルを準備中")
        case .dictionaries: return L("正在整理扩展词", "Preparing extra words", "拡張辞書を整理中")
        case .waitingForEngine: return L("等待输入引擎空闲", "Waiting for the input engine", "入力エンジンの空き待ち")
        case .startingEngine: return L("正在启动输入引擎", "Starting the input engine", "入力エンジンを起動中")
        case .compiling: return L("正在本机生成词库", "Building the dictionary on this device", "この端末で辞書を作成中")
        case .finishingEngine: return L("正在完成词库生成", "Finishing the build", "辞書作成の最終処理中")
        case .validating: return L("正在检查部署结果", "Checking the dictionary", "辞書を確認中")
        case .publishing: return L("正在启用词库", "Activating the dictionary", "辞書を有効化中")
        case .finishing: return L("正在收尾", "Finishing up", "最終処理中")
        case .done: return L("已就绪", "Ready", "準備完了")
        case .failed: return L("部署失败", "Installation failed", "インストール失敗")
        }
    }
}

private extension DeploymentTimeline.Step {
    var title: String {
        switch self {
        case .files: return L("准备文件", "Prepare files", "ファイルの準備")
        case .dictionaries: return L("整理扩展词", "Prepare extra words", "拡張辞書の整理")
        case .engine: return L("等待并启动引擎", "Wait for and start the engine", "エンジンの待機と起動")
        case .build: return L("生成词库", "Build dictionary", "辞書の作成")
        case .publish: return L("检查并启用", "Check and activate", "確認と有効化")
        }
    }
}

private func duration(_ seconds: Int) -> String {
    let h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60
    let hours = h > 0 ? L("\(h) 小时 ", "\(h) h ", "\(h)時間") : ""
    let minutes = h > 0 || m > 0 ? L("\(m) 分 ", "\(m) min ", "\(m)分") : ""
    return hours + minutes + L("\(s) 秒", "\(s) s", "\(s)秒")
}

private func totalTime(_ seconds: Int) -> String {
    L("本次部署已用 \(duration(seconds))", "Total time \(duration(seconds))", "今回の経過時間 \(duration(seconds))")
}

private var unfinished: String { L("尚未完成", "Still in progress", "まだ完了していません") }

/// 只刷新显示。不用进入页面的时间推算任务起点。
struct DeploymentClock<Content: View>: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var visible = false
    @ViewBuilder var content: (Date) -> Content

    var body: some View {
        Group {
            if visible && scenePhase == .active {
                TimelineView(.periodic(from: .now, by: 1)) { tick in content(tick.date) }
            } else {
                content(Date())
            }
        }
        .onAppear { visible = true }
        .onDisappear { visible = false }
    }
}

/// 模糊拼音、双拼和扩展词库页共用这一轮的步骤与总耗时。
struct DeploymentProgressLabel: View {
    @ObservedObject private var deployer = RimeDeployer.shared

    var body: some View {
        if deployer.state == .deploying, let trace = deployer.deployment, trace.running {
            let long = deployer.isLongWaiting
            DeploymentClock { now in
                let time = DeploymentTimeline(trace, at: now)
                let hint = long ? L("用时较长", "Taking longer", "時間がかかっています") + " · " : ""
                Text(hint + trace.stage.title + " · " + (time.total.map(totalTime) ?? unfinished))
                    .monospacedDigit()
            }
        } else {
            Text(L("等待部署", "Waiting to install", "インストール待ち"))
        }
    }
}

private struct DeploymentDetails: View {
    let time: DeploymentTimeline
    let round: Int
    let storage: String
    let interrupted: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(time.rows.indices, id: \.self) { index in
                let row = time.rows[index]
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Image(systemName: symbol(row.status))
                        .foregroundStyle(color(row.status)).accessibilityHidden(true)
                    ViewThatFits(in: .horizontal) {
                        HStack {
                            Text(row.step.title).fixedSize()
                            Spacer(minLength: 4)
                            Text(value(row)).fixedSize()
                        }
                        VStack(alignment: .leading, spacing: 3) {
                            Text(row.step.title)
                            Text(value(row))
                        }
                    }
                }
                .foregroundStyle(row.status == .current ? AppColor.purple : Color.secondary)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel([row.step.title, status(row.status), row.seconds.map(duration)]
                    .compactMap { $0 }.joined(separator: " · "))
            }
            Divider()
            let parts = [round > 1 ? L("第 \(round) 轮", "Round \(round)", "第\(round)回") : nil,
                         time.total.map(totalTime), storage.isEmpty ? nil : storage]
            Text(parts.compactMap { $0 }.joined(separator: " · "))
                .font(.footnote).foregroundStyle(.secondary)
        }
        .font(.subheadline.monospacedDigit())
        .fixedSize(horizontal: false, vertical: true)
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color(.secondarySystemFill)))
    }

    private func value(_ row: DeploymentTimeline.Row) -> String {
        let label = status(row.status)
        guard let seconds = row.seconds else { return label }
        return row.status == .complete ? duration(seconds) : label + " · " + duration(seconds)
    }

    private func status(_ status: DeploymentTimeline.Row.Status) -> String {
        switch status {
        case .complete: return L("已完成", "Done", "完了")
        case .current: return L("进行中", "In progress", "処理中")
        case .failed: return interrupted ? L("已中断", "Interrupted", "中断") : L("失败", "Failed", "失敗")
        case .pending: return L("尚未开始", "Not started", "未開始")
        }
    }

    private func symbol(_ status: DeploymentTimeline.Row.Status) -> String {
        switch status {
        case .complete: return "checkmark.circle.fill"
        case .current: return "record.circle"
        case .failed: return interrupted ? "pause.circle" : "exclamationmark.circle"
        case .pending: return "circle"
        }
    }

    private func color(_ status: DeploymentTimeline.Row.Status) -> Color {
        switch status {
        case .complete: return DashColor.ok
        case .current: return AppColor.purple
        case .failed: return interrupted ? .orange : .red
        case .pending: return .secondary
        }
    }
}

/// 卡头先让状态（或许可）换行，保留标题和完整文字。
struct DictionaryCardHeader: View {
    let icon: String
    let title: String
    var badge: GrammarBadge.Kind?
    var note: String?

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 0) {
                heading.fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 0)
                trailing.fixedSize()
            }
            VStack(alignment: .leading, spacing: 8) {
                heading
                trailing
            }
        }
    }

    private var heading: some View {
        DashCardHeader(icon: icon, title: title, color: DashColor.input)
            .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var trailing: some View {
        if let badge { GrammarBadge(kind: badge) }
        if let note { Text(note).font(.footnote).foregroundStyle(.secondary) }
    }
}

struct DeploymentCard: View {
    @Environment(\.featureBadges) private var badges
    let state: DeploymentPresentation
    let size: Int64?
    let fuzzyCount: Int
    let feedback: () -> Void

    @ObservedObject private var deployer = RimeDeployer.shared
    @Environment(\.scenePhase) private var scenePhase
    @State private var expanded = false
    @State private var visible = false
    @State private var requestedFocus = false
    @AccessibilityFocusState private var focused: Bool

    var body: some View {
        DashCard {
            DictionaryCardHeader(icon: "character.book.closed", title: L("万象拼音", "Wanxiang Pinyin", "万象ピンイン"), badge: badge)
            VStack(alignment: .leading, spacing: 12) {
                switch state.dictionary {
                case .running, .longWait:
                    if let trace = deployer.deployment, trace.running {
                        running(trace)
                    } else {
                        confirming
                    }
                case .ready: ready
                case .interrupted, .failed: stopped
                case .checking, .waiting: confirming
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
        }
        .onAppear { visible = true }
        .onDisappear { visible = false }
        .onChange(of: announcement) { text in
            guard visible, scenePhase == .active, UIAccessibility.isVoiceOverRunning else { return }
            if requestedFocus {
                requestedFocus = false
                focused = true
            } else {
                UIAccessibility.post(notification: .announcement, argument: text)
            }
        }
    }

    private var badge: GrammarBadge.Kind? {
        switch state.dictionary {
        case .longWait: return .longWait
        case .failed: return .deploymentFailed
        case .interrupted: return .interrupted
        case .ready: return state.baseOnly ? .baseReady : .ready
        default: return nil
        }
    }

    private var announcement: String {
        switch state.dictionary {
        case .running, .longWait:
            return [badge?.title, deployer.deployment?.stage.title].compactMap { $0 }.joined(separator: " · ")
        case .checking, .waiting: return pendingTitle
        default: return badge?.title ?? ""
        }
    }

    private func headline(_ text: String) -> some View {
        Text(text).font(.title3.bold()).accessibilityFocused($focused)
    }

    private func running(_ trace: RimeDeployment) -> some View {
        let long = state.dictionary == .longWait
        let heading = DeploymentPresentation.heading(trace, continuing: deployer.applyingLatestSettings)
        let title: String
        switch heading {
        case .recovering: title = L("正在恢复部署", "Resuming installation", "インストールを再開中")
        case .applyingLatest: title = L("正在应用最新设置", "Applying the latest settings", "最新の設定を適用中")
        case .stage: title = trace.stage.title
        }
        let meta = storage
        return VStack(alignment: .leading, spacing: 12) {
            headline(title)
            DeploymentClock { now in
                let time = DeploymentTimeline(trace, at: now)
                let stage = heading != .stage ? trace.stage.title + " · " : ""
                let step = time.current.map { L("本步已用 \(duration($0))", "This step has taken \(duration($0))", "この段階で \(duration($0)) 経過") }
                let elapsed = step ?? time.total.map(totalTime)
                let tail = long && elapsed != nil ? L("，尚未完成。", " and is still in progress.", "。まだ完了していません。") : ""
                VStack(alignment: .leading, spacing: 8) {
                    Text(stage + (elapsed ?? unfinished) + tail)
                        .font(.subheadline.monospacedDigit()).foregroundStyle(.secondary)
                    if heading != .stage, let total = time.total, step != nil {
                        Text(totalTime(total)).font(.footnote.monospacedDigit()).foregroundStyle(.secondary)
                    }
                    if expanded {
                        DeploymentDetails(time: time, round: trace.round, storage: meta, interrupted: false)
                    }
                }
            }
            if long {
                actions(retry: false)
            } else {
                disclosure
            }
        }
    }

    private var pendingTitle: String {
        state.dictionary == .waiting
            ? L("正在准备部署", "Preparing to install", "インストールの準備中")
            : L("正在确认部署状态", "Checking installation status", "インストール状態を確認中")
    }

    @ViewBuilder private var confirming: some View {
        headline(pendingTitle)
        feedbackButton
    }

    @ViewBuilder private var ready: some View {
        let date = RimeDeployer.deployedAt.map { L("\(Loc.monthDay($0)) 部署", "Installed \(Loc.monthDay($0))", "\(Loc.monthDay($0))にインストール") }
        let detail = [date, storage.isEmpty ? nil : storage].compactMap { $0 }.joined(separator: " · ")
        if !detail.isEmpty { Text(detail).font(.subheadline.monospacedDigit()) }
        Text(L("在本机编译，键盘要开「允许完全访问」才能读到。", "Built on this device. The keyboard needs Allow Full Access to read it.", "この端末で作成します。キーボードで読み込むには「フルアクセスを許可」が必要です。"))
            .font(.footnote).foregroundStyle(.secondary)
        if deployer.deployment?.stage == .done { finishedDetails }
        Divider()
        Button(L("重新部署词库", "Reinstall dictionary", "辞書を再インストール")) {
            DeploymentStatus.shared.start(ifShowing: .ready)
        }
        .buttonStyle(.plain).font(.subheadline.weight(.semibold))
        .foregroundStyle(AppColor.purple).frame(minHeight: 44)
        .disabled(!state.canMaintain)
    }

    @ViewBuilder private var stopped: some View {
        let interrupted = state.dictionary == .interrupted
        headline(stoppedTitle)
        if state.canRetry {
            Text(interrupted
                 ? L("当前没有部署任务，可以安全重试。", "No installation is running. You can retry now.", "処理は停止しています。安全に再試行できます。")
                 : L("本次部署已结束，可以重试。", "Installation has stopped. You can retry now.", "今回の処理は終了しました。再試行できます。"))
                .font(.subheadline).foregroundStyle(.secondary)
        }
        if interrupted || deployer.deployment?.stage == .failed { finishedDetails }
        if state.canRetry { actions(retry: true) } else { feedbackButton }
    }

    private var stoppedTitle: String {
        if RimeStore.paths == nil {
            return L("无法访问键盘共享目录", "Keyboard storage is unavailable", "キーボードの共有領域を利用できません")
        }
        if RimeDeployer.bundledVersion == nil {
            return L("App 缺少内置词库", "The built-in dictionary is missing", "内蔵辞書がありません")
        }
        if state.dictionary == .interrupted {
            if let stage = deployer.lastInterruption?.stage {
                if stage == .compiling {
                    return L("生成词库时中断", "Interrupted while building the dictionary", "辞書の作成中に中断しました")
                }
                return L("中断时的步骤", "Last step", "中断した段階") + " · " + stage.title
            }
            return L("上次部署未完成", "The last installation did not finish", "前回のインストールが完了していません")
        }
        // 04 的部署错误仅包含可公开文案或错误码，不展示文件、路径或日志。
        if case .failed(let message) = deployer.state { return message }
        return RimeDeployment.Stage.failed.title
    }

    @ViewBuilder private var finishedDetails: some View {
        if let trace = deployer.deployment {
            if expanded {
                let interrupted = state.dictionary == .interrupted
                DeploymentDetails(time: DeploymentTimeline(trace, at: Date(), interrupted: interrupted),
                                  round: trace.round, storage: storage, interrupted: interrupted)
            }
            disclosure
        }
    }

    private var storage: String {
        var parts: [String] = []
        if let size, size > 0 {
            parts.append(size.formatted(.byteCount(style: .file).locale(Loc.locale)))
        }
        if fuzzyCount > 0 {
            parts.append(L("模糊拼音 \(fuzzyCount) 组", "\(fuzzyCount) fuzzy pairs", "あいまい入力 \(fuzzyCount) 組"))
        }
        return parts.joined(separator: " · ")
    }

    private var detailsTitle: String {
        expanded ? L("收起详情", "Hide details", "詳細を閉じる") : L("查看详情", "View details", "詳細を見る")
    }

    private var disclosureValue: String {
        expanded ? L("已展开", "Expanded", "展開中") : L("已收起", "Collapsed", "折りたたみ中")
    }

    private var detailsLabel: some View {
        FeatureTitle(detailsTitle, isNew: badges.visible.contains(.deploymentDetails))
    }

    @ViewBuilder private var disclosure: some View {
        Divider()
        Button { expanded.toggle() } label: {
            HStack {
                detailsLabel
                Spacer()
                Image(systemName: expanded ? "chevron.up" : "chevron.down")
            }
            .frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain).font(.subheadline.weight(.semibold))
        .foregroundStyle(AppColor.purple).accessibilityValue(disclosureValue)
    }

    private var feedbackButton: some View {
        Button(action: feedback) {
            Label(L("反馈问题", "Report a problem", "問題を報告"), systemImage: "envelope")
                .padding(.horizontal, 8)
        }
        .buttonStyle(SoftPurpleButtonStyle())
    }

    @ViewBuilder private func firstAction(retry: Bool) -> some View {
        if retry {
            Button {
                requestedFocus = UIAccessibility.isVoiceOverRunning
                DeploymentStatus.shared.start(ifShowing: state.dictionary)
            } label: {
                Label(L("重试部署", "Retry install", "再試行"), systemImage: "arrow.clockwise")
                    .padding(.horizontal, 8)
            }
            .buttonStyle(PrimaryButtonStyle())
        } else {
            Button { expanded.toggle() } label: {
                Label { detailsLabel } icon: { Image(systemName: "info.circle") }
                    .padding(.horizontal, 8)
            }
            .buttonStyle(SoftPurpleButtonStyle()).accessibilityValue(disclosureValue)
        }
    }

    private func actions(retry: Bool) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) { firstAction(retry: retry); feedbackButton }
            VStack(spacing: 10) { firstAction(retry: retry); feedbackButton }
        }
    }
}

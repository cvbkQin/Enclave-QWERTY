import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// App 里用的品牌色。
enum AppColor {
    static let purple = Color(red: 0x5B / 255, green: 0x4B / 255, blue: 0xE8 / 255)
    static let violet = Color(red: 0x7C / 255, green: 0x3A / 255, blue: 0xED / 255)
    static let gold = Color(red: 0xFD / 255, green: 0xE6 / 255, blue: 0x8A / 255)
    /// 键盘常用词的星标 #FF9F0A。
    static let keyboardStar = Color(red: 0xFF / 255, green: 0x9F / 255, blue: 0x0A / 255)
    static let softFill = purple.opacity(0.12)
    /// 建议标签：字 #4A3BD6；未选白底 #DCD6FB 细圈，选中 #ECEAFD 底 #8B7CF6 细圈。
    static let deepPurple = Color(UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0xC4 / 255, green: 0xB5 / 255, blue: 0xFD / 255, alpha: 1)
        : UIColor(red: 0x4A / 255, green: 0x3B / 255, blue: 0xD6 / 255, alpha: 1) })
    static let chipRing = Color(red: 0xDC / 255, green: 0xD6 / 255, blue: 0xFB / 255)
    static let chipSelectedRing = Color(red: 0x8B / 255, green: 0x7C / 255, blue: 0xF6 / 255)
    static let chipSelectedFill = Color(UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.24, green: 0.21, blue: 0.40, alpha: 1)
        : UIColor(red: 0xEC / 255, green: 0xEA / 255, blue: 0xFD / 255, alpha: 1) })
    static let heroGradient = LinearGradient(colors: [Color(red: 0x4F / 255, green: 0x46 / 255, blue: 0xE5 / 255), violet],
                                             startPoint: .topLeading, endPoint: .bottomTrailing)
}

enum AppSettings {
    /// iOS 只允许跳到本 App 的设置页（里面有「键盘 › 允许完全访问」），不能直接跳到 通用 › 键盘。
    static func open() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }
}

/// 键盘能不能用：加没加键盘、完全访问、模型接口。
enum Readiness {
    /// 先看键盘自己记下的标记；键盘没开完全访问时写不进来，再看系统的键盘列表（AppleKeyboards，第三方键盘是扩展的 bundle id）。
    static var keyboardAdded: Bool {
        if KeyboardStatus.keyboardSeen { return true }
        guard let app = Bundle.main.bundleIdentifier else { return false }
        let keyboards = UserDefaults.standard.object(forKey: "AppleKeyboards") as? [String] ?? []
        return keyboards.contains("\(app).keyboard")
    }

    /// 键盘出现时记下来的；nil 表示键盘还没用过。
    static var fullAccess: Bool? { KeyboardStatus.fullAccess }
}

/// 设置列表行前面的彩色方块图标。
struct RowIcon: View {
    var systemName: String
    var color: Color
    var size: CGFloat = 29

    var body: some View {
        Image(systemName: systemName)
            .font(.system(size: size * 0.55, weight: .medium))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(RoundedRectangle(cornerRadius: size * 0.24, style: .continuous).fill(color))
    }
}

/// 设置列表的一行：图标、标题、右边灰字。
struct IconRow: View {
    var systemName: String
    var color: Color
    var title: String
    var value: String?

    var body: some View {
        HStack(spacing: 12) {
            RowIcon(systemName: systemName, color: color)
            Text(title)
            Spacer()
            if let value { Text(value).foregroundStyle(.secondary) }
        }
    }
}

/// 首页和键盘页共用状态与优先级。就绪后仍保留首页的模型和扩展数量。
struct PinyinStatus {
    let text: String
    let color: Color

    @MainActor
    static func current(_ state: DeploymentPresentation, includeExtras: Bool = false) -> PinyinStatus {
        let badge: GrammarBadge.Kind
        switch state.summary {
        case .dictionary(.running):
            return PinyinStatus(text: L("部署中", "Installing", "インストール中"), color: DashColor.system)
        case .dictionary(.longWait):
            return PinyinStatus(text: L("部署用时较长", "Installation taking longer", "インストールに時間がかかっています"), color: GrammarBadge.Kind.longWait.text)
        case .dictionary(.checking):
            return PinyinStatus(text: L("正在确认部署状态", "Checking status", "状態を確認中"), color: DashColor.system)
        case .dictionary(.waiting): badge = .waiting
        case .dictionary(.interrupted): badge = .interrupted
        case .dictionary(.failed), .model(.retained): badge = .deploymentFailed
        case .dictionary(.ready):
            var text = GrammarBadge.Kind.ready.title
            if includeExtras {
                let count = ExtDict.activeCount
                if state.model == .enabled { text += L(" · 整句模型", " · Sentence model", "・文章モデル") }
                if count > 0 { text += L(" · 扩展 \(count)", " · +\(count) extra", "・拡張 \(count)") }
            }
            return PinyinStatus(text: text, color: DashColor.ok)
        case .model(let model): badge = .model(model)
        }
        return PinyinStatus(text: badge.title, color: badge.text)
    }
}

/// 全宽紫色主按钮。
struct PrimaryButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.semibold))
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(AppColor.purple.opacity(isEnabled ? (configuration.isPressed ? 0.8 : 1) : 0.4)))
    }
}

/// 共享配置不可用时首页顶部的提示条。
struct SharedConfigBanner: View {
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label(L("键盘读不到 App 里的设置", "The keyboard can't read the app's settings", "キーボードがアプリの設定を読み込めません"), systemImage: "exclamationmark.triangle.fill")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.orange)
            Text(L("当前签名没有拿到 App Group。复制配置后，在键盘里点「从剪贴板导入配置」，导入后剪贴板会自动清空。", "This build has no App Group. Copy the settings, then tap \"Import settings from clipboard\" in the keyboard. The clipboard is cleared afterward.", "このビルドでは App Group が使えません。設定をコピーして、キーボードで「クリップボードから設定を読み込む」をタップしてください。読み込み後にクリップボードは消去されます。"))
                .font(.footnote)
                .foregroundStyle(.secondary)
            Button(copied ? L("已复制", "Copied", "コピーしました") : L("复制配置", "Copy settings", "設定をコピー")) {
                if let string = SettingsStore.exportString() {
                    AppClipboard.copy(string)
                    copied = true
                }
            }
            .font(.footnote.weight(.semibold))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.orange.opacity(0.12)))
    }
}

/// 键盘没开完全访问时，App 里改的设置读不到（P10）：「键盘」「模糊拼音」页顶部的黄色提示条。
struct NotSyncedBanner: View {
    var body: some View {
        if KeyboardStatus.fullAccess == false {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: "lock.fill")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 24, height: 24)
                    .background(Circle().fill(Color(hex: 0xFF9500)))
                VStack(alignment: .leading, spacing: 3) {
                    Text(L("这些设置还没同步到键盘", "These settings aren't on the keyboard yet", "この設定はまだキーボードに反映されていません"))
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Color(hex: 0x3A2E10))
                    Text(L("键盘没开「允许完全访问」，读不到 App 里的设置，目前用默认值。拼音布局可以在键盘上长按「中/英」切换。",
                           "Allow Full Access is off, so the keyboard can't read the app's settings and uses defaults. Touch and hold 中/英 on the keyboard to switch the pinyin layout.",
                           "「フルアクセスを許可」がオフのため、キーボードはアプリの設定を読めず初期設定で動いています。ピンインの配列はキーボードの「中/英」を長押しで切り替えられます。"))
                        .font(.system(size: 12.5))
                        .foregroundStyle(Color(hex: 0x6B5A2E))
                        .fixedSize(horizontal: false, vertical: true)
                    Button(L("去开启", "Turn On", "オンにする")) { AppSettings.open() }
                        .font(.system(size: 12.5, weight: .semibold))
                        .padding(.top, 2)
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color(hex: 0xFFF4D6)))
        }
    }
}

extension View {
    /// 多行输入框（回车是换行）编辑时，导航栏右上角出现「完成」，点了收起键盘；不在编辑时不显示。
    func doneEditingButton(_ editing: Bool) -> some View {
        toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                if editing {
                    Button {
                        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                    } label: {
                        Text(L("完成", "Done", "完了")).font(.system(size: 17, weight: .semibold))
                    }
                    .tint(AppColor.purple)
                }
            }
        }
    }
}

/// App 里往剪贴板写字（历史页复制结果、原文，复制配置、弹出记录）：记成飞地自己复制的（OwnCopy），
/// 键盘的帮回键、帮回后「又复制了别的话」都不把它当成别人发来的新一句（用户 12-14：复制帮回的内容不会接着帮回，不做帮回识别）。
enum AppClipboard {
    static func copy(_ text: String) {
        UIPasteboard.general.string = text
        OwnCopy.note(UIPasteboard.general.changeCount)
    }

    private static var observer: NSObjectProtocol?
    private static var activity: [NSObjectProtocol] = []
    /// 开着文字选择、正显示着的正文有几处（ownCopySelectable）。
    private static var selectableShown = 0
    /// 这一次回到前台时剪贴板的编号：之前（在别的 App、退后台时）复制的不算飞地复制的。nil：现在不在前台。
    private static var countWhenActive: Int?
    /// 用户最后一次在飞地窗口里按下的时间（TouchStamp）。
    fileprivate static var lastTouch: CFTimeInterval?
    /// 按下以后多久之内的剪贴板变化算在飞地里拷贝的（长按正文、点「拷贝」）。
    private static let touchWindow: CFTimeInterval = 10

    /// 历史详情等处的正文开了文字选择，用系统菜单「拷贝」不经过 copy，原来不记，回聊天后帮回键会弹、帮回会离开（0.99 复审 #280 Z13）。
    /// 只在这样的正文显示着、App 在前台、整屏显示（iPad 没分屏、没开台前调度的小窗）、用户 10 秒内在飞地窗口里按过时，
    /// 把剪贴板变化记成飞地复制的（AA8：原来 App 开着时的变化都算，iPad 分屏另一边复制的、回前台时补发的通知，
    /// 别人那句会被当成自己复制的，帮回键不弹、回错人；AB9：侧拉的 App、外接显示器上的 App 里复制时，飞地还是整屏、在前台，
    /// 要看手是不是在飞地这边）。
    /// 可编辑的框（风格提示词、反馈表单）里用系统菜单拷贝的不记（AB10，03 判断接受）：那是自己写的字，回聊天后帮回键会为它弹，
    /// 要点了才帮回；为它放宽，别的 App 里复制的就更可能被当成自己的，那是回错人。
    /// 只读编号、不读内容，不会弹「粘贴自…」。App 启动时调一次（只记前后台）。
    static func observeOwnCopies() {
        guard activity.isEmpty else { return }
        let center = NotificationCenter.default
        activity = [
            center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated { countWhenActive = UIPasteboard.general.changeCount }
            },
            // 退后台、锁屏时按下的时间也清掉（AC5）：CACurrentMediaTime 在睡眠时不走，醒来后旧的按下还像是刚按的。
            center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated {
                    countWhenActive = nil
                    lastTouch = nil
                }
            },
        ]
    }

    static func selectableAppeared() {
        selectableShown += 1
        guard observer == nil else { return }
        observer = NotificationCenter.default.addObserver(forName: UIPasteboard.changedNotification, object: nil, queue: .main) { note in
            guard (note.object as? UIPasteboard)?.name == UIPasteboard.Name.general else { return }
            MainActor.assumeIsolated {
                guard selectableShown > 0, UIApplication.shared.applicationState == .active, let start = countWhenActive,
                      let touched = lastTouch, CACurrentMediaTime() - touched < touchWindow, showsFullScreen else { return }
                let count = UIPasteboard.general.changeCount
                if count != start { OwnCopy.note(count) }
            }
        }
    }

    static func selectableDisappeared() {
        selectableShown = max(0, selectableShown - 1)
        guard selectableShown == 0, let observer else { return }
        NotificationCenter.default.removeObserver(observer)
        self.observer = nil
    }

    /// App 占满整个屏幕：iPad 分屏、台前调度的小窗里，旁边 App 的复制分不出来，不记。侧拉时飞地还是整屏，靠 lastTouch 分（AB9）。
    @MainActor private static var showsFullScreen: Bool {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        guard scenes.count == 1, let scene = scenes.first,
              let window = scene.windows.first(where: \.isKeyWindow) ?? scene.windows.first else { return false }
        return window.bounds.size == scene.screen.bounds.size
    }
}

extension View {
    /// 开文字选择的正文（都是飞地自己显示的字）：用系统菜单「拷贝」的也记成飞地自己复制的（AppClipboard，Z13、AA8、AB9）。
    func ownCopySelectable() -> some View {
        textSelection(.enabled)
            .background(TouchStampInstaller())
            .onAppear { AppClipboard.selectableAppeared() }
            .onDisappear { AppClipboard.selectableDisappeared() }
    }
}

/// 记下用户最后一次在飞地窗口里按下的时间（AB9）。不认任何手势：一按下就放弃，不拦、不等，别的手势和点按照常。
private final class TouchStamp: UIGestureRecognizer {
    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        AppClipboard.lastTouch = CACurrentMediaTime()
        state = .failed
    }
}

/// 开文字选择的正文后面垫一个看不见、不接触摸的视图：放进窗口时给窗口装一个 TouchStamp（每个窗口一个）。
private struct TouchStampInstaller: UIViewRepresentable {
    func makeUIView(context: Context) -> Host {
        let view = Host()
        view.isUserInteractionEnabled = false
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ uiView: Host, context: Context) {}

    final class Host: UIView {
        override func didMoveToWindow() {
            super.didMoveToWindow()
            guard let window, !(window.gestureRecognizers ?? []).contains(where: { $0 is TouchStamp }) else { return }
            window.addGestureRecognizer(TouchStamp(target: nil, action: nil))
        }
    }
}

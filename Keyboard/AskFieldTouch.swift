import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

// MARK: - 菜单弹在哪（bug #73，design/ask-field-edit AF1）

struct AskMenuSourceKey: PreferenceKey {
    static var defaultValue: AskMenuSource?
    static func reduce(value: inout AskMenuSource?, nextValue: () -> AskMenuSource?) {
        if value == nil { value = nextValue() }
    }
}

/// 识意框里那一行字在键盘里的框（AskField 自己量，用来算点在第几个字上、菜单从哪里弹）。
struct AskLineFrameKey: PreferenceKey {
    static var defaultValue: CGRect = .zero
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}

/// 整个识意框在键盘里的框（菜单从它下沿弹）。AskField 自己量，交给点按层算菜单在哪，和 KeyboardView 画的对得上
/// （0.99 复审 AI1：原来点按层拿那一行字的框算，算出来的菜单比画的高，iPad 上点菜单按钮当成点框外，菜单收了）。
struct AskFieldFrameKey: PreferenceKey {
    static var defaultValue: CGRect = .zero
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}

enum AskMenuPlacement {
    /// 菜单（连上面的小箭头）的框，箭头尖在菜单里的横坐标。keyboard：整个键盘的大小。见 AskFieldLayout.menuFrame。
    static func frame(_ source: AskMenuSource, width: CGFloat, keyboard: CGSize) -> (frame: CGRect, arrowX: CGFloat) {
        AskFieldLayout.menuFrame(source, size: CGSize(width: width, height: CardEditMenu.height + CardEditMenu.arrow),
                                 keyboard: keyboard, margin: CardEditMenu.edgeMargin)
    }
}

// MARK: - 点按、长按

/// 识意框的点按、长按（bug #73，AF1）：用 UIKit 手势，拿得到手指在第几个字上；长按约 0.45 秒。
/// 菜单开着时盯着键盘上别处的按下：点在框外、菜单外就收起菜单（AF1「点框外…菜单收起」），那一下照常生效（打字、点按钮）。
/// VoiceOver 不读这一层，读的是外面那个「识意输入框」。
struct AskFieldTouch: UIViewRepresentable {
    var onTap: (CGPoint) -> Void
    var onLongPress: (CGPoint) -> Void
    /// 菜单开着时：从哪里弹、多宽（算出菜单在哪，点在菜单上不收）。nil 是没开。
    var menu: (source: AskMenuSource, width: CGFloat)?
    /// 框里那一行字的左上角在这一层里的哪里（这一层往外伸、盖满整个识意框，0.99 复审 #303 AJ2）。
    /// 交给 onTap、onLongPress 的点按那一行字的左上角算。
    var lineOrigin: CGPoint = .zero
    var onOutside: () -> Void

    func makeUIView(context: Context) -> AskFieldTouchView { AskFieldTouchView() }

    func updateUIView(_ view: AskFieldTouchView, context: Context) {
        view.onTap = onTap
        view.onLongPress = onLongPress
        view.onOutside = onOutside
        view.lineOrigin = lineOrigin
        view.setMenu(menu)
    }
}

final class AskFieldTouchView: UIView {
    var onTap: ((CGPoint) -> Void)?
    var onLongPress: ((CGPoint) -> Void)?
    var onOutside: (() -> Void)?
    var lineOrigin: CGPoint = .zero
    private var menu: (source: AskMenuSource, width: CGFloat)?
    private let watcher = AskOutsideTouches(target: nil, action: nil)

    /// 长按多久弹菜单（AF1「按住约 0.45 秒」）。
    static let pressDuration: TimeInterval = 0.45

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isAccessibilityElement = false
        accessibilityElementsHidden = true
        let long = UILongPressGestureRecognizer(target: self, action: #selector(longPressed(_:)))
        long.minimumPressDuration = Self.pressDuration
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped(_:)))
        // 松手早于 0.45 秒长按就失败，点按马上生效，不会慢半拍。
        tap.require(toFail: long)
        addGestureRecognizer(long)
        addGestureRecognizer(tap)
        watcher.cancelsTouchesInView = false
        watcher.delaysTouchesBegan = false
        watcher.delaysTouchesEnded = false
        watcher.onTouch = { [weak self] touch in self?.watched(touch) }
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    func setMenu(_ menu: (source: AskMenuSource, width: CGFloat)?) {
        self.menu = menu
        updateWatcher()
    }

    /// 键盘的 SwiftUI 根（UIHostingController 管的那个视图）：往上找第一个由视图控制器管的，找不到用窗口。
    private var keyboardRoot: UIView? {
        sequence(first: self as UIView, next: { $0.superview }).first { $0.next is UIViewController } ?? window
    }

    @objc private func tapped(_ recognizer: UITapGestureRecognizer) {
        guard recognizer.state == .ended else { return }
        onTap?(inLine(recognizer.location(in: self)))
    }

    @objc private func longPressed(_ recognizer: UILongPressGestureRecognizer) {
        guard recognizer.state == .began else { return }
        onLongPress?(inLine(recognizer.location(in: self)))
    }

    /// 这一层里的点换成按那一行字的左上角算。
    private func inLine(_ point: CGPoint) -> CGPoint {
        CGPoint(x: point.x - lineOrigin.x, y: point.y - lineOrigin.y)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        updateWatcher()
    }

    /// 菜单开着才盯；收起、离开窗口就拿掉。
    private func updateWatcher() {
        let root = menu != nil && window != nil ? keyboardRoot : nil
        guard watcher.view !== root else { return }
        watcher.view?.removeGestureRecognizer(watcher)
        root?.addGestureRecognizer(watcher)
    }

    private func watched(_ touch: UITouch) {
        guard let menu, let root = keyboardRoot else { return }
        let point = touch.location(in: self)
        // 点在框里交给点按、长按。
        guard !bounds.contains(point) else { return }
        // 点在菜单上交给菜单的按钮（按下就收起的话，松手时按钮已经没了）。菜单照 KeyboardView 画的那样算（source.field
        // 是整个识意框）；那一行字（source.line）在键盘里的位置换算这一层里的点。
        let placed = AskMenuPlacement.frame(menu.source, width: menu.width, keyboard: root.bounds.size).frame
        let line = inLine(point)
        let inKeyboard = CGPoint(x: menu.source.line.minX + line.x, y: menu.source.line.minY + line.y)
        guard !placed.insetBy(dx: -4, dy: -4).contains(inKeyboard) else { return }
        // 正在分发这一下按下，等它过去再收（收起时会拿掉这个手势）。
        DispatchQueue.main.async { [weak self] in self?.onOutside?() }
    }
}

/// 只看一眼每次按下就让开的手势（和 App 里的 TouchStamp 一样）：不拦、不延后任何触摸，也不挡别的手势。
private final class AskOutsideTouches: UIGestureRecognizer {
    var onTouch: ((UITouch) -> Void)?

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        if let touch = touches.first { onTouch?(touch) }
        state = .failed
    }

    override func canPrevent(_ preventedGestureRecognizer: UIGestureRecognizer) -> Bool { false }
    override func canBePrevented(by preventingGestureRecognizer: UIGestureRecognizer) -> Bool { false }
}

import UIKit
import WebKit
import os

let probe = Logger(subsystem: "app.limitprobe", category: "host")

/// Milliseconds on a clock that the App and the keyboard share.
func clock() -> String { String(format: "%.1f", CACurrentMediaTime() * 1000) }

/// The ways an App can treat text from a keyboard. Limits are 10 characters.
enum Kind: String {
    case field, view, slow, web, own, controlled, noisy
    case fieldLimit, viewLimit, slowLimit, webMax, webRestore, ownLimit, trim, trimLater, restoreLater, rewrite

    var limit: Int { [.fieldLimit, .viewLimit, .slowLimit].contains(self) ? 10 : .max }
    var delay: Double { [.slow, .slowLimit].contains(self) ? 0.15 : 0 }
}

final class Controller: UIViewController, UITextFieldDelegate, UITextViewDelegate, WKNavigationDelegate {
    let kind = Kind(rawValue: UserDefaults.standard.string(forKey: "kind")!)!
    let start = UserDefaults.standard.string(forKey: "text")!
    private let field = UITextField(), text = UITextView(), web = WKWebView(), own = OwnField()
    private var last: String?, accepted = ""

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        view.backgroundColor = .white
        accepted = start
        let input: UIView
        switch kind {
        case .view, .viewLimit:
            text.delegate = self
            text.text = start
            input = text
        case .web, .webMax, .webRestore:
            Self.allowFocusWithoutTap()
            web.navigationDelegate = self
            web.configuration.userContentController.add(Reporter { [weak self] in self?.report($0) }, name: "text")
            input = web
        case .own, .ownLimit:
            own.limit = kind == .ownLimit ? 10 : .max
            own.load(start)
            input = own
        default:
            field.borderStyle = .roundedRect
            field.delegate = self
            field.text = start
            field.addTarget(self, action: #selector(changed), for: .editingChanged)
            input = field
        }
        input.frame = CGRect(x: 20, y: 120, width: 320, height: 120)
        view.addSubview(input)
        if input === web {
            web.loadHTMLString(page, baseURL: nil)
        } else {
            input.becomeFirstResponder()
            if kind == .noisy {
                // A busy App that keeps telling the system about its field, also between a write and its own look at it.
                Timer.scheduledTimer(withTimeInterval: 0.05, repeats: true) { [weak self] _ in
                    guard let self else { return }
                    Thread.sleep(forTimeInterval: 0.04)
                    self.field.inputDelegate?.selectionWillChange(self.field)
                    self.field.inputDelegate?.textWillChange(self.field)
                    self.field.inputDelegate?.textDidChange(self.field)
                    self.field.inputDelegate?.selectionDidChange(self.field)
                }
            }
            Timer.scheduledTimer(withTimeInterval: 0.002, repeats: true) { [weak self] _ in self?.look() }
        }
    }

    private func look() {
        switch kind {
        case .view, .viewLimit: report(text.text)
        case .own, .ownLimit: report(own.string)
        default: report(field.text ?? "")
        }
    }

    private func report(_ now: String) {
        guard now != last else { return }
        last = now
        probe.notice("PROBE host at=\(clock(), privacy: .public) count=\(now.count, privacy: .public) text=\(String(now.suffix(12)), privacy: .public)|")
    }

    // MARK: Native

    private func allows(_ current: String?, _ range: NSRange, _ new: String) -> Bool {
        if kind.delay > 0 { Thread.sleep(forTimeInterval: kind.delay) }
        let result = ((current ?? "") as NSString).replacingCharacters(in: range, with: new)
        let allowed = result.count <= kind.limit
        probe.notice("PROBE host at=\(clock(), privacy: .public) asked=\(range.length, privacy: .public)->\(new.count, privacy: .public) allowed=\(allowed, privacy: .public)")
        return allowed
    }

    func textField(_ textField: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
        allows(textField.text, range, string)
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText string: String) -> Bool {
        allows(textView.text, range, string)
    }

    @objc private func changed() {
        let now = field.text ?? ""
        switch kind {
        case .controlled:
            field.text = now
        case .trim:
            if now.count > 10 { field.text = String(now.prefix(10)) }
        case .trimLater:
            // Flutter and React Native: the text goes to another thread and the answer comes back.
            if now.count > 10 { DispatchQueue.main.asyncAfter(deadline: .now() + 0.06) { self.field.text = String(now.prefix(10)) } }
        case .restoreLater:
            guard now.count > 10 else { accepted = now; return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.06) { self.field.text = self.accepted }
        case .rewrite:
            if now.contains("三") { field.text = now.replacingOccurrences(of: "三", with: "叁") }
        default:
            break
        }
    }

    // MARK: Web

    private var page: String {
        let limit = kind == .webMax ? "maxlength=10" : ""
        let restore = kind == .webRestore ? "if (box.value.length > 10) { box.value = kept; } kept = box.value;" : ""
        return """
        <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
        <body><textarea id="box" rows="4" \(limit) style="font-size:17px;width:95%">\(start)</textarea><script>
        const box = document.getElementById("box"); let kept = box.value;
        const tell = () => webkit.messageHandlers.text.postMessage(box.value);
        box.addEventListener("input", () => { \(restore) tell(); });
        </script></body></html>
        """
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        web.becomeFirstResponder()
        web.evaluateJavaScript("box.focus(); box.setSelectionRange(box.value.length, box.value.length); tell();")
    }

    /// WebKit shows the keyboard only after a tap. This App has nobody to tap.
    private static func allowFocusWithoutTap() {
        let name = sel_getUid("_elementDidFocus:userIsInteracting:blurPreviousNode:activityStateChanges:userObject:")
        guard let type = NSClassFromString("WKContentView"), let method = class_getInstanceMethod(type, name) else {
            probe.notice("PROBE host no web focus method")
            return
        }
        typealias Focus = @convention(c) (AnyObject, Selector, UnsafeRawPointer, Bool, Bool, UInt, UnsafeRawPointer?) -> Void
        let original = unsafeBitCast(method_getImplementation(method), to: Focus.self)
        let block: @convention(block) (AnyObject, UnsafeRawPointer, Bool, Bool, UInt, UnsafeRawPointer?) -> Void = {
            original($0, name, $1, true, $3, $4, $5)
        }
        method_setImplementation(method, imp_implementationWithBlock(block))
    }
}

private final class Reporter: NSObject, WKScriptMessageHandler {
    let report: (String) -> Void
    init(_ report: @escaping (String) -> Void) { self.report = report }
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        report(message.body as? String ?? "")
    }
}

/// A text input that is not UIKit's, as in Flutter or a game: it takes each deletion, and refuses an insertion that is too long.
private final class OwnField: UIView, UITextInput {
    final class Position: UITextPosition {
        let at: Int
        init(_ at: Int) { self.at = at }
    }
    final class Range: UITextRange {
        let from: Int, to: Int
        init(_ from: Int, _ to: Int) { self.from = min(from, to); self.to = max(from, to) }
        override var start: UITextPosition { Position(from) }
        override var end: UITextPosition { Position(to) }
        override var isEmpty: Bool { from == to }
    }

    var limit = Int.max
    private var characters: [Character] = []
    private var selection = Range(0, 0)
    var string: String { String(characters) }

    func load(_ text: String) {
        backgroundColor = .lightGray
        characters = Array(text)
        selection = Range(characters.count, characters.count)
    }

    private func change(_ range: Range, to text: String) {
        inputDelegate?.textWillChange(self)
        inputDelegate?.selectionWillChange(self)
        characters.replaceSubrange(range.from..<range.to, with: Array(text))
        selection = Range(range.from + text.count, range.from + text.count)
        inputDelegate?.selectionDidChange(self)
        inputDelegate?.textDidChange(self)
    }

    override var canBecomeFirstResponder: Bool { true }
    var hasText: Bool { !characters.isEmpty }
    func insertText(_ text: String) {
        let allowed = characters.count - (selection.to - selection.from) + text.count <= limit
        probe.notice("PROBE host at=\(clock(), privacy: .public) asked=insert \(text.count, privacy: .public) allowed=\(allowed, privacy: .public)")
        if allowed { change(selection, to: text) }
    }
    func deleteBackward() {
        if !selection.isEmpty { change(selection, to: "") } else if selection.from > 0 { change(Range(selection.from - 1, selection.from), to: "") }
    }

    var selectedTextRange: UITextRange? {
        get { selection }
        set { if let range = newValue as? Range { inputDelegate?.selectionWillChange(self); selection = range; inputDelegate?.selectionDidChange(self) } }
    }
    var markedTextRange: UITextRange? { nil }
    var markedTextStyle: [NSAttributedString.Key: Any]?
    var inputDelegate: UITextInputDelegate?
    lazy var tokenizer: UITextInputTokenizer = UITextInputStringTokenizer(textInput: self)
    var beginningOfDocument: UITextPosition { Position(0) }
    var endOfDocument: UITextPosition { Position(characters.count) }
    func text(in range: UITextRange) -> String? {
        guard let range = range as? Range else { return nil }
        return String(characters[min(range.from, characters.count)..<min(range.to, characters.count)])
    }
    func replace(_ range: UITextRange, withText text: String) { if let range = range as? Range { change(range, to: text) } }
    func setMarkedText(_ markedText: String?, selectedRange: NSRange) {}
    func unmarkText() {}
    func textRange(from: UITextPosition, to: UITextPosition) -> UITextRange? { Range((from as! Position).at, (to as! Position).at) }
    func position(from position: UITextPosition, offset: Int) -> UITextPosition? {
        let at = (position as! Position).at + offset
        return at >= 0 && at <= characters.count ? Position(at) : nil
    }
    func position(from position: UITextPosition, in direction: UITextLayoutDirection, offset: Int) -> UITextPosition? {
        self.position(from: position, offset: direction == .left || direction == .up ? -offset : offset)
    }
    func compare(_ position: UITextPosition, to other: UITextPosition) -> ComparisonResult {
        let a = (position as! Position).at, b = (other as! Position).at
        return a < b ? .orderedAscending : a > b ? .orderedDescending : .orderedSame
    }
    func offset(from: UITextPosition, to: UITextPosition) -> Int { (to as! Position).at - (from as! Position).at }
    func position(within range: UITextRange, farthestIn direction: UITextLayoutDirection) -> UITextPosition? {
        direction == .left || direction == .up ? range.start : range.end
    }
    func characterRange(byExtending position: UITextPosition, in direction: UITextLayoutDirection) -> UITextRange? {
        let at = (position as! Position).at
        return direction == .left || direction == .up ? Range(0, at) : Range(at, characters.count)
    }
    func baseWritingDirection(for position: UITextPosition, in direction: UITextStorageDirection) -> NSWritingDirection { .natural }
    func setBaseWritingDirection(_ writingDirection: NSWritingDirection, for range: UITextRange) {}
    func firstRect(for range: UITextRange) -> CGRect { bounds }
    func caretRect(for position: UITextPosition) -> CGRect { CGRect(x: 0, y: 0, width: 2, height: 20) }
    func selectionRects(for range: UITextRange) -> [UITextSelectionRect] { [] }
    func closestPosition(to point: CGPoint) -> UITextPosition? { endOfDocument }
    func closestPosition(to point: CGPoint, within range: UITextRange) -> UITextPosition? { range.end }
    func characterRange(at point: CGPoint) -> UITextRange? { nil }
}

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        window = UIWindow(frame: UIScreen.main.bounds)
        window?.rootViewController = Controller()
        window?.makeKeyAndVisible()
        return true
    }
}

import UIKit
import WebKit
import os

let probe = Logger(subsystem: "app.limitprobe", category: "host")

/// One text field per launch, described by the scenario. The scenario number reaches the keyboard in the
/// field's input traits, because a keyboard without full access has no other channel to the App.
final class Controller: UIViewController, UITextFieldDelegate, UITextViewDelegate, WKNavigationDelegate {
    private let number = UserDefaults.standard.integer(forKey: "scenario")
    private lazy var scenario = scenarios[number]
    private lazy var kind = scenario.kind
    private lazy var limit = scenario.limit
    private let field = UITextField(), text = UITextView(), web = WKWebView(), own = OwnField(), other = UITextField()
    private var last: String?, accepted = "", acted = false, changedOnce = false

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        view.backgroundColor = .white
        accepted = scenario.text
        other.frame = CGRect(x: 20, y: 60, width: 320, height: 40)
        view.addSubview(other)
        let input: UIView
        switch kind {
        case "view":
            text.delegate = self
            text.text = scenario.text
            setTraits(text)
            input = text
        case "web", "webMax", "webRestore":
            Self.allowFocusWithoutTap()
            web.navigationDelegate = self
            web.configuration.userContentController.add(Reporter { [weak self] in
                self?.report($0)
                self?.act()
            }, name: "text")
            input = web
        case "own":
            own.limit = limit
            own.asked = { [weak self] in self?.act() }
            own.load(scenario.text)
            own.returnKeyType = traits.returnKey
            own.autocapitalizationType = traits.capitals
            own.keyboardType = traits.keyboard
            input = own
        default:
            field.borderStyle = .roundedRect
            field.delegate = self
            field.text = scenario.text
            field.addTarget(self, action: #selector(changed), for: .editingChanged)
            setTraits(field)
            input = field
        }
        input.frame = CGRect(x: 20, y: 120, width: 320, height: 120)
        view.addSubview(input)
        guard input !== web else {
            web.loadHTMLString(page, baseURL: nil)
            return
        }
        input.becomeFirstResponder()
        if let input = input as? (UIView & UITextInput) {
            let end = input.position(from: input.endOfDocument, offset: -scenario.caret)!
            let start = input.position(from: end, offset: -scenario.selected)!
            input.selectedTextRange = input.textRange(from: start, to: end)
        }
        if kind == "noisy" {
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
        Timer.scheduledTimer(withTimeInterval: 0.01, repeats: true) { [weak self] _ in self?.look() }
    }

    private var traits: (returnKey: UIReturnKeyType, capitals: UITextAutocapitalizationType, keyboard: UIKeyboardType) {
        let (a, b, c) = traitValues(number)
        return (UIReturnKeyType(rawValue: a)!, UITextAutocapitalizationType(rawValue: b)!, UIKeyboardType(rawValue: c)!)
    }

    private func setTraits(_ field: UITextField) {
        (field.returnKeyType, field.autocapitalizationType, field.keyboardType) = traits
    }

    private func setTraits(_ view: UITextView) {
        (view.returnKeyType, view.autocapitalizationType, view.keyboardType) = traits
    }

    private func look() {
        let now = kind == "view" ? text.text ?? "" : kind == "own" ? own.string : field.text ?? ""
        // Text in the second field belongs to no scenario.
        report(now + (other.text ?? ""))
    }

    private func report(_ now: String) {
        guard now != last else { return }
        last = now
        probe.notice("PROBE \(self.number) host text=\(now, privacy: .public)|")
    }

    /// What the person does in the App a moment after the keyboard has written: send, go to another field, close the keyboard.
    private func act() {
        guard !acted, let then = scenario.then else { return }
        acted = true
        DispatchQueue.main.asyncAfter(deadline: .now() + then.after) { [self] in
            switch then.what {
            case "send": field.text = ""
            case "switch": other.becomeFirstResponder()
            case "dismiss":
                view.endEditing(true)
                // The system stops a closed keyboard. Open it again, so that it can say how it went.
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { self.field.becomeFirstResponder() }
            default: break
            }
        }
    }

    // MARK: Native

    private func allows(_ current: String, _ range: NSRange, _ new: String) -> Bool {
        defer { act() }
        if kind == "slow" { Thread.sleep(forTimeInterval: 0.15) }
        let result = (current as NSString).replacingCharacters(in: range, with: new)
        switch kind {
        case "format":
            // The App writes the text itself, as fields for phone numbers do.
            field.text = result
            return false
        case "formatLater":
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.06) { self.field.text = result }
            return false
        case "formatMuchLater":
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { self.field.text = result }
            return false
        default:
            break
        }
        if changedOnce, kind == "shrink", current == scenario.text { limit = 10 }
        if result != scenario.text { changedOnce = true }
        return result.count <= limit
    }

    func textField(_ textField: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
        textField !== field || allows(textField.text ?? "", range, string)
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText string: String) -> Bool {
        allows(textView.text ?? "", range, string)
    }

    @objc private func changed() {
        let now = field.text ?? ""
        switch kind {
        case "controlled":
            field.text = now
        case "trim":
            if now.count > 10 { field.text = String(now.prefix(10)) }
        case "restoreLater":
            // Flutter and React Native: the text goes to another thread and the answer comes back.
            guard now.count > 10 else { accepted = now; return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.06) { self.field.text = self.accepted }
        default:
            break
        }
    }

    // MARK: Web

    private var page: String {
        let restore = kind == "webRestore" ? "if (box.value.length > 10) { box.value = kept; } kept = box.value;" : ""
        let (key, capitals, keyboard) = traitValues(number)
        let hint = [0: "enter", 1: "go", 4: "next", 6: "search", 7: "send", 9: "done"][key]!
        return """
        <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
        <body><textarea id="box" rows="4" \(kind == "webMax" ? "maxlength=10" : "") enterkeyhint="\(hint)"
        autocapitalize="\(["none", "words", "sentences", "characters"][capitals])" inputmode="\([0: "text", 3: "url", 10: "search"][keyboard]!)"
        style="font-size:17px;width:95%">\(scenario.text)</textarea><script>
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
    var asked: () -> Void = {}
    var returnKeyType = UIReturnKeyType.default, autocapitalizationType = UITextAutocapitalizationType.none, keyboardType = UIKeyboardType.default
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
        asked()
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

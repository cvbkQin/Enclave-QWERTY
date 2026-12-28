import UIKit
import os

/// One text field per launch. The scenario number reaches the keyboard as the return key type,
/// because a keyboard without full access has no other channel to the App.
let probe = Logger(subsystem: "app.limitprobe", category: "host")

enum Scenario: Int {
    case unlimited = 0, fits, over, quickFits, quickOver, selectionFits, selectionOver, undoRedo, undoOver, insertFits, insertOver, insertSelectionOver

    var text: String {
        // 11 characters in a field limited to 10: committing pinyin does not ask the field first (F10, part 1).
        self == .undoOver ? "甲乙丙丁戊己庚辛壬癸子" : "甲乙丙丁戊己庚辛"
    }
    var limit: Int { self == .unlimited ? .max : 10 }
    var selected: Int { [.selectionFits, .selectionOver, .insertSelectionOver].contains(self) ? 3 : 0 }
}

final class Controller: UIViewController, UITextFieldDelegate {
    let field = UITextField(frame: CGRect(x: 20, y: 120, width: 320, height: 44))
    let scenario = Scenario(rawValue: UserDefaults.standard.integer(forKey: "scenario"))!
    private var last: String?

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        view.backgroundColor = .white
        field.borderStyle = .roundedRect
        field.delegate = self
        field.returnKeyType = UIReturnKeyType(rawValue: scenario.rawValue)!
        field.text = scenario.text
        view.addSubview(field)
        field.becomeFirstResponder()
        let end = field.endOfDocument
        let start = field.position(from: end, offset: -scenario.selected)!
        field.selectedTextRange = field.textRange(from: start, to: end)
        Timer.scheduledTimer(withTimeInterval: 0.05, repeats: true) { [weak self] _ in
            guard let self, self.field.text != self.last else { return }
            self.last = self.field.text
            probe.notice("PROBE \(self.scenario.rawValue) host text=\(self.last ?? "", privacy: .public)|")
        }
    }

    /// Same rule as test field 7 in App/HostCompatBench.swift.
    func textField(_ textField: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
        let current = (textField.text ?? "") as NSString
        let allowed = current.replacingCharacters(in: range, with: string).count <= scenario.limit
        probe.notice("PROBE \(self.scenario.rawValue) host asked=\(string.isEmpty ? "delete" : "insert", privacy: .public) allowed=\(allowed, privacy: .public)")
        return allowed
    }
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

import UIKit

/// Another App for the keyboard to type in: a plain field, an email field, and buttons for the
/// steps that happen outside the keyboard. Every text is made up.
@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        window = UIWindow(frame: UIScreen.main.bounds)
        window?.rootViewController = HostViewController()
        window?.makeKeyAndVisible()
        return true
    }
}

final class HostViewController: UIViewController {
    private let normal = HostViewController.field("普通输入框", id: "normal")
    private let email = HostViewController.field("邮箱输入框", id: "email")

    private static func field(_ title: String, id: String) -> UITextField {
        let field = UITextField()
        field.placeholder = title
        field.accessibilityIdentifier = id
        field.borderStyle = .roundedRect
        field.clearButtonMode = .always
        field.autocorrectionType = .no
        field.heightAnchor.constraint(equalToConstant: 44).isActive = true
        return field
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        email.keyboardType = .emailAddress
        email.autocapitalizationType = .none
        let arguments = UserDefaults.standard
        normal.text = arguments.string(forKey: "text")
        let copy = button("复制对方发来的话") { UIPasteboard.general.string = arguments.string(forKey: "copy") }
        let close = button("收起键盘") { [weak self] in self?.view.endEditing(true) }
        let stack = UIStackView(arrangedSubviews: [normal, email, copy, close])
        stack.axis = .vertical
        stack.spacing = 12
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 12),
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 16),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -16),
        ])
    }

    private func button(_ title: String, action: @escaping () -> Void) -> UIButton {
        let button = UIButton(type: .system, primaryAction: UIAction(title: title) { _ in action() })
        button.heightAnchor.constraint(equalToConstant: 40).isActive = true
        return button
    }
}

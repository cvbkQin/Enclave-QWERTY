import Foundation
import UIKit

/// 界面语言：跟随 iPhone / 简体中文 / English / 日本語，在 App 设置里选，马上生效。
/// 键盘开了完全访问时读 App Group 里的选择，没开时跟随 iPhone。拼音按键、用户写的内容和 AI 输出不翻。
enum AppLanguage: String, CaseIterable, Identifiable {
    case system, zh, en, ja

    var id: Self { self }

    /// 语言名永远用各自的语言写。
    var nativeName: String {
        switch self {
        // iPad 上写 iPad（06 0.99 iPad 核对）。
        case .system:
            let device = UIDevice.current.userInterfaceIdiom == .pad ? "iPad" : "iPhone"
            return L("跟随 \(device)", "Use \(device) Language", "\(device) の言語に合わせる")
        case .zh: return "简体中文"
        case .en: return "English"
        case .ja: return "日本語"
        }
    }
}

enum Loc {
    private static let key = "appLanguage"

    static var setting: AppLanguage {
        get { AppLanguage(rawValue: SharedStorage.defaults.string(forKey: key) ?? "") ?? .system }
        set { SharedStorage.defaults.set(newValue.rawValue, forKey: key) }
    }

    /// 键盘没开完全访问时设为 true，只看 iPhone 的语言。
    static var followSystemOnly = false

    /// 实际用的语言：跟随 iPhone 时系统是中文用中文、日文用日文，其他用英文。
    static var current: AppLanguage {
        let chosen = followSystemOnly ? .system : setting
        if chosen != .system { return chosen }
        return system
    }

    static var system: AppLanguage {
        let preferred = Locale.preferredLanguages.first?.lowercased() ?? "zh"
        if preferred.hasPrefix("zh") { return .zh }
        if preferred.hasPrefix("ja") { return .ja }
        return .en
    }

    /// 系统设置里显示的我们的名字（App 和键盘一样：中文「飞地输入法」，英文、日文「Enclave」）。
    /// 取 Bundle.main 的显示名（各语言的 InfoPlist.strings），按系统挑本地化的办法挑（iPhone 的语言顺序对我们带的几种语言），
    /// 和系统设置里显示的一样，不跟 App 里选的语言。带用户去系统设置的文字和插图里，App 名、键盘名都用它；
    /// 路径里其他的词（设置、通用、键盘……）照旧用 L()（02 定，design/fix/系统设置里的键盘名.md）。
    /// 只算一次：键盘每次重画都要用，原来每次都挑本地化、从磁盘读 InfoPlist.strings（0.99 审查清单 25）。
    /// 改 iPhone 语言时系统会结束 App 和键盘进程，下次打开重新算。
    static let nameInSettings: String = {
        let bundle = Bundle.main
        let localization = Bundle.preferredLocalizations(from: bundle.localizations, forPreferences: Locale.preferredLanguages).first
        if let localization,
           let path = bundle.path(forResource: "InfoPlist", ofType: "strings", inDirectory: nil, forLocalization: localization),
           let strings = NSDictionary(contentsOfFile: path), let name = strings["CFBundleDisplayName"] as? String, !name.isEmpty {
            return name
        }
        return bundle.localizedInfoDictionary?["CFBundleDisplayName"] as? String
            ?? bundle.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Enclave"
    }()

    /// 让用户去打开 App 的中文句子里、紧跟在汉字后面（没加「」）的 App 名，和主屏幕上一样跟 iPhone 的语言（bug #58）：
    /// 系统是英文、日文时是「Enclave」，前面空一格（「打开 Enclave App」）；中文系统是「飞地输入法」，照旧紧挨着（「打开飞地输入法 App」）。
    static var nameInSettingsAfterHan: String { spacedAfterHan(nameInSettings) }

    /// 拉丁字母开头的名字前面空一格，汉字开头的不空。纯函数，单元测试用。
    static func spacedAfterHan(_ name: String) -> String {
        guard let first = name.first, first.isASCII else { return name }
        return " " + name
    }

    /// 日期、价格等格式化用的地区。
    static var locale: Locale {
        switch current {
        case .zh, .system: return Locale(identifier: "zh_CN")
        case .en: return Locale(identifier: "en_US")
        case .ja: return Locale(identifier: "ja_JP")
        }
    }

    /// 「11 月 3 日」/「Nov 3」/「11月3日」。
    static func monthDay(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.setLocalizedDateFormatFromTemplate("MMMd")
        return formatter.string(from: date)
    }

    static func fullDate(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.dateStyle = .long
        return formatter.string(from: date)
    }
}

/// 系统错误的错误码，放进提示里（「错误 -1011」「错误 NSPOSIXErrorDomain 2」）：系统给的 localizedDescription 跟系统语言，
/// 不跟 App 里选的语言，日文界面会夹一句中文；说明用 L(...) 自己写，后面只带错误码（12-07 用户：使用上明显的问题小版本就修）。
func errorCode(_ error: Error) -> String {
    let ns = error as NSError
    return ns.domain == NSURLErrorDomain ? "\(ns.code)" : "\(ns.domain) \(ns.code)"
}

/// 我们自己的错误：errorDescription 已经用 L(...) 按 App 语言写好，提示里直接用。
protocol AppError: LocalizedError {}

/// 提示里的错误说明：我们自己的错误（AppError）用它写好的说明；系统的错误不用 localizedDescription（跟系统语言），
/// 由 what 按 App 语言写一句，带上错误码。
func errorText(_ error: Error, _ what: (String) -> String) -> String {
    if let own = error as? AppError, let text = own.errorDescription { return text }
    return what(errorCode(error))
}

/// 三种语言的文字写在一起，按当前语言取一个。术语按 design/keyboard/v3/英文对照表.md。
func L(_ zh: String, _ en: String, _ ja: String) -> String {
    switch Loc.current {
    case .en: return en
    case .ja: return ja
    case .zh, .system: return zh
    }
}

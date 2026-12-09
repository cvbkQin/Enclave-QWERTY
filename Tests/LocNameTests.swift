import XCTest

/// 让用户去打开 App 的提示里，App 名跟 iPhone 的语言（bug #58）：中文句子里夹拉丁字母的名字要空一格。
final class LocNameTests: XCTestCase {
    /// 中文系统：名字是「飞地输入法」，和改之前的字面一模一样。
    func testChineseNameUnchanged() {
        XCTAssertEqual("打开\(Loc.spacedAfterHan("飞地输入法")) App，进入「设置」", "打开飞地输入法 App，进入「设置」")
        XCTAssertEqual("在\(Loc.spacedAfterHan("飞地输入法")) App 的 键盘 › 键盘常用语 里添加", "在飞地输入法 App 的 键盘 › 键盘常用语 里添加")
    }

    /// 英文、日文系统：名字是「Enclave」，和前面的汉字隔一格。
    func testLatinNameSpaced() {
        XCTAssertEqual("打开\(Loc.spacedAfterHan("Enclave")) App，进入「设置」", "打开 Enclave App，进入「设置」")
    }

    func testEmptyName() {
        XCTAssertEqual(Loc.spacedAfterHan(""), "")
    }
}

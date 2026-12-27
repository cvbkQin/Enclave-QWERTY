"""F06. 关了英文联想、或在网址和邮箱框里打字，不学词。用虚构单词跑产品里的学词代码，不连 App。
可带一个本地 Git 版本，对照旧版。
"""
from pathlib import Path
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[2]
revision = sys.argv[1] if len(sys.argv) == 2 else None


def read(name):
    if revision:
        return subprocess.check_output(["git", "show", f"{revision}:{name}"], cwd=root, text=True)
    return (root / name).read_text()


typing = read("Keyboard/KeyboardModel+Typing.swift")


def block(start, optional=False):
    if optional and start not in typing:
        return ""
    begin = typing.index(start)
    return typing[begin:typing.index("\n    }", begin)] + "\n    }"


perform = block("func perform(_ kind: KeyKind)")
assert "learnCurrentEnglishWord(before: kind)" in perform, "Typing must still go through the tested function"
helper = typing[typing.index("    func suffix(while predicate:"):]
helper = helper[:helper.index("\n    }") + 6]
code = "\n".join(["import Foundation\nextension BidirectionalCollection where Element == Character {", helper, "}", r"""
enum UIKeyboardType { case `default`, URL, emailAddress, webSearch }
enum KeyKind { case space, symbol, quickPunct, padSymbol, tab, returnKey, letter }
enum InputTarget { case host, instruction, card }
enum Predictor { static var englishEnabled = true }
enum EnglishPredictor {
    static var learned = [String: Int]()
    static func learn(_ word: String) { learned[word, default: 0] += 1 }
}
final class Proxy { var documentContextBeforeInput: String? = "qzvexplo" }
final class Model {
    var proxy: Proxy? = Proxy()
    var target = InputTarget.host
    var hostKeyboardType: UIKeyboardType?
""", block("private var currentEnglishWord: Substring"), block("private var englishWordsAllowed: Bool", optional=True),
    block("func learnCurrentEnglishWord("), r"""
}
var checks = 0, failures = 0
func check(_ name: String, enabled: Bool = true, type: UIKeyboardType? = .default, target: InputTarget = .host,
           kind: KeyKind = .space, learns: Bool) {
    Predictor.englishEnabled = enabled
    EnglishPredictor.learned = [:]
    let model = Model()
    model.hostKeyboardType = type
    model.target = target
    model.learnCurrentEnglishWord(before: kind)
    model.learnCurrentEnglishWord(before: kind)
    checks += 1
    let count = EnglishPredictor.learned["qzvexplo"] ?? 0
    if count != (learns ? 2 : 0) { failures += 1; print("FAIL", name, "learned", count) }
}
for kind in [KeyKind.space, .symbol, .quickPunct, .padSymbol, .tab, .returnKey] {
    check("on \(kind)", kind: kind, learns: true)
    check("off \(kind)", enabled: false, kind: kind, learns: false)
    check("URL \(kind)", type: .URL, kind: kind, learns: false)
    check("email \(kind)", type: .emailAddress, kind: kind, learns: false)
    check("off in URL \(kind)", enabled: false, type: .URL, kind: kind, learns: false)
}
check("unknown field type", type: nil, learns: true)
check("web search field", type: .webSearch, learns: true)
check("mid word", kind: .letter, learns: false)
check("ask box", target: .instruction, learns: false)
print("F06", checks - failures, "/", checks)
exit(failures == 0 ? 0 : 1)
"""])

if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="english-") as folder:
        src, exe = Path(folder) / "main.swift", Path(folder) / "english"
        src.write_text(code)
        subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(Path(folder) / "modules"),
                        str(src), "-o", str(exe)], check=True)
        raise SystemExit(subprocess.run([str(exe)]).returncode)

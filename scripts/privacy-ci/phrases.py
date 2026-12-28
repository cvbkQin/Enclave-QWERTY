"""F13. 剪贴板「加到常用语」只存常用语，不动常用词。用虚构内容跑产品里的菜单动作，不连 App。
可带一个本地 Git 版本，对照旧版。
"""
from pathlib import Path
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[2]
revision = sys.argv[1] if len(sys.argv) == 2 else None
name = "Keyboard/KeyboardModel+Clipboard.swift"
text = subprocess.check_output(["git", "show", f"{revision}:{name}"], cwd=root, text=True) if revision \
    else (root / name).read_text()
begin = text.index("    enum ClipAction {")
action = text[begin:text.index("\n    }", text.index("func performClipAction(", begin))] + "\n    }"
code = "\n".join([r"""
import Foundation
func L(_ zh: String, _ en: String, _ ja: String) -> String { zh }
struct ClipItem { var id = UUID(), text = "" }
struct CommonWord: Equatable { var text = "", pinyin = "" }
struct KeyboardPhrase: Equatable { var title = "", text = "", shortcut = "" }
enum CommonWordStore {
    static var words = [CommonWord](), keyboardPhrases = [KeyboardPhrase]()
    static func load() -> [CommonWord] { words }
    static func save(_ new: [CommonWord]) { words = new }
    static func pinyin(of text: String) -> String { "" }
}
enum ClipboardHistory {
    static func remove(_ id: UUID) {}
}
final class UIPasteboard { static let general = UIPasteboard(); var string: String? }
enum Animation { static func easeOut(duration: Double) -> Self? { nil } }
func withAnimation(_ animation: Animation?, _ body: () -> Void) { body() }
final class Sender { func send() {} }
final class Model {
    let objectWillChange = Sender()
    var clipMenu: Int? = 1, quickPhrases = [KeyboardPhrase]()
    var toast = "", detail: String?
    func showKeysToast(_ text: String, detail: String? = nil, duration: Double = 1.8) { toast = text; self.detail = detail }
    func notePastedAsRequest(_ text: String, count: Int?) {}
    func pasteText(_ text: String) {}
    func noteOwnCopy() {}
    func reloadClips() {}
    func refreshCandidatesAfterPhraseChange() {}
""", action, r"""
}
var checks = 0, failures = 0
func check(_ name: String, _ ok: Bool) { checks += 1; if !ok { failures += 1; print("FAIL", name) } }
let old = [CommonWord(text: "以前存的", pinyin: "yi qian cun de"), CommonWord(text: "两处都有")]
let kept = [KeyboardPhrase(title: "地址", text: "两处都有", shortcut: "dz")]
CommonWordStore.words = old
CommonWordStore.keyboardPhrases = kept
let model = Model()
model.performClipAction(.addToPhrases, item: ClipItem(text: "虚构的一句\n第二行"))
let added = kept + [KeyboardPhrase(text: "虚构的一句\n第二行")]
check("phrases", CommonWordStore.keyboardPhrases == added && model.quickPhrases == added)
check("common words untouched", CommonWordStore.words == old)
check("added toast", model.toast == "★ 已加到常用语" && model.detail == "可在 App 里加标题和简码" && model.clipMenu == nil)
for text in ["虚构的一句\n第二行", "两处都有"] {
    model.performClipAction(.addToPhrases, item: ClipItem(text: text))
    check("repeat", CommonWordStore.keyboardPhrases == added && model.quickPhrases == added && CommonWordStore.words == old)
    check("repeat toast", model.toast == "★ 常用语里已有这条" && model.detail == nil)
}
model.performClipAction(.addToPhrases, item: ClipItem(text: "以前存的"))
check("only in common words", CommonWordStore.keyboardPhrases.last?.text == "以前存的" && CommonWordStore.words == old
      && model.toast == "★ 已加到常用语")
print("F13", checks - failures, "/", checks)
exit(failures == 0 ? 0 : 1)
"""])

if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="phrases-") as folder:
        src, exe = Path(folder) / "main.swift", Path(folder) / "phrases"
        src.write_text(code)
        subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(Path(folder) / "modules"),
                        str(src), "-o", str(exe)], check=True)
        raise SystemExit(subprocess.run([str(exe)]).returncode)

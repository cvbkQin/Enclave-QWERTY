"""Does the keyboard tell the truth after writing an AI result into a text field?

Copies the current replace, insert, undo and redo code out of KeyboardModel.swift into a small keyboard
extension and runs it in a simulator against real text fields: some refuse long text, some are slow, busy, on
a web page, or not made with UIKit. Synthetic text, fixed answers, no network, no App Group.

    python3 -B scripts/limit-ci/run.py [-r git revision] [-p part/parts] [words in a scenario name ...]

Exit 0: as expected. Exit 1: text was lost, a refused edit was reported as done, or a good one as refused.
Exit 2: the probe itself did not run, which says nothing about the product.
"""
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time

here = pathlib.Path(__file__).resolve().parent
root = here.parents[1]
revision = None
HOST, KEYBOARD = "app.limitprobe.host", "app.limitprobe.host.keyboard"


def read(name):
    if revision:
        return subprocess.check_output(["git", "show", f"{revision}:{name}"], cwd=root, text=True)
    return (root / name).read_text()


def block(text, start, closing="\n    }"):
    assert text.count(start) == 1, (text.count(start), start)
    pos = text.index(start)
    return text[pos:text.index(closing, pos)] + closing


def line(text, start):
    return block(text, start, "\n")


def production():
    model = read("Keyboard/KeyboardModel.swift")
    session = read("Shared/EditSession.swift")
    # Everything about checking a write is between these two marks. Older code has none.
    first, last = "    // MARK: - 写入后核对", "    // MARK: 写入后核对到此"
    if first in model:
        checking = model[model.index(first):model.index(last)] + line(model, "    @Published private var writeCheck:").replace("@Published ", "")
    else:
        checking = """
    var shownUses: Set<ResultUse> { resultUses }
    func settleWrite() {}
"""
    functions = [
        "    func readField(remember: Bool = false)", "    private func fieldSpan(", "    func replace() -> Bool {",
        "    func insert() {", "    private func currentAround(", "    func undo() {", "    func redo() {", "    private func swap(",
        "    private func recordEdit(", "    private func markSessionUsed(", "    private func updateUndoState(",
        "    func refreshUndoState() {", "    private func caretFollows(", "    func noteHostTyped(", "    private func clearField(",
        "    func beginQuickMode(",
    ]
    lines = [
        "    enum ReplaceNote ", "    private var readSpan: FieldSpan?", "    private var readSpanTyped",
        "    private(set) var hostTyped", "    private var undoStack:", "    private var redoStack:",
        "    enum ResultUse ", "    enum QuickOutcome ", "    enum QuickStatus ", "    private var resultReady:", "    var shownResultText:",
    ]
    start = "                    var replaced = false\n                    var mismatched"
    quick = block(model, start, "{ self.celebrate(replaced: %s) }" % ("false" if first in model else "replaced"))
    return "\n".join([
        "import UIKit", read("Keyboard/FieldSpan.swift").replace("import Foundation", ""),
        block(model, "private struct FieldEdit {", "\n}"),
        "final class KeyboardModel {", *(line(model, start) for start in lines), *(block(model, start) for start in functions),
        checking, """
    struct Session {
        var historyID: String? = "synthetic", current: String?, currentIndex = 0
        var currentCopied: Bool { false }
        var usedVersions: [String: String]?, usedTimes: [String: Date]?
""", block(session, "    mutating func markCurrentUsed("), line(session, "    var currentUsed:"), """
    }
    enum SessionStore {
        static func isValid(_ session: Session) -> Bool { true }
        static func load() -> Session? { nil }
        static func save(_ session: Session) -> Bool { true }
    }
    struct LastAsk { var used = false }
    struct Settings { var longText = false }
    enum ReplyTyping { case unused }
    static var replyTyping: ReplyTyping?
    weak var controller: UIInputViewController?
    var proxy: UITextDocumentProxy? { controller?.textDocumentProxy }
    var editProxy: UITextDocumentProxy? { controller?.textDocumentProxy }
    var settings = Settings()
    var number = 0
    var session: Session?
    var lastAsk: LastAsk?
    var resultUse: ResultUse?
    var resultUses: Set<ResultUse> = []
    var currentResultUsed: Bool { resultUse != nil || session?.currentUsed == true }
    var resultStale = false, unseenResult = false, isComposing = false, isRunning = false
    var canUndo = false, canRedo = false
    var quickSource: String?, quickStatus: QuickStatus?
    var said: [String] = [], quick: [String] = []
    var replaceNote: ReplaceNote?
    var started = Date()
    init(controller: UIInputViewController) { self.controller = controller }
    static func L(_ zh: String, _ en: String, _ ja: String) -> String { zh }
    func L(_ zh: String, _ en: String, _ ja: String) -> String { zh }
    func endCoach() {}
    func markAskUsed() { lastAsk?.used = true }
    func noteReplyDeleted(_ count: Int) {}
    func focusHostAfterResult() {}
    func queueCardLook() {}
    func refreshCardLook() {}
    func endCelebration() {}
    func dismissReplaceNote() { said.append("dismissed") }
    func showReplaceNote(_ note: ReplaceNote) { said.append("\\(note)") }
    func showKeysToast(_ text: String, detail: String? = nil, duration: TimeInterval = 0) { said.append(text) }
    func endQuickMode(_ outcome: QuickOutcome) {
        guard quickSource != nil else { return }
        quickSource = nil
        quickStatus = nil
        quick.append("\\(outcome)")
    }
    func celebrate(replaced: Bool) {
        if replaced { quick.append("celebrated") }
        probe.notice("PROBE \\(self.number) keyboard celebrated=\\(replaced) after=\\(Int(Date().timeIntervalSince(self.started) * 1000))ms")
    }
    /// The result has arrived. In quick polish, this runs the automatic replacement.
    struct Permission { let valid: Bool }
    func answer(_ text: String, allowed: Bool) {
        session = Session(current: text)
        lastAsk = LastAsk()
        resultUse = nil
        resultUses = []
        resultStale = false
        started = Date()
        guard quickSource != nil else { return }
        let permission = Permission(valid: allowed)
        do {
""", quick, """
        } catch is CancellationError {
            quickSource = nil
            quickStatus = nil
            quick.append("blocked")
        } catch {
            preconditionFailure("unexpected error in automatic replacement")
        }
    }
}""",
    ])


T, LONG = "甲乙丙丁戊己庚辛", "甲乙丙丁戊己庚辛壬癸子"
SHORT, FITS, OVER = "子丑寅卯辰", "子丑寅卯辰巳午未申酉", "子丑寅卯辰巳午未申酉戌"
T90, R110 = (T + "，东") * 9, (SHORT + "，西南北中") * 11
NO_UNDO, NO_REDO = "没能撤销，输入框没变", "没能重做，输入框没变"
CHANGED = "输入框有变动，可以再点一次试试"
SCENARIOS = []


def case(name, steps, *notes, kind="field", limit=0, text=T, selected=0, caret=0, then=None):
    """Steps are for the keyboard. A dict is a note: what the person must see at that point."""
    plan = []
    for step in steps:
        plan.append("note" if isinstance(step, dict) else step)
    SCENARIOS.append(dict(name=name, steps=plan, notes=[s for s in steps if isinstance(s, dict)], kind=kind, limit=limit, text=text,
                          selected=selected, caret=caret, then=then))


def seen(text, use="", undo=False, redo=False, said="", quick=""):
    return dict(text=text, use=use, mark=use.split(",")[-1], undo=undo, redo=redo, said=said, quick=quick)


def replaced(text, undo=True, **more):
    return seen(text, "replaced", undo, **more)


def inserted(text, undo=True, **more):
    return seen(text, "inserted", undo, **more)


# Web first: a web page can only pass on some input traits, so it gets the lowest numbers.
case("web: replace and insert", ["replace " + OVER, "wait 3.5", replaced(OVER), "insert 甲乙", "wait 2", inserted(OVER + "甲乙")], kind="web")
case("web: long text", ["replace " + R110, "wait 3.5", replaced(R110)], kind="web", text=T90)
case("web page puts the text back, badly: nothing left, Undo returns the original",
     ["replace " + OVER, "wait 2", seen("", undo=True, said="lost"), "undo", "wait 1.5", seen(T, redo=True)], kind="webRestore")
case("web maxlength: cut, and the keyboard cannot know", ["replace " + OVER, "wait 2", replaced(FITS)], kind="webMax")

# Fields that take the text. None of them may be reported as refused.
for kind in ["field", "view", "slow", "own", "controlled", "noisy", "format", "formatLater"]:
    case(f"{kind}: replace and insert are taken",
         ["replace " + OVER, "wait 0.4", "wait 3.2", replaced(OVER), "insert 甲乙", "wait 3.2", inserted(OVER + "甲乙")], kind=kind)
for kind in ["field", "view", "slow", "own", "noisy"]:
    # "own" takes the deletions one at a time, and a slow machine needs many seconds for 99.
    case(f"{kind}: 90 to 110 characters are taken", ["replace " + R110, "wait 15" if kind == "own" else "wait 5", replaced(R110)],
         kind=kind, text=T90)
case("field: quick polish", ["quick " + OVER, "wait 1", replaced(OVER, quick="replaced,celebrated")])
case("noisy: quick polish", ["quick " + OVER, "wait 2", replaced(OVER, quick="replaced,celebrated")], kind="noisy")
case("field: undo and redo", ["replace " + FITS, "wait 1", replaced(FITS), "undo", "wait 1", seen(T, redo=True),
                              "redo", "wait 1", replaced(FITS)])
case("field: undo and redo at once", ["replace " + FITS, "undo", "redo", "undo", "wait 1.5", seen(T, redo=True)])
case("field: replace 3 selected", ["replace 子丑寅", "wait 1.5", replaced("甲乙丙丁戊子丑寅")], selected=3)
case("field: the App takes the text a second later", ["replace " + OVER, "wait 3", replaced(OVER, said="refused,dismissed")], kind="formatMuchLater")
case("trim: cut at once, and the keyboard cannot know", ["replace " + OVER, "wait 1.5", replaced(FITS)], kind="trim")

# Fields that refuse it.
for kind, limit in [("field", 10), ("view", 10), ("slow", 10), ("restoreLater", 0)]:
    case(f"{kind}: refused replace", ["replace " + OVER, "wait 1.5", seen(T, said="refused"), "wait 3", seen(T)], kind=kind, limit=limit)
    case(f"{kind}: refused insert", ["insert 子丑寅", "wait 1.5", seen(T, said="notInserted")], kind=kind, limit=limit)
case("view: refused 90 to 110 characters", ["replace " + R110, "wait 3", seen(T90, said="refused")], kind="view", limit=100, text=T90)
case("noisy: refused replace", ["replace " + OVER, "wait 3.5", seen(T, said="refused")], kind="noisy", limit=10)
case("refused quick polish", ["quick " + OVER, "wait 1.5", seen(T, said="refused", quick="changed")], limit=10)
case("refused replace of 3 selected", ["replace 子丑寅卯辰巳", "wait 1.5", seen(T, said="refused")], limit=10, selected=3)
case("refused insert over 3 selected", ["insert 子丑寅卯辰巳", "wait 1.5", seen(T, said="notInserted")], limit=10, selected=3)
case("refused with the caret in the middle, then another version fits",
     ["replace " + OVER, "wait 1.5", seen(T, said="refused"), "replace " + FITS, "wait 1.5", replaced(FITS), "undo", "wait 1", seen(T, redo=True)],
     limit=10, caret=3)
case("refused insert into an empty field", ["insert 子丑寅", "wait 1.5", seen("", said="notInserted")], limit=2, text="")
case("refused twice", ["replace " + OVER, "wait 1.5", seen(T, said="refused"), "tap replace", "wait 1.5", seen(T, said="refused")], limit=10)
case("refused undo", ["replace " + SHORT, "wait 1", replaced(SHORT), "undo", "wait 1.5", replaced(SHORT, said=NO_UNDO)], limit=10, text=LONG)
case("refused redo", ["replace " + OVER, "wait 1", replaced(OVER), "undo", "wait 1", seen(T, redo=True),
                      "redo", "wait 1.5", seen(T, redo=True, said=NO_REDO)], kind="shrink")
case("a refused insert keeps the earlier undo", ["replace " + FITS, "wait 1", replaced(FITS), "insert 子丑寅", "wait 1.5",
                                                 seen(FITS, undo=True, said="notInserted"), "undo", "wait 1", seen(T, redo=True)], limit=10)

# The person does something before the check is over.
case("sent soon after inserting into an empty field", ["insert 子丑寅", "wait 4", inserted("", undo=False)], text="",
     then=("send", 0.6))
case("sent soon after replacing: the original stays out", ["replace " + OVER, "wait 4", replaced("", undo=False)], then=("send", 0.6))
case("sent at the moment of quick polish: the original stays out", ["quick " + OVER, "wait 4", dict(text="")], then=("send", 0.05))
case("typing ends the check", ["replace " + OVER, "wait 0.1", "type 天", "wait 2", dict(text=T + "天", said="")], limit=10)
case("typing after a good replace", ["replace " + OVER, "wait 0.1", "type 天", "wait 2", replaced(OVER + "天", undo=False)])
case("another field ends the check", ["replace " + OVER, "wait 3", dict(text=T, said="")], limit=10, then=("switch", 0.15))
case("closing the keyboard ends the check", ["replace " + OVER, "wait 3", dict(text=T, said="")], limit=10, then=("dismiss", 0.15))
case("a second tap changes nothing", ["replace " + OVER, "wait 0.1", "tap replace", "wait 1.5", replaced(OVER),
                                      "undo", "wait 1", seen(T, redo=True)])
case("a second tap in a field that refuses", ["replace " + OVER, "wait 0.1", "tap replace", "wait 1.5", seen(T, said="refused")], limit=10)
case("quick polish twice in a row, both undone",
     ["quick " + FITS, "wait 0.1", "quick " + SHORT, "wait 1.5", replaced(SHORT, quick="replaced,celebrated,replaced,celebrated"),
      "undo", "wait 1", dict(text=FITS, undo=True), "undo", "wait 1", dict(text=T, undo=False, redo=True)])
case("the second quick polish is refused, the first can be undone",
     ["quick " + FITS, "wait 0.1", "quick " + OVER, "wait 1.5", seen(FITS, undo=True, said="refused", quick="replaced,celebrated,changed"),
      "undo", "wait 1", dict(text=T, undo=False)], limit=10)

# The host rejects a stale permit between result acceptance and automatic replacement.
if "guard permission.valid else" in read("Keyboard/KeyboardModel.swift"):
    case("withdrawn quick polish", ["withdrawn " + OVER, "wait 1", seen(T, quick="blocked")])


# Not the web search keyboard (10): it brings its own return key and capitals, so the number would be lost.
RETURN_KEYS, CAPITALS, KEYBOARDS = [0, 1, 4, 6, 7, 9], [0, 1, 2, 3], [0, 3, 1]


def swift():
    """The scenarios for the App and the keyboard, and how a scenario number fits into input traits."""
    assert len(SCENARIOS) <= len(RETURN_KEYS) * len(CAPITALS) * len(KEYBOARDS), len(SCENARIOS)
    quote = lambda s: json.dumps(s, ensure_ascii=False)
    rows = ",\n".join(
        "    Scenario(kind: %s, text: %s, limit: %s, selected: %d, caret: %d, then: %s, steps: [%s])" % (
            quote(s["kind"]), quote(s["text"]), s["limit"] or ".max", s["selected"], s["caret"],
            "(%s, %s)" % (quote(s["then"][0]), s["then"][1]) if s["then"] else "nil", ", ".join(map(quote, s["steps"])))
        for s in SCENARIOS)
    return f"""struct Scenario {{
    let kind: String, text: String, limit: Int, selected: Int, caret: Int
    let then: (what: String, after: Double)?
    let steps: [String]
}}
let scenarios: [Scenario] = [
{rows}
]
private let returnKeys = {RETURN_KEYS}, capitals = {CAPITALS}, keyboards = {KEYBOARDS}
func traitValues(_ number: Int) -> (Int, Int, Int) {{
    (returnKeys[number % {len(RETURN_KEYS)}], capitals[number / {len(RETURN_KEYS)} % {len(CAPITALS)}], keyboards[number / {len(RETURN_KEYS) * len(CAPITALS)}])
}}
func scenarioNumber(_ key: Int, _ capital: Int, _ keyboard: Int) -> Int? {{
    guard let a = returnKeys.firstIndex(of: key), let b = capitals.firstIndex(of: capital), let c = keyboards.firstIndex(of: keyboard) else {{ return nil }}
    return a + b * {len(RETURN_KEYS)} + c * {len(RETURN_KEYS) * len(CAPITALS)}
}}
"""


PROJECT = """
name: LimitProbe
options: {deploymentTarget: {iOS: "16.0"}}
settings: {base: {CODE_SIGN_IDENTITY: "-", SWIFT_VERSION: "5.0", MARKETING_VERSION: "1.0", CURRENT_PROJECT_VERSION: "1"}}
targets:
  LimitProbe:
    type: application
    platform: iOS
    sources: [Host.swift, Scenarios.swift]
    dependencies: [{target: LimitKeyboard}]
    settings: {base: {PRODUCT_BUNDLE_IDENTIFIER: %s}}
    scheme: {}
    info: {path: Host.plist, properties: {UILaunchScreen: {}}}
  LimitKeyboard:
    type: app-extension
    platform: iOS
    sources: [Keyboard.swift, Production.swift, Scenarios.swift]
    settings: {base: {PRODUCT_BUNDLE_IDENTIFIER: %s}}
    info:
      path: Keyboard.plist
      properties:
        CFBundleDisplayName: LimitProbe
        NSExtension:
          NSExtensionPointIdentifier: com.apple.keyboard-service
          NSExtensionPrincipalClass: KeyboardViewController
          NSExtensionAttributes: {IsASCIICapable: true, PrefersRightToLeft: false, PrimaryLanguage: en-US, RequestsOpenAccess: false}
""" % (HOST, KEYBOARD)


def sh(*command, **options):
    return subprocess.run(command, check=True, text=True, capture_output=True, **options).stdout


def simulator():
    runtimes = json.loads(sh("xcrun", "simctl", "list", "devices", "available", "-j"))["devices"]
    phones = [(runtime, device) for runtime, devices in runtimes.items() if "iOS" in runtime
              for device in devices if device["name"].startswith("iPhone")]
    assert phones, "no iPhone simulator"
    newest = max(phones, key=lambda item: [int(n) for n in re.findall(r"\d+", item[0])])
    print("simulator:", newest[1]["name"], newest[0].rsplit(".", 1)[-1], flush=True)
    return sh("xcrun", "simctl", "create", "LimitProbe", newest[1]["deviceTypeIdentifier"], newest[0]).strip()


def boot(udid):
    sh("xcrun", "simctl", "boot", udid)
    subprocess.run(["xcrun", "simctl", "bootstatus", udid], check=True, timeout=600, stdout=subprocess.DEVNULL)


def enable_keyboard(udid, keyboard=KEYBOARD):
    """Make it the only keyboard, then restart so that the system reads it."""
    write = ["xcrun", "simctl", "spawn", udid, "defaults", "write"]
    sh(*write, "-g", "AppleKeyboards", "-array", keyboard)
    sh(*write, "-g", "AppleKeyboardsExpanded", "-int", "1")
    sh(*write, "com.apple.keyboard.preferences", "KeyboardLastUsed", "-string", keyboard)
    sh(*write, "com.apple.keyboard.preferences", "DidShowContinuousPathIntroduction", "-bool", "true")
    sh("xcrun", "simctl", "shutdown", udid)
    boot(udid)


class Log:
    """What the App and the keyboard report, as it happens. Asking the system for its log afterwards takes many seconds each time."""

    def __init__(self, udid, file):
        self.file = file
        self.stream = subprocess.Popen(["xcrun", "simctl", "spawn", udid, "log", "stream", "--style", "compact", "--level", "default",
                                        "--predicate", 'subsystem == "app.limitprobe"'], stdout=file.open("w"), stderr=subprocess.STDOUT)
        time.sleep(3)

    def size(self):
        return self.file.stat().st_size

    def since(self, start):
        """In the order it happened: lines from the App and from the keyboard can arrive a little out of order."""
        lines = self.file.read_bytes()[start:].decode(errors="ignore").splitlines()
        return "\n".join(sorted(lines, key=lambda line: line[:23]))


def warm(udid, number, log):
    """The first page and the first keyboard on a new simulator can take longer than a scenario may. Run one that does not count."""
    start, began = log.size(), time.time()
    # This launch alone can take minutes. The page and the keyboard get their time after it.
    sh("xcrun", "simctl", "launch", udid, HOST, "-scenario", str(number))
    launched, done = time.time(), None
    while time.time() < launched + 120 and not done:
        time.sleep(0.5)
        done = re.search(rf"PROBE (?:{number}|-) keyboard done", log.since(start))
    # Its keyboard goes on for a while after the App is gone, and would report into the first scenario.
    sh("xcrun", "simctl", "terminate", udid, HOST)
    subprocess.run(["pkill", "-f", "LimitKeyboard.appex"])
    time.sleep(3)
    print(f"warm-up: launched in {launched - began:.0f}s, {'done' if done else 'NOT done'}", flush=True)


def run(udid, number, shots, log):
    waits = sum(float(step.split()[1]) for step in SCENARIOS[number]["steps"] if step.startswith("wait"))
    lines = []
    for attempt in range(2):
        start = log.size()
        sh("xcrun", "simctl", "launch", "--terminate-running-process", udid, HOST, "-scenario", str(number))
        end = time.time() + waits + 15
        while time.time() < end:
            time.sleep(0.5)
            lines = re.findall(rf"PROBE (?:{number}|-) (.+)", log.since(start))
            if "keyboard done" in lines:
                return lines
        sh("xcrun", "simctl", "io", udid, "screenshot", str(shots / f"{number}-{attempt}.png"))
        # Start the next one with a new keyboard process, whatever this one is waiting for.
        subprocess.run(["pkill", "-f", "LimitKeyboard.appex"])
    return re.findall(r"PROBE (.+)", log.since(start))


def judge(scenario, lines):
    """Returns (probe is valid, problems)."""
    text, states = None, []
    for item in lines:
        if item.startswith("host text="):
            text = item[len("host text="):-1]
        elif item.startswith("keyboard note "):
            states.append(dict(re.findall(r"(\w+)=([^|]*)\|", item), text=text))
    if "keyboard done" not in lines or not states or states[0]["text"] != scenario["text"]:
        return False, ["the keyboard did not run"]
    problems = []
    for number, (got, want) in enumerate(zip(states[1:], scenario["notes"]), 1):
        for key, value in want.items():
            value = str(value).lower() if isinstance(value, bool) else value
            if got[key] != value:
                problems.append(f"note {number}: {key} is 「{got[key]}」, expected 「{value}」")
    return True, problems


def build(folder):
    """Writes the probe with the production code and builds it. Returns the App, or None."""
    (folder / "Production.swift").write_text(production())
    (folder / "Scenarios.swift").write_text(swift())
    for name in ["Host.swift", "Keyboard.swift"]:
        (folder / name).write_text((here / name).read_text())
    (folder / "project.yml").write_text(PROJECT)
    sh("xcodegen", "generate", "--quiet", cwd=folder)
    done = subprocess.run(["xcodebuild", "build", "-project", "LimitProbe.xcodeproj", "-scheme", "LimitProbe",
                           "-destination", "generic/platform=iOS Simulator", "-configuration", "Debug", "-derivedDataPath", "out"],
                          cwd=folder, text=True, capture_output=True)
    if done.returncode:
        print("\n".join(l for l in done.stdout.splitlines() if "error:" in l) or done.stdout[-4000:] + done.stderr[-2000:])
        return None
    return folder / "out/Build/Products/Debug-iphonesimulator/LimitProbe.app"


def main():
    global revision
    words, part, parts = sys.argv[1:], 1, 1
    if words[:1] == ["-r"]:
        revision, words = words[1], words[2:]
    if words[:1] == ["-p"]:
        (part, parts), words = map(int, words[1].split("/")), words[2:]
    chosen = [n for n, s in enumerate(SCENARIOS) if not words or any(word in s["name"] for word in words)][part - 1::parts]
    shots = pathlib.Path(os.environ.get("LIMIT_SHOTS") or tempfile.mkdtemp())
    shots.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as folder:
        app = build(pathlib.Path(folder))
        if not app:
            return 2
        udid, log = simulator(), None
        try:
            boot(udid)
            sh("xcrun", "simctl", "install", udid, str(app))
            enable_keyboard(udid)
            log = Log(udid, shots / "probe.log")
            if chosen:
                warm(udid, chosen[0], log)
            missing, failed = 0, 0
            for number in chosen:
                scenario = SCENARIOS[number]
                lines = run(udid, number, shots, log)
                ran, problems = judge(scenario, lines)
                missing += not ran
                failed += bool(ran and problems)
                print(f"{'NOT RUN' if not ran else 'FAIL' if problems else 'ok':8}{scenario['name']}")
                for item in lines:
                    if ran and "celebrated=true" in item:
                        print("        ", item)
                for problem in problems:
                    print("        ", problem)
                if problems:
                    print("\n".join("          | " + item for item in lines[-40:]))
                sys.stdout.flush()
                # Do not spend half an hour on finding out that the probe is broken.
                if missing == 3:
                    print("stopped after 3 that did not run")
                    break
        finally:
            if log:
                log.stream.terminate()
            subprocess.run(["xcrun", "simctl", "shutdown", udid], capture_output=True)
            subprocess.run(["xcrun", "simctl", "delete", udid], capture_output=True)
    print(f"{revision or 'working tree'}: {len(chosen)} scenarios, {failed} wrong, {missing} did not run")
    return 2 if missing else 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

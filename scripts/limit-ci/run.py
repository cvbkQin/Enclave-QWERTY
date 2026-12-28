"""Does an AI replacement survive a text field that refuses long edits?

Copies the current replace, insert, undo and redo code out of KeyboardModel.swift into a small
keyboard extension and runs it in a simulator against a real UITextField limited to
10 characters. Synthetic text, fixed answers, no network, no App Group.

    python3 -B scripts/limit-ci/run.py [git revision]

Exit 0: text is always kept. Exit 1: text was lost or a refused edit was reported as done.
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
revision = sys.argv[1] if __name__ == "__main__" and len(sys.argv) == 2 else None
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
    functions = [
        "    func readField(remember: Bool = false)", "    private func fieldSpan(", "    func replace() -> Bool {",
        "    func insert() {", "    private func currentAround(", "    func undo() {", "    func redo() {", "    private func swap(",
        "    private func recordEdit(", "    private func updateUndoState(", "    func refreshUndoState() {",
        "    private func caretFollows(", "    private func clearField(",
    ]
    lines = [
        "    enum ReplaceNote ", "    private var readSpan: FieldSpan?", "    private var readSpanTyped",
        "    private(set) var hostTyped", "    private var undoStack:", "    private var redoStack:",
        "    enum ResultUse ", "    enum QuickOutcome ", "    private var resultReady:", "    var shownResultText:",
    ]
    finish = "if !mismatched { self.celebrate(replaced: replaced) }"
    quick = block(model, "                    var replaced = false\n                    var mismatched", finish)
    return "\n".join([
        "import UIKit", read("Keyboard/FieldSpan.swift").replace("import Foundation", ""),
        block(model, "private struct FieldEdit {", "\n}"),
        "final class KeyboardModel {", *(line(model, start) for start in lines), *(block(model, start) for start in functions),
        """
    struct Session { var current: String? }
    enum SessionStore {
        static func isValid(_ session: Session) -> Bool { true }
        static func load() -> Session? { nil }
    }
    struct Settings { var longText = false }
    weak var controller: UIInputViewController?
    var proxy: UITextDocumentProxy? { controller?.textDocumentProxy }
    var editProxy: UITextDocumentProxy? { controller?.textDocumentProxy }
    var settings = Settings()
    var session: Session?
    var resultUse: ResultUse?
    var resultUses: Set<ResultUse> = []
    var resultStale = false
    var canUndo = false, canRedo = false
    var quickSource: String?
    var quick = "none"
    init(controller: UIInputViewController) { self.controller = controller }
    func endCoach() {}
    func markAskUsed() {}
    func markSessionUsed(_ use: ResultUse?) {}
    func focusHostAfterResult() {}
    func queueCardLook() {}
    func showReplaceNote(_ note: ReplaceNote) { quick += "+note" }
    func endQuickMode(_ outcome: QuickOutcome) { quick = "\\(outcome)" }
    func celebrate(replaced: Bool) { quick += replaced ? "+celebrated" : "" }
    /// The result has arrived. With a source, run the automatic replacement of quick polish.
    func answer(_ text: String, quickSource source: String? = nil) {
        session = Session(current: text)
        quickSource = source
        guard source != nil else { return }
""", quick, "    }\n}",
    ])


PROJECT = """
name: LimitProbe
options: {deploymentTarget: {iOS: "16.0"}}
settings: {base: {CODE_SIGN_IDENTITY: "-", SWIFT_VERSION: "5.0", MARKETING_VERSION: "1.0", CURRENT_PROJECT_VERSION: "1"}}
targets:
  LimitProbe:
    type: application
    platform: iOS
    sources: [Host.swift]
    dependencies: [{target: LimitKeyboard}]
    settings: {base: {PRODUCT_BUNDLE_IDENTIFIER: %s}}
    scheme: {}
    info: {path: Host.plist, properties: {UILaunchScreen: {}}}
  LimitKeyboard:
    type: app-extension
    platform: iOS
    sources: [Keyboard.swift, Production.swift]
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

TEXT, LONG = "甲乙丙丁戊己庚辛", "甲乙丙丁戊己庚辛壬癸子"
FITS, OVER = "子丑寅卯辰巳午未申酉", "子丑寅卯辰巳午未申酉戌"
# name, original text, expected field after each step. None: the edit is refused, so the original must stay.
SCENARIOS = [
    ("no limit, 8 to 11", TEXT, [OVER]),
    ("replace, 8 to 10", TEXT, [FITS]),
    ("replace, 8 to 11", TEXT, [None]),
    ("quick polish, 8 to 10", TEXT, [FITS]),
    ("quick polish, 8 to 11", TEXT, [None]),
    ("replace 3 selected, stays 8", TEXT, ["甲乙丙丁戊子丑寅"]),
    ("replace 3 selected, 8 to 11", TEXT, [None]),
    ("undo and redo, 8 to 10", TEXT, [FITS, TEXT, FITS]),
    ("undo back to 11 already in the field", LONG, ["子丑寅卯辰", LONG, "子丑寅卯辰"]),
    ("insert 2, 8 to 10", TEXT, [TEXT + "子丑"]),
    ("insert 3, 8 to 11", TEXT, [None]),
    ("insert 6 over 3 selected, 8 to 11", TEXT, [None]),
]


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


def enable_keyboard(udid):
    """Make the probe the only keyboard, then restart so that the system reads it."""
    write = ["xcrun", "simctl", "spawn", udid, "defaults", "write"]
    sh(*write, "-g", "AppleKeyboards", "-array", KEYBOARD)
    sh(*write, "-g", "AppleKeyboardsExpanded", "-int", "1")
    sh(*write, "com.apple.keyboard.preferences", "KeyboardLastUsed", "-string", KEYBOARD)
    sh(*write, "com.apple.keyboard.preferences", "DidShowContinuousPathIntroduction", "-bool", "true")
    sh("xcrun", "simctl", "shutdown", udid)
    boot(udid)


def run(udid, number, shots):
    lines = []
    for attempt in range(3):
        started = time.strftime("%Y-%m-%d %H:%M:%S")
        sh("xcrun", "simctl", "launch", "--terminate-running-process", udid, HOST, "-scenario", str(number))
        for tick in range(8):
            time.sleep(3)
            output = sh("xcrun", "simctl", "spawn", udid, "log", "show", "--start", started, "--style", "compact",
                        "--predicate", 'subsystem == "app.limitprobe"')
            lines = re.findall(rf"PROBE {number} (.+)", output)
            if "keyboard done" in lines:
                break
            if tick == 3:
                sh("xcrun", "simctl", "io", udid, "screenshot", str(shots / f"{number}-{attempt}.png"))
        if "keyboard done" in lines:
            sh("xcrun", "simctl", "io", udid, "screenshot", str(shots / f"{number}-done.png"))
            break
    return lines


def judge(name, original, expected, lines):
    """Returns (probe is valid, problems)."""
    if "keyboard done" not in lines or not any("asked=insert" in item for item in lines):
        return False, ["the keyboard did not run"]
    # The field after each step is the last text the App reported before the keyboard's note.
    text, states, problems = "", [], []
    for item in lines:
        if item.startswith("host text="):
            text = item[len("host text="):-1]
        elif item.startswith("keyboard step="):
            states.append((text, dict(re.findall(r"(\w+)=(\S+)", item))))
    if states[0][0] != original or len(states) < len(expected) + 1:
        return False, [f"unexpected start {states[:1]}"]
    before = original
    for (text, note), want in zip(states[1:], expected):
        goal = want or before
        if text != goal:
            problems.append(f"{note['step']}: field holds {len(text)} characters 「{text}」, expected 「{goal}」")
        if want is None and note["use"] != "none":
            problems.append(f"{note['step']}: refused, but marked {note['use']}")
        if want is None and "celebrated" in note["quick"]:
            problems.append(f"{note['step']}: refused, but the success effect played")
        if text != goal and note["undo"] == "false" and note["redo"] == "false":
            problems.append(f"{note['step']}: undo and redo are both unavailable")
        before = goal
    return True, problems


def build(folder, sources):
    """Writes the probe with the production code and builds it. Returns the App, or None."""
    (folder / "Production.swift").write_text(production())
    for name, source in sources.items():
        (folder / name).write_text((here / source).read_text())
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
    shots = pathlib.Path(os.environ.get("LIMIT_SHOTS") or tempfile.mkdtemp())
    shots.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as folder:
        app = build(pathlib.Path(folder), {"Host.swift": "Host.swift", "Keyboard.swift": "Keyboard.swift"})
        if not app:
            return 2
        udid = simulator()
        try:
            boot(udid)
            sh("xcrun", "simctl", "install", udid, str(app))
            enable_keyboard(udid)
            valid, failed = True, 0
            for number, (name, original, expected) in enumerate(SCENARIOS):
                lines = run(udid, number, shots)
                ran, problems = judge(name, original, expected, lines)
                valid = valid and ran
                failed += bool(ran and problems)
                print(f"{'NOT RUN' if not ran else 'FAIL' if problems else 'ok':8}{name}")
                for problem in problems:
                    print("        ", problem)
                if problems:
                    print("\n".join("          | " + item for item in lines[-40:]))
                sys.stdout.flush()
        finally:
            subprocess.run(["xcrun", "simctl", "shutdown", udid], capture_output=True)
            subprocess.run(["xcrun", "simctl", "delete", udid], capture_output=True)
    print(f"revision {revision or 'working tree'}: {failed} of {len(SCENARIOS)} lose text or report a refused edit as done")
    return 2 if not valid else 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

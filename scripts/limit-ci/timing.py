"""After an AI result is written, when does the keyboard see what really happened?

Same probe as run.py, with the App's text field in many forms: UIKit, slow, web, not UIKit, and Apps that
refuse, cut, put back or rewrite the text. Measures only; nothing here is a pass or a failure.

    python3 -B scripts/limit-ci/timing.py [read|wait|nudge|step]

read: the keyboard keeps reading the field. wait: it reads only when told of a change and at fixed times.
nudge, step: like wait, and moves the caret after 100 ms, by 0 or by -1 and 1.
Exit 2: a case did not run.
"""
import pathlib
import re
import subprocess
import sys
import tempfile
import time

from run import HOST, build, boot, enable_keyboard, sh, simulator

STEPS = {"甲": "replace 8 with 10", "乙": "replace 8 with 11", "丙": "insert 2", "丁": "insert 3", "戊": "replace 90 with 110"}
OPEN, LIMITED = "乙丁戊", "甲乙丙丁"
KINDS = [("field", OPEN), ("view", OPEN), ("slow", OPEN), ("web", OPEN), ("own", OPEN),
         ("controlled", OPEN), ("noisy", OPEN),
         ("fieldLimit", LIMITED), ("viewLimit", LIMITED), ("slowLimit", LIMITED), ("webMax", LIMITED), ("webRestore", LIMITED),
         ("ownLimit", LIMITED), ("trim", LIMITED), ("trimLater", LIMITED), ("restoreLater", LIMITED), ("rewrite", "甲丙")]


def run(udid, kind, text):
    lines = []
    for _ in range(2):
        started = time.strftime("%Y-%m-%d %H:%M:%S")
        sh("xcrun", "simctl", "launch", "--terminate-running-process", udid, HOST, "-kind", kind, "-text", text)
        time.sleep(3)
        for _ in range(6):
            time.sleep(1.5)
            output = sh("xcrun", "simctl", "spawn", udid, "log", "show", "--start", started, "--style", "compact",
                        "--predicate", 'subsystem == "app.limitprobe"')
            lines = re.findall(r"PROBE (.+)", output)
            if "keyboard done" in lines:
                return lines
    return lines


def table(lines):
    """The lines around the write, with times counted from it."""
    zero = next(float(m.group(1)) for item in lines if (m := re.search(r"wrote=([\d.]+)", item)))
    rows = []
    for item in lines:
        found = re.search(r"\bat=([\d.]+) ", item)
        when = float(found.group(1)) - zero if found else None
        item = re.sub(r"\bat=[\d.]+ ", "", item)
        item = re.sub(r"wrote=[\d.]+ returned=([\d.]+)", lambda m: f"write call took {float(m.group(1)) - zero:.1f}", item)
        rows.append((when, item))
    return [f"{'' if when is None else f'{when:+.1f}':>9}  {item}" for when, item in rows if when is None or when > -50 or "start" in item]


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "read"
    mark = {"read": "春", "wait": "秋", "nudge": "夏", "step": "冬"}[mode]
    failed = 0
    with tempfile.TemporaryDirectory() as folder:
        app = build(pathlib.Path(folder), {"Host.swift": "TimingHost.swift", "Keyboard.swift": "TimingKeyboard.swift"})
        if not app:
            return 2
        udid = simulator()
        try:
            boot(udid)
            sh("xcrun", "simctl", "install", udid, str(app))
            enable_keyboard(udid)
            for kind, steps in KINDS:
                for step in steps if mode in ("read", "wait") else [s for s in steps if s in "乙丁"]:
                    text = step + mark + ("东西南北上下左右，" * 10 if step == "戊" else "东西南北上下")
                    text = text[:90]
                    lines = run(udid, kind, text)
                    ran = "keyboard done" in lines
                    failed += not ran
                    print(f"\n{'' if ran else 'NOT RUN '}{kind}: {STEPS[step]}")
                    print("\n".join(table(lines) if ran else lines), flush=True)
        finally:
            subprocess.run(["xcrun", "simctl", "shutdown", udid], capture_output=True)
            subprocess.run(["xcrun", "simctl", "delete", udid], capture_output=True)
    print(f"\n{failed} did not run")
    return 2 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

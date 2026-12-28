"""Pictures of the notes for a refused edit: the real App and keyboard, in another App whose field takes 14 characters.

    python3 -B scripts/limit-ci/shots.py ["iPhone SE"|iPad]

Needs a generated Enclave.xcodeproj. Made-up text, no AI, no key. Pictures go to $SHOTS and into the log.
"""
import importlib.util
import json
import os
from pathlib import Path
import plistlib
import re
import subprocess
import sys
import tempfile
import time

from run import boot, enable_keyboard, sh

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
spec = importlib.util.spec_from_file_location("history_ui", ROOT / "scripts/history-ui/run.py")
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)
PROJECT = """
name: LimitShots
options: {deploymentTarget: {iOS: "16.0"}}
settings: {base: {CODE_SIGN_IDENTITY: "-", SWIFT_VERSION: "5.0", TARGETED_DEVICE_FAMILY: "1,2"}}
targets:
  Host:
    type: application
    platform: iOS
    sources: [Host.swift]
    settings: {base: {PRODUCT_BUNDLE_IDENTIFIER: app.limitshots.host}}
    info:
      path: Host.plist
      properties:
        UILaunchScreen: {}
        UISupportedInterfaceOrientations: [UIInterfaceOrientationPortrait, UIInterfaceOrientationLandscapeLeft, UIInterfaceOrientationLandscapeRight]
  LimitShots:
    type: bundle.ui-testing
    platform: iOS
    sources: [NoteTests.swift]
    settings: {base: {PRODUCT_BUNDLE_IDENTIFIER: app.limitshots.tests, GENERATE_INFOPLIST_FILE: "YES"}}
schemes:
  LimitShots: {build: {targets: {Host: all, LimitShots: [test]}}, test: {targets: [LimitShots]}}
"""


def device(kind):
    """A new simulator of this kind with the newest system, also when the machine has none ready."""
    runtimes = [r for r in json.loads(sh("xcrun", "simctl", "list", "runtimes", "available", "-j"))["runtimes"] if r["platform"] == "iOS"]
    newest = max(runtimes, key=lambda r: [int(n) for n in r["version"].split(".")])
    types = [t for t in newest["supportedDeviceTypes"] if t["name"].startswith(kind)]
    print("simulator:", types[-1]["name"], newest["version"], flush=True)
    return sh("xcrun", "simctl", "create", "LimitShots", types[-1]["identifier"], newest["identifier"]).strip()


def main():
    kind = sys.argv[1] if len(sys.argv) > 1 else "iPhone SE"
    shots = Path(os.environ.get("SHOTS") or tempfile.mkdtemp())
    shots.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="limit-shots-") as directory:
        folder = Path(directory)
        udid = device(kind)
        try:
            build = ui.xcodebuild(shots / "build.log", "build", "-project", ROOT / "Enclave.xcodeproj", "-scheme", "Enclave",
                                  "-configuration", "Debug", "-destination", f"id={udid}", "-derivedDataPath", folder / "app",
                                  "CODE_SIGN_IDENTITY=-", "ICLOUD_SYNC=NO")
            if build.returncode:
                print("\n".join([l for l in build.stdout.splitlines() if "error:" in l][:40]) or build.stdout[-4000:])
                return 2
            app = folder / "app/Build/Products/Debug-iphonesimulator/Enclave.app"
            bundle = plistlib.loads((app / "Info.plist").read_bytes())["CFBundleIdentifier"]
            keyboard = plistlib.loads((app / "PlugIns/EnclaveKeyboard.appex/Info.plist").read_bytes())["CFBundleIdentifier"]
            for name in ["Host.swift", "NoteTests.swift"]:
                (folder / name).write_text((HERE / "shots" / name).read_text())
            (folder / "project.yml").write_text(PROJECT)
            sh("xcodegen", "generate", "--quiet", cwd=folder)
            boot(udid)
            sh("xcrun", "simctl", "install", udid, str(app))
            failed = False
            for language, look, tests in [("ja", "light", ["testTexts", "testLandscape"]), ("en", "light", ["testTexts", "testLandscape"]),
                                          ("zh-Hans", "light", ["testRefused", "testTexts", "testLandscape"]), ("zh-Hans", "dark", ["testTexts"])]:
                # Without full access the keyboard follows the language of the phone, not the one chosen in the App.
                sh("xcrun", "simctl", "spawn", udid, "defaults", "write", "-g", "AppleLanguages", "-array", language)
                enable_keyboard(udid, keyboard)
                ui.stop_store(udid)
                sh("xcrun", "simctl", "ui", udid, "appearance", look)
                # The first launches on a new simulator can take longer than XCTest waits.
                sh("xcrun", "simctl", "launch", udid, bundle)
                time.sleep(12)
                sh("xcrun", "simctl", "terminate", udid, bundle)
                name = f"{language}-{look}"
                result, out = folder / f"{name}.xcresult", shots / name
                out.mkdir()
                test = ui.xcodebuild(shots / f"{name}.log", "test", "-project", folder / "LimitShots.xcodeproj", "-scheme", "LimitShots",
                                     "-destination", f"id={udid}", "-derivedDataPath", folder / "tests", "-resultBundlePath", result,
                                     "-test-timeouts-enabled", "YES", "-maximum-test-execution-time-allowance", "600",
                                     "-default-test-execution-time-allowance", "600",
                                     *(f"-only-testing:LimitShots/NoteTests/{test}" for test in tests),
                                     env={**os.environ, "TEST_RUNNER_APP_BUNDLE": bundle, "TEST_RUNNER_SHOT": name})
                print("\n".join(l for l in test.stdout.splitlines() if re.search(r"error:|Test Case .*(passed|failed)|Executed \d+ tests", l)))
                if "Executed" not in test.stdout:
                    print(test.stdout[-4000:])
                failed = failed or test.returncode != 0
                subprocess.run(["xcrun", "xcresulttool", "export", "attachments", "--path", str(result), "--output-path", str(out)],
                               stdout=subprocess.DEVNULL)
                ui.pictures(out)
            return 1 if failed else 0
        finally:
            subprocess.run(["xcrun", "simctl", "shutdown", udid], capture_output=True)
            subprocess.run(["xcrun", "simctl", "delete", udid], capture_output=True)


if __name__ == "__main__":
    sys.exit(main())

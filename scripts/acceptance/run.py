"""Install the App and its keyboard in a new simulator, type with them in another App, and look in the history.

    python3 -B scripts/acceptance/run.py [product folder] [--expect-old] [--only test ...]

The product folder is a checkout with Vendor fetched; the default is this one. --expect-old is for a
version from before a fix: the run passes only if the known problems (OLD) show up.
Everything is made up, and the AI service is service.py on this machine. No key, no phone.
Exit 0: as expected. 1: the product did something else. 2: the steps could not be carried out.
"""
import argparse
import base64
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import subprocess
import sys
import tempfile
import time

import service

HERE = Path(__file__).resolve().parent
HOST = "app.acceptance.host"
# Seen in 0.99.2_5: Help Reply continued the old record (#346), words were learned everywhere (#348).
OLD = {"1-reply-alone", "2a-email", "2b-suggestions-off"}
VERDICTS = ["0-new-policy", "1-reply-alone", "2a-email", "2b-suggestions-off", "3a-close", "3b-home"]
PROJECT = f"""
name: Acceptance
options: {{deploymentTarget: {{iOS: "16.0"}}}}
settings: {{base: {{CODE_SIGN_IDENTITY: "-", SWIFT_VERSION: "5.0", TARGETED_DEVICE_FAMILY: "1,2"}}}}
targets:
  Host:
    type: application
    platform: iOS
    sources: [Host.swift]
    settings: {{base: {{PRODUCT_BUNDLE_IDENTIFIER: {HOST}}}}}
    info: {{path: Host.plist, properties: {{UILaunchScreen: {{}}, CFBundleDisplayName: 测试台}}}}
  Acceptance:
    type: bundle.ui-testing
    platform: iOS
    sources: [AcceptanceTests.swift]
    settings: {{base: {{PRODUCT_BUNDLE_IDENTIFIER: app.acceptance.tests, GENERATE_INFOPLIST_FILE: "YES"}}}}
schemes:
  Acceptance: {{build: {{targets: {{Host: all, Acceptance: [test]}}}}, test: {{targets: [Acceptance]}}}}
"""


def sh(*command, **options):
    done = subprocess.run([str(c) for c in command], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, **options)
    if done.returncode:
        raise RuntimeError(f"{command}\n{done.stdout[-3000:]}")
    return done.stdout


def simctl(*command):
    return sh("xcrun", "simctl", *command)


def build(product, folder):
    """The same kind of build that goes on the phone (Release, developer version), for the simulator."""
    log = subprocess.run(["xcodebuild", "build", "-project", product / "Enclave.xcodeproj", "-scheme", "Enclave", "-configuration", "Release",
                          "-destination", "generic/platform=iOS Simulator", "-derivedDataPath", folder / "app", "ARCHS=arm64",
                          "CODE_SIGN_IDENTITY=-", "ICLOUD_SYNC=NO", "DEV_BUILD=YES"], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if log.returncode:
        print("\n".join(l for l in log.stdout.splitlines() if "error:" in l) or log.stdout[-4000:])
        raise RuntimeError("the App did not build")
    return folder / "app/Build/Products/Release-iphonesimulator/Enclave.app"


def simulator():
    found = json.loads(simctl("list", "devices", "available", "-j"))["devices"]
    phones = [(key, item) for key, items in found.items() if ".iOS-" in key for item in items if item["name"].startswith("iPhone")]
    key, item = max(phones, key=lambda pair: [int(n) for n in re.findall(r"\d+", pair[0].split("iOS-")[-1])])
    print("simulator:", item["name"], key.split(".")[-1], flush=True)
    udid = simctl("create", "Acceptance", item["deviceTypeIdentifier"], key).strip()
    return udid


def boot(udid):
    simctl("boot", udid)
    simctl("bootstatus", udid)


def stop_store(udid):
    """The App reads its purchase from the App Store whenever it comes to the front. A simulator has no account, so
    the system covers the App with a sign-in prompt, and cancelling that brings the App to the front again: no end.
    Without the store service the App gets an error at once, the same as without a connection."""
    def launchctl(*command):
        done = subprocess.run(["xcrun", "simctl", "spawn", udid, "launchctl", *command], text=True, capture_output=True)
        return done.returncode, (done.stdout + done.stderr).strip()
    for label in ("com.apple.storekitd", "com.apple.storekitagent"):
        for domain in ("system", "user/501", "gui/501"):
            launchctl("disable", f"{domain}/{label}")
            code, text = launchctl("bootout", f"{domain}/{label}")
            if code == 0:
                print("stopped:", domain, label, flush=True)
    left = [line for line in launchctl("list")[1].splitlines() if "store" in line.lower()]
    print("store services left:", left, flush=True)


def edit(path, values):
    current = plistlib.loads(path.read_bytes()) if path.exists() else {}
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(plistlib.dumps(current | values, fmt=plistlib.FMT_BINARY))


def prepare(udid, app, host, port, policy):
    """What a person does once after installing: add the keyboard and fill in the address of the service."""
    info = plistlib.loads((app / "Info.plist").read_bytes())
    print("App:", info["CFBundleShortVersionString"], info["CFBundleVersion"], info.get("EnclaveDevLabel"), flush=True)
    bundle, group = info["CFBundleIdentifier"], info["EnclaveAppGroup"]
    keyboard = plistlib.loads((app / "PlugIns/EnclaveKeyboard.appex/Info.plist").read_bytes())["CFBundleIdentifier"]
    boot(udid)
    simctl("install", udid, app)
    simctl("install", udid, host)
    shared = Path(simctl("get_app_container", udid, bundle, group).strip())
    assert shared.is_dir(), shared
    simctl("shutdown", udid)
    data = Path.home() / "Library/Developer/CoreSimulator/Devices" / udid / "data"
    edit(data / "Library/Preferences/.GlobalPreferences.plist",
         {"AppleKeyboards": [keyboard, "en_US@sw=QWERTY;hw=Automatic"], "AppleKeyboardsExpanded": 1, "AppleLanguages": ["zh-Hans-CN"], "AppleLocale": "zh_CN"})
    edit(data / "Library/Preferences/com.apple.keyboard.preferences.plist",
         {"KeyboardLastUsed": keyboard, "DidShowContinuousPathIntroduction": True})
    settings = {"baseURL": f"http://127.0.0.1:{port}/v1", "model": "acceptance", "webSearchMode": "off"}
    edit(shared / f"Library/Preferences/{group}.plist",
         {"settings.v1": json.dumps(settings).encode(), "featureTour.seen": True, "setupGuide.seen": True,
          # As after an update: the person agreed to the policy before this one.
          "privacy.agreedVersion": policy - 1, "privacy.seenVersion": policy - 1})
    boot(udid)
    stop_store(udid)
    # The very first launch on a new simulator can take longer than XCTest waits.
    simctl("launch", udid, bundle)
    time.sleep(15)
    simctl("terminate", udid, bundle)
    return {"TEST_RUNNER_APP_BUNDLE": bundle, "TEST_RUNNER_HOST_BUNDLE": HOST, "TEST_RUNNER_GROUP_DIR": str(shared)}


def evidence(result, shots):
    """Exports the attachments. Returns the text ones by name; pictures are kept as small JPEG files in the log too."""
    raw = shots / "raw"
    sh("xcrun", "xcresulttool", "export", "attachments", "--path", result, "--output-path", raw)
    texts = {}
    for test in json.loads((raw / "manifest.json").read_text()):
        number = re.search(r"test(\d)", test["testIdentifier"]).group(1)
        for item in test["attachments"]:
            name = re.sub(r"_\d+_[0-9A-F-]{36}.*$", "", item["suggestedHumanReadableName"])
            file = raw / item["exportedFileName"]
            if name in ("shot-stopped", "tree-host", "tree-app", "tree-settings", "tree-system"):
                name = f"{name}-test{number}"
            if name.startswith("shot-"):
                small = shots / f"{name[5:]}.jpg"
                sh("sips", "-s", "format", "jpeg", "-s", "formatOptions", "60", "-Z", "1100", file, "--out", small)
                text = base64.b64encode(small.read_bytes()).decode()
                for start in range(0, len(text), 8000):
                    print(f"PICTURE {small.name} {text[start:start + 8000]}")
            elif re.match("verdict-|tree-|typed-", name):
                texts[name] = file.read_text()
    shutil.rmtree(raw)
    return texts


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("product", nargs="?", type=Path, default=HERE.parents[1])
    parser.add_argument("--expect-old", action="store_true")
    parser.add_argument("--only", nargs="*", default=[])
    parser.add_argument("--build-only", action="store_true", help="put the App in $APP_CACHE and stop")
    options = parser.parse_args()
    shots = Path(os.environ.get("SHOTS") or tempfile.mkdtemp())
    shots.mkdir(parents=True, exist_ok=True)
    kept = Path(os.environ["APP_CACHE"]) / "Enclave.app" if "APP_CACHE" in os.environ else None
    server = service.start()
    udid = None
    with tempfile.TemporaryDirectory(prefix="acceptance-") as directory:
        folder = Path(directory)
        try:
            if kept and kept.is_dir():
                app = kept
            else:
                app = build(options.product.resolve(), folder)
                if kept:
                    sh("ditto", app, kept)
            if options.build_only:
                return 0
            for name in ("Host.swift", "AcceptanceTests.swift"):
                shutil.copy(HERE / name, folder / name)
            (folder / "project.yml").write_text(PROJECT)
            sh("xcodegen", "generate", "--quiet", cwd=folder)
            xcodebuild = ["xcodebuild", "-project", folder / "Acceptance.xcodeproj", "-scheme", "Acceptance", "-derivedDataPath", folder / "tests"]
            sh(*xcodebuild, "build-for-testing", "-destination", "generic/platform=iOS Simulator", "ARCHS=arm64")
            policy = int(re.search(r"currentVersion = (\d+)", (options.product / "Shared/PrivacyConsent.swift").read_text()).group(1))
            print("privacy policy:", policy, flush=True)
            udid = simulator()
            environment = prepare(udid, app, folder / "tests/Build/Products/Debug-iphonesimulator/Host.app", server.server_port, policy)
            test = subprocess.run([str(c) for c in (*xcodebuild, "test-without-building", "-destination", f"id={udid}", "-resultBundlePath", folder / "result.xcresult",
                                                    "-test-timeouts-enabled", "YES", "-maximum-test-execution-time-allowance", "600", "-default-test-execution-time-allowance", "600",
                                                    *(f"-only-testing:Acceptance/AcceptanceTests/{name}" for name in options.only))],
                                  text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env={**os.environ, **environment})
            (shots / "test.log").write_text(test.stdout)
            print("\n".join(l for l in test.stdout.splitlines() if re.search(r"error:|Test Case .*(passed|failed)|Executed \d+ tests", l)))
            if "Executed" not in test.stdout:
                print(test.stdout[-4000:])
            texts = evidence(folder / "result.xcresult", shots)
        finally:
            if udid:
                subprocess.run(["xcrun", "simctl", "shutdown", udid], capture_output=True)
                subprocess.run(["xcrun", "simctl", "delete", udid], capture_output=True)
    for name, text in texts.items():
        if not name.startswith("verdict-"):
            print(f"--- {name}\n{text}")
    print("requests to the pretend service (question, had a key):", server.requests)
    stuck, wrong = test.returncode != 0, False
    early = [name for name, _ in server.requests].count("机场")
    if not options.only and early != 1:
        print(f"FAIL     the question asked before and after agreeing was sent {early} times, expected 1")
        wrong = True
    for name in VERDICTS:
        verdict = texts.get("verdict-" + name)
        if verdict is None:
            print(f"NOT RUN  {name}")
            stuck = stuck or not options.only
            continue
        passed = verdict.startswith("pass ")
        expected = not (options.expect_old and name in OLD)
        wrong = wrong or passed != expected
        print(f"{'ok' if passed else 'FAIL':9}{name}{'' if passed == expected else '  (unexpected)' if expected else '  (the old problem did not show)'}\n         {verdict[5:]}")
    return 2 if stuck else 1 if wrong else 0


sys.exit(main())

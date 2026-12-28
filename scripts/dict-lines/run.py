"""Build the App for a simulator and run the tests in this folder against it.

    python3 -B scripts/dict-lines/run.py [iPhone|iPad] [Class/testMethod ...]

Needs a generated Enclave.xcodeproj. Failure pictures and screenshots go to $SHOTS.
"""
import base64
import json
import os
from pathlib import Path
import plistlib
import re
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
import lines

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
PROJECT = """
name: DictLines
options: {deploymentTarget: {iOS: "16.0"}}
targets:
  DictLines:
    type: bundle.ui-testing
    platform: iOS
    sources: [Tests]
    info: {path: Info.plist, properties: {NSAppTransportSecurity: {NSAllowsArbitraryLoads: true}}}
    settings: {base: {PRODUCT_BUNDLE_IDENTIFIER: app.dictlines.tests, CODE_SIGN_IDENTITY: "-", SWIFT_VERSION: "5.0", TARGETED_DEVICE_FAMILY: "1,2"}}
schemes:
  DictLines: {build: {targets: {DictLines: [test]}}, test: {targets: [DictLines]}}
"""


def sh(*command, **options):
    return subprocess.run([str(c) for c in command], check=True, text=True, stdout=subprocess.PIPE, **options).stdout


def device(kind):
    runtimes = json.loads(sh("xcrun", "simctl", "list", "devices", "available", "-j"))["devices"]
    found = [(key, item) for key, items in runtimes.items() if ".iOS-" in key for item in items if item["name"].startswith(kind)]
    key, item = max(found, key=lambda pair: [int(n) for n in re.findall(r"\d+", pair[0].split("iOS-")[-1])])
    print("simulator:", item["name"], key.split(".")[-1], flush=True)
    return sh("xcrun", "simctl", "create", "DictLines", item["deviceTypeIdentifier"], key).strip()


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


def xcodebuild(log, *arguments, **options):
    done = subprocess.run(["xcodebuild", *map(str, arguments)], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, **options)
    log.write_text(done.stdout)
    return done


def pictures(shots):
    """Small copies of the screenshots, readable from the log as well."""
    for test in json.loads((shots / "manifest.json").read_text()):
        for item in test["attachments"]:
            name = re.sub(r"_\d+_[0-9A-F-]{36}.*$", "", item["suggestedHumanReadableName"])
            if not re.fullmatch(r"(stopped|end)-[\w-]+", name):
                continue
            small = shots / f"{name}.jpg"
            sh("sips", "-s", "format", "jpeg", "-s", "formatOptions", "60", "-Z", "1100", shots / item["exportedFileName"], "--out", small)
            text = base64.b64encode(small.read_bytes()).decode()
            for start in range(0, len(text), 8000):
                print(f"PICTURE {small.name} {text[start:start + 8000]}")


def main():
    kind = sys.argv[1] if len(sys.argv) > 1 else "iPhone"
    shots = Path(os.environ.get("SHOTS") or tempfile.mkdtemp())
    shots.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="dict-lines-") as directory:
        folder = Path(directory)
        udid = device(kind)
        try:
            # Ad-hoc signing keeps the App Group, which an unsigned simulator build does not have.
            build = xcodebuild(shots / "build.log", "build", "-project", ROOT / "Enclave.xcodeproj", "-scheme", "Enclave",
                               "-configuration", "Debug", "-destination", f"id={udid}", "-derivedDataPath", folder / "app",
                               "CODE_SIGN_IDENTITY=-", "ICLOUD_SYNC=NO")
            if build.returncode:
                print("\n".join([l for l in build.stdout.splitlines() if "error:" in l][:40]) or build.stdout[-4000:])
                return 2
            app = folder / "app/Build/Products/Debug-iphonesimulator/Enclave.app"
            info = plistlib.loads((app / "Info.plist").read_bytes())
            bundle, group = info["CFBundleIdentifier"], info["EnclaveAppGroup"]
            sh("xcrun", "simctl", "boot", udid)
            sh("xcrun", "simctl", "bootstatus", udid)
            stop_store(udid)
            sh("xcrun", "simctl", "install", udid, app)

            def container():
                return sh("xcrun", "simctl", "get_app_container", udid, bundle, group).strip()

            def reinstall():
                subprocess.run(["xcrun", "simctl", "terminate", udid, bundle], capture_output=True)
                sh("xcrun", "simctl", "uninstall", udid, bundle)
                sh("xcrun", "simctl", "install", udid, app)
                # The system needs a moment before it knows the new copy. Nothing is agreed to yet, so this asks for nothing.
                for _ in range(20):
                    if not subprocess.run(["xcrun", "simctl", "launch", udid, bundle], capture_output=True).returncode:
                        break
                    time.sleep(1)
                time.sleep(2)
                subprocess.run(["xcrun", "simctl", "terminate", udid, bundle], capture_output=True)

            assert Path(container()).is_dir()
            lines.serve(reinstall, container)
            (folder / "project.yml").write_text(PROJECT)
            (folder / "Tests").mkdir()
            for source in HERE.glob("*.swift"):
                (folder / "Tests" / source.name).write_text(source.read_text())
            sh("xcodegen", "generate", "--quiet", cwd=folder)
            test = xcodebuild(shots / "test.log", "test", "-project", folder / "DictLines.xcodeproj", "-scheme", "DictLines",
                              "-destination", f"id={udid}", "-derivedDataPath", folder / "tests",
                              "-resultBundlePath", folder / "result.xcresult",
                              "-test-timeouts-enabled", "YES", "-maximum-test-execution-time-allowance", "300", "-default-test-execution-time-allowance", "300",
                              *(f"-only-testing:DictLines/{name}" for name in sys.argv[2:]),
                              env={**os.environ, "TEST_RUNNER_APP_BUNDLE": bundle})
            print("\n".join(l for l in test.stdout.splitlines() if re.search(r"^SCREEN |^LOG |error:|Test Case .*(passed|failed)|Executed \d+ tests", l)))
            if "Executed" not in test.stdout:
                print(test.stdout[-4000:])
            subprocess.run(["xcrun", "xcresulttool", "export", "attachments", "--path", str(folder / "result.xcresult"),
                            "--output-path", str(shots)], stdout=subprocess.DEVNULL)
            pictures(shots)
            return 1 if test.returncode else 0
        finally:
            subprocess.run(["xcrun", "simctl", "shutdown", udid], capture_output=True)
            subprocess.run(["xcrun", "simctl", "delete", udid], capture_output=True)


sys.exit(main())

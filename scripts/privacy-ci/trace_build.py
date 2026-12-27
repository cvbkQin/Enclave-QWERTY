"""CI only. Check both device targets' compile conditions, then unsigned simulator binaries."""
import json
import os
from pathlib import Path
import plistlib
import subprocess

targets = {"Enclave", "EnclaveKeyboard"}
project = ["xcodebuild", "-project", "Enclave.xcodeproj"]
marker = b"EnclaveAITrigger147"


def conditions(label, enabled, *args):
    settings = subprocess.check_output(project + [
        "-alltargets", "-configuration", "Release", "-sdk", "iphoneos", "-showBuildSettings",
        "-json", "CODE_SIGNING_ALLOWED=NO", *args
    ], text=True)
    seen = set()
    for item in json.loads(settings):
        target = item["target"]
        if target not in targets:
            continue
        values = item["buildSettings"]
        assert values["CONFIGURATION"] == "Release"
        flags = values.get("SWIFT_ACTIVE_COMPILATION_CONDITIONS", "").split()
        assert ("ENCLAVE_AI_TRACE" in flags) == enabled, (label, target)
        seen.add(target)
    assert seen == targets, seen
    print("T147 iphoneos Release", label, "both targets", "on" if enabled else "off", flush=True)


def binaries(config, enabled):
    app = Path("build") / (config + "-iphonesimulator") / "Enclave.app"
    for bundle in (app, app / "PlugIns/EnclaveKeyboard.appex"):
        info = plistlib.loads((bundle / "Info.plist").read_bytes())
        assert info["EnclaveDevBuild"] == ("YES" if enabled else "NO")
        executable = bundle / info["CFBundleExecutable"]
        assert executable.is_file()
        files = [executable, *bundle.glob("*.debug.dylib")]
        assert any(marker in binary.read_bytes() for binary in files) == enabled, bundle.name
        print("T147", config, bundle.name, "marker", "present" if enabled else "absent", flush=True)


if __name__ == "__main__":
    assert os.environ.get("GITHUB_ACTIONS") == "true", "run only in a clean GitHub Actions checkout"
    binaries("Debug", False)
    conditions("default", False)
    conditions("TestFlight-internal", False, "INTERNAL_BUILD=YES")
    conditions("TestFlight-public", False, "PUBLIC_BUILD=YES")
    conditions("store", False, "DEV_BUILD=NO", "INTERNAL_BUILD=NO", "PUBLIC_BUILD=NO")
    conditions("developer", True, "DEV_BUILD=YES")
    conditions("developer-disabled", False, "DEV_BUILD=YES", "AI_TRACE_Release_YES=")
    result = subprocess.run(project + [
        "-target", "Enclave", "-configuration", "Release", "-sdk", "iphonesimulator",
        "ARCHS=arm64", "CODE_SIGNING_ALLOWED=NO", "DEV_BUILD=YES",
        "INTERNAL_BUILD=NO", "PUBLIC_BUILD=NO", "build"
    ], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if result.returncode:
        print("\n".join(line for line in result.stdout.splitlines() if "error:" in line)[-4000:])
        raise SystemExit(result.returncode)
    binaries("Release", True)

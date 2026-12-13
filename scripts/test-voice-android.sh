#!/usr/bin/env bash
# 在已启动的模拟器上跑安卓版本地语音识别的仪器测试（07-3），CI 里由 .github/workflows/android-voice.yml 调用。
# 需要：~/sensevoice 下有 model.int8.onnx、tokens.txt、test_wavs/；~/xasr 下有 X-ASR 的
# encoder/decoder/joiner、tokens.txt、test_wavs/（T130）；voice 的测试 APK 已编好。
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SENSEVOICE_DIR:-$HOME/sensevoice}"
XSRC="${XASR_DIR:-$HOME/xasr}"

for pair in "$SRC:/data/local/tmp/sensevoice" "$XSRC:/data/local/tmp/xasr"; do
  from="${pair%%:*}"; to="${pair#*:}"
  adb shell rm -rf "$to"
  adb push "$from" "$to"
  adb shell chmod -R a+rX "$to"
done
adb shell getprop ro.product.cpu.abi
adb shell cat /proc/meminfo | head -3
adb logcat -c

(cd "$ROOT/android" && ./gradlew --stacktrace :voice:connectedDebugAndroidTest)
rc=$?
# 哪个测试没过、断言说了什么，直接打在日志里（测试报告在 artifact 里，不下载看不到）。
if [[ $rc -ne 0 ]]; then
  python3 - "$ROOT/android/voice/build/outputs/androidTest-results/connected" <<'PY'
import glob, sys, xml.etree.ElementTree as ET
for f in glob.glob(sys.argv[1] + "/**/*.xml", recursive=True):
    for case in ET.parse(f).getroot().iter("testcase"):
        for bad in list(case.findall("failure")) + list(case.findall("error")):
            print(f"没过：{case.get('classname')}.{case.get('name')}")
            print("\n".join((bad.text or bad.get("message") or "").splitlines()[:8]))
PY
fi

adb logcat -d > "$ROOT/voice-logcat.txt"
adb logcat -d -s EnclaveVoiceBench:I | sed -n 's/.*EnclaveVoiceBench: //p' > "$ROOT/voice-bench.txt"
cat "$ROOT/voice-bench.txt"
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    echo "### 本地语音识别（模拟器 x86_64，API 34）"
    echo '```'
    cat "$ROOT/voice-bench.txt"
    echo '```'
  } >> "$GITHUB_STEP_SUMMARY"
fi
exit $rc

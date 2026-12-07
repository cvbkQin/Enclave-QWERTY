#!/usr/bin/env bash
# 在已启动的模拟器上跑安卓版本地语音识别的仪器测试（07-3），CI 里由 .github/workflows/android-voice.yml 调用。
# 需要：~/sensevoice 下有 model.int8.onnx、tokens.txt、test_wavs/；voice 的测试 APK 已编好。
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SENSEVOICE_DIR:-$HOME/sensevoice}"

adb shell rm -rf /data/local/tmp/sensevoice
adb push "$SRC" /data/local/tmp/sensevoice
adb shell chmod -R a+rX /data/local/tmp/sensevoice
adb shell getprop ro.product.cpu.abi
adb shell cat /proc/meminfo | head -3
adb logcat -c

(cd "$ROOT/android" && ./gradlew --stacktrace :voice:connectedDebugAndroidTest)
rc=$?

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

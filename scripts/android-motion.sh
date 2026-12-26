#!/usr/bin/env bash
# T128、T129 录屏（07）：在 CI 模拟器上跑 MotionRecordingTest，每个动画录一段 mp4（浅色、深色），文件名换成清单编号 + 中文，给 02 对 iOS。
# 只在提交说明带「[录屏]」时由 android.yml 调用（测试和截图之后）。用法（在 android/ 下）：bash ../scripts/android-motion.sh [输出目录]
set -uo pipefail

OUT="${1:-../android-motion}"
PKG=cn.enclavekb.enclave.dev
mkdir -p "$OUT/raw"

adb install -r -g "$(ls app/build/outputs/apk/debug/*.apk | head -1)" >/dev/null
adb install -r -g "$(ls app/build/outputs/apk/androidTest/debug/*.apk | head -1)" >/dev/null
adb shell rm -rf /data/local/tmp/enclave-motion
# 浅色、深色各起一次（先切好深浅色再启动，键盘一出来就是那个颜色；同一个进程中途切深色，键盘跟不上或弹不出来）。
for mode in light dark; do
  adb shell cmd uimode night "$([ "$mode" = dark ] && echo yes || echo no)"
  sleep 2
  adb logcat -c
  adb shell am instrument -w -e class cn.enclavekb.enclave.ime.MotionRecordingTest -e enclave.motion true -e enclave.motion.mode "$mode" \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tail -30
  adb logcat -d -s EnclaveMotion:I | tail -120
done
adb shell cmd uimode night no
adb pull /data/local/tmp/enclave-motion/. "$OUT/raw" >/dev/null || true

python3 - "$OUT" <<'PY'
import pathlib, sys
out = pathlib.Path(sys.argv[1])
names = {
    "polish-quick": "润色-收起时执行到成功",
    "polish-card": "润色-展开后执行到成功",
    "ask-run": "问答-执行到成功",
    "B1-B3-help-pop-full": "B1-B3-帮回键弹出-走满自动回",
    "B3-stop": "B3-点识意框停下",
    "help-stop": "帮回-执行中点停",
    "B3-reduced": "B3-系统关了动画",
    "A1-press": "A1-按下",
    "A10-wheel": "A10-滚轮上滑",
    "A10-wheel-slow4": "A10-滚轮上滑-慢放4倍",
    "B5-versions": "B5-翻版本",
    "B6-rows": "B6-2行4行",
    "B7-notes": "B7-卡里提示",
    "C1-candidates": "C1-候选展开收起",
    "C2-toast": "C2-键盘提示",
    "C3-ai-page": "C3-AI页开关",
    "T128-transitions": "转场-进页返回切标签",
    "A3-ring": "A3-帮回键绿圈",
    "B1-retract": "B1-帮回键收回",
    "B2-logo": "B2-润色键换帮回logo",
    "EA2-cross-nine": "EA2-九宫格按住回车十字",
    "EA2-cross-qwerty": "EA2-全键盘按住回车十字",
    "EA2-swipe": "EA2-回车上划直接润色",
}
for f in sorted((out / "raw").glob("*.mp4")):
    stem, mode = f.stem.rsplit("-", 1)
    name = names.get(stem, stem) + "-" + {"light": "浅色", "dark": "深色"}.get(mode, mode) + ".mp4"
    if f.stat().st_size > 0:
        f.rename(out / name)
        print(name, f"{(out / name).stat().st_size // 1024} KB")
    else:
        print("空文件：", f.name)
# 诊断截图（键盘收着时切深浅色）原样放出来。
for f in sorted((out / "raw").glob("*.png")):
    f.rename(out / f.name)
    print(f.name)
PY
rmdir "$OUT/raw" 2>/dev/null || ls -l "$OUT/raw"

#!/usr/bin/env bash
# 打字性能基准（大版本合进 main 前由代码审查线程在 Mac 上跑）：在模拟器上编开发版、装上，打开打字板弹出键盘，
# 键盘自己把 10 句拼音先在全键盘、再在九宫格上一个键一个键地打，每组 3 遍（第 1 遍热身），记按键耗时中位数、P95 和内存峰值，
# 跑几次取中位数，存到 bench/results/，再和 bench/baseline.json 比，变慢或变大就以 1 退出。
#
# 用法：
#   scripts/bench/run-bench.sh                         # 默认模拟器「iPhone SE 0911b」，跑 3 次
#   scripts/bench/run-bench.sh --sim "iPhone 16" --runs 5
#   scripts/bench/run-bench.sh --no-build              # 不重新编，用上次编好的
#   scripts/bench/run-bench.sh --save-baseline         # 把这次结果存成新基线（定版后由 04 决定要不要提交）
#
# 前提：模拟器里已经添加这次装的飞地键盘（设置 › 通用 › 键盘），并关掉「连接硬件键盘」（I/O › Keyboard）。
# 开跑前脚本会查：硬件键盘连着、键盘没添加时直接以 3 退出；当前键盘不是这次装的就切过去，跑完切回。
# 键盘弹出后几秒内要报到（ENCLAVE_BENCH_HELLO），第一次就没报到或报到的不是这次装的键盘，以 3 退出；第一次就没出结果以 1 退出，不再空跑剩下几次。
# 只编开发版（INTERNAL_BUILD、PUBLIC_BUILD 都是 NO，Key 不会编进去）。Bundle ID 跟着 Base.xcconfig：有 Configs/Local.xcconfig 时
# 用里面的前缀（装到模拟器上的就是平时那个开发版），没有时是 com.example。脚本自己不读 Local.xcconfig。
# 键盘布局由基准自己切（全键盘 → 九宫格）、跑完切回；中途被打断时收尾启动 App 改回去。跑完（包括中途出错）都会把调试选项清掉。
# 退出码：0 没变慢；1 变慢或变大、有一组出错、有几次键盘报错，第一次就卡住或报 key timeout / engine not ready（或编译失败、找不到模拟器）；
# 2 没有基线或有的组没法比；3 模拟器环境不对（硬件键盘、键盘没添加、写不了 bench.json、弹出来的不是这次装的键盘、键盘中途被收起、
# 不在中文字母页）；64 参数错。没开完全访问不算环境不对：模拟器上照样出数，结果里 fullAccess: false，只是不存基线。
# 第 2 次起某次没出数：不跳过，记进 runErrors（环境问题记进 envRunErrors），最后以 1（只有环境问题时以 3）退出、不存基线；
# 只有键盘没报到才跳过。
# 测的是 Debug 编译（bench 选项只在 Debug 里有，-Onone），绝对数比手机上的正式包大，只拿来和基线前后比。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SIM="iPhone SE 0911b"
RUNS=3
BUILD=1
SAVE_BASELINE=0
BASELINE="$ROOT/bench/baseline.json"
DERIVED="$ROOT/build/bench"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --sim) SIM="$2"; shift 2 ;;
    --runs) RUNS="$2"; shift 2 ;;
    --no-build) BUILD=0; shift ;;
    --baseline) BASELINE="$2"; shift 2 ;;
    --save-baseline) SAVE_BASELINE=1; shift ;;
    *) echo "不认识的参数：$1" >&2; exit 64 ;;
  esac
done

UDID="$(xcrun simctl list devices -j | python3 -c '
import json, sys
name = sys.argv[1]
for runtime, devices in json.load(sys.stdin)["devices"].items():
    for device in devices:
        if device["name"] == name and device.get("isAvailable", True):
            print(device["udid"]); sys.exit()
' "$SIM")"
[[ -n "$UDID" ]] || { echo "找不到模拟器「$SIM」" >&2; exit 1; }
echo "模拟器：$SIM（$UDID）"
xcrun simctl boot "$UDID" 2>/dev/null || true
xcrun simctl bootstatus "$UDID" -b >/dev/null

APP="$DERIVED/Build/Products/Debug-iphonesimulator/Enclave.app"
mkdir -p "$DERIVED"
if [[ $BUILD -eq 1 ]]; then
  echo "编译开发版（Debug，模拟器）……"
  (cd "$ROOT" && xcodegen generate --quiet)
  xcodebuild build -project "$ROOT/Enclave.xcodeproj" -scheme Enclave -configuration Debug \
    -destination "id=$UDID" -derivedDataPath "$DERIVED" \
    CODE_SIGN_IDENTITY="-" INTERNAL_BUILD=NO PUBLIC_BUILD=NO DEV_BUILD=NO \
    > "$DERIVED.log" 2>&1 || { grep -n "error:" "$DERIVED.log" | head -n 40; echo "编译失败，日志：$DERIVED.log" >&2; exit 1; }
fi
[[ -d "$APP" ]] || { echo "没有编好的 App：$APP" >&2; exit 1; }
BUNDLE="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$APP/Info.plist")"
GROUP="$(/usr/libexec/PlistBuddy -c 'Print :EnclaveAppGroup' "$APP/Info.plist" 2>/dev/null || true)"
VERSION="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$APP/Info.plist")"
BUILDNO="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleVersion' "$APP/Info.plist")"
# 这次装的键盘扩展的 bundle id（PlugIns 里 NSExtensionPointIdentifier 是 keyboard-service 的那个）。
KEYBOARD=""
for appex in "$APP"/PlugIns/*.appex; do
  [[ -f "$appex/Info.plist" ]] || continue
  point="$(/usr/libexec/PlistBuddy -c 'Print :NSExtension:NSExtensionPointIdentifier' "$appex/Info.plist" 2>/dev/null || true)"
  if [[ "$point" == "com.apple.keyboard-service" ]]; then
    KEYBOARD="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$appex/Info.plist")"
  fi
done
[[ -n "$KEYBOARD" ]] || { echo "App 里没找到键盘扩展：$APP/PlugIns" >&2; exit 1; }

# 开跑前查环境，不对就直接说，不空等。
envfail() { echo "$1" >&2; exit 3; }

# 1. 硬件键盘：Simulator 的设置，每台模拟器的（DevicePreferences）优先，没有再看全局的。连着时软键盘不弹。
#    两处都没设过时 Simulator 默认是连着的，当作连着。
HW="$(defaults export com.apple.iphonesimulator - 2>/dev/null | python3 -c '
import plistlib, sys
try:
    prefs = plistlib.loads(sys.stdin.buffer.read())
except Exception:
    sys.exit()
device = prefs.get("DevicePreferences", {}).get(sys.argv[1], {})
value = device.get("ConnectHardwareKeyboard", prefs.get("ConnectHardwareKeyboard"))
print(1 if value is None else int(bool(value)))
' "$UDID" || true)"
if [[ "$HW" == "1" ]]; then
  envfail "模拟器连着硬件键盘（或者从没设过，默认就是连着），软键盘不会弹出来。在 Simulator 菜单 I/O › Keyboard 里关掉「Connect Hardware Keyboard」（⇧⌘K）再跑。"
fi

# 2. 已添加的键盘（全局的 AppleKeyboards）和当前键盘（com.apple.keyboard.preferences 的 KeyboardLastUsed，
#    12-06 在 iPhone SE 0911b 上实测；com.apple.Preferences 里没有这个键）。
sim_defaults() { xcrun simctl spawn "$UDID" defaults "$@" 2>/dev/null; }
ADDED="$(sim_defaults read -g AppleKeyboards || true)"
# defaults 打出来的数组里 bundle id 可能带引号也可能不带：拆成一个个词整词比，不拿 bundle id 当正则。
if [[ -n "$ADDED" ]] && ! python3 -c 'import re, sys; sys.exit(sys.argv[2] not in re.findall(r"[^\s\",()]+", sys.argv[1]))' "$ADDED" "$KEYBOARD"; then
  envfail "模拟器「$SIM」还没添加这次装的键盘 $KEYBOARD。在模拟器的 设置 › 通用 › 键盘 › 键盘 › 添加新键盘 里加上「飞地输入法」（有好几个同名的，选这个 Bundle ID 前缀的），再跑。"
fi
CURRENT="$(sim_defaults read com.apple.keyboard.preferences KeyboardLastUsed || true)"
RESTORE_KEYBOARD=""
if [[ -n "$CURRENT" && "$CURRENT" != "$KEYBOARD" ]]; then
  sim_defaults write com.apple.keyboard.preferences KeyboardLastUsed -string "$KEYBOARD" \
    || envfail "改不了模拟器的当前键盘（defaults write com.apple.keyboard.preferences KeyboardLastUsed 失败）。在模拟器里按地球键切到 $KEYBOARD 再跑。"
  RESTORE_KEYBOARD="$CURRENT"
  echo "已把当前键盘从 $CURRENT 切到 $KEYBOARD（跑完切回）。"
fi

stop_stream() {
  [[ -n "${STREAM:-}" ]] && { kill "$STREAM" 2>/dev/null || true; wait "$STREAM" 2>/dev/null || true; }
  STREAM=""
  [[ -n "${LOG:-}" ]] && rm -f "$LOG"
  return 0
}

# 不管中途怎么结束（报错、Ctrl-C），都不带 -keyboardDebug 再启动一次 App，再关掉：App 启动时会删掉上次写进去的调试选项，
# 键盘来不及切回布局时（停在九宫格）按基准开始前存的布局改回去。模拟器上留下的是一个普通开发版。
cleanup() {
  echo "收尾：清掉调试选项、改回键盘布局……"
  [[ -n "${STREAM:-}" ]] && kill "$STREAM" 2>/dev/null || true
  [[ -n "${MARK:-}" ]] && rm -f "$MARK"
  if [[ -n "${RESTORE_KEYBOARD:-}" ]]; then
    xcrun simctl spawn "$UDID" defaults write com.apple.keyboard.preferences KeyboardLastUsed -string "$RESTORE_KEYBOARD" 2>/dev/null || true
    echo "当前键盘已切回 $RESTORE_KEYBOARD。"
  fi
  xcrun simctl launch --terminate-running-process "$UDID" "$BUNDLE" >/dev/null 2>&1 || true
  sleep 2
  xcrun simctl terminate "$UDID" "$BUNDLE" >/dev/null 2>&1 || true
}
trap cleanup EXIT

group_name() {
  case "$1" in qwerty) echo "全键盘全拼" ;; doublePinyin) echo "全键盘双拼" ;; nineKey) echo "九宫格" ;; *) echo "$1" ;; esac
}

# 这次没拿到能用的结果。第一次：按原因退出（3 模拟器环境不对、1 更像真卡住或变慢），不再空跑剩下几次。
# 第 2 次起：写一个只有出错原因的记录交给 merge，接着跑下一次。环境问题（code 3）在记录里标 envError：
# 只有环境问题时 compare 以 3 退出，有别的出错以 1 退出（复审 5）；两种 --save-baseline 都不存。
run_failed() {
  local reason="$1" code="$2" hint="$3"
  echo "第 $i 次没拿到结果：$reason" >&2
  if [[ $i -eq 1 ]]; then
    [[ -n "$hint" ]] && echo "  $hint" >&2
    echo "第一次就这样，不再空跑剩下几次。" >&2
    exit "$code"
  fi
  local stub="$OUT/$VERSION-$BUILDNO-$STAMP-run$i.failed.json"
  python3 -c 'import json, sys; json.dump({"runIndex": int(sys.argv[2]), "runError": sys.argv[3], "envError": sys.argv[4] == "3"}, open(sys.argv[1], "w"), ensure_ascii=False)' \
    "$stub" "$i" "$reason" "$code"
  RUN_FILES+=("$stub")
}

OUT="$ROOT/bench/results"
mkdir -p "$OUT"
STAMP="$(date +%Y%m%d-%H%M%S)"
RUN_FILES=()
for i in $(seq 1 "$RUNS"); do
  echo "第 $i/$RUNS 次……"
  # 每次重装：系统会结束旧的键盘进程，基准每个键盘进程只跑一次，重装后从冷启动开始。
  xcrun simctl terminate "$UDID" "$BUNDLE" 2>/dev/null || true
  xcrun simctl install "$UDID" "$APP"
  if [[ -n "$GROUP" ]]; then
    GROUP_DIR="$(xcrun simctl get_app_container "$UDID" "$BUNDLE" "$GROUP" 2>/dev/null || true)"
    [[ -n "$GROUP_DIR" ]] && rm -f "$GROUP_DIR/Library/Diagnostics/bench.json"
  fi
  LOG="$OUT/.stream-$STAMP-$i.log"
  xcrun simctl spawn "$UDID" log stream --style compact \
    --predicate 'subsystem == "app.enclave.keyboard" AND category == "Bench"' > "$LOG" 2>&1 &
  STREAM=$!
  # 等 log stream 打出表头（「Filtering the log data…」）再启动 App，不然键盘报到得早时会漏收。
  for _ in $(seq 1 50); do
    [[ -s "$LOG" ]] && break
    sleep 0.2
  done
  sleep 0.5
  # 启动前打个时间标记：取不到共享容器路径、上一次的 bench.json 没删掉时，靠它认出旧文件（复核 1）。
  MARK="$OUT/.mark-$STAMP-$i"
  touch "$MARK"
  xcrun simctl launch --terminate-running-process "$UDID" "$BUNDLE" -keyboardDebug bench -playground >/dev/null
  # 先等键盘报到（几秒内），报到的得是这次装的键盘；再等结果（全键盘 + 九宫格两组，最多 6 分钟）。
  HELLO=""
  for _ in $(seq 1 45); do
    HELLO="$(grep -o 'ENCLAVE_BENCH_HELLO [^ ]*' "$LOG" | head -n 1 || true)"
    [[ -n "$HELLO" ]] && break
    sleep 1
  done
  HELLO="${HELLO#ENCLAVE_BENCH_HELLO }"
  if [[ -z "$HELLO" || "$HELLO" != "$KEYBOARD" ]]; then
    stop_stream
    rm -f "$MARK"
    if [[ -z "$HELLO" ]]; then
      why="45 秒内键盘没报到：弹出来的不是这次装的飞地键盘（$KEYBOARD），或者键盘没弹出来。"
      [[ -n "$RESTORE_KEYBOARD" ]] && why+="（脚本开跑前已把当前键盘从 $RESTORE_KEYBOARD 改成它，可能没生效。）"
      why+="
  开跑前模拟器当前键盘记的是：${CURRENT:-读不到}
  在模拟器里打开任意输入框，按地球键切到这次装的「飞地输入法」，再跑。
  也可能是没开完全访问：真机上没开时键盘读不到 App 的设置，基准不会启动（模拟器上一般不受影响）。"
    else
      why="弹出来的是 $HELLO，不是这次装的 $KEYBOARD（模拟器上有好几个飞地键盘）。在模拟器里按地球键切到这次装的那个，再跑。"
    fi
    # 第一次就这样：环境不对，停。后面几次偶尔没报到：前面的结果留着，跳过这次。
    [[ $i -eq 1 ]] && envfail "$why"
    echo "第 $i 次跳过：$why" >&2
    continue
  fi
  # 等做完：键盘把整份结果写进共享容器的 bench.json，日志只打一行短的 ENCLAVE_BENCH_DONE（整份一千多字节，日志会截断）；
  # 写不了文件（没开完全访问）打 ENCLAVE_BENCH_NOFILE；一组都没测完就出错打 ENCLAVE_BENCH_RESULT {"error":…}。
  # 每组开始时打 ENCLAVE_BENCH_GROUP，这里显示进度。
  DONE="" NOFILE="" LINE="" SHOWN=""
  for _ in $(seq 1 360); do
    for group in $(grep -o 'ENCLAVE_BENCH_GROUP [A-Za-z]*' "$LOG" | cut -d' ' -f2 || true); do
      [[ " $SHOWN " == *" $group "* ]] && continue
      SHOWN+=" $group"
      echo "  正在测：$(group_name "$group")"
    done
    DONE="$(grep -o 'ENCLAVE_BENCH_DONE' "$LOG" | head -n 1 || true)"
    NOFILE="$(grep -o 'ENCLAVE_BENCH_NOFILE' "$LOG" | head -n 1 || true)"
    LINE="$(grep -o 'ENCLAVE_BENCH_RESULT .*' "$LOG" | head -n 1 || true)"
    [[ -n "$DONE" || -n "$NOFILE" || -n "$LINE" ]] && break
    sleep 1
  done
  stop_stream
  # 共享容器的路径装完马上取有时取不到：做完了还没有就再取一次。
  if [[ -n "$GROUP" && -z "${GROUP_DIR:-}" ]]; then
    GROUP_DIR="$(xcrun simctl get_app_container "$UDID" "$BUNDLE" "$GROUP" 2>/dev/null || true)"
  fi
  BENCH_JSON="${GROUP_DIR:+$GROUP_DIR/Library/Diagnostics/bench.json}"
  FILE="$OUT/$VERSION-$BUILDNO-$STAMP-run$i.json"
  # 共享容器里的 bench.json 只在这次确实写过时才信：看到了 DONE（键盘写完文件才打），或者文件比启动前的标记新。
  # 不然可能是上一次留下的（装完取不到路径时没删掉），拿它当这次的结果就把失败的一次当成了成功（复核 1）。
  FRESH=""
  if [[ -n "$BENCH_JSON" && -f "$BENCH_JSON" ]] && [[ -n "$DONE" || "$BENCH_JSON" -nt "$MARK" ]]; then
    FRESH=1
  fi
  rm -f "$MARK"
  if [[ -n "$NOFILE" ]]; then
    run_failed "键盘写不了共享容器里的 bench.json（多半没开完全访问）" 3 \
      "在模拟器的 设置 › 通用 › 键盘 › 键盘 › 飞地输入法 里打开「允许完全访问」，再跑。"
    continue
  elif [[ -n "$LINE" ]]; then
    # 键盘报了错（一组都没测完）：用这行，不看文件（文件要么没有，要么是旧的）。
    printf '%s\n' "${LINE#ENCLAVE_BENCH_RESULT }" > "$FILE"
  elif [[ -n "$FRESH" ]]; then
    cp "$BENCH_JSON" "$FILE"
  elif [[ -n "$DONE" ]]; then
    run_failed "键盘说做完了，但共享容器里没有 bench.json（${BENCH_JSON:-取不到 App Group $GROUP 的路径}）" 3 \
      "看一下模拟器里这个 App 的 App Group 容器在不在（xcrun simctl get_app_container $UDID $BUNDLE $GROUP）。"
    continue
  else
    run_failed "键盘报到了，但 6 分钟没出结果（引擎卡住？）" 1 "更像真卡住或变慢了，报给用户（交 01 查）。"
    continue
  fi
  set +e
  SUMMARY="$(python3 -c '
import json, sys
names = {"qwerty": "全键盘全拼", "doublePinyin": "全键盘双拼", "nineKey": "九宫格"}
try:
    r = json.load(open(sys.argv[1]))
except ValueError:
    sys.exit(10)
if "error" in r:
    print(r["error"])
    sys.exit(11)
errors = r.get("groupErrors", {})
# 键盘被收起、不在中文字母页是环境问题：哪一组碰上都算这一次失败（以 3 退出），不当成有效结果往下跑（复核 6）。
env = ["%s那组：%s" % (names.get(g, g), why) for g, why in errors.items() if "keyboard released" in why or "not chinese" in why]
if env:
    print("；".join(env))
    sys.exit(11)
for group, reason in errors.items():
    print("  %s那组出错（%s），测完的组照样记下" % (names.get(group, group), reason))
for name, prefix in (("全键盘全拼", "key"), ("全键盘双拼", "doublePinyin"), ("九宫格", "nineKey")):
    median, p95 = r.get(prefix + "MedianMs"), r.get(prefix + "P95Ms")
    mem = r.get("memPeakMB" if prefix == "key" else prefix + "MemPeakMB")
    if median is not None:
        print("  %s：按键中位数 %.2f ms，P95 %.2f ms，内存峰值 %.1f MB" % (name, median, p95, mem))
if r.get("fullAccess") is False:
    print("  注意：没开完全访问")
for note in r.get("notes", []):
    print("  注意：" + note)
' "$FILE")"
  STATUS=$?
  set -e
  if [[ $STATUS -eq 10 ]]; then
    mv "$FILE" "$FILE.error"
    run_failed "结果不是完整的 json（日志里的结果行被截断？共享容器里也没有 bench.json）" 3 \
      "看看是不是没开完全访问（设置 › 通用 › 键盘 › 键盘 › 飞地输入法 › 允许完全访问）。"
    continue
  elif [[ $STATUS -ne 0 ]]; then
    mv "$FILE" "$FILE.error"
    # key timeout、engine not ready 更像真变慢或卡住（1）；键盘被收起、不在中文字母页是环境问题（3）。
    case "$SUMMARY" in
      *"keyboard released"*) run_failed "键盘报错：$SUMMARY" 3 "键盘跑到一半被收起或换掉了：跑的时候别动模拟器，再跑。" ;;
      *"not chinese"*) run_failed "键盘报错：$SUMMARY" 3 "键盘不在中文字母页（被切到英文或数字页？），在模拟器里切回中文再跑。" ;;
      *) run_failed "键盘报错：$SUMMARY" 1 "更像真卡住或变慢了，报给用户（交 01 查）。" ;;
    esac
    continue
  fi
  printf '%s\n' "$SUMMARY"
  # 记下这是第几次（合并时出错提示按它编号，跳过的次数不会让编号对不上）。
  python3 -c 'import json, sys; r = json.load(open(sys.argv[1])); r["runIndex"] = int(sys.argv[2]); json.dump(r, open(sys.argv[1], "w"), ensure_ascii=False)' "$FILE" "$i"
  RUN_FILES+=("$FILE")
done

[[ ${#RUN_FILES[@]} -gt 0 ]] || { echo "一次结果都没拿到" >&2; exit 1; }
RESULT="$OUT/$VERSION-$BUILDNO-$STAMP.json"
python3 "$ROOT/scripts/bench/compare.py" --merge "${RUN_FILES[@]}" > "$RESULT"
echo "结果：$RESULT"
if [[ $SAVE_BASELINE -eq 1 ]]; then
  # 有一组出过错（比如九宫格每次都超时）、或有几次键盘报错没出数就不存：存出来的基线会少一组或不准。
  if python3 -c 'import json, sys; r = json.load(open(sys.argv[1])); sys.exit(0 if r.get("failedGroups") or r.get("runErrors") or r.get("fullAccessMixed") else 1)' "$RESULT"; then
    echo "这次有一组出过错、有几次键盘报错没出数、或者完全访问有开有关，没有存成基线。先把出错的原因查清楚再存。" >&2
    exit 1
  fi
  # 只有模拟器环境问题（envRunErrors）：和 compare 一样以 3 退出（三审 6）。
  if python3 -c 'import json, sys; r = json.load(open(sys.argv[1])); sys.exit(0 if r.get("envRunErrors") else 1)' "$RESULT"; then
    echo "这次有几次是模拟器环境问题、没出数，没有存成基线。跑的时候别动模拟器，按上面的提示改好再跑。" >&2
    exit 3
  fi
  # 基线要在开着完全访问时存（以后的版本都开着跑，关着时内存、读写路径不一样）。有开有关的 compare 已经当失败、上面拦下了。
  if python3 -c 'import json, sys; r = json.load(open(sys.argv[1])); sys.exit(0 if r.get("fullAccess") is False else 1)' "$RESULT"; then
    echo "这次没开完全访问，没有存成基线。在模拟器的 设置 › 通用 › 键盘 › 键盘 › 飞地输入法 里打开「允许完全访问」再跑。" >&2
    exit 1
  fi
  cp "$RESULT" "$BASELINE"
  echo "已存为基线：$BASELINE"
  exit 0
fi
python3 "$ROOT/scripts/bench/compare.py" "$BASELINE" "$RESULT"

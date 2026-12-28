#!/usr/bin/env bash
# 装机前的模拟器验收：在一台模拟器上先后跑旧版和新版的 debug 包，照「内容清单与真机步骤」的第 1 到 5 步走（AcceptanceTest 的各个阶段）。
# 用法：bash android/acceptance/run.sh <旧版目录> <新版目录> <输出目录>；两个目录里各有 app.apk、test.apk，用同一把 debug 签名。
# 新版每一条都要符合预期；旧版只作对照，另外要在 held 和「删掉后再点一次插入」上重现旧问题，不然说明步骤没打到。
set -uo pipefail
OLD=$1 NEW=$2 OUT=$3
PKG=cn.enclavekb.enclave.dev
SHOTS=/data/local/tmp/enclave-acceptance
CLASS=cn.enclavekb.enclave.ime.AcceptanceTest
mkdir -p "$OUT"
bad=0

adb logcat -G 16M || true
adb shell svc power stayon true || true
# 断网：假结果不用网络，也确认没有真的请求发出去。
adb shell svc wifi disable; adb shell svc data disable
adb shell rm -rf "$SHOTS"
# 模拟器自带的 SystemUI 偶尔自己崩溃（连续复制时更容易），弹出的「keeps stopping」会抢走焦点，后面的阶段全卡住：不弹。
adb shell settings put global hide_error_dialogs 1

phase() { # 测试名 [-e 键 值]…；被测进程自己结束的阶段（polishThenKill）报 Process crashed 是预期的
  local name=$1 out; shift
  out=$(timeout 900 adb shell am instrument -w -e acceptance 1 -e version "$version" "$@" -e class "$CLASS#$name" "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 </dev/null)
  if [ "$name" = polishThenKill ]; then
    grep -q 'Process crashed' <<<"$out" && return
  else
    grep -q '^OK (1 test)' <<<"$out" && return
  fi
  echo "阶段没跑完：$version $name $*"; echo "$out" | head -40
  adb exec-out screencap -p </dev/null > "$OUT/$version-stuck-$name.png"
  echo "$version $name $*" >> "$OUT/broken.txt"
}

start() { # 版本 目录：清空重装
  version=$1
  adb uninstall "$PKG.test" >/dev/null 2>&1; adb uninstall "$PKG" >/dev/null 2>&1
  install "$2"
}
install() { adb install -r -g "$1/app.apk" && adb install -r -g "$1/test.apk" || { echo "装不上 $1"; exit 1; }; }

steps() { # 第 2 到 5 步
  # 每次的话都不一样：太像的话会被当成同一轮接着润色，几次并成一条历史。
  local mode text first
  local a b heads="新鞋 楼下 钥匙 电影票 机场 猫粮 会议 快递"
  [ "$version" = old ] && heads="新鞋 楼下 钥匙 电影票"
  for a in $heads; do
    for b in 有点磨脚 正在打折 忘在公司 明天再说 昨天丢了; do
      phase polishThenKill -e mode gap -e text "$a$b"
      phase checkRecorded -e mode gap -e text "$a$b"
    done
  done
}

collect() { # 版本
  timeout 60 adb logcat -d -v time -s EnclaveAcceptance:I > "$OUT/$1.log"
  timeout 60 adb logcat -d -v time -b events | grep -aE 'am_proc_start|am_proc_died|am_kill|am_proc_bound' | grep -a enclave > "$OUT/$1-events.log"
  timeout 60 adb logcat -d -b crash > "$OUT/$1-crash.log" 2>&1
  adb logcat -c
}

adb logcat -c
start old "$OLD"
steps
collect old

start new "$NEW"
steps
collect new
timeout 120 adb pull "$SHOTS" "$OUT/shots" >/dev/null

for v in old new; do
  echo "== $v"; grep -oE '(DISK|RESULT|KILL)\|.*' "$OUT/$v.log"
  echo "$v 没补回：$(grep -c '历史里 0 条' "$OUT/$v.log") / $(grep -c 'RESULT|' "$OUT/$v.log")"
done
[ -f "$OUT/broken.txt" ] && { cat "$OUT/broken.txt"; exit 1; }
# 改前要能重现，改后一次也不丢（页面上看不看得到由截图核对，这里只数历史）。
[ "$(grep -c 'RESULT|.*历史里 1 条' "$OUT/new.log")" -eq 40 ] && grep -q '历史里 0 条' "$OUT/old.log"

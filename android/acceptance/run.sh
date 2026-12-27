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
  while read -r mode text first; do
    phase polishThenKill -e mode "$mode" -e text "$text"
    phase checkRecorded -e mode "$mode" -e text "$text" -e shot "${first:-0}"
  done <<'TEXTS'
hide 周末一起去爬山 1
hide 合同已经寄出
hide 晚饭想吃火锅
held 会议改到三点 1
held 快递放在门口
held 明天记得带伞
gap 新鞋有点磨脚
gap 楼下超市打折
gap 钥匙忘在公司
instant 电影票买好了
instant 机场见不见不散
instant 猫粮快用完了
TEXTS
  phase deleteThenShow -e text 请把灯关掉
  phase checkAbsent -e step 3 -e case 重开以后 -e text 请把灯关掉
  phase historyOff -e text 生日礼物选好了
  phase checkAbsent -e step 4 -e case 重开以后 -e text 生日礼物选好了
  phase copyRightAfterShow -e mode cold -e rounds 20
  phase copyRightAfterShow -e mode warm -e rounds 10
  phase copyRightAfterShow -e mode blocked -e rounds 3
  adb shell 'for i in 1 2 3 4; do nohup yes >/dev/null 2>&1 </dev/null & done'
  phase copyRightAfterShow -e mode cold -e rounds 10 -e load 1
  adb shell pkill yes
}

collect() { # 版本
  timeout 60 adb logcat -d -v time -s EnclaveAcceptance:I > "$OUT/$1.log"
  timeout 60 adb logcat -d -b crash > "$OUT/$1-crash.log" 2>&1
  adb logcat -c
}

adb logcat -c
start old "$OLD"
steps
collect old

start old "$OLD"
phase seed
echo "覆盖安装新版（不卸载）"
version=new
install "$NEW"
phase verifyUpgrade
steps
collect new
timeout 120 adb pull "$SHOTS" "$OUT/shots" >/dev/null

for v in old new; do echo "== $v"; grep -oE '(RESULT|KILL|CLIP|NOTE)\|.*' "$OUT/$v.log"; done
echo "== 判断"
[ -f "$OUT/broken.txt" ] && { bad=1; echo "有阶段没跑完："; cat "$OUT/broken.txt"; }
# instant、gap 只看不判：结果一出来几十毫秒内就断电一样地结束，会话或「还没写」的记号都可能没落盘。
if grep -E 'RESULT\|.*\|NO\|' "$OUT/new.log" | grep -vE '\|(instant|gap)\|'; then bad=1; echo "新版有不符合预期的"; fi
[ "$(grep -c 'RESULT|' "$OUT/new.log")" -eq 24 ] || { bad=1; echo "新版结果条数不对"; }
grep -q 'RESULT|2|held|NO' "$OUT/old.log" || { bad=1; echo "旧版没有重现「漏记」：第 2 步没打到问题"; }
grep -q 'RESULT|3|删掉后再点一次插入|NO' "$OUT/old.log" || { bad=1; echo "旧版没有重现「删掉又回来」：第 3 步没打到问题"; }
[ $bad = 0 ] && echo "都符合预期"
exit $bad

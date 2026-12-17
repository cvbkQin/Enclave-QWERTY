#!/usr/bin/env bash
# CI 模拟器整个退出时留证据（07-8 #202：模拟器跑到一半进程没了，adb 掉线，事后 logcat 拿不到）。
#   start：测试期间把 logcat、模拟器进程内存、主机剩余内存实时写到主机上的文件，模拟器没了文件还在。
#   dump ：测试失败时打出来：主机 dmesg（看是被 OOM 杀了还是段错误、在哪个库）、内存曲线、logcat 里测到哪一步。
# 用法（在 android/ 下）：bash ../scripts/ci-emulator-watch.sh start|dump
set -u
OUT=${WATCH_DIR:-..}

case "${1:-}" in
start)
  touch "$OUT/watch-start"
  nohup adb logcat -v threadtime > "$OUT/live-logcat.txt" 2>&1 < /dev/null &
  nohup bash -c '
    while sleep 5; do
      pid=$(pgrep -f qemu-system | head -1)
      rss=0; [ -n "$pid" ] && rss=$(( $(ps -o rss= -p "$pid" 2>/dev/null || echo 0) / 1024 ))
      echo "$(date -u +%T) emulator_pid=${pid:-none} emulator_rss_mb=$rss host_available_mb=$(free -m | awk "/^Mem/ {print \$7}")"
    done' > "$OUT/host-mem.txt" 2>&1 < /dev/null &
  ;;
dump)
  echo "== 主机 dmesg（最后 40 行）"
  sudo dmesg -T 2>/dev/null | tail -40 || true
  echo "== 模拟器崩溃记录（crashpad）"
  find /tmp/android-runner -maxdepth 4 -type f -newer "$OUT/watch-start" -printf '%TT %s %p\n' 2>/dev/null | head -20 || true
  echo "== 模拟器进程内存、主机剩余内存（每 5 秒，最后 30 行）"
  tail -30 "$OUT/host-mem.txt" 2>/dev/null || true
  echo "== logcat：测到哪一步、报错（最后 150 行）"
  grep -E 'EnclaveAiShot|TestRunner|AndroidRuntime|FATAL|Fatal signal|DEBUG +:|OpenGLRenderer|EGL_emulation|gralloc|lowmemorykiller|lmkd' "$OUT/live-logcat.txt" 2>/dev/null | tail -150 || true
  # 键盘发的按键没到输入框（QuickPolishHostTest 删除没删字）：系统丢键、取消键、连接失效的记录，整段测试里找，带上前后测到哪一步。
  echo "== logcat：按键被丢、输入法连接失效（整段，最后 60 行）"
  grep -E 'Dropping event|Cancelling event|inactive InputConnection|EnclaveQuickHost|TestRunner: (started|failed)' "$OUT/live-logcat.txt" 2>/dev/null | tail -60 || true
  echo "== logcat 最后 60 行"
  tail -60 "$OUT/live-logcat.txt" 2>/dev/null || true
  ;;
*)
  echo "用法：$0 start|dump" >&2
  exit 2
  ;;
esac

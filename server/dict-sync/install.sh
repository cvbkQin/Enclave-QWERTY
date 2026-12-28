#!/usr/bin/env bash
# 在服务器上装词库自动更新，用 root 跑：sudo bash install.sh
# 先做一次只核对的检查，通过才装；装完马上更新一次，以后每天早上 4:30 到 5:00 之间跑。可以重复运行。
set -euo pipefail
cd "$(dirname "$0")"
[ "$(id -u)" = 0 ] || { echo "要用 sudo 跑：sudo bash install.sh" >&2; exit 1; }

echo "== 1. 检查能不能从 GitHub 下载（不改网站；网络慢时会自动重试，可能要十几分钟）"
python3 -I dict_sync.py --check

echo "== 2. 安装"
install -d -m 755 /opt/enclave
install -m 644 dict_sync.py /opt/enclave/dict_sync.py
install -m 644 enclave-dict-sync.service enclave-dict-sync.timer /etc/systemd/system/
systemctl daemon-reload

echo "== 3. 更新一次"
if ! systemctl start enclave-dict-sync.service; then
  journalctl -u enclave-dict-sync -n 20 --no-pager -o cat >&2
  echo "这次更新没成功，每天自动更新没有打开。" >&2
  exit 1
fi
journalctl -u enclave-dict-sync -n 5 --no-pager -o cat
systemctl enable --now enclave-dict-sync.timer
echo "装好了，以后每天自动更新。"

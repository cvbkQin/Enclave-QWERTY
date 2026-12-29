#!/bin/bash
# T106：在 Mac 上一条命令拉 Wikidata 的景点、机场、地标、餐厅、人物中英文名和 OpenStreetMap 的海外餐厅名，标好拼音，写到仓库外面的目录。
#   bash scripts/update-wikidata-dicts.sh [输出目录，默认 ~/Enclave-QWERTY/wikidata]
#   bash scripts/update-wikidata-dicts.sh --brands [输出目录]   只拉公司品牌、产品应用、游戏名（用户 12-16，fetch-wikidata-brands.py）
# 要能上外网（wikidata.org、github.com）；云端会话连不上 wikidata.org，所以在 Mac 上跑。
# 跑完把输出目录里的 lvyou.tsv、renwu.tsv、review-*.tsv、excluded.tsv 交给 01 生成词库（build-ext-dicts.py --wikidata），
# 待审文件交 05。这些文件都不进仓库（仓库是公开的，待审文件里是要人工看的敏感人名）。
# 中途断了再跑一次就行：下好的原始数据不重下。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BRANDS_ONLY=0
if [ "${1:-}" = "--brands" ]; then BRANDS_ONLY=1; shift; fi
OUT="${1:-$HOME/Enclave-QWERTY/wikidata}"
# raw-v2：11-27 起分批下载、带英文名，和第一次的 raw/ 格式不同。
RAW="$OUT/raw-v2"
# 和 scripts/fetch-rime.sh 用同一版万象（拼音按它标）。
WANXIANG_COMMIT="$(sed -n 's/^WANXIANG_COMMIT="\(.*\)"$/\1/p' "$ROOT/scripts/fetch-rime.sh")"
WANXIANG="$OUT/wanxiang-$WANXIANG_COMMIT"
case "$OUT" in "$ROOT"/*) echo "输出目录不要放在仓库里：$OUT" >&2; exit 1;; esac
mkdir -p "$RAW"
if [ ! -d "$WANXIANG/dicts" ]; then
  echo "下载万象拼音词库（标拼音用）…"
  rm -rf "$WANXIANG.tmp"
  git init -q "$WANXIANG.tmp"
  git -C "$WANXIANG.tmp" fetch -q --depth 1 https://github.com/amzxyz/rime_wanxiang.git "$WANXIANG_COMMIT"
  git -C "$WANXIANG.tmp" -c advice.detachedHead=false checkout -q FETCH_HEAD
  mv "$WANXIANG.tmp" "$WANXIANG"
fi
brands() {
  # 公司和品牌、产品和应用、游戏名（用户 12-16）：先核对类型编号，再下载、整理。原始数据放 raw-brands/。
  echo "公司品牌、产品应用、游戏名：核对类型编号…"
  python3 "$ROOT/scripts/fetch-wikidata-brands.py" check
  echo "从 Wikidata 下载公司品牌、产品应用、游戏名…"
  python3 "$ROOT/scripts/fetch-wikidata-brands.py" fetch "$OUT/raw-brands"
  python3 "$ROOT/scripts/fetch-wikidata-brands.py" parse "$OUT/raw-brands" "$WANXIANG/dicts" "$OUT"
}
if [ "$BRANDS_ONLY" = 1 ]; then
  brands
  ls -lh "$OUT"/pinpai.tsv "$OUT"/chanpin.tsv "$OUT"/youxi.tsv
  exit 0
fi
echo "从 Wikidata 下载（几分钟到半小时）…"
python3 "$ROOT/scripts/fetch-wikidata-names.py" fetch "$RAW"
echo "整理、标拼音…"
python3 "$ROOT/scripts/fetch-wikidata-names.py" parse "$RAW" "$WANXIANG/dicts" "$OUT"
echo "从 OpenStreetMap 下载海外餐厅（ODbL，单独成一个词库）…"
# OSM 的服务器忙时可能失败，不影响上面 Wikidata 的结果；再跑一次这个脚本会接着下。
if python3 "$ROOT/scripts/fetch-osm-names.py" fetch "$RAW"; then
  python3 "$ROOT/scripts/fetch-osm-names.py" parse "$RAW" "$WANXIANG/dicts" "$OUT"
else
  echo "OpenStreetMap 这次没下完，过一会儿再跑一次这个脚本。"
fi
brands
echo
echo "好了，结果在 $OUT："
ls -lh "$OUT"/*.tsv

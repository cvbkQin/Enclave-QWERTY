#!/usr/bin/env bash
# 准备安卓版 :logic（07-5）打进 APK 的数据，放到 android/app/src/main/assets/logic/：
#   keylm/qw.eklm、t9.eklm   纠错用的按键串表，scripts/correction/build_keylm.py 从整理好的词库生成（和 iOS 的 Vendor/KeyLM 同一个算法）
#   english/*.tsv            英文补全和联想（Keyboard/English/，和 iOS 同一份）
#   emoji/zh_emoji.tsv       emoji 候选（Keyboard/Emoji/）
#   traditional/*            繁体输出（Shared/Traditional/，OpenCC s2t，带许可）
# 词库从 scripts/fetch-rime-android.sh 的输出读（默认 android/app/src/main/assets/rime/cn_dicts），所以要先跑那个。
# 用法：bash scripts/fetch-logic-android.sh [词库 cn_dicts 目录] [输出目录]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DICTS="${1:-$ROOT/android/app/src/main/assets/rime/cn_dicts}"
OUT="${2:-$ROOT/android/app/src/main/assets/logic}"

if [[ ! -d "$DICTS" ]]; then
  echo "没有 $DICTS：先运行 scripts/fetch-rime-android.sh" >&2
  exit 1
fi

mkdir -p "$OUT/keylm" "$OUT/english" "$OUT/emoji" "$OUT/traditional"

# KeyLM：词库或生成脚本变了才重新生成。
want="$(cat "$DICTS"/../data_version.txt 2>/dev/null || true) $(cd "$ROOT" && sha256sum scripts/correction/build_keylm.py | cut -d' ' -f1)"
if [[ -f "$OUT/keylm/.stamp" && "$(cat "$OUT/keylm/.stamp")" == "$want" && -f "$OUT/keylm/qw.eklm" && -f "$OUT/keylm/t9.eklm" ]]; then
  echo "纠错表已是最新"
else
  echo "生成纠错表…"
  python3 -I "$ROOT/scripts/correction/build_keylm.py" "$DICTS" "$OUT/keylm"
  echo "$want" > "$OUT/keylm/.stamp"
fi

cp "$ROOT"/Keyboard/English/*.tsv "$OUT/english/"
cp "$ROOT/Keyboard/Emoji/zh_emoji.tsv" "$OUT/emoji/"
cp "$ROOT"/Shared/Traditional/s2t-chars.tsv "$ROOT"/Shared/Traditional/s2t-phrases.tsv "$ROOT"/Shared/Traditional/LICENSE-OpenCC.txt "$OUT/traditional/"
echo "完成：$(du -sh "$OUT" | cut -f1)"

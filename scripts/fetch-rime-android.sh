#!/usr/bin/env bash
# 准备安卓版打进 APK 的拼音数据：Configs/Rime/ 的方案 + 万象词库（scripts/build-dict.py 整理），
# 放到 android/app/src/main/assets/rime/，带 data_version.txt（App 用它判断要不要重新部署）。
# 万象的提交跟 iOS（scripts/fetch-rime.sh）是同一个，从那里读，只改一处。
# 用法：bash scripts/fetch-rime-android.sh [输出目录]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$ROOT/android/app/src/main/assets/rime}"
CONFIG="$ROOT/Configs/Rime"

WANXIANG_COMMIT="$(sed -n 's/^WANXIANG_COMMIT="\([0-9a-f]*\)"$/\1/p' "$ROOT/scripts/fetch-rime.sh")"
if [[ -z "$WANXIANG_COMMIT" ]]; then
  echo "scripts/fetch-rime.sh 里读不到 WANXIANG_COMMIT" >&2
  exit 1
fi

# 方案文件或整理脚本改了也要重新生成（和 iOS 的算法一样，只是多算上本脚本）。
inputs_hash() {
  (cd "$ROOT" && find scripts/fetch-rime-android.sh scripts/build-dict.py Configs/Rime -type f | LC_ALL=C sort | xargs sha256sum) \
    | sha256sum | cut -d' ' -f1
}
VERSION="$WANXIANG_COMMIT-$(inputs_hash | cut -c1-8)"
if [[ -f "$OUT/data_version.txt" && "$(cat "$OUT/data_version.txt")" == "$VERSION" ]]; then
  echo "$OUT 已是最新（$VERSION）"
  exit 0
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "下载万象词库 $WANXIANG_COMMIT…"
git init -q "$TMP/wanxiang"
git -C "$TMP/wanxiang" fetch -q --depth 1 https://github.com/amzxyz/rime_wanxiang.git "$WANXIANG_COMMIT"
git -C "$TMP/wanxiang" -c advice.detachedHead=false checkout -q FETCH_HEAD

rm -rf "$OUT"
mkdir -p "$OUT"
cp -R "$CONFIG"/. "$OUT/"
echo "整理词库…"
python3 -I "$ROOT/scripts/build-dict.py" "$TMP/wanxiang" "$OUT"
cp "$TMP/wanxiang/LICENSE" "$OUT/LICENSE-wanxiang"

# 安卓的 assets 不能列目录树以外的东西，拷到私有目录时按这份清单拷。
(cd "$OUT" && find . -type f ! -name files.txt | sed 's|^\./||' | LC_ALL=C sort > files.txt)
echo "$VERSION" > "$OUT/data_version.txt"
echo "完成：$(du -sh "$OUT" | cut -f1)，$(wc -l < "$OUT/files.txt") 个文件，版本 $VERSION"

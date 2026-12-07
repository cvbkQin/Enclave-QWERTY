#!/usr/bin/env bash
# 下载 sherpa-onnx 的安卓预编译库（libsherpa-onnx-jni.so + libonnxruntime.so），放进 :voice 的 jniLibs。
# 安卓本地语音识别（07-3）用。编 APK 前运行一次：bash scripts/fetch-sherpa-onnx-android.sh
# Kotlin API 的源码已经放在 android/voice/src/main/kotlin/com/k2fsa/sherpa/onnx/，版本要和这里一致。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/android/voice/src/main/jniLibs"

# sherpa-onnx（Apache-2.0）https://github.com/k2-fsa/sherpa-onnx
VERSION="v2.0.3"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/$VERSION/sherpa-onnx-$VERSION-android.tar.bz2"
SHA256="${SHERPA_ONNX_ANDROID_SHA256:-PIN_ME}"
# 只要真机（arm64-v8a）和模拟器（x86_64）；32 位的 armeabi-v7a、x86 不打包。
ABIS=(arm64-v8a x86_64)
LIBS=(libsherpa-onnx-jni.so libonnxruntime.so)

STAMP="$OUT/.stamp"
if [[ -f "$STAMP" && "$(cat "$STAMP")" == "$VERSION $SHA256" ]]; then
  echo "sherpa-onnx $VERSION 已就绪"
  exit 0
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
echo "下载 $URL"
curl -fL --retry 4 --retry-delay 5 -o "$TMP/libs.tar.bz2" "$URL"
got="$(sha256sum "$TMP/libs.tar.bz2" | cut -d' ' -f1)"
if [[ "$SHA256" == "PIN_ME" ]]; then
  echo "::warning::sha256 还没固定，实际是 $got"
elif [[ "$got" != "$SHA256" ]]; then
  echo "sha256 不对：期望 $SHA256，实际 $got" >&2
  exit 1
fi

mkdir -p "$TMP/x"
tar xjf "$TMP/libs.tar.bz2" -C "$TMP/x"
rm -rf "$OUT"
for abi in "${ABIS[@]}"; do
  mkdir -p "$OUT/$abi"
  for lib in "${LIBS[@]}"; do
    src="$(find "$TMP/x" -path "*/$abi/$lib" | head -1)"
    [[ -n "$src" ]] || { echo "压缩包里没有 $abi/$lib" >&2; find "$TMP/x" -name '*.so' >&2; exit 1; }
    cp "$src" "$OUT/$abi/$lib"
  done
done
echo "$VERSION $SHA256" > "$STAMP"
du -k "$OUT"/*/*.so

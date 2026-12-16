#!/usr/bin/env bash
# 从源码编 sherpa-onnx 的安卓 JNI 库（只要语音识别），放进 :voice 的 jniLibs。安卓本地语音识别（07-3）用。
#
# 为什么不用官方预编译包：官方包默认带语音合成（TTS），会把 espeak-ng（GPL-3.0）和 piper-phonemize 编进
# libsherpa-onnx-jni.so，我们闭源分发不能带 GPL 代码。这里关掉 TTS 和说话人分离，编完检查 .so 里不能出现
# espeak / piper，出现就失败。
#
# 用法：ANDROID_NDK=/path/to/ndk bash scripts/build-sherpa-onnx-android.sh
# 输出：android/voice/src/main/jniLibs/{arm64-v8a,x86_64}/{libsherpa-onnx-jni.so,libonnxruntime.so}
#       和 android/voice/sherpa-onnx-build-info.txt（版本、编进去的第三方库；不进仓库）
# 编好的结果按「本脚本的哈希」缓存在 $SHERPA_ONNX_CACHE（默认 ~/.cache/enclave-sherpa-onnx），CI 用 actions/cache 存它。
# Kotlin API 的源码在 android/voice/src/main/kotlin/com/k2fsa/sherpa/onnx/，版本要和这里一致。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/android/voice/src/main/jniLibs"
INFO_OUT="$ROOT/android/voice/sherpa-onnx-build-info.txt"
ABIS=(arm64-v8a x86_64)

# sherpa-onnx（Apache-2.0）源码：用 PyPI 上的源码包，和 GitHub tag v2.0.3 内容一样，国内也下得到。
SHERPA_VERSION="2.0.3"
SHERPA_URL="https://files.pythonhosted.org/packages/9c/9c/6485733d9509f9a06893f97dd0af941686c633819da4d6cd82751363982d/sherpa_onnx-2.0.3.tar.gz"
SHERPA_SHA256="e94bdc0fdb901fa22b8ae277fd8ce2caecb8ce1164c2acd6e4465e9bdc484fb1"

# ONNX Runtime（MIT）。两种来源，ORT_SOURCE 选：
#   microsoft：微软在 Maven Central 发布的官方安卓包（AAR 里带头文件和各 ABI 的 libonnxruntime.so）
#   k2fsa：sherpa-onnx 作者从 ONNX Runtime 源码编的安卓包（官方 sherpa-onnx 预编译包用的就是它）
# 默认用微软官方包：来源清楚，许可声明（ThirdPartyNotices）和 android/voice/licenses/ 里那份同版本。
# k2fsa 的包每个 ABI 小约 6 MB，模拟器上识别速度看不出差别（12-07 各跑一次）；要换得先让 05 确认许可声明。
ORT_SOURCE="${ORT_SOURCE:-microsoft}"
if [[ "$ORT_SOURCE" == microsoft ]]; then
  ORT_VERSION="1.28.0"
  ORT_PATH="com/microsoft/onnxruntime/onnxruntime-android/$ORT_VERSION/onnxruntime-android-$ORT_VERSION.aar"
  # 第二个是 Google 的 Maven Central 镜像，Maven Central 限流时用。
  ORT_URLS=("https://repo1.maven.org/maven2/$ORT_PATH" "https://maven-central.storage-download.googleapis.com/maven2/$ORT_PATH")
  ORT_SHA256="f351a0638696f54b35184290dbc001d66daae17281ad0b548d2c70347d53b8a9"
else
  ORT_VERSION="1.28.2"
  ORT_URLS=("https://github.com/csukuangfj/onnxruntime-libs/releases/download/v$ORT_VERSION/onnxruntime-android-$ORT_VERSION.zip")
  ORT_SHA256="01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d"
fi

KEY="$(sha256sum "$0" | cut -c1-12)-$ORT_SOURCE"
CACHE="${SHERPA_ONNX_CACHE:-$HOME/.cache/enclave-sherpa-onnx}/$KEY"

# .so 里出现这些字样就说明编进了 TTS 相关的 GPL 代码。前面不能紧跟字母：
# OfflineSpeakerDiarization 这类名字里也含 "eSpeak"，不算。
FORBIDDEN='(^|[^a-z])(espeak|piper)'
check_clean() {
  local bad=0 so n
  for so in "$@"; do
    n="$(strings "$so" | grep -Eci "$FORBIDDEN" || true)"
    echo "检查 $(basename "$(dirname "$so")")/$(basename "$so")：espeak/piper 出现 $n 次"
    if [[ "$n" != 0 ]]; then
      strings "$so" | grep -Ei "$FORBIDDEN" | head -5 >&2
      bad=1
    fi
  done
  return $bad
}

install_out() {
  rm -rf "$OUT"
  mkdir -p "$OUT"
  cp -R "$CACHE/jniLibs/." "$OUT/"
  cp "$CACHE/BUILD-INFO.txt" "$INFO_OUT"
  check_clean "$OUT"/*/*.so
  du -k "$OUT"/*/*.so
}

if [[ -f "$CACHE/BUILD-INFO.txt" ]]; then
  echo "用缓存：$CACHE"
  install_out
  exit 0
fi

# GitHub 的 ubuntu 镜像自带 NDK，环境变量是 ANDROID_NDK_LATEST_HOME / ANDROID_NDK_HOME。
ANDROID_NDK="${ANDROID_NDK:-${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}}"
[[ -d "$ANDROID_NDK" ]] || { echo "要设置 ANDROID_NDK（NDK 目录）" >&2; exit 1; }
command -v cmake >/dev/null && command -v ninja >/dev/null || { echo "要装 cmake 和 ninja" >&2; exit 1; }

# 下载并核对 sha256。依次试给的每个地址；都没下成就等一会再来一轮，最多 4 轮。
# Maven Central 在 CI 上偶尔回 429 限流，连着几次 5 秒重试都挂（12-09 #251），所以轮与轮之间等 1、2、3 分钟。
# 备用地址只是同一个文件的镜像，下完照样核对 sha256，内容不对直接停。
fetch() { # sha256 dest url...
  local sha="$1" dest="$2"; shift 2
  local round url got
  for round in 1 2 3 4; do
    for url in "$@"; do
      if curl -fL --retry 2 --retry-delay 10 -o "$dest" "$url"; then
        got="$(sha256sum "$dest" | cut -d' ' -f1)"
        [[ "$got" == "$sha" ]] && return 0
        echo "$url 的 sha256 不对：期望 $sha，实际 $got" >&2; exit 1
      fi
      echo "下载 $url 没成功" >&2
    done
    if (( round < 4 )); then
      echo "第 $round 轮都没下成，$((round * 60)) 秒后再试" >&2
      sleep $((round * 60))
    fi
  done
  echo "下载失败：$*" >&2; exit 1
}

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
fetch "$SHERPA_SHA256" "$WORK/sherpa.tar.gz" "$SHERPA_URL"
fetch "$ORT_SHA256" "$WORK/ort.aar" "${ORT_URLS[@]}"
mkdir -p "$WORK/src" "$WORK/ort"
tar xzf "$WORK/sherpa.tar.gz" -C "$WORK/src" --strip-components=1
(cd "$WORK/ort" && unzip -q "$WORK/ort.aar")
# k2fsa 的 zip 外面多一层目录，统一成 headers/ 和 jni/
if [[ ! -d "$WORK/ort/jni" ]]; then
  inner="$(dirname "$(find "$WORK/ort" -type d -name jni | head -1)")"
  mv "$inner/headers" "$inner/jni" "$WORK/ort/"
fi
ls "$WORK/ort/jni" "$WORK/ort/headers" | head

STAGE="$WORK/out"
INFO="$WORK/BUILD-INFO.txt"
{
  echo "sherpa-onnx $SHERPA_VERSION（$SHERPA_URL，sha256 $SHERPA_SHA256）"
  echo "ONNX Runtime $ORT_VERSION，来源 $ORT_SOURCE（${ORT_URLS[0]}，sha256 $ORT_SHA256）"
  echo "选项：TTS=OFF，说话人分离=OFF，websocket=OFF，C API=OFF，只编 JNI"
  echo "NDK：$ANDROID_NDK"
} > "$INFO"

for abi in "${ABIS[@]}"; do
  b="$WORK/build-$abi"
  SHERPA_ONNXRUNTIME_LIB_DIR="$WORK/ort/jni/$abi" \
  SHERPA_ONNXRUNTIME_INCLUDE_DIR="$WORK/ort/headers" \
  cmake -S "$WORK/src" -B "$b" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" \
    -DANDROID_PLATFORM=android-26 \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=ON \
    -DSHERPA_ONNX_ENABLE_TTS=OFF \
    -DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF \
    -DSHERPA_ONNX_ENABLE_BINARY=OFF \
    -DSHERPA_ONNX_ENABLE_C_API=OFF \
    -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF \
    -DSHERPA_ONNX_ENABLE_PYTHON=OFF \
    -DSHERPA_ONNX_ENABLE_TESTS=OFF \
    -DSHERPA_ONNX_ENABLE_CHECK=OFF \
    -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF \
    -DSHERPA_ONNX_ENABLE_JNI=ON \
    -DSHERPA_ONNX_ENABLE_RKNN=OFF \
    -DSHERPA_ONNX_ENABLE_QNN=OFF \
    -DSHERPA_ONNX_LINK_LIBSTDCPP_STATICALLY=OFF \
    -DCMAKE_INSTALL_PREFIX="$b/install"
  SHERPA_ONNXRUNTIME_LIB_DIR="$WORK/ort/jni/$abi" SHERPA_ONNXRUNTIME_INCLUDE_DIR="$WORK/ort/headers" \
    cmake --build "$b" --target sherpa-onnx-jni -j "$(nproc)"
  mkdir -p "$STAGE/$abi"
  so="$(find "$b" -name libsherpa-onnx-jni.so -not -path '*/install/*' | head -1)"
  "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded -o "$STAGE/$abi/libsherpa-onnx-jni.so" "$so"
  cp "$WORK/ort/jni/$abi/libonnxruntime.so" "$STAGE/$abi/"
  {
    echo
    echo "== $abi：libsherpa-onnx-jni.so 链接的静态库和动态库"
    # ninja 的链接命令里列着所有输入库；只留库名。
    (cd "$b" && ninja -t commands sherpa-onnx-jni | tail -1) | tr ' ' '\n' | grep -E '\.(a|so)$|^-l' | sed 's|.*/||' | sort -u
    echo "== $abi：NEEDED"
    "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin/llvm-readelf -d "$STAGE/$abi/libsherpa-onnx-jni.so" | grep NEEDED | sed 's/.*\[\(.*\)\]/\1/'
  } >> "$INFO"
done
{
  echo
  echo "== 第三方源码（cmake 下载的，版本见 sherpa-onnx 的 cmake/*.cmake）"
  ls "$WORK/build-arm64-v8a/_deps" | grep -- '-src$' | sort
} >> "$INFO"

check_clean "$STAGE"/*/*.so
mkdir -p "$CACHE"
rm -rf "$CACHE/jniLibs"
cp -R "$STAGE" "$CACHE/jniLibs"
cp "$INFO" "$CACHE/BUILD-INFO.txt"
cat "$INFO"
install_out

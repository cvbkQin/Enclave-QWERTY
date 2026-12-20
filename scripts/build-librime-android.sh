#!/usr/bin/env bash
# 用 NDK 编安卓版拼音引擎：librime 1.16.1 + librime-lua、octagram、predict 插件，以及它要的依赖
# （Boost 只要头文件、leveldb、marisa-trie、yaml-cpp、opencc），全部编成静态库，
# 放到 android/engine/prebuilt/<ABI>/{lib,include}，由 :engine 的 CMake 链进 libenclave_rime.so。
# 插件版本跟 iOS（scripts/build-librime.sh）一样；librime-lua 在 iOS 上跟的是 master，这里钉住提交。
#
# 用法：bash scripts/build-librime-android.sh [ABI ...]
#       NDK 用 $ANDROID_HOME/ndk/<android/gradle.properties 里的 enclave.ndkVersion>，没有时用 ANDROID_NDK_HOME。
#       默认 ABI：arm64-v8a x86_64。冷编一次 10–30 分钟（看机器），CI 里按本脚本的哈希缓存产物。
#       --host：不用 NDK，给本机编一份（只用来在 Linux 上快速验证脚本和引擎，产物放 prebuilt/host）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${WORK:-$ROOT/build/librime-android}"
OUT="$ROOT/android/engine/prebuilt"
API_LEVEL=26
JOBS="${JOBS:-$(nproc 2>/dev/null || sysctl -n hw.ncpu)}"

LIBRIME_REF="1.16.1"
OCTAGRAM_REF="57d18b9f58e5284bd891d559f6bdd16cf60341e9"
PREDICT_REF="920bd41ebf6f9bf6855d14fbe80212e54e749791"
LUA_PLUGIN_REF="40a921789af817afbd8691a2f2a08b63812f1cc0"   # librime-lua master，2026-12-07
LUA_SOURCE_REF="9e5bb71db1544913f8005dadc3df8439c00d08b7"   # librime-lua 的 thirdparty 分支：Lua 5.4.9 源码
BOOST_VERSION="1.89.0"
BOOST_SHA256="875cc413afa6b86922b6df3b2ad23dec4511c8a741753e57c1129e7fa753d700"

HOST=0
ABIS=()
for arg in "$@"; do
  case "$arg" in
    --host) HOST=1 ;;
    *) ABIS+=("$arg") ;;
  esac
done
if [[ $HOST == 1 ]]; then
  ABIS=(host)
elif [[ ${#ABIS[@]} == 0 ]]; then
  ABIS=(arm64-v8a x86_64)
fi

if [[ $HOST == 0 ]]; then
  # 静态库要和 :engine 链接时用同一个 NDK（libc++ 对得上），版本写在 android/gradle.properties。
  NDK_VERSION="$(sed -n 's/^enclave\.ndkVersion=//p' "$ROOT/android/gradle.properties")"
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  # 先用 SDK 里装好的指定版本；GitHub 的机器上 ANDROID_NDK_HOME 指向别的默认版本，排在后面。
  NDK="$SDK/ndk/$NDK_VERSION"
  [[ -f "$NDK/build/cmake/android.toolchain.cmake" ]] || NDK="${ANDROID_NDK_HOME:-$NDK}"
  if [[ ! -f "$NDK/build/cmake/android.toolchain.cmake" ]]; then
    echo "找不到 NDK $NDK_VERSION：用 sdkmanager \"ndk;$NDK_VERSION\" 装上，或设 ANDROID_NDK_HOME" >&2
    exit 1
  fi
  if ! grep -q "Pkg.Revision = $NDK_VERSION" "$NDK/source.properties"; then
    echo "警告：$NDK 不是 android/gradle.properties 里的 NDK $NDK_VERSION" >&2
  fi
fi

SRC="$WORK/src"
LIBRIME="$SRC/librime"

git_checkout() {
  local dir="$1" url="$2" ref="$3"
  if [[ -d "$dir/.git" && "$(git -C "$dir" rev-parse HEAD 2>/dev/null)" == "$(git -C "$dir" rev-parse "$ref^{commit}" 2>/dev/null || echo x)" ]]; then
    return
  fi
  rm -rf "$dir"
  git init -q "$dir"
  git -C "$dir" fetch -q --depth 1 "$url" "$ref"
  git -C "$dir" -c advice.detachedHead=false checkout -q FETCH_HEAD
}

fetch_sources() {
  mkdir -p "$SRC"
  if [[ ! -f "$LIBRIME/.enclave-ready" ]]; then
    rm -rf "$LIBRIME"
    git_checkout "$LIBRIME" https://github.com/rime/librime.git "refs/tags/$LIBRIME_REF"
    # 只要这四个依赖；glog（ENABLE_LOGGING=OFF 不用）和 googletest 不拉。
    git -C "$LIBRIME" submodule update -q --init --depth 1 deps/leveldb deps/marisa-trie deps/yaml-cpp deps/opencc

    local plugins="$LIBRIME/plugins"
    git_checkout "$plugins/lua" https://github.com/hchunhui/librime-lua.git "$LUA_PLUGIN_REF"
    git_checkout "$plugins/lua/thirdparty" https://github.com/hchunhui/librime-lua.git "$LUA_SOURCE_REF"
    git_checkout "$plugins/octagram" https://github.com/lotem/librime-octagram.git "$OCTAGRAM_REF"
    git_checkout "$plugins/predict" https://github.com/rime/librime-predict.git "$PREDICT_REF"

    # 静态链接时插件模块的构造函数没人引用会被链接器丢掉：在 rime_declare_module_dependencies() 里显式引用。
    local api="$LIBRIME/src/rime_api.cc"
    awk '
      /^  rime_require_module_levers\(\);[[:space:]]*$/ {
        print
        print "  // Enclave: force-link lua, octagram, predict"
        print "  extern void rime_require_module_lua();"
        print "  rime_require_module_lua();"
        print "  extern void rime_require_module_octagram();"
        print "  rime_require_module_octagram();"
        print "  extern void rime_require_module_predict();"
        print "  rime_require_module_predict();"
        next
      }
      { print }
    ' "$api" > "$api.tmp" && mv "$api.tmp" "$api"
    grep -q "rime_require_module_lua();" "$api"
    touch "$LIBRIME/.enclave-ready"
  fi

  # 1.16.1 的 Memory 不检查无痕选项。仅对安卓使用的源码加保护，普通会话不变。
  # 放在下载缓存之外，已有的源码也会检查。升级引擎若入口变化，构建应停下重新审查。
  python3 - "$LIBRIME/src/rime/gear/memory.cc" <<'PYTHON'
from pathlib import Path
import sys

path = Path(sys.argv[1])
source = path.read_text()
guard = '  if (ctx && ctx->get_option("incognito")) return;'
for handler in ("OnCommit(Context* ctx)", "OnDeleteEntry(Context* ctx)",
                "OnUnhandledKey(Context* ctx, const KeyEvent& key)"):
    signature = "void Memory::" + handler + " {"
    if source.count(signature) != 1:
        raise SystemExit("检查 librime 无痕学习入口 " + handler)
    guarded = signature + "\n" + guard
    if guarded not in source:
        source = source.replace(signature, guarded)
path.write_text(source)
PYTHON

  # Boost：librime 在安卓上只用头文件（regex 也是纯头文件），解出 boost/ 目录就够了。
  if [[ ! -f "$SRC/boost/include/boost/version.hpp" ]]; then
    local tarball="$WORK/boost-$BOOST_VERSION.tar.xz"
    if [[ ! -f "$tarball" ]] || ! echo "$BOOST_SHA256  $tarball" | sha256sum -c - >/dev/null 2>&1; then
      curl -fsSL --retry 3 -o "$tarball" \
        "https://github.com/boostorg/boost/releases/download/boost-$BOOST_VERSION/boost-$BOOST_VERSION-b2-nodocs.tar.xz"
      echo "$BOOST_SHA256  $tarball" | sha256sum -c -
    fi
    rm -rf "$SRC/boost"
    mkdir -p "$SRC/boost/include"
    tar -xJf "$tarball" -C "$SRC/boost/include" --strip-components=1 "boost-$BOOST_VERSION/boost"
  fi

  # 新版 marisa（librime 自带的子模块）的头文件要 C++17，opencc 写死了 -std=c++14。
  sed -i 's/-std=c++14/-std=c++17/' "$LIBRIME/deps/opencc/CMakeLists.txt"

  # opencc 会无条件加 data（要在本机跑 opencc_dict 生成词典）、doc、test 和 src/tools，引擎只要 src 里的库。
  cat > "$WORK/opencc-overlay.cmake" <<'EOF'
function(add_subdirectory dir)
  if(dir MATCHES "^(data|doc|test|tools|benchmark)$")
    message(STATUS "Enclave: skip opencc/${dir}")
    return()
  endif()
  _add_subdirectory("${dir}" ${ARGN})
endfunction()
EOF
}

cmake_build() {
  local abi="$1" name="$2" src="$3"; shift 3
  local build="$WORK/build/$abi/$name"
  local prefix="$WORK/install/$abi"
  local args=(
    -S "$src" -B "$build" -G Ninja
    -DCMAKE_BUILD_TYPE=Release
    -DCMAKE_INSTALL_PREFIX="$prefix"
    -DCMAKE_PREFIX_PATH="$prefix"
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5
    -DBUILD_SHARED_LIBS=OFF
    # 符号默认隐藏，最后只有 JNI 入口导出，.so 小一些。
    -DCMAKE_C_VISIBILITY_PRESET=hidden
    -DCMAKE_CXX_VISIBILITY_PRESET=hidden
    -DCMAKE_VISIBILITY_INLINES_HIDDEN=ON
  )
  if [[ "$abi" != host ]]; then
    args+=(
      -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake"
      -DANDROID_ABI="$abi"
      -DANDROID_PLATFORM="android-$API_LEVEL"
      -DANDROID_STL=c++_static
      # NDK 工具链只在 sysroot 里找库和头文件，把装好的依赖目录也加进去。
      -DCMAKE_FIND_ROOT_PATH="$prefix"
    )
  fi
  rm -rf "$build"
  cmake "${args[@]}" "$@"
  cmake --build "$build" --target install --parallel "$JOBS"
}

build_abi() {
  local abi="$1"
  local prefix="$WORK/install/$abi"
  rm -rf "$prefix"
  echo "=== $abi ==="

  cmake_build "$abi" leveldb "$LIBRIME/deps/leveldb" \
    -DLEVELDB_BUILD_TESTS=OFF -DLEVELDB_BUILD_BENCHMARKS=OFF -DLEVELDB_INSTALL=ON \
    -DHAVE_CRC32C=OFF -DHAVE_SNAPPY=OFF -DHAVE_TCMALLOC=OFF
  cmake_build "$abi" marisa-trie "$LIBRIME/deps/marisa-trie" \
    -DBUILD_TESTING=OFF -DENABLE_TOOLS=OFF -DENABLE_NATIVE_CODE=OFF
  cmake_build "$abi" yaml-cpp "$LIBRIME/deps/yaml-cpp" \
    -DYAML_CPP_BUILD_CONTRIB=OFF -DYAML_CPP_BUILD_TESTS=OFF -DYAML_CPP_BUILD_TOOLS=OFF -DYAML_CPP_INSTALL=ON
  # opencc 用上面编好的 marisa（不用它自带的旧版，免得两份 marisa 符号打架）。
  cmake_build "$abi" opencc "$LIBRIME/deps/opencc" \
    -DCMAKE_PROJECT_opencc_INCLUDE="$WORK/opencc-overlay.cmake" \
    -DBUILD_DOCUMENTATION=OFF -DENABLE_GTEST=OFF -DENABLE_BENCHMARK=OFF -DBUILD_PYTHON=OFF \
    -DUSE_SYSTEM_MARISA=ON -DCMAKE_CXX_FLAGS="-I$prefix/include"

  local boost_args=(
    -DBoost_NO_BOOST_CMAKE=ON
    -DBoost_INCLUDE_DIR="$SRC/boost/include"
  )
  local librime_src="$LIBRIME"
  if [[ "$abi" == host ]]; then
    # 本机是 Linux，librime 会去找 Boost.Regex 的库；验证用的本机构建跟安卓一样只用头文件。
    sed -i.orig 's/^if(LINUX)$/if(LINUX AND NOT ENCLAVE_HOST_TEST)/' "$LIBRIME/CMakeLists.txt"
    boost_args+=(-DENCLAVE_HOST_TEST=ON)
  fi
  cmake_build "$abi" librime "$librime_src" \
    -DBUILD_STATIC=ON -DBUILD_TEST=OFF -DBUILD_SAMPLE=OFF -DBUILD_DATA=OFF -DBUILD_SEPARATE_LIBS=OFF \
    -DBUILD_MERGED_PLUGINS=ON -DENABLE_EXTERNAL_PLUGINS=OFF -DINSTALL_PRIVATE_HEADERS=OFF \
    -DENABLE_LOGGING=OFF -DENABLE_THREADING=ON -DENABLE_TIMESTAMP=OFF \
    -DBUILD_TOOLS=OFF \
    "${boost_args[@]}"
  if [[ -f "$LIBRIME/CMakeLists.txt.orig" ]]; then
    mv "$LIBRIME/CMakeLists.txt.orig" "$LIBRIME/CMakeLists.txt"
  fi

  # 交出去的：静态库和 librime 的公开头文件。
  local dest="$OUT/$abi"
  rm -rf "$dest"
  mkdir -p "$dest/lib" "$dest/include"
  local lib
  for lib in rime leveldb marisa yaml-cpp opencc; do
    local file
    file="$(find "$prefix" -name "lib$lib.a" -o -name "lib$lib-static.a" | head -1)"
    if [[ -z "$file" ]]; then
      echo "缺少 lib$lib.a" >&2
      exit 1
    fi
    cp "$file" "$dest/lib/lib$lib.a"
  done
  cp "$prefix"/include/rime_*.h "$dest/include/"
  du -sh "$dest/lib"/*.a
}

fetch_sources
for abi in "${ABIS[@]}"; do
  build_abi "$abi"
done
echo "完成：$OUT"

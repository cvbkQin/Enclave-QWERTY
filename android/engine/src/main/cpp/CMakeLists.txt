# libenclave_rime.so：librime 静态库（scripts/build-librime-android.sh 编出，放在 engine/prebuilt/<ABI>/）
# + iOS 同一份 Shared/Rime/EnclaveRime.c + JNI 入口。
cmake_minimum_required(VERSION 3.22.1)
project(enclave_rime C CXX)

set(ENGINE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../..")
set(PREBUILT "${ENGINE_DIR}/prebuilt/${ANDROID_ABI}")
set(SHARED_RIME "${ENGINE_DIR}/../../Shared/Rime")

if(NOT EXISTS "${PREBUILT}/lib/librime.a")
  message(FATAL_ERROR "找不到 ${PREBUILT}/lib/librime.a：先跑 scripts/build-librime-android.sh ${ANDROID_ABI}")
endif()

foreach(lib rime opencc yaml-cpp marisa leveldb)
  add_library(${lib} STATIC IMPORTED)
  set_target_properties(${lib} PROPERTIES IMPORTED_LOCATION "${PREBUILT}/lib/lib${lib}.a")
endforeach()

add_library(enclave_rime SHARED enclave_rime_jni.c "${SHARED_RIME}/EnclaveRime.c")
# 自己的源文件都是 C，但静态库是 C++：用 C++ 驱动链接，才会带上 libc++（c++_static）。
set_target_properties(enclave_rime PROPERTIES LINKER_LANGUAGE CXX)
target_include_directories(enclave_rime PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}/compat"   # 代替 CoreFoundation 的几行
  "${SHARED_RIME}"
  "${PREBUILT}/include")
target_compile_options(enclave_rime PRIVATE -Wall -O2 -ffunction-sections -fdata-sections)
# 静态库互相引用，放进一组里让链接器反复找；静态库里的符号不导出，只留 JNI 入口。
target_link_libraries(enclave_rime PRIVATE
  -Wl,--start-group rime opencc yaml-cpp marisa leveldb -Wl,--end-group
  log dl m)
target_link_options(enclave_rime PRIVATE
  "LINKER:--exclude-libs,ALL"
  "LINKER:--gc-sections"
  "LINKER:-z,max-page-size=16384")

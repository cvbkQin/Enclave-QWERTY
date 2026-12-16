// 安卓上没有 CoreFoundation。Shared/Rime/EnclaveRime.c（和 iOS 共用）只用它读 App 的版本号，
// 这里给出同名的几个函数：版本号由 Kotlin 在启动引擎前经 JNI 传进来（enclave_android_set_app_version）。
// 这样共用的 .c 一行不改。
#ifndef ENCLAVE_ANDROID_COREFOUNDATION_SHIM_H
#define ENCLAVE_ANDROID_COREFOUNDATION_SHIM_H

#include <stdbool.h>
#include <stddef.h>
#include <string.h>

typedef const void *CFTypeRef;
typedef const char *CFStringRef;
typedef const void *CFBundleRef;
typedef unsigned long CFTypeID;
typedef long CFIndex;
typedef unsigned int CFStringEncoding;

#define CFSTR(text) (text)
#define kCFStringEncodingUTF8 0x08000100u

/// JNI 那边设置的 App 版本号，没设时为空串。
extern char enclave_android_app_version[32];

static inline CFBundleRef CFBundleGetMainBundle(void) { return NULL; }

static inline CFTypeRef CFBundleGetValueForInfoDictionaryKey(CFBundleRef bundle, CFStringRef key) {
  (void)bundle;
  if (strcmp(key, "CFBundleShortVersionString") != 0 || enclave_android_app_version[0] == '\0') return NULL;
  return enclave_android_app_version;
}

static inline CFTypeID CFStringGetTypeID(void) { return 7; }
static inline CFTypeID CFGetTypeID(CFTypeRef value) { (void)value; return 7; }

static inline bool CFStringGetCString(CFStringRef value, char *buffer, CFIndex size, CFStringEncoding encoding) {
  (void)encoding;
  size_t length = strlen(value);
  if (size <= 0 || length >= (size_t)size) return false;
  memcpy(buffer, value, length + 1);
  return true;
}

#endif

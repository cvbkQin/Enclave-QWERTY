// JNI 入口：把 Shared/Rime/EnclaveRime.c（iOS 同一份 C 封装）接到 Kotlin 的 LibrimeNative。
// 字符串一律按 UTF-8 收发：Java 的 GetStringUTFChars / NewStringUTF 用的是「改良 UTF-8」，
// 补充平面的字（emoji、扩展区汉字）会出错，所以这里自己用 byte[] 和 String(bytes, UTF_8) 转。
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "EnclaveRime.h"

char enclave_android_app_version[32] = "";

// ---- 字符串转换 ----

static jclass string_class;
static jmethodID string_init_bytes;  // String(byte[], String charsetName)
static jmethodID string_get_bytes;   // String.getBytes(String charsetName)
static jstring utf8_name;

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
  (void)reserved;
  JNIEnv *env;
  if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  jclass local = (*env)->FindClass(env, "java/lang/String");
  if (local == NULL) return JNI_ERR;
  string_class = (*env)->NewGlobalRef(env, local);
  (*env)->DeleteLocalRef(env, local);
  string_init_bytes = (*env)->GetMethodID(env, string_class, "<init>", "([BLjava/lang/String;)V");
  string_get_bytes = (*env)->GetMethodID(env, string_class, "getBytes", "(Ljava/lang/String;)[B");
  jstring name = (*env)->NewStringUTF(env, "UTF-8");
  utf8_name = (*env)->NewGlobalRef(env, name);
  (*env)->DeleteLocalRef(env, name);
  if (string_init_bytes == NULL || string_get_bytes == NULL || utf8_name == NULL) return JNI_ERR;
  return JNI_VERSION_1_6;
}

/// Java 字符串转成以 0 结尾的 UTF-8，用 free() 释放；value 为 null 时返回 NULL。
static char *to_utf8(JNIEnv *env, jstring value) {
  if (value == NULL) return NULL;
  jbyteArray bytes = (jbyteArray)(*env)->CallObjectMethod(env, value, string_get_bytes, utf8_name);
  if (bytes == NULL || (*env)->ExceptionCheck(env)) return NULL;
  jsize length = (*env)->GetArrayLength(env, bytes);
  char *result = malloc((size_t)length + 1);
  if (result != NULL) {
    (*env)->GetByteArrayRegion(env, bytes, 0, length, (jbyte *)result);
    result[length] = '\0';
  }
  (*env)->DeleteLocalRef(env, bytes);
  return result;
}

static jstring from_utf8(JNIEnv *env, const char *text) {
  if (text == NULL) return NULL;
  jsize length = (jsize)strlen(text);
  jbyteArray bytes = (*env)->NewByteArray(env, length);
  if (bytes == NULL) return NULL;
  (*env)->SetByteArrayRegion(env, bytes, 0, length, (const jbyte *)text);
  jstring result = (jstring)(*env)->NewObject(env, string_class, string_init_bytes, bytes, utf8_name);
  (*env)->DeleteLocalRef(env, bytes);
  return result;
}

/// 取走 EnclaveRime.c 返回的、要 free() 的字符串。
static jstring take_utf8(JNIEnv *env, char *text) {
  jstring result = from_utf8(env, text);
  free(text);
  return result;
}

#define JNI_FN(name) Java_cn_enclavekb_enclave_engine_LibrimeNative_##name

// ---- 引擎 ----

JNIEXPORT void JNICALL JNI_FN(setAppVersion)(JNIEnv *env, jclass clazz, jstring version) {
  (void)clazz;
  char *text = to_utf8(env, version);
  if (text == NULL) return;
  strncpy(enclave_android_app_version, text, sizeof(enclave_android_app_version) - 1);
  enclave_android_app_version[sizeof(enclave_android_app_version) - 1] = '\0';
  free(text);
}

typedef bool (*dirs_fn)(const char *, const char *, const char *);

static jboolean call_with_dirs(JNIEnv *env, dirs_fn fn, jstring shared_dir, jstring user_dir, jstring log_dir) {
  char *shared = to_utf8(env, shared_dir);
  char *user = to_utf8(env, user_dir);
  char *log = to_utf8(env, log_dir);
  jboolean ok = JNI_FALSE;
  if (shared != NULL && user != NULL) ok = fn(shared, user, log) ? JNI_TRUE : JNI_FALSE;
  free(shared);
  free(user);
  free(log);
  return ok;
}

JNIEXPORT jboolean JNICALL JNI_FN(start)(JNIEnv *env, jclass clazz, jstring shared_dir, jstring user_dir, jstring log_dir) {
  (void)clazz;
  return call_with_dirs(env, enclave_rime_start, shared_dir, user_dir, log_dir);
}

JNIEXPORT void JNICALL JNI_FN(finalizeEngine)(JNIEnv *env, jclass clazz) {
  (void)env;
  (void)clazz;
  enclave_rime_finalize();
}

JNIEXPORT jboolean JNICALL JNI_FN(deploy)(JNIEnv *env, jclass clazz, jstring shared_dir, jstring user_dir, jstring log_dir) {
  (void)clazz;
  return call_with_dirs(env, enclave_rime_deploy, shared_dir, user_dir, log_dir);
}

JNIEXPORT jboolean JNICALL JNI_FN(syncUserData)(JNIEnv *env, jclass clazz, jstring shared_dir, jstring user_dir, jstring log_dir,
                                               jstring ensure_schema) {
  (void)clazz;
  char *shared = to_utf8(env, shared_dir);
  char *user = to_utf8(env, user_dir);
  char *log = to_utf8(env, log_dir);
  char *schema = to_utf8(env, ensure_schema);
  jboolean ok = JNI_FALSE;
  if (shared != NULL && user != NULL) ok = enclave_rime_sync_user_data(shared, user, log, schema) ? JNI_TRUE : JNI_FALSE;
  free(shared);
  free(user);
  free(log);
  free(schema);
  return ok;
}

// ---- 会话 ----

JNIEXPORT jlong JNICALL JNI_FN(createSession)(JNIEnv *env, jclass clazz, jstring schema_id) {
  (void)clazz;
  char *schema = to_utf8(env, schema_id);
  uint64_t session = enclave_rime_create_session(schema);
  free(schema);
  return (jlong)session;
}

JNIEXPORT void JNICALL JNI_FN(destroySession)(JNIEnv *env, jclass clazz, jlong session) {
  (void)env;
  (void)clazz;
  enclave_rime_destroy_session((uint64_t)session);
}

JNIEXPORT jboolean JNICALL JNI_FN(selectSchema)(JNIEnv *env, jclass clazz, jlong session, jstring schema_id) {
  (void)clazz;
  char *schema = to_utf8(env, schema_id);
  if (schema == NULL) return JNI_FALSE;
  bool ok = enclave_rime_select_schema((uint64_t)session, schema);
  free(schema);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL JNI_FN(sessionAlive)(JNIEnv *env, jclass clazz, jlong session) {
  (void)env;
  (void)clazz;
  return enclave_rime_session_alive((uint64_t)session) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL JNI_FN(processKey)(JNIEnv *env, jclass clazz, jlong session, jint keycode, jint mask) {
  (void)env;
  (void)clazz;
  return enclave_rime_process_key((uint64_t)session, keycode, mask) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNI_FN(clear)(JNIEnv *env, jclass clazz, jlong session) {
  (void)env;
  (void)clazz;
  enclave_rime_clear((uint64_t)session);
}

JNIEXPORT void JNICALL JNI_FN(setOption)(JNIEnv *env, jclass clazz, jlong session, jstring option, jboolean value) {
  (void)clazz;
  char *name = to_utf8(env, option);
  if (name == NULL) return;
  enclave_rime_set_option((uint64_t)session, name, value == JNI_TRUE);
  free(name);
}

JNIEXPORT jstring JNICALL JNI_FN(getCommit)(JNIEnv *env, jclass clazz, jlong session) {
  (void)clazz;
  return take_utf8(env, enclave_rime_get_commit((uint64_t)session));
}

JNIEXPORT jstring JNICALL JNI_FN(getPreedit)(JNIEnv *env, jclass clazz, jlong session) {
  (void)clazz;
  return take_utf8(env, enclave_rime_get_preedit((uint64_t)session));
}

JNIEXPORT jstring JNICALL JNI_FN(getInput)(JNIEnv *env, jclass clazz, jlong session) {
  (void)clazz;
  return take_utf8(env, enclave_rime_get_input((uint64_t)session));
}

JNIEXPORT jobjectArray JNICALL JNI_FN(getCandidates)(JNIEnv *env, jclass clazz, jlong session, jint start, jint limit) {
  (void)clazz;
  if (start < 0 || limit <= 0) return (*env)->NewObjectArray(env, 0, string_class, NULL);
  char **items = calloc((size_t)limit, sizeof(char *));
  if (items == NULL) return NULL;
  size_t count = enclave_rime_get_candidates_from((uint64_t)session, items, (size_t)start, (size_t)limit);
  jobjectArray result = (*env)->NewObjectArray(env, (jsize)count, string_class, NULL);
  for (size_t i = 0; i < count; i++) {
    if (result != NULL && !(*env)->ExceptionCheck(env)) {
      jstring text = from_utf8(env, items[i]);
      (*env)->SetObjectArrayElement(env, result, (jsize)i, text);
      (*env)->DeleteLocalRef(env, text);
    }
    free(items[i]);
  }
  free(items);
  return result;
}

JNIEXPORT jstring JNICALL JNI_FN(completePreedit)(JNIEnv *env, jclass clazz, jlong session, jint index) {
  (void)clazz;
  if (session == 0 || index < 0) return NULL;
  return take_utf8(env, enclave_rime_complete_preedit((uint64_t)session, (size_t)index));
}

JNIEXPORT jboolean JNICALL JNI_FN(selectCandidate)(JNIEnv *env, jclass clazz, jlong session, jint index) {
  (void)env;
  (void)clazz;
  if (index < 0) return JNI_FALSE;
  return enclave_rime_select_candidate((uint64_t)session, (size_t)index) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL JNI_FN(deleteCandidate)(JNIEnv *env, jclass clazz, jlong session, jint index) {
  (void)env;
  (void)clazz;
  if (index < 0) return JNI_FALSE;
  return enclave_rime_delete_candidate((uint64_t)session, (size_t)index) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL JNI_FN(getProperty)(JNIEnv *env, jclass clazz, jlong session, jstring name) {
  (void)clazz;
  char *key = to_utf8(env, name);
  if (key == NULL) return NULL;
  jstring result = take_utf8(env, enclave_rime_get_property((uint64_t)session, key));
  free(key);
  return result;
}

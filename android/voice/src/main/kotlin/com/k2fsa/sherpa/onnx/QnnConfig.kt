// 来自 sherpa-onnx v2.0.3 的 Kotlin API（https://github.com/k2-fsa/sherpa-onnx 的 sherpa-onnx/kotlin-api/，Apache-2.0）。
// 包名必须是 com.k2fsa.sherpa.onnx：libsherpa-onnx-jni.so 里的 JNI 符号和按字段名反射读配置都靠它。
// 升级 sherpa-onnx 时用 scripts/fetch-sherpa-onnx-android.sh 里同一个版本的文件整份替换，不要手改字段。

package com.k2fsa.sherpa.onnx

data class QnnConfig(
    var backendLib: String = "",
    var contextBinary: String = "",
    var systemLib: String = "",
    var htpPerfMode: Boolean = false,
)

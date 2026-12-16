// 来自 sherpa-onnx v2.0.3 的 Kotlin API（https://github.com/k2-fsa/sherpa-onnx 的 sherpa-onnx/kotlin-api/，Apache-2.0）。
// 包名必须是 com.k2fsa.sherpa.onnx：libsherpa-onnx-jni.so 里的 JNI 符号和按字段名反射读配置都靠它。
// 升级 sherpa-onnx 时用 scripts/build-sherpa-onnx-android.sh 里同一个版本的文件整份替换，不要手改字段。

package com.k2fsa.sherpa.onnx

class OfflineStream(var ptr: Long) {
    init {
        require(ptr != 0L) { "Failed to create native OfflineStream" }
    }

    fun acceptWaveform(samples: FloatArray, sampleRate: Int) =
        acceptWaveform(ptr, samples, sampleRate)

    fun setOption(key: String, value: String) = setOption(ptr, key, value)

    fun getOption(key: String): String = getOption(ptr, key)

    protected fun finalize() {
        if (ptr != 0L) {
            delete(ptr)
            ptr = 0
        }
    }

    fun release() = finalize()

    fun use(block: (OfflineStream) -> Unit) {
        try {
            block(this)
        } finally {
            release()
        }
    }

    private external fun acceptWaveform(ptr: Long, samples: FloatArray, sampleRate: Int)
    private external fun setOption(ptr: Long, key: String, value: String)
    private external fun getOption(ptr: Long, key: String): String
    private external fun delete(ptr: Long)

    companion object {
        init {
            System.loadLibrary("sherpa-onnx-jni")
        }
    }
}

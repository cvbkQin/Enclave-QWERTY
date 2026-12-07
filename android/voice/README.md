# :voice 本地语音识别（07-3）

键盘上按住麦克风键说话，松开后在手机上用 sherpa-onnx + SenseVoice small（int8）识别，结果上屏。
**不联网识别、不连我们的服务器、不用任何 Key**。联网只有一处：主 App 里用户点「下载模型」时，从 Hugging Face 或它的国内镜像 hf-mirror.com 下载模型文件。

## 组成

| 文件 | 作用 |
| --- | --- |
| `com/k2fsa/sherpa/onnx/*.kt` | sherpa-onnx v2.0.3 的 Kotlin API 原文（包名不能改，JNI 靠它） |
| `jniLibs/`（不进仓库） | `libsherpa-onnx-jni.so`、`libonnxruntime.so`，arm64-v8a 和 x86_64，由 `scripts/fetch-sherpa-onnx-android.sh` 从 sherpa-onnx 的 GitHub Release 下载并校验 sha256 |
| `SenseVoiceModel` | 模型文件清单、sha256、下载地址、私有目录位置 |
| `ModelInstaller` | 下载（断点续传、边下边算 sha256）、从手机导入（按 sha256 认文件）、删除 |
| `SenseVoiceRecognizer` | 实现 `SpeechRecognizer`：加载模型、识别一段 16 kHz PCM |
| `VoiceRecorder` | AudioRecord 16 kHz 单声道录音，最长 60 秒 |

主 App 的「语音输入」一节（`app/.../VoiceSetup.kt`）申请麦克风权限、下载或导入模型；键盘里的 `ime/VoiceInput.kt` 管按住说话。

## 测试

`.github/workflows/android-voice.yml` 在 x86_64 模拟器（API 34）上：把模型和 `test_wavs` 推到 `/data/local/tmp/sensevoice`，仪器测试走导入那条路装进私有目录，识别 `zh.wav`（应为「开饭时间早上9点至下午5点。」），测加载时间、5 秒和 10 秒录音的识别耗时、内存峰值，写进运行摘要。

本地跑（要装 Android SDK、开着模拟器或连着手机）：

```bash
bash scripts/fetch-sherpa-onnx-android.sh
# 把模型目录（含 model.int8.onnx、tokens.txt、test_wavs/）放到 ~/sensevoice
bash scripts/test-voice-android.sh
```

## 许可和署名（交 05）

| 组件 | 许可 | 要求 |
| --- | --- | --- |
| sherpa-onnx（k2-fsa，https://github.com/k2-fsa/sherpa-onnx ） | Apache-2.0 | 随 App 附许可全文和版权声明（关于页的开源许可列表）；改过的文件要注明改动（我们只删了 `OfflineRecognizer.kt` 末尾的示例函数，文件头已注明） |
| ONNX Runtime（Microsoft，随 sherpa-onnx 的 `libonnxruntime.so`） | MIT | 附许可和版权声明 |
| SenseVoice Small 模型权重（阿里巴巴 FunAudioLLM / FunASR，sherpa-onnx 转换的 int8 版） | FunASR 模型开源协议 1.1（https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE ） | 可以使用、复制、修改、分享；**必须注明出处和作者信息，并保留模型名称**（App 里写「语音识别模型：SenseVoice Small，阿里巴巴通义实验室 FunAudioLLM，FunASR 模型开源协议」）；协议可能修订，继续使用即视为接受；违反即终止许可 |

模型不随 APK 分发，是用户自己从 Hugging Face 下载，但下载页和关于页仍按上面写署名。

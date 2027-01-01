# :voice 本地语音识别（07-3）

键盘上按住麦克风键说话，在手机上用 sherpa-onnx 离线识别，结果上屏。识别模型有两个，用户在设置里选：
默认 **X-ASR zh-en**（zipformer transducer，int8，带标点，中英混说更准；T130，12-13 用户定），备选 **SenseVoice Small**（int8，还认粤语、日语、韩语）。
07-7 起：识别放在单独的 `:voice` 进程，模型按需加载、闲置一分钟释放；Silero VAD 把长句切成一句句，边说边出字；
键盘上有语音面板（状态、音量、边说边出的文字、上滑取消）。
**不联网识别、不连我们的服务器、不用任何 Key**。联网只有一处：主 App 里用户点「下载模型」时，从 Hugging Face 或它的国内镜像 hf-mirror.com 下载模型文件
（X-ASR 约 176 MB，在 sherpa-onnx 作者的 `csukuangfj2` 账号下；SenseVoice 约 240 MB，在 `csukuangfj` 账号下）。

## 组成

| 文件 | 作用 |
| --- | --- |
| `com/k2fsa/sherpa/onnx/*.kt` | sherpa-onnx v2.0.3 的 Kotlin API 原文（包名不能改，JNI 靠它）；07-7 加了 `Vad.kt`（原样） |
| `assets/silero_vad.onnx` | Silero VAD v4 模型（MIT，643,854 字节，sha256 `9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6`，下载地址 https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx ），打进 APK |
| `jniLibs/`（不进仓库） | `libsherpa-onnx-jni.so`、`libonnxruntime.so`，arm64-v8a 和 x86_64。`scripts/build-sherpa-onnx-android.sh` 从源码编 sherpa-onnx（**关掉 TTS**，不带 GPL-3.0 的 espeak-ng，`.so` 里出现 espeak / piper 就失败），ONNX Runtime 用微软 Maven Central 上的官方包；都校验 sha256 |
| `licenses/` | 要随 App 附的许可全文（见下面「许可和署名」） |
| `VoiceModel` | 两个模型（`XASR` 默认、`SENSE_VOICE` 备选）各自的文件清单、sha256、大小、下载地址、私有目录；用户选哪个存在 `filesDir/voice/model-choice.txt`（两个进程都读）；`active()`：选的那个没装就用另一个已装的 |
| `ModelInstaller` | 按模型下载（断点续传、边下边算 sha256）、从手机导入（按 sha256 认文件）、删除 |
| `XAsrRecognizer` / `XAsrText` | X-ASR：transducer 贪心解码；结果里中文后的半角标点改全角、去掉中文标点后的空格，时间、日期、数量这类明确的地方汉字数字改阿拉伯数字（不用模型包里的 `itn_zh_number.fst`，它会把「一般」改成「1般」）。`XAsrText` 有 JVM 单元测试 |
| `SenseVoiceRecognizer` | SenseVoice：加载模型、识别一段 16 kHz PCM |
| `VoiceRecorder` | AudioRecord 16 kHz 单声道录音，最长 60 秒；每 0.1 秒交一段给识别，带音量；麦克风被别的 App 占用（静音）能察觉 |
| `SpeechDetector` / `SileroVadDetector` | VAD：停顿 0.5 秒切一句，一句最长 15 秒 |
| `VoiceSessionCore` / `VoiceTranscript` | 一次按住说话的纯逻辑：边喂边切边识别、拼接（中英文之间的空格、丢掉只有标点的结果）；VAD 没切出东西时整段识别兜底。JVM 单元测试 |
| `VoiceBackend` | 键盘和识别引擎之间的接口 |
| `LocalVoiceBackend` | 在本进程里跑识别：按需加载 `VoiceModel.active()`，用户换了模型就先释放旧的再加载新的；闲置 60 秒或系统要内存时释放 |
| `VoiceService` / `RemoteVoiceBackend` | 识别放在 `:voice` 进程：键盘把录音用 Messenger 发过去（每段 6 KB），文字发回来；键盘闲置 60 秒后解绑，服务销毁、模型释放；`:voice` 进程被杀时键盘提示再按一次 |

主 App 的「语音输入」一节（`app/.../VoiceSetup.kt`）申请麦克风权限、下载或导入模型；键盘里的 `ime/VoiceInput.kt` 管按住说话（权限、模型、通话中、音频焦点、太短、超时、识别失败的提示），`ime/VoicePanel.kt` 是语音面板。

## 测试

`.github/workflows/android-voice.yml` 在 x86_64 模拟器（API 34）上：把两个模型和各自的 `test_wavs` 推到 `/data/local/tmp/xasr`、`/data/local/tmp/sensevoice`，仪器测试走导入那条路装进私有目录。
`XAsrRecognizerTest` 识别 X-ASR 自带的中英混说录音和 SenseVoice 的 `zh.wav`（应含「开饭时间早上9点至下午5点」）、`en.wav`，`SenseVoiceRecognizerTest` 照旧；两边都测加载时间、5 秒和 10 秒录音的识别耗时、内存峰值，写进运行摘要。
`ModelDownloadTest` 检查两个模型在 hf-mirror 或 Hugging Face 上都能下、大小对。
X-ASR 只认 Hugging Face 上 csukuangfj2 那份：sherpa-onnx GitHub Release 上同名的整包是另一次导出，encoder、decoder 的 sha256 不一样，导入会对不上。
`VoiceBackendTest`（07-7，T130 起用 X-ASR，另测两个模型之间切换和「选的没装就用另一个」）按真实速度喂录音，对比单独进程和同进程两种做法：键盘进程内存涨了多少、模型就绪时间、首次出字时间、松手到出字的时间、解绑或闲置后内存降了多少；长句（中文 + 英文 + 中文，约 20 秒）要边说边出字。

本地跑（要装 Android SDK、开着模拟器或连着手机）：

```bash
ANDROID_NDK=/path/to/ndk bash scripts/build-sherpa-onnx-android.sh   # 冷编十几分钟，之后用缓存
# 把 SenseVoice 模型目录（含 model.int8.onnx、tokens.txt、test_wavs/）放到 ~/sensevoice，
# X-ASR 的（encoder/decoder/joiner、tokens.txt、test_wavs/）放到 ~/xasr
bash scripts/test-voice-android.sh
```

## 许可和署名（05 审核意见定稿，见项目文件 compliance/安卓语音/05审核意见.md）

关于页的「开源许可」列表要放 `licenses/` 下的全部文件。

| 组件 | 许可 | 许可文件 |
| --- | --- | --- |
| sherpa-onnx 2.0.3（k2-fsa，https://github.com/k2-fsa/sherpa-onnx ），从源码编，关掉 TTS | Apache-2.0（没有 NOTICE 文件） | `licenses/sherpa-onnx-LICENSE.txt`；`OfflineRecognizer.kt` 改过，文件头已注明 |
| sherpa-onnx 静态链接进 `libsherpa-onnx-jni.so` 的第三方库 | 见下表 | `licenses/` 下各自的文件 |
| ONNX Runtime 1.28.0（Microsoft，`libonnxruntime.so`，Maven Central 官方包） | MIT | `licenses/onnxruntime-LICENSE.txt` + `licenses/onnxruntime-ThirdPartyNotices.txt`（取自同版本官方发布包） |
| X-ASR zh-en 模型（Gilgamesh-J，https://github.com/Gilgamesh-J/X-ASR ；sherpa-onnx 转换的 ONNX int8 版，T130 起默认） | Apache-2.0 | `licenses/x-asr-LICENSE.txt`（12-13 取自 X-ASR 仓库的 LICENSE） |
| SenseVoice Small 模型（sherpa-onnx 转换的 ONNX int8 版，备选） | FunASR 模型开源协议 1.1 | `licenses/FunASR-MODEL_LICENSE-v1.1.txt`（12-07 存档原文） |
| Silero VAD 模型 `silero_vad.onnx`（Silero Team，https://github.com/snakers4/silero-vad ，07-7 起打进 APK） | MIT | `licenses/silero-vad-LICENSE.txt`（05 已复核 12-07） |

`libsherpa-onnx-jni.so` 实际链接进去的第三方库（CI 编完写在 `android/voice/sherpa-onnx-build-info.txt`，版本见 sherpa-onnx 2.0.3 的 `cmake/*.cmake`）：

| 库 | 版本 | 许可 | 许可文件 |
| --- | --- | --- | --- |
| kaldi-native-fbank | v1.23.1 | Apache-2.0 | `kaldi-native-fbank-LICENSE.txt` |
| kaldi_native_io | v1.23.2 | Apache-2.0 | `kaldi-native-io-LICENSE.txt` |
| kaldi-decoder | v0.4.0 | Apache-2.0 | `kaldi-decoder-LICENSE.txt` |
| kaldi-hmm-gmm | v1.2.1 | Apache-2.0 | `kaldi-hmm-gmm-LICENSE.txt` |
| kaldifst | v1.9.0 | Apache-2.0 | `kaldifst-LICENSE.txt` |
| OpenFst（csukuangfj 的分支） | v1.8.5-2026-07-09 | Apache-2.0 | `openfst-LICENSE.txt` |
| simple-sentencepiece | v0.7 | Apache-2.0 | `simple-sentencepiece-LICENSE.txt` |
| KISS FFT | febd4ca | BSD-3-Clause | `kissfft-LICENSE.txt` |
| utf8proc | v2.12.0 | MIT（含 Unicode 数据许可） | `utf8proc-LICENSE.txt` |
| nlohmann/json（只有头文件） | v3.12.0 | MIT | `nlohmann-json-LICENSE.txt` |
| Eigen（只有头文件，SenseVoice 的识别代码用到） | 5.0.1 | MPL-2.0 | `eigen-COPYING.MPL2.txt`；MPL 要求告知源码在哪儿获取：https://gitlab.com/libeigen/eigen/-/tree/5.0.1 （我们没改 Eigen） |
| LLVM libc++（NDK 自带，静态链接） | NDK 版本 | Apache-2.0 WITH LLVM-exception | 例外条款免除了二进制分发的署名要求，不用附 |

没有 GPL / LGPL 的库。TTS 关掉后 espeak-ng、piper-phonemize 都不参与编译，CI 每次编完检查 `.so` 里没有 espeak / piper 字样。

**X-ASR 署名**（05 审核意见第 12 节，12-13；关于页放全文，下载页按选的模型放短的一行；不写机构名）：

- 中文：语音识别模型：X-ASR zh-en，作者：Gilgamesh-J 及 X-ASR 项目贡献者（https://github.com/Gilgamesh-J/X-ASR ）。本应用使用的是 sherpa-onnx 项目（k2-fsa）转换的 ONNX int8 版本，按 Apache License 2.0 使用。
- English: Speech recognition model: X-ASR zh-en by Gilgamesh-J and the X-ASR contributors (https://github.com/Gilgamesh-J/X-ASR). This app uses the ONNX int8 version converted by the sherpa-onnx project (k2-fsa), under the Apache License 2.0.
- 日本語：音声認識モデル：X-ASR zh-en（作者：Gilgamesh-J と X-ASR プロジェクトの貢献者、https://github.com/Gilgamesh-J/X-ASR ）。本アプリは sherpa-onnx プロジェクト（k2-fsa）が変換した ONNX int8 版を、Apache License 2.0 に基づいて使用しています。

**SenseVoice 署名**（下载页和关于页都放，界面里一律叫 SenseVoice，不改名）：

- 中文：语音识别模型：SenseVoice Small，作者：阿里巴巴通义实验室 FunAudioLLM 团队（https://github.com/FunAudioLLM/SenseVoice ）。本应用使用的是 sherpa-onnx 项目（k2-fsa）转换的 ONNX int8 版本，按《FunASR 模型开源协议》1.1 使用。
- English: Speech recognition model: SenseVoice Small by the FunAudioLLM team, Tongyi Lab, Alibaba Group (https://github.com/FunAudioLLM/SenseVoice). This app uses the ONNX int8 version converted by the sherpa-onnx project (k2-fsa), under the FunASR Model Open Source License Agreement v1.1.
- 日本語：音声認識モデル：SenseVoice Small（作者：Alibaba Group 通義実験室 FunAudioLLM チーム、https://github.com/FunAudioLLM/SenseVoice ）。本アプリは sherpa-onnx プロジェクト（k2-fsa）が変換した ONNX int8 版を、FunASR Model Open Source License Agreement v1.1 に基づいて使用しています。

协议要点：可以使用、复制、修改、分享（2.1）；必须注明出处和作者、保留模型名（2.2）；不得无端贬低 FunASR（4.2，宣传文案注意）；协议可能修订，每次发版前看一眼有没有改（6）。

模型不随 APK 分发，是用户自己从 Hugging Face 或 hf-mirror.com 下载，但下载页和关于页仍按上面写署名。

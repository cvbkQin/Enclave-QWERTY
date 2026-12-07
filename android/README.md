# 飞地输入法 安卓版

安卓移植（线程 07）。方案见项目文件 `research/android/README.md` 和「飞地输入法安卓版移植方案（07）」文档。

## 模块

| 模块 | 内容 |
| --- | --- |
| `:app` | 主 App（启用引导、词库部署、设置）和输入法服务 `EnclaveImeService`。P1 再把输入法拆成 `:ime` |
| `:engine` | 拼音引擎：librime 1.16.1 + lua、octagram、predict 插件（NDK 编译），JNI 复用 iOS 的 `Shared/Rime/EnclaveRime.c`；对外接口 `RimeEngine` |
| `:voice` | 语音输入：本地识别（sherpa-onnx + SenseVoice）和用户自己配 Key 的云端识别；对外接口 `SpeechRecognizer` |

## 编译

CI（`.github/workflows/android.yml`）在 ubuntu 上编 APK，产物在 Actions 运行页的 Artifacts 里下载。

本地：装 Android Studio（带 SDK 和 NDK），然后

```bash
cd android
./gradlew assembleDebug
```

版本：AGP 9.5、Kotlin 2.5、Gradle 9.6、compileSdk 37.2、targetSdk 36、minSdk 26（Android 8.0）。

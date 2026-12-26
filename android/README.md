# 飞地输入法 安卓版

安卓移植（线程 07）。方案见项目文件 `research/android/README.md` 和「飞地输入法安卓版移植方案（07）」文档。

## 模块

| 模块 | 内容 |
| --- | --- |
| `:app` | 主 App（启用引导、词库部署、设置）和输入法服务 `EnclaveImeService`。P1 再把输入法拆成 `:ime` |
| `:engine` | 拼音引擎：librime 1.16.1 + lua、octagram、predict 插件（NDK 编译），JNI 复用 iOS 的 `Shared/Rime/EnclaveRime.c`；对外接口 `RimeEngine` |
| `:voice` | 语音输入：本地识别（sherpa-onnx + SenseVoice）和用户自己配 Key 的云端识别；对外接口 `SpeechRecognizer` |
| `:logic` | 输入逻辑（07-5）：iOS 引擎外层（整句剩余排首位、纠错插候选、九宫格分段选词）和纠错、双拼、模糊音、联想、英文补全、emoji、繁体、快捷输入、常用词，纯 Kotlin、JVM 单元测试；数据由 `scripts/fetch-logic-android.sh` 放进 `assets/logic/` |

## 编译

CI（`.github/workflows/android.yml`）在 ubuntu 上编 APK，产物在 Actions 运行页的 Artifacts 里下载。

本地：装 Android Studio（带 SDK），装 `android/gradle.properties` 里 `enclave.ndkVersion` 那个版本的 NDK，然后

```bash
bash scripts/build-librime-android.sh     # 拼音引擎静态库 → android/engine/prebuilt/（第一次 10–30 分钟）
bash scripts/fetch-rime-android.sh        # 词库数据 → android/app/src/main/assets/rime/
bash scripts/fetch-logic-android.sh       # 纠错表、英文词表、emoji、繁体 → android/app/src/main/assets/logic/
cd android
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest       # 连着模拟器或手机：部署词库，nihao → 你好
```

## 拼音引擎（:engine）

- `scripts/build-librime-android.sh`：librime 1.16.1 + librime-lua、octagram、predict（版本跟 iOS 的 `scripts/build-librime.sh` 一样，lua 钉在一个提交上），依赖 leveldb、marisa-trie、yaml-cpp、opencc（不要它的词典数据）、Boost（只要头文件），都编成静态库。`--host` 给本机 Linux 编一份，用来快速验证脚本。
- `engine/src/main/cpp/`：`libenclave_rime.so` = 上面的静态库 + iOS 同一份 `Shared/Rime/EnclaveRime.c` + JNI。`compat/CoreFoundation/` 代替 iOS 上读版本号的那几行，共用的 `.c` 一行不改。
- `LibrimeEngine`（实现 `RimeEngine`）：一个进程只建一个，所有调用放在同一个引擎线程上。
- 词库：`assets/rime/` 由 `scripts/fetch-rime-android.sh` 生成，带 `data_version.txt`；主 App 的 `RimeDeployer` 拷到私有目录并部署，`RimeRuntime.engineFactory` 用的就是 `LibrimeEngine`。

版本：AGP 9.5、Kotlin 2.5、Gradle 9.6、compileSdk 37.2、targetSdk 36、minSdk 26（Android 8.0）。

## 换页转场

App 里换页都有转场（12-13 用户提，T128；02 定照安卓系统的样子，见 `ui/Transitions.kt`）：进下一页左右「共享轴」滑动，返回反过来；返回手势（安卓 13 起，Manifest 里 `enableOnBackInvokedCallback`）跟着手指走；换底部标签淡出淡入，页签栏不动；整屏盖上来的编辑页从下面升起。

- 新加一页：加进 `Route` 和 `AppRoot.kt` 的 `PageContent`，用 `push` 打开，转场、返回、留滚动位置都自动有。
- 页面里整屏盖上来的一页（iOS 的 sheet）：用 `SheetHost(sheet, base = { 原来的页 }) { 盖上来的页 }`，不要再写 `if (…) { 编辑页(); return }`，那样没有转场，关掉后列表还会回到顶上。
- 对话框、底部面板、提示条用 Material 自带的动画。

## 安卓独有功能的角标

安卓独有、或只能在安卓上做的功能（iOS 没有、或 iOS 做不了，比如语音输入），App 里的入口都加一个经典的绿色安卓机器人的头做小角标（12-11 用户定，02 设计 `design/android-对齐/安卓独有角标/` 末尾「定版」一节）。整个 App 只用 `ui/AndroidOnlyMark.kt` 这一个组件，不另画：

- 设置行：`SettingRow(androidOnly = true)`；首页卡片这类标题：同一个 Row 里紧跟标题放 `AndroidOnlyMark(标题字号)`，标题加 `Modifier.alignByBaseline()`，头就和标题的字上下居中。
- 整页是安卓独有的：`Page(androidOnly = true)`，介绍文字下面加 `AndroidOnlyNote("安卓版独有：原因")`；页里的各行不再一行行标。
- 共用页面里只有某一行是安卓独有的，就在那一行标。
- 键盘上一律不标。

现有的清单在项目文件 `research/android/安卓独有功能-清单.md`；新加安卓独有功能时在清单里补一行。

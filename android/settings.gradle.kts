pluginManagement {
    repositories {
        google()
        // Google 托管的 Maven Central 镜像排在 Maven Central 前面：CI 上直连 Maven Central 时常 429 限流，插件解析失败（12-09、12-11 两次）。
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google 托管的 Maven Central 镜像排在 Maven Central 前面：CI 上直连 Maven Central 时常 429 限流，插件解析失败（12-09、12-11 两次）。
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "Enclave"

// :app    主 App 和输入法服务（P0 先放一起，P1 再拆出 :ime）
// :engine 拼音引擎：librime（NDK 编译）+ JNI，复用 iOS 的 Shared/Rime/EnclaveRime.c
// :voice  语音输入：本地识别（sherpa-onnx）和用户自己配的云端识别
include(":app", ":engine", ":voice")

// :logic  输入逻辑（07-5）：纠错、双拼、模糊音、联想、英文补全、emoji、繁体、快捷输入、常用词，纯 Kotlin，JVM 单元测试
include(":logic")

// :ai     AI 栏和云端语音的逻辑（07-8）：模型接口、提示词、编辑会话、历史、帮回、百炼 / OpenAI 兼容的语音识别，纯 Kotlin，JVM 单元测试
include(":ai")

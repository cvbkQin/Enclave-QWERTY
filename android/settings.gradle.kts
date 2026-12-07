pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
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

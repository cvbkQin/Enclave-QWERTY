import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// :ai AI 栏和云端语音的逻辑（07-8）：iOS Shared/ 里 LLMClient、Prompts、EditSession、AIHistory、HelpReply、WebSearch……
// 翻成 Kotlin。只依赖 OkHttp、kotlinx（协程、JSON），不依赖安卓 SDK，单元测试在 JVM 上跑（拿录好的流式响应测，不连真实服务商）。
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    api(libs.okhttp)
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

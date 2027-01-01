import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// :logic 输入逻辑（07-5）：iOS 引擎外层和 Shared 里的纯逻辑翻成 Kotlin。只用 Kotlin 标准库和 java.*，
// 不依赖安卓 SDK，单元测试在 JVM 上跑；和 iOS 共用的数据（golden.json、KeyLM、词表）直接读仓库里同一份。
plugins {
    alias(libs.plugins.kotlin.jvm)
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
    testImplementation(libs.junit)
}

tasks.test {
    // 测试读仓库根目录下的 Tests/Correction/golden.json、Keyboard/English 等；KeyLM 表在 android/app/src/main/assets/logic/keylm
    // （CI 里由 scripts/fetch-logic-android.sh 生成）。ENCLAVE_REQUIRE_KEYLM=1 时没有表就算失败，不跳过（CI 用）。
    val repoRoot = providers.gradleProperty("enclave.repoRoot").orElse(rootDir.parentFile.path).get()
    systemProperty("enclave.repoRoot", repoRoot)
    systemProperty(
        "enclave.keylmDir",
        providers.environmentVariable("ENCLAVE_KEYLM_DIR").orElse("$repoRoot/android/app/src/main/assets/logic/keylm").get(),
    )
    environment("ENCLAVE_REQUIRE_KEYLM", providers.environmentVariable("ENCLAVE_REQUIRE_KEYLM").orElse("").get())
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

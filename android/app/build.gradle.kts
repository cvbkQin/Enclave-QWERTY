import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
}

// 版本（04 定）：正式版本号和开发版标签。出开发版 0.1_N 时改 devLabel 和下面的 versionCode；正式包 devLabel 写空。
val releaseVersion = "0.1"
val devLabel = "0.1_25"

android {
    namespace = "cn.enclavekb.enclave"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        // 包名暂定，上架前由 05 确认；Google Play 上架后不能改。
        applicationId = "cn.enclavekb.enclave"
        minSdk = 26
        targetSdk = 36
        // 版本号和构建号只由 04 定：安卓试用包按顺序加 1（0.1_9 → 109，0.1_10 → 110），不用再要号，出包后报构建提交给 04（12-09 04 定）；
        // 改这几行的提交说明写「开发版 0.1_N」（12-08 04 定）。
        // 每个试用包是开发版 0.1_N：versionCode = 版本号去小数点 ×100 + N（0.1_5 → 105，0.2_1 → 201）。
        // DEV_LABEL 照 iOS 的 EnclaveDevLabel：非空时界面显示它（「0.1_5」），正式包写空，界面显示 versionName。
        // 系统「应用信息」里显示的是 versionName，所以开发版的 versionName 也写「0.1_N」，不然每个包都显示 0.1（12-09 用户提）。
        // 安卓的 versionName 可以带下划线（iOS 的 CFBundleShortVersionString 不行，才只放在 DEV_LABEL 里）。
        versionCode = 125
        versionName = devLabel.ifEmpty { releaseVersion }
        buildConfigField("String", "DEV_LABEL", "\"$devLabel\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 给用户手机装的开发版要用同一把签名，新版才能直接覆盖安装（不用卸载、不丢词库）。
    // CI 从仓库 Secret ANDROID_DEV_KEYSTORE 解出签名文件，路径和密码经环境变量传进来；没配时用每台机器自己的 debug 签名。
    val devKeystore = providers.environmentVariable("ENCLAVE_DEV_KEYSTORE").orNull
    signingConfigs {
        if (devKeystore != null) {
            create("dev") {
                storeFile = file(devKeystore)
                storePassword = providers.environmentVariable("ENCLAVE_DEV_KEYSTORE_PASSWORD").get()
                keyAlias = "enclave-dev"
                keyPassword = providers.environmentVariable("ENCLAVE_DEV_KEYSTORE_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            if (devKeystore != null) signingConfig = signingConfigs.getByName("dev")
        }
        // P0 给用户手机试用的包（CI 产物 enclave-android-phone）：不可调试，打字流畅度和内存比 debug 包接近正式版；
        // 只带真机的 arm64-v8a。先不混淆（JNI 和 sherpa-onnx 的 keep 规则还没核对完）。正式版打包规范由 04 定。
        release {
            applicationIdSuffix = ".dev"
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (devKeystore != null) "dev" else "debug")
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // 纠错表（assets/logic/keylm/*.eklm，07-5）不压缩：键盘直接映射 APK 里的这一段，不读进内存。
    androidResources {
        noCompress += "eklm"
    }
}

// 07-6：仓库里和 iOS 共用的文件打进 assets：内置扩展词库（Configs/ExtDicts → ext_dicts/），
// 语音的第三方许可（android/voice/licenses → licenses/voice/，关于页逐个列出，05 要求）。
abstract class SharedAssets : DefaultTask() {
    @get:InputDirectory abstract val extDicts: DirectoryProperty
    @get:InputDirectory abstract val voiceLicenses: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val fs: FileSystemOperations

    @TaskAction
    fun run() {
        fs.sync {
            into(output)
            from(extDicts) { into("ext_dicts") }
            from(voiceLicenses) { into("licenses/voice") }
        }
    }
}

val sharedAssets = tasks.register<SharedAssets>("enclaveSharedAssets") {
    extDicts.set(rootProject.layout.projectDirectory.dir("../Configs/ExtDicts"))
    voiceLicenses.set(rootProject.layout.projectDirectory.dir("voice/licenses"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(sharedAssets, SharedAssets::output)
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// 键盘的表情表和 iOS 共用仓库里同一份（Keyboard/Emoji/emoji_panel.tsv），编译时拷进 assets/keyboard/（07-4）。
abstract class CopyKeyboardAssets : DefaultTask() {
    @get:InputFile
    abstract val emoji: RegularFileProperty

    @get:InputFile abstract val parts: RegularFileProperty
    @get:InputFile abstract val partsLicense: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val dir = output.get().asFile.resolve("keyboard")
        dir.mkdirs()
        emoji.get().asFile.copyTo(dir.resolve("emoji_panel.tsv"), overwrite = true)
        parts.get().asFile.copyTo(dir.resolve("character_parts.tsv"), overwrite = true)
        val licenses = output.get().asFile.resolve("licenses").apply { mkdirs() }
        partsLicense.get().asFile.copyTo(licenses.resolve("LICENSE-chaizi"), overwrite = true)
    }
}

val copyKeyboardAssets = tasks.register<CopyKeyboardAssets>("copyKeyboardAssets") {
    emoji.set(rootProject.file("../Keyboard/Emoji/emoji_panel.tsv"))
    parts.set(rootProject.file("../Keyboard/character_parts.tsv"))
    partsLicense.set(rootProject.file("../Licenses/LICENSE-chaizi"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyKeyboardAssets, CopyKeyboardAssets::output)
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(project(":voice"))
    implementation(project(":logic"))
    // AI 栏、问答、帮回、云端语音的请求和数据（07-8，纯 Kotlin）。
    implementation(project(":ai"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

// APK 文件名带上版本（enclave-0.1_8-release.apk），下载下来一眼看出是哪一包（12-09 用户提）。
base.archivesName.set("enclave-" + devLabel.ifEmpty { releaseVersion })

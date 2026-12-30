import javax.inject.Inject
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "cn.enclavekb.enclave.voice"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // sherpa-onnx 的配置类是 JNI 按字段名反射读的，混淆后会找不到。
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

// 完整 APK 已经由 fetch-rime-android.sh 准备好飞地词库；复用同一份输入，不单独下载词表。
abstract class GenerateVoiceLexicon : DefaultTask() {
    @get:InputDirectory abstract val dictionaries: DirectoryProperty
    @get:InputFile abstract val script: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val commands: ExecOperations

    @TaskAction
    fun generate() {
        commands.exec {
            commandLine("python3", "-I", script.get().asFile, dictionaries.get().asFile, output.file("voice.lex").get().asFile)
        }
    }
}

// 单独编译 :voice 模型测试 APK 时没有 :app 词库，验证原识别流程和缺索引回退。
val rimeData = rootProject.layout.projectDirectory.dir("app/src/main/assets/rime/cn_dicts")
if (rimeData.asFile.isDirectory) {
    val index = tasks.register<GenerateVoiceLexicon>("generateVoiceLexicon") {
        dictionaries.set(rimeData)
        script.set(layout.projectDirectory.file("build_voice_lexicon.py"))
    }
    androidComponents {
        onVariants { variant ->
            variant.sources.assets?.addGeneratedSourceDirectory(index, GenerateVoiceLexicon::output)
        }
    }
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        val generated = index.flatMap { it.output }
        inputs.dir(generated)
        inputs.dir(rimeData)
        systemProperty("voice.dictionaries", rimeData.asFile.absolutePath)
        val testTask = this
        doFirst { testTask.systemProperty("voice.lexicon", generated.get().file("voice.lex").asFile.absolutePath) }
    }
}

package cn.enclavekb.enclave

/**
 * 界面上显示的版本（照 iOS AboutView.devLabel ?? version）：开发版显示「0.1_5」，正式包（DEV_LABEL 空）显示 versionName。
 * 版本号、构建号、DEV_LABEL 都在 app/build.gradle.kts，由 04 定。
 */
object AppVersion {
    /** 开发版标签（0.1_5 这样）；正式包为 null。 */
    val devLabel: String? = BuildConfig.DEV_LABEL.ifEmpty { null }

    /** 设置页标题旁、「关于」那一行、反馈和备份里写的版本。 */
    val display: String get() = devLabel ?: BuildConfig.VERSION_NAME

    val build: String get() = BuildConfig.VERSION_CODE.toString()
}

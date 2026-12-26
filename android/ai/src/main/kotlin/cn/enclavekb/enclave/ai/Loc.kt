package cn.enclavekb.enclave.ai

/**
 * 三语文字（iOS 的 `L("中文", "English", "日本語")`）。:ai 是纯 Kotlin，不能读安卓资源，
 * 界面语言由 App / 键盘启动时设进来（跟着 App 内语言或系统语言）。
 */
object Loc {
    enum class Lang { ZH, EN, JA }

    @Volatile
    var lang: Lang = Lang.ZH

    /** 按语言代码（zh、en、ja，带地区也行）设。认不出的当英文，和 iOS 一样。 */
    fun setLanguageTag(tag: String?) {
        val t = tag.orEmpty().lowercase()
        lang = when {
            t.startsWith("zh") -> Lang.ZH
            t.startsWith("ja") -> Lang.JA
            t.isEmpty() -> Lang.ZH
            else -> Lang.EN
        }
    }

    /**
     * 手机桌面上的 App 名（iOS Loc.nameInSettings，bug #36、#58）：跟手机语言，不跟 App 语言。叫用户去打开 App 的句子里用它，
     * 其余文字照旧跟 App 语言。:ai 读不到安卓资源，由 App / 键盘启动时设进来（AiServices.init）；没设时按 App 语言的默认名。
     */
    @Volatile
    var systemAppName: () -> String = { L("飞地输入法", "Enclave", "Enclave") }

    /** 中文句子里紧跟汉字、没加「」的 App 名（iOS nameInSettingsAfterHan）：拉丁字母开头的前面空一格。 */
    val systemAppNameAfterHan: String
        get() = systemAppName().let { if (it.firstOrNull()?.let { c -> c.code < 0x80 } == true) " $it" else it }
}

fun L(zh: String, en: String, ja: String): String = when (Loc.lang) {
    Loc.Lang.ZH -> zh
    Loc.Lang.EN -> en
    Loc.Lang.JA -> ja
}

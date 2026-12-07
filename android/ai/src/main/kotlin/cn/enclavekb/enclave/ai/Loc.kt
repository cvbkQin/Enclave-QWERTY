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
}

fun L(zh: String, en: String, ja: String): String = when (Loc.lang) {
    Loc.Lang.ZH -> zh
    Loc.Lang.EN -> en
    Loc.Lang.JA -> ja
}

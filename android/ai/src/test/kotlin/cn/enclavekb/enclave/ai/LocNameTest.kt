package cn.enclavekb.enclave.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** 叫用户去打开 App 的提示里，App 名跟手机语言（iOS bug #58、LocNameTests）：中文句子里夹拉丁字母的名字要空一格。 */
class LocNameTest {
    private val saved = Loc.systemAppName
    private val savedLang = Loc.lang

    @After
    fun restore() {
        Loc.systemAppName = saved
        Loc.lang = savedLang
    }

    @Test
    fun chineseNameUnchanged() {
        Loc.systemAppName = { "飞地输入法" }
        Loc.lang = Loc.Lang.ZH
        assertEquals("还没有配置 API，请先打开飞地输入法 App 填写。", LLMError.NotConfigured().message)
    }

    @Test
    fun latinNameSpacedInChinese() {
        // App 选中文、手机是英文：桌面上叫 Enclave，中文句子里前面空一格。
        Loc.systemAppName = { "Enclave" }
        Loc.lang = Loc.Lang.ZH
        assertEquals("还没有配置 API，请先打开 Enclave App 填写。", LLMError.NotConfigured().message)
    }

    @Test
    fun englishTextUsesPhoneName() {
        // App 选英文、手机是中文：桌面上叫飞地输入法。
        Loc.systemAppName = { "飞地输入法" }
        Loc.lang = Loc.Lang.EN
        assertEquals("No API set up yet. Open the 飞地输入法 app to add one.", LLMError.NotConfigured().message)
    }

    @Test
    fun emptyName() {
        Loc.systemAppName = { "" }
        assertEquals("", Loc.systemAppNameAfterHan)
    }
}

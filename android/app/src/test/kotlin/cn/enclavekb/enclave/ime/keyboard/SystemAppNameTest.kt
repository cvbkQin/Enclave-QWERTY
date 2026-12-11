package cn.enclavekb.enclave.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** 键盘句子里的 App 名（跟手机语言，iOS bug #36 的同类）：中文句子里中文名紧挨着，拉丁字母名前面空一格。 */
class SystemAppNameTest {
    @Test
    fun appNameInSentence() {
        // 手机是中文：和 iOS 原句一样「在飞地输入法 App 的…」
        assertEquals("在飞地输入法 App 的", "在%s App 的".format(appNameInSentence("飞地输入法", chineseText = true)))
        // App 选中文、手机是英文：桌面上叫 Enclave，前面空一格
        assertEquals("在 Enclave App 的", "在%s App 的".format(appNameInSentence("Enclave", chineseText = true)))
        // 英文、日文句子本来留了空格，原样放
        assertEquals("Enclave", appNameInSentence("Enclave", chineseText = false))
        assertEquals("飞地输入法", appNameInSentence("飞地输入法", chineseText = false))
        assertEquals("", appNameInSentence("", chineseText = true))
    }
}

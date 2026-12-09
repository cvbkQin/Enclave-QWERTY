package cn.enclavekb.enclave.ai

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SavedApiMatchTest {
    private val secrets = MemorySecretStore()

    @Test
    fun retiredDeepSeekNameStillMatchesCurrent() {
        val item = SavedApi(name = "DeepSeek", baseURL = "https://api.deepseek.com/v1", model = "deepseek-chat")
        // 设置里读出来的 model 已经换成 deepseek-flash（AiSettings.model），配置列表要认得出这一条正在用。
        assertTrue(item.matches("https://api.deepseek.com/v1", "deepseek-flash", null, secrets))
        assertFalse(item.matches("https://api.deepseek.com/v1", "deepseek-pro", null, secrets))
    }

    /** bug #54 后续（iOS SavedAPIStore.usesNewConfig）：列表原来是空的、或这一页还没有接口时，新存的直接用上。 */
    @Test
    fun newConfigIsUsedWhenListWasEmptyOrPageEmpty() {
        assertTrue(SavedApis.usesNewConfig(listWasEmpty = true, pageConfigured = false))
        // 删掉唯一一条留下的残留：列表空着，设置里还挂着删掉的那条。
        assertTrue(SavedApis.usesNewConfig(listWasEmpty = true, pageConfigured = true))
        assertTrue(SavedApis.usesNewConfig(listWasEmpty = false, pageConfigured = false))
        assertFalse(SavedApis.usesNewConfig(listWasEmpty = false, pageConfigured = true))
    }

    @Test
    fun otherProvidersCompareModelAsIs() {
        val item = SavedApi(name = "Kimi", baseURL = "https://api.moonshot.cn/v1", model = "deepseek-chat")
        assertFalse(item.matches("https://api.moonshot.cn/v1", "deepseek-flash", null, secrets))
    }
}

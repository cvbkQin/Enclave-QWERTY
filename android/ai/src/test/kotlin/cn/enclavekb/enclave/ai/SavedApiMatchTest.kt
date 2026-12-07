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

    @Test
    fun otherProvidersCompareModelAsIs() {
        val item = SavedApi(name = "Kimi", baseURL = "https://api.moonshot.cn/v1", model = "deepseek-chat")
        assertFalse(item.matches("https://api.moonshot.cn/v1", "deepseek-flash", null, secrets))
    }
}

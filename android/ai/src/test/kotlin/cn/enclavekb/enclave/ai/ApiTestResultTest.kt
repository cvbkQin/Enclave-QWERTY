package cn.enclavekb.enclave.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「测试通过」记录：键盘按它决定出不出润色键（07-8，真机「保存 API 要点好几次」）。 */
class ApiTestResultTest {
    private fun settings(baseURL: String, model: String) =
        AiSettings(JsonObject(mapOf("baseURL" to JsonPrimitive(baseURL), "model" to JsonPrimitive(model))))

    @Test
    fun failedTestHidesPolishUntilCleared() {
        val store = MemoryAiStore()
        val s = settings("https://api.moonshot.cn/v1", "kimi-k3.1-pro")
        // 用错 Key 测过一次：记成失败，键盘不出润色键。
        AiSettings.recordTest(store, s.polish, false)
        assertFalse(s.polishUsable(store))
        // 换了对的 Key 再用这条：旧结果清掉，算没测过，润色键照常显示（后台再测一次）。
        AiSettings.clearTest(store, s.polish)
        assertNull(AiSettings.testOK(store, s.polish))
        assertTrue(s.polishUsable(store))
    }

    @Test
    fun retiredDeepSeekNameSharesTheResult() {
        val store = MemoryAiStore()
        // 配置里存着旧名 deepseek-chat，设置读出来是 deepseek-flash：编辑页测的结果键盘要认得到。
        val saved = SavedApi(name = "DeepSeek", baseURL = "https://api.deepseek.com/v1", model = "deepseek-chat").config()
        AiSettings.recordTest(store, saved, false)
        val s = settings("https://api.deepseek.com/v1", "deepseek-chat")
        assertEquals("deepseek-flash", s.polish.model)
        assertEquals(false, AiSettings.testOK(store, s.polish))
        AiSettings.clearTest(store, saved)
        assertTrue(s.polishUsable(store))
    }
}

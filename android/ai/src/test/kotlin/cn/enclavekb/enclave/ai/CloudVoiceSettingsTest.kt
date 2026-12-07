package cn.enclavekb.enclave.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudVoiceSettingsTest {
    @Test
    fun localUnlessCloudAndKey() {
        val store = MemoryAiStore()
        val secrets = MemorySecretStore()
        assertNull(CloudVoiceSettings.active(store, secrets))
        CloudVoiceSettings.setCloud(store, true)
        // 选了云端但没 Key：仍用本地。
        assertNull(CloudVoiceSettings.active(store, secrets))
        secrets.set(KeyAccounts.VOICE, "sk-test")
        // 没同意过这个地址：仍用本地。
        assertNull(CloudVoiceSettings.active(store, secrets))
        CloudVoiceSettings.grant(store, CloudVoiceSettings.config(store))
        assertEquals("dashscope.aliyuncs.com", CloudVoiceSettings.endpoint(CloudVoiceSettings.config(store)))
        val (config, key) = CloudVoiceSettings.active(store, secrets)!!
        assertEquals("sk-test", key)
        assertEquals(CloudVoiceProvider.BAILIAN_FLASH, config.provider)
        assertEquals("qwen-audio-3.1-asr-flash-message", config.effectiveModel)
        // 换成新加坡站：地址变了，要再同意一次。
        CloudVoiceSettings.save(store, CloudVoiceConfig(CloudVoiceProvider.BAILIAN_FLASH, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", ""))
        assertNull(CloudVoiceSettings.active(store, secrets))
        CloudVoiceSettings.save(store, CloudVoiceConfig(CloudVoiceProvider.BAILIAN_REALTIME, " ", ""))
        assertEquals("fun-asr-realtime", CloudVoiceSettings.config(store).effectiveModel)
        assertEquals("wss://dashscope.aliyuncs.com/api-ws/v1/inference", CloudVoiceSettings.config(store).effectiveBaseURL)
        CloudVoiceSettings.setCloud(store, false)
        assertNull(CloudVoiceSettings.active(store, secrets))
    }
}

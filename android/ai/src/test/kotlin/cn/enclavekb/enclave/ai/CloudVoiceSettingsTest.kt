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
        val (config, key) = CloudVoiceSettings.active(store, secrets)!!
        assertEquals("sk-test", key)
        assertEquals(CloudVoiceProvider.BAILIAN_FLASH, config.provider)
        assertEquals("qwen-audio-3.1-asr-flash-message", config.effectiveModel)
        CloudVoiceSettings.save(store, CloudVoiceConfig(CloudVoiceProvider.BAILIAN_REALTIME, " ", ""))
        assertEquals("fun-asr-realtime", CloudVoiceSettings.config(store).effectiveModel)
        assertEquals("wss://dashscope.aliyuncs.com/api-ws/v1/inference", CloudVoiceSettings.config(store).effectiveBaseURL)
        CloudVoiceSettings.setCloud(store, false)
        assertNull(CloudVoiceSettings.active(store, secrets))
    }
}

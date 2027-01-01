package cn.enclavekb.enclave.aiapp

import org.junit.Assert.*
import org.junit.Test

class ProviderGuideTest {
    @Test fun requiresExplicitTemplateRegionAndExactHostAndPath() {
        assertEquals(7, ProviderGuide.entries.size)
        for (guide in ProviderGuide.entries) {
            val raw = guide.template.raw
            val side = guide.side.name
            val endpoint = guide.template.endpoints.single { it.side == guide.side }
            assertEquals(guide, ProviderGuide.match(raw, side, endpoint.url))
            assertEquals(guide, ProviderGuide.match(raw, side, endpoint.url + "/"))
            assertNull(ProviderGuide.match(null, side, endpoint.url))
            assertNull(ProviderGuide.match(raw, null, endpoint.url))
            assertNull(ProviderGuide.match(ConfigTemplate.CUSTOM.raw, side, endpoint.url))
            val host = guide.address.substringBefore('/')
            for (invalid in listOf(endpoint.url + "/extra", endpoint.url + "?x=y", endpoint.url + "#x",
                endpoint.url.replace("https://", "http://"), endpoint.url.replace(host, "$host:8443"),
                endpoint.url.replace(host, "$host.example.invalid"), "https://example.invalid/$host",
                endpoint.url.replace("https://", "https://example@"))) {
                assertNull(ProviderGuide.match(raw, side, invalid))
            }
            assertTrue(guide.help.startsWith("https://"))
            assertFalse('?' in guide.help)
        }
        val changed = ProviderGuide.storedTemplate(ConfigTemplate.KIMI.raw, "CHINA",
            ConfigTemplate.KIMI_GLOBAL, ConfigTemplate.KIMI)
        assertEquals(ConfigTemplate.CUSTOM.raw, changed)
        assertNull(ProviderGuide.existing(changed, ConfigTemplate.KIMI_GLOBAL))
        assertNull(ProviderGuide.match(ConfigTemplate.QWEN_AI.raw, "CHINA", ConfigTemplate.QWEN_CHINA))
        assertNull(ProviderGuide.match(ConfigTemplate.KIMI.raw, "GLOBAL", ConfigTemplate.KIMI_CHINA))
    }
}

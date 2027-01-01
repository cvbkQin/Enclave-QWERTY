package cn.enclavekb.enclave.ai

import org.junit.Assert.*
import org.junit.Test

class ModelOptionsTest {
    private val custom = AiConfig("https://models.example.test", "manual-model", 0.4, 512)

    @Test fun fullListSearchPreservesServiceOrderAndCurrent() {
        val all = (1..120).map { "Model-$it" }
        assertEquals(all, ModelOptions.search(all + all, "", ""))
        assertEquals("Model-61", ModelOptions.search(all, "", "  mOdel-61 ").single())
        assertEquals("Model-119", ModelOptions.search(all, "Model-119", "model-1").first())
        assertTrue(ModelOptions.search(all, "Model-60", "missing").isEmpty())
        assertEquals(custom, ModelOptions.validate(custom, "0.40", "512").config)
    }

    @Test fun rejectInvalidInputWithoutClampingOrChangingExistingValues() {
        for (t in listOf("", "-0.1", ".05", "0.15", "NaN", "Infinity", "1.500000000000001", "1.6", "1e0")) {
            assertEquals(setOf(ModelOptions.Invalid.TEMPERATURE), ModelOptions.validate(custom, t, "256").errors)
        }
        for (tokens in listOf("0", "255", "257", "8193", "1.0", "abc", "2147483648")) {
            assertNull(ModelOptions.validate(custom, "0.3", tokens).config)
        }
        assertEquals(2, ModelOptions.validate(custom, "x", "x").errors.size)
        for (t in 0..15) for (n in 1..32) {
            val cfg = checkNotNull(ModelOptions.validate(custom, (t / 10.0).toString(), (n * 256).toString()).config)
            assertEquals(t / 10.0, cfg.temperature, 0.0)
            assertEquals(n * 256, cfg.maxTokens)
        }
        val fixed = custom.copy(baseURL = "https://moonshot.example.test", model = "kimi-k2")
        assertEquals(fixed, ModelOptions.validate(fixed, "ignored", "512").config)
        assertNull(ModelOptions.validate(fixed, "ignored", "1").config)
    }
}

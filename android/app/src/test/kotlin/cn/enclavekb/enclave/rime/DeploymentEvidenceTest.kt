package cn.enclavekb.enclave.rime

import cn.enclavekb.enclave.dicts.GrammarModel
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DeploymentEvidenceTest {
    @Test fun twoSchemasIndexesAndGrammarMustAgree() {
        val dir = kotlin.io.path.createTempDirectory("schema").toFile()
        try {
            fun index(id: String, kind: String) {
                File(dir, "$id.${kind.lowercase()}.bin").writeBytes("Rime::$kind/1".toByteArray().copyOf(64))
            }
            fun schema(id: String, model: Boolean) {
                val config = "schema:\n  schema_id: $id\n"
                File(dir, "$id.schema.yaml").writeText(if (model) GrammarModel.patchSchema(config) else config)
            }
            File(dir, "default.yaml").writeText("schema_list:\n  - schema: enclave\n  - schema: enclave_t9")
            index("enclave", "Table")
            index("enclave", "Prism")
            schema("enclave", false)
            assertFalse(DeploymentEvidence.valid(dir, false))
            index("enclave_t9", "Prism")
            schema("enclave_t9", false)
            assertTrue(DeploymentEvidence.valid(dir, false))
            assertFalse(DeploymentEvidence.valid(dir, true))
            schema("enclave", true)
            assertFalse(DeploymentEvidence.valid(dir, true))
            schema("enclave_t9", true)
            assertTrue(DeploymentEvidence.valid(dir, true))
            assertFalse(DeploymentEvidence.valid(dir, false))
            File(dir, "enclave_t9.prism.bin").writeBytes(ByteArray(64))
            assertFalse(DeploymentEvidence.valid(dir, true))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun modelReplacementAndOffAreDifferentTargets() {
        val a = DeploymentEvidence.modelTag(true, 123, 100, 500)
        assertNotEquals(a, DeploymentEvidence.modelTag(true, 123, 100, 501))
        assertNotEquals(a, DeploymentEvidence.modelTag(true, 124, 100, 500))
        assertNotEquals(a, DeploymentEvidence.modelTag(true, 123, 101, 500))
        assertEquals("", DeploymentEvidence.modelTag(false, 123, 100, 500))
    }

    @Test fun warningUsesRunClockAndNeverRestartsFromANewStep() {
        val state = DeploymentProgress(DeploymentProgress.Stage.CHECK, 2_000, 121_000, DeploymentProgress.Reason.NORMAL)
        assertFalse(state.slow(121_999))
        assertTrue(state.slow(122_000))
        assertEquals(1L, state.stepElapsed(122_000))
        assertFalse(state.copy(started = 122_000, stepStarted = 122_000).slow(122_001))
    }

    @Test fun retryRequiresKnownStoppedFailureOrInterruption() {
        assertEquals(DeploymentStatus.INITIAL, DeploymentStatus.resolve(false, null, false, false))
        assertFalse(DeploymentStatus.INITIAL.canRetry)
        assertFalse(DeploymentStatus.resolve(false, false, true, false).canRetry)
        assertFalse(DeploymentStatus.resolve(false, null, false, true).canRetry)
        assertTrue(DeploymentStatus.resolve(false, true, true, false).canRetry)
        assertTrue(DeploymentStatus.resolve(false, null, true, false).canRetry)
        for (failure in listOf(null, false, true)) {
            assertEquals(DeploymentStatus.BUSY, DeploymentStatus.resolve(true, failure, true, false))
        }
    }

    @Test fun repeatedTapsAndAutomaticFollowUpBlockManualDeployment() {
        val requests = DeployRequests()
        assertTrue(requests.tryManual())
        repeat(12) { assertFalse(requests.tryManual()) }
        requests.startAutomatic()
        requests.finish()
        assertFalse(requests.tryManual())
        requests.finish()
        assertTrue(requests.tryManual())
        requests.finish()
        assertEquals(0, requests.running.value)
    }
}

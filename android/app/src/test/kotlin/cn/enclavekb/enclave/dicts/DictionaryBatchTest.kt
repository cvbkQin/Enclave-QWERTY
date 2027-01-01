package cn.enclavekb.enclave.dicts

import org.junit.Assert.*
import org.junit.Test

class DictionaryBatchTest {
    private val input = listOf("A","A","B","C","busy","installed","missing")
    private val plan = DictionaryBatch.plan(input, setOf("installed"), setOf("busy"), { it }) { it != "missing" }

    @Test fun orderDeduplicatedAndFailureStopsBeforeThird() {
        assertEquals(listOf("A","B","C"), plan)
        val task = DictionaryBatch(plan)
        val calls = mutableListOf<String>()
        val done = mutableListOf<String>()
        val result = task.run({ true }) { item, index, valid ->
            assertEquals(index, done.size)
            assertTrue(valid())
            calls += item
            if (item == "B") throw java.io.IOException("test")
            done += item
        }
        assertEquals(DictionaryBatch.Result.FAILED, result)
        assertEquals(listOf("A","B"), calls)
        assertEquals(listOf("A"), done)
        assertEquals(DictionaryBatch.Result.DUPLICATE, task.run({ true }) { _, _, _ -> fail() })
    }

    @Test fun cancellationAndPolicyChangesIgnoreLateWrites() {
        for (mode in listOf("cancel", "withdraw", "success")) {
            var policy = 1
            val task = DictionaryBatch(plan)
            val done = mutableListOf<String>()
            val result = task.run({ policy == 1 }) { item, _, valid ->
                if (item == "B") {
                    if (mode == "cancel") task.cancel()
                    if (mode == "withdraw") policy = 2
                }
                if (valid()) done += item
            }
            assertEquals(if (mode == "success") DictionaryBatch.Result.DONE else DictionaryBatch.Result.CANCELLED, result)
            assertEquals(if (mode == "success") plan else listOf("A"), done)
        }
        val batch = BatchStatus("demo", plan)
        assertTrue(batch.queued("C"))
        assertFalse(batch.copy(failed = true).queued("C"))
    }
}

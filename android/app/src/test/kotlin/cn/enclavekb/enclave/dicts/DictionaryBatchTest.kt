package cn.enclavekb.enclave.dicts

import org.junit.Assert.*
import org.junit.Test

class DictionaryBatchTest {
    private val input = listOf("A","A","B","C","busy","installed","missing")
    private val plan = DictionaryBatch.plan(input, setOf("installed"), setOf("busy"), { it }) { it != "missing" }

    @Test fun placeholderCannotMaskTheActualSingleOrBatchedSource() {
        val seed = ExtDictCatalog.fallback.dicts.first()
        val missing = seed.copy(id = "A", name = ExtDictCatalog.Text("placeholder"), family = "gongye", url = null)
        val actual = missing.copy(name = ExtDictCatalog.Text("A online"), url = "a.yaml", size = 5)
        val b = actual.copy(id = "B", url = "b.yaml", size = 7)
        val catalog = ExtDictCatalog(listOf(missing, actual, b, actual))
        assertEquals(listOf(actual, b), catalog.effectiveItems)
        assertSame(actual, catalog.itemFor("A"))
        assertEquals(12L, catalog.effectiveItems.sumOf { it.size })
        assertEquals(listOf(actual), DictionaryBatch.plan(catalog.effectiveItems,
            setOf("B"), emptySet(), { it.id }) { it.downloadable })
        assertTrue(catalog.itemFor("A")!!.downloadable)
        for (url in listOf("  ", "", "bad path", null)) {
            val invalid = missing.copy(url = url)
            val none = ExtDictCatalog(listOf(invalid, missing))
            assertFalse(none.itemFor("A")!!.downloadable)
            assertEquals(invalid, none.itemFor("A"))
            assertEquals(actual, ExtDictCatalog(listOf(invalid, actual)).itemFor("A"))
            assertTrue(DictionaryBatch.plan(none.effectiveItems, emptySet(), emptySet(),
                { it.id }) { it.downloadable }.isEmpty())
        }
    }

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

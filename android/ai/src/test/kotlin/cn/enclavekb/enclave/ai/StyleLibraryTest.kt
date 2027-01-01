package cn.enclavekb.enclave.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class StyleLibraryTest {
    @Test fun moveKeepsSelectionEvenWithoutAnExplicitId() {
        for (answer in listOf(true, false)) for (explicit in listOf(true, false)) {
            val defaults = StyleLibrary.presets(answer)
            val ids = defaults.map { it.id }
            val pins = ids.take(3).reversed()
            val key = if (answer) "selectedAnswerStyleID" else "selectedStyleID"
            val original = AiSettings(JsonObject(buildMap {
                put("pinnedStyleIDs", AiSettings.idsJson(pins))
                if (explicit) put(key, JsonPrimitive(ids.last()))
            }))
            val moved = StyleLibrary.moved(ids, ids.first(), 1)
            val after = AiSettings(checkNotNull(StyleLibrary.reordered(original, answer, moved)))
            assertEquals(if (explicit) ids.last() else ids.first(),
                (if (answer) after.selectedAnswerStyle else after.selectedStyle)?.id)
            assertEquals(pins, after.pinnedStyleIDs)
            assertEquals(moved, StyleLibrary.group(after, answer).map { it.id })
            assertEquals(StyleLibrary.group(original, !answer), StyleLibrary.group(after, !answer))
            assertEquals(ids, StyleLibrary.moved(ids, ids.first(), -1))
            assertNull(StyleLibrary.reordered(original, answer, ids.dropLast(1)))
        }
    }

    @Test fun rearrangingOldNamesNeverTriggersLegacyMigration() {
        val exact = StylePreset.legacyDefaults.first().mapIndexed { index, pair -> StylePreset("old-$index", pair.first, pair.second) }
        val legacy = AiSettings(JsonObject(mapOf("styles" to AiSettings.stylesJson(exact))))
        assertEquals(StylePreset.defaults, legacy.styles)
        val oldOrder = listOf(exact[1], exact[0], exact[2])
        val original = AiSettings(JsonObject(mapOf("styles" to AiSettings.stylesJson(oldOrder),
            "pinnedStyleIDs" to AiSettings.idsJson(listOf("old-2", "old-1")))))
        val moved = AiSettings(checkNotNull(StyleLibrary.reordered(original, false, exact.map { it.id })))
        assertEquals(exact, moved.styles)
        assertEquals("old-1", moved.selectedStyle?.id)
        assertEquals(original.pinnedStyleIDs, moved.pinnedStyleIDs)
        val restored = AiSettings(StyleLibrary.restore(moved, false, StylePreset.defaults.first().id))
        assertEquals(exact, restored.styles.take(3))
        assertEquals("old-1", restored.selectedStyle?.id)
    }

    @Test fun restoringDuringSortPreservesNewItemAndTheDraftInBothGroups() {
        for (answer in listOf(true, false)) {
            val defaults = StyleLibrary.presets(answer)
            val existing = defaults.dropLast(1)
            val draft = existing.reversed().map { it.id }
            val key = if (answer) "answerStyles" else "styles"
            val saved = AiSettings(JsonObject(mapOf(key to AiSettings.stylesJson(existing))))
            val added = AiSettings(StyleLibrary.restore(saved, answer, defaults.last().id))
            val result = AiSettings(checkNotNull(StyleLibrary.mergeOrder(added, answer, draft)))
            assertEquals(existing.reversed() + defaults.last(), StyleLibrary.group(result, answer))
            assertEquals(existing.first().id, (if (answer) result.selectedAnswerStyle else result.selectedStyle)?.id)
            assertTrue(StyleLibrary.missing(result, answer).isEmpty())
        }
    }

    @Test fun restoreIsByIdNotNameAndWeeklyCountsAreIndependent() {
        val store = MemoryAiStore()
        for (answer in listOf(false, true)) {
            val group = StyleLibrary.presets(answer)
            val old = group.first()
            val other = old.copy(id = "custom", prompt = "manual")
            val key = if (answer) "answerStyles" else "styles"
            val before = AiSettings(JsonObject(mapOf(key to AiSettings.stylesJson(listOf(other) + group.drop(1)))))
            val after = AiSettings(StyleLibrary.restore(before, answer, old.id))
            assertEquals(listOf(other) + group.drop(1) + old, StyleLibrary.group(after, answer))
            assertEquals(after.json, StyleLibrary.restore(after, answer, old.id))
            assertNull(StyleLibrary.preset("custom", answer))
            assertEquals(0, StyleLibrary.weekly(store, answer, old.id))
            DailyStats.add(store, if (answer) DailyStats.answerStyle(old.id) else DailyStats.polishStyle(old.id))
            assertEquals(1, StyleLibrary.weekly(store, answer, old.id))
            assertEquals(0, StyleLibrary.weekly(store, !answer, old.id))
        }
    }
}

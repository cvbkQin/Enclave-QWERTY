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

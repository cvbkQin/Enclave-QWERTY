package cn.enclavekb.enclave.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object StyleLibrary {
    fun presets(answer: Boolean) = if (answer) StylePreset.answerDefaults else StylePreset.defaults
    fun preset(id: String, answer: Boolean) = presets(answer).firstOrNull { it.id == id }
    fun group(settings: AiSettings, answer: Boolean) = if (answer) settings.answerStyles else settings.styles
    fun missing(settings: AiSettings, answer: Boolean): List<StylePreset> {
        val ids = (settings.styles + settings.answerStyles).map { it.id }.toSet()
        return presets(answer).filterNot { it.id in ids }
    }

    fun moved(ids: List<String>, id: String, delta: Int): List<String> {
        val index = ids.indexOf(id)
        if (index < 0 || delta !in listOf(-1, 1) || index + delta !in ids.indices) return ids
        return ids.toMutableList().apply { add(index + delta, removeAt(index)) }
    }

    /** 只移动 ID。保留同时编辑的名称、提示词、图钉顺序和原先隐式生效的首项。 */
    fun reordered(settings: AiSettings, answer: Boolean, ids: List<String>): JsonObject? {
        val existing = group(settings, answer)
        val byId = existing.associateBy { it.id }
        if (byId.size != existing.size || ids.size != byId.size || ids.toSet() != byId.keys) return null
        return replace(settings, answer, ids.map { byId.getValue(it) })
    }

    /** 排序期间另一个页面加回的项放组尾，期间已删除的项不复活。 */
    fun mergeOrder(settings: AiSettings, answer: Boolean, ids: List<String>): JsonObject? {
        val existing = group(settings, answer).map { it.id }
        val next = ids.filter { it in existing } + existing.filter { it !in ids }
        return reordered(settings, answer, next)
    }

    fun restore(settings: AiSettings, answer: Boolean, id: String): JsonObject {
        val preset = missing(settings, answer).firstOrNull { it.id == id } ?: return settings.json
        val updated = replace(settings, answer, group(settings, answer) + preset)
        if (id !in settings.pinnedStyleIDs) return updated
        return JsonObject(updated + ("pinnedStyleIDs" to AiSettings.idsJson(settings.pinnedStyleIDs - id)))
    }

    private fun replace(settings: AiSettings, answer: Boolean, items: List<StylePreset>): JsonObject {
        val selected = if (answer) settings.selectedAnswerStyle else settings.selectedStyle
        val listKey = if (answer) "answerStyles" else "styles"
        val selectionKey = if (answer) "selectedAnswerStyleID" else "selectedStyleID"
        val result = settings.json.toMutableMap()
        result[listKey] = AiSettings.stylesJson(items)
        if (!answer) result["styleOrderManaged"] = JsonPrimitive(true)
        if (selected != null) result[selectionKey] = JsonPrimitive(selected.id)
        return JsonObject(result)
    }

    fun weekly(store: AiStore, answer: Boolean, id: String) =
        DailyStats.week(store, if (answer) DailyStats.answerStyle(id) else DailyStats.polishStyle(id))
}

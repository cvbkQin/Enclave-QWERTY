package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.settings.EnclaveSettings
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 使用最新列表新增。初始写入与状态流发布分两步完成，只有编辑页也能读到这个 ID 时才导航。 */
internal suspend fun addBeforeOpen(
    style: StylePreset,
    answer: Boolean,
    update: suspend ((EnclaveSettings) -> EnclaveSettings) -> Unit = Prefs::updateSettings,
    published: StateFlow<EnclaveSettings> = Prefs.settings,
): Boolean {
    fun styles(saved: EnclaveSettings): List<StylePreset> {
        val ai = AiSettings(saved.json)
        return if (answer) ai.answerStyles else ai.styles
    }
    return try {
        update { saved ->
            val items = styles(saved)
            // 转屏重建时复用已分配的 ID，已经落盘的一条不能重复插入。
            if (items.any { it.id == style.id }) saved
            else saved.with(if (answer) "answerStyles" else "styles", AiSettings.stylesJson(items + style))
        }
        withTimeoutOrNull(5_000) {
            published.first { saved -> styles(saved).any { it.id == style.id } }
        } != null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

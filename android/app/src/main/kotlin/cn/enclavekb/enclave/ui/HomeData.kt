package cn.enclavekb.enclave.ui

import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.aiapp.AiServices
import java.util.Calendar

/**
 * 首页摘要要的 AI 数据（iOS HomeView 的 AIStats 和接口卡状态，02 对照第 1 条）。
 *
 * 07-8 会给每天的执行次数和接口状态做成 StateFlow；那之前先从接口页的「最近 20 次」（UsageStats.recent，不含测试）
 * 数出今天、最近 7 天和本周平均耗时，只算得到最近 20 次以内的。07-8 的合进来以后，把 [stats] 和 [status] 换成读它的就行，页面不用改。
 */
object HomeAiData {
    data class Stats(val days: List<Int>, val weekMs: Long) {
        val today: Int get() = days.lastOrNull() ?: 0
        val week: Int get() = days.sum()

        /** 平均耗时，一位小数；本周没成功过时为 null。 */
        val averageSeconds: String? get() = if (week > 0) "%.1f".format(weekMs / week.toDouble() / 1000) else null
    }

    /** 润色、问答一路的连接状态。 */
    enum class Status { OK, NOT_TESTED, FAILED }

    fun stats(now: Long = System.currentTimeMillis()): Stats {
        if (!AiServices.isReady) return Stats(List(7) { 0 }, 0)
        val requests = (UsageStats.recent(AiServices.store, answer = false) + UsageStats.recent(AiServices.store, answer = true))
            .filter { it.ok && it.test != true }
        val startOfToday = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val days = IntArray(7)
        var ms = 0L
        requests.forEach { r ->
            val dayStart = Calendar.getInstance().apply {
                timeInMillis = r.atMillis
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val ago = Math.round((startOfToday - dayStart) / 86_400_000.0).toInt()
            if (ago in 0..6) {
                days[6 - ago]++
                ms += r.ms
            }
        }
        return Stats(days.toList(), ms)
    }

    /** answer：问答那一路（没单独设时和润色一样）。 */
    fun status(settings: AiSettings, answer: Boolean): Status {
        if (!AiServices.isReady) return Status.NOT_TESTED
        val config = if (answer && settings.usesAnswerEndpoint) settings.answer else settings.polish
        return when (AiSettings.testOK(AiServices.store, config)) {
            true -> Status.OK
            false -> Status.FAILED
            null -> Status.NOT_TESTED
        }
    }

    /** 设置 › 隐私 › 清除使用统计：现在的数都来自「最近 20 次」，那边已经清了；07-8 的每天次数加上后在这里一起清。 */
    fun clearStats() = Unit
}

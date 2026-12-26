package cn.enclavekb.enclave.ai

import java.time.LocalDate
import java.util.Locale
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * 按天汇总的使用次数，给 App 首页的 AI 卡用（iOS Shared/DailyStats.swift）。只在手机上，只留最近 30 天，不上传、不进备份。
 * 键名、计数名照 iOS：stats.daily 下 {"2026-12-08": {"polish.done": 3, "polish.ms": 2400}}。
 * iOS 存的是 UserDefaults 字典，这里存成一段 JSON（:ai 的存储只有字符串和开关）。
 * 日期按手机当前时区算（iOS DateFormatter 默认也是当前时区）。
 */
object DailyStats {
    const val KEY = "stats.daily"
    const val KEEP_DAYS = 30

    /** 计数名（iOS UsageStats.recordPolish）。 */
    const val POLISH_DONE = "polish.done"
    const val POLISH_MS = "polish.ms"
    const val POLISH_FAILED = "polish.failed"
    fun polishStyle(id: String) = "polish.style.$id"
    fun answerStyle(id: String) = "answer.style.$id"

    private val serializer = MapSerializer(String.serializer(), MapSerializer(String.serializer(), Int.serializer()))

    /** yyyy-MM-dd，字典序就是时间顺序。 */
    fun dayKey(date: LocalDate): String = String.format(Locale.US, "%04d-%02d-%02d", date.year, date.monthValue, date.dayOfMonth)

    fun all(store: AiStore): Map<String, Map<String, Int>> =
        store.getString(KEY)?.let { runCatching { AiJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    /** 一次加几个计数（同一天）；amount ≤ 0 的不记。写一次存储。 */
    @Synchronized
    fun add(store: AiStore, counters: Map<String, Int>, today: LocalDate = LocalDate.now()) {
        val adding = counters.filterValues { it > 0 }
        if (adding.isEmpty()) return
        val all = all(store).toMutableMap()
        val key = dayKey(today)
        val day = all[key].orEmpty().toMutableMap()
        for ((counter, amount) in adding) day[counter] = (day[counter] ?: 0) + amount
        all[key] = day
        // 只留最近 30 天（按日期字符串排，最早的先去掉）。
        for (old in all.keys.sorted().dropLast(KEEP_DAYS)) all.remove(old)
        store.putString(KEY, AiJson.encodeToString(serializer, all))
    }

    fun add(store: AiStore, counter: String, amount: Int = 1, today: LocalDate = LocalDate.now()) =
        add(store, mapOf(counter to amount), today)

    fun clear(store: AiStore) = store.putString(KEY, null)

    /** 最近 days 天这个计数每天的值（没有记录的天为 0），最早的在前，最后一个是今天。 */
    fun series(store: AiStore, counter: String, days: Int = 7, today: LocalDate = LocalDate.now()): List<Pair<LocalDate, Int>> {
        val all = all(store)
        return (days - 1 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            date to (all[dayKey(date)]?.get(counter) ?: 0)
        }
    }

    /** 最近 7 天的合计（iOS UsageStats.week）。 */
    fun week(store: AiStore, counter: String, today: LocalDate = LocalDate.now()): Int = series(store, counter, 7, today).sumOf { it.second }

    fun today(store: AiStore, counter: String, today: LocalDate = LocalDate.now()): Int = series(store, counter, 1, today).first().second
}

/**
 * 首页 AI 卡要的数（iOS HomeView 的 AIStats）：最近 7 天每天执行成功几次（所有提示词和问答，不只「润色」那条），
 * 「今天 N 次」「本周 N 次」「平均 N 秒」。
 */
data class AiStats(
    /** 最近 7 天，最早的在前，最后一个是今天。 */
    val dates: List<LocalDate>,
    val days: List<Int>,
    /** 这 7 天成功的请求一共用了多少毫秒。 */
    val weekMs: Int,
) {
    val today: Int get() = days.lastOrNull() ?: 0
    val week: Int get() = days.sum()

    /** 平均耗时，一位小数（「1.2」）；这 7 天没成功过时为 null。 */
    val averageSeconds: String?
        get() = if (week > 0) String.format(Locale.US, "%.1f", weekMs.toDouble() / week / 1000) else null

    companion object {
        fun load(store: AiStore, today: LocalDate = LocalDate.now()): AiStats {
            val series = DailyStats.series(store, DailyStats.POLISH_DONE, 7, today)
            return AiStats(series.map { it.first }, series.map { it.second }, DailyStats.week(store, DailyStats.POLISH_MS, today))
        }
    }
}

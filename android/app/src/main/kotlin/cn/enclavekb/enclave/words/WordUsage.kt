package cn.enclavekb.enclave.words

import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * 常用词上屏的次数（iOS UsageStats.wordCommitted / week）：键盘里选了常用词记一次，常用词页的「本周上屏」和每行的次数读这里。
 * 按天计数，计数名照 iOS（word.commit、word.text.<词>），只留最近 [KEEP_DAYS] 天；只在手机上，不备份、不上传。
 * 存成一段 JSON：{"2026-12-08": {"word.commit": 3, "word.text.有限公司": 2}}。纯计算的部分在 [Days]，方便单元测试。
 */
object WordUsage {
    const val COMMIT = "word.commit"
    const val KEEP_DAYS = 8

    fun wordKey(text: String) = "word.text.$text"

    /** 键盘里选了常用词（引擎线程上调，写是异步的）。 */
    fun committed(text: String, today: LocalDate = LocalDate.now()) {
        Prefs.launchEdit { prefs ->
            prefs[PrefKeys.wordUsageDaily] = Days.encode(Days.add(Days.decode(prefs[PrefKeys.wordUsageDaily]), today, listOf(COMMIT, wordKey(text))))
        }
    }

    /** 最近 7 天（含今天）的合计。 */
    fun week(counter: String, today: LocalDate = LocalDate.now()): Int = Days.week(Days.decode(Prefs.snapshot[PrefKeys.wordUsageDaily]), counter, today)

    /** 设置 › 隐私「清除使用统计」用。 */
    fun clear() = Prefs.launchEdit { it.remove(PrefKeys.wordUsageDaily) }

    object Days {
        fun decode(text: String?): Map<String, Map<String, Int>> {
            val obj = text?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return emptyMap()
            return obj.mapNotNull { (day, counts) ->
                (counts as? JsonObject)?.let { c -> day to c.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.intOrNull?.let { k to it } }.toMap() }
            }.toMap()
        }

        fun encode(days: Map<String, Map<String, Int>>): String =
            JsonObject(days.toSortedMap().mapValues { (_, c) -> JsonObject(c.mapValues { JsonPrimitive(it.value) }) }).toString()

        /** 给今天的这几个计数各加一，丢掉 [KEEP_DAYS] 天以前的。 */
        fun add(days: Map<String, Map<String, Int>>, today: LocalDate, counters: List<String>): Map<String, Map<String, Int>> {
            val key = today.toString()
            val counts = days[key].orEmpty().toMutableMap()
            for (c in counters) counts[c] = (counts[c] ?: 0) + 1
            val oldest = today.minusDays(KEEP_DAYS - 1L).toString()
            return (days + (key to counts)).filterKeys { it >= oldest }
        }

        fun week(days: Map<String, Map<String, Int>>, counter: String, today: LocalDate): Int =
            (0L until 7L).sumOf { days[today.minusDays(it).toString()]?.get(counter) ?: 0 }
    }
}

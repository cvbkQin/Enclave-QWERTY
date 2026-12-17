package cn.enclavekb.enclave.ai

import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 首页 AI 卡的按天次数、接口卡的状态（02 清单第 1 条，照 iOS HomeView / DailyStats / UsageStats）。 */
class HomeDataTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Before
    fun zh() = Loc.setLanguageTag("zh")

    private fun settings(vararg pairs: Pair<String, Any>) = AiSettings(
        JsonObject(
            pairs.associate { (k, v) ->
                k to when (v) {
                    is Boolean -> JsonPrimitive(v)
                    is Number -> JsonPrimitive(v)
                    else -> JsonPrimitive(v.toString())
                }
            },
        ),
    )

    private val deepseek = arrayOf("baseURL" to "https://api.deepseek.com", "model" to "deepseek-chat")

    private fun request(ok: Boolean, ms: Int = 800) = UsageStats.Request(ms = ms, ok = ok, error = if (ok) null else UsageStats.Failure.TIMEOUT, model = "m")

    @Test
    fun runsCountPerDayAndWeek() {
        val store = MemoryAiStore()
        UsageStats.recordRun(store, request(true, 1000), mainApi = true, styleId = "S1", today = today.minusDays(6))
        UsageStats.recordRun(store, request(true, 2000), mainApi = true, today = today)
        UsageStats.recordRun(store, request(true, 600), mainApi = false, today = today)
        UsageStats.recordRun(store, request(false), mainApi = true, today = today)
        // 8 天前的不算进本周。
        UsageStats.recordRun(store, request(true, 9000), mainApi = true, today = today.minusDays(7))
        val stats = AiStats.load(store, today)
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 2), stats.days)
        assertEquals(today, stats.dates.last())
        assertEquals(2, stats.today)
        assertEquals(3, stats.week)
        assertEquals("1.2", stats.averageSeconds)
        assertEquals(1, DailyStats.today(store, DailyStats.POLISH_FAILED, today))
        assertEquals(1, DailyStats.week(store, DailyStats.polishStyle("S1"), today))
        // 问答接口回答的进问答那份最近 20 次，润色那份有 3 次（含失败）+ 8 天前那次。
        assertEquals(1, UsageStats.recent(store, answer = true).size)
        assertEquals(4, UsageStats.recent(store, answer = false).size)
    }

    @Test
    fun keepsThirtyDaysOnlyCountsAndMs() {
        val store = MemoryAiStore()
        for (i in 0 until 40) UsageStats.recordRun(store, request(true), mainApi = true, today = today.minusDays(i.toLong()))
        val all = DailyStats.all(store)
        assertEquals(DailyStats.KEEP_DAYS, all.size)
        assertEquals("2026-11-09", all.keys.min())
        // 只记次数和耗时，没有打的字。
        assertEquals(setOf(DailyStats.POLISH_DONE, DailyStats.POLISH_MS), all.values.flatMap { it.keys }.toSet())
        UsageStats.clearStats(store)
        assertTrue(DailyStats.all(store).isEmpty())
        assertTrue(UsageStats.recent(store, answer = false).isEmpty())
        assertNull(AiStats.load(store, today).averageSeconds)
    }

    @Test
    fun apiCardNotSet() {
        val card = HomeApiCard.of(settings(), MemoryAiStore(), null, null) { it.providerName() }
        assertFalse(card.configured)
        assertEquals(HomeApiCard.StatusKind.NOT_SET, card.status.kind)
        assertEquals("未设置", card.status.text)
        assertNull(card.polish)
    }

    @Test
    fun apiCardSameAsPolishAndStatus() {
        val store = MemoryAiStore()
        val s = settings(*deepseek)
        var card = HomeApiCard.of(s, store, null, null) { it.providerName() }
        assertEquals(HomeApiCard.Line("DeepSeek", "deepseek-flash"), card.polish)
        assertNull("问答和润色用同一个", card.answer)
        assertEquals(HomeApiCard.StatusKind.UNTESTED, card.status.kind)
        assertNull(card.polishOK)
        // 测过一次（存下的结果）+ 最近一次成功 0.8 秒。
        AiSettings.recordTest(store, s.polish, true)
        UsageStats.record(store, request(true, 800), answer = false)
        card = HomeApiCard.of(s, store, null, null) { it.providerName() }
        assertEquals("deepseek-flash · 0.8 秒", card.polish?.detail)
        assertEquals(HomeApiCard.Status(HomeApiCard.StatusKind.OK, "连接正常"), card.status)
        // 这次测试中、测失败了。
        assertEquals(HomeApiCard.StatusKind.TESTING, HomeApiCard.of(s, store, HomeApiCard.Test.RUNNING, null) { it.providerName() }.status.kind)
        card = HomeApiCard.of(s, store, HomeApiCard.Test.FAILED, null) { it.providerName() }
        assertEquals(HomeApiCard.Status(HomeApiCard.StatusKind.FAILED, "连接失败"), card.status)
        assertEquals(false, card.polishOK)
    }

    @Test
    fun apiCardSeparateAnswer() {
        val store = MemoryAiStore()
        val s = settings(
            *deepseek,
            "separateAnswer" to true, "answerBaseURL" to "https://api.moonshot.cn/v1", "answerModel" to "kimi-k2",
        )
        AiSettings.recordTest(store, s.polish, true)
        var card = HomeApiCard.of(s, store, null, null) { it.providerName() }
        assertEquals(HomeApiCard.Line("Kimi", "可联网"), card.answer)
        assertEquals(HomeApiCard.StatusKind.OK, card.status.kind)
        // 问答上次失败了：哪边连不上写哪边。
        UsageStats.record(store, request(false), answer = true)
        card = HomeApiCard.of(s, store, null, null) { it.providerName() }
        assertEquals(HomeApiCard.Status(HomeApiCard.StatusKind.FAILED, "问答连接失败"), card.status)
        assertEquals("润色还是好的，不出「AI 还没连上」", true, card.polishOK)
        // 润色这次测失败了。
        card = HomeApiCard.of(s, store, HomeApiCard.Test.FAILED, HomeApiCard.Test.OK) { it.providerName() }
        assertEquals("润色连接失败", card.status.text)
    }
}

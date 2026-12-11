package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.AIHistoryEntry
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.ai.nowSeconds

/**
 * 只给 debug 包截图用（scripts/android-screenshots.sh 传 enclave.demoAi）：放一个 DeepSeek 配置（假 Key，不发请求）
 * 和几条历史记录，好截「接口页配好一个配置」「历史页有记录」。release 包里 MainActivity 不会调。
 */
object DemoData {
    fun seedAi() {
        val saved = AiServices.savedApis
        val item = saved.all.firstOrNull { it.name == "DeepSeek" }
            ?: saved.add(SavedApi(name = "DeepSeek", baseURL = "https://api.deepseek.com/v1", model = "deepseek-flash", template = ConfigTemplate.DEEPSEEK.raw), "sk-demo-not-a-real-key")
        applySavedApi(item, answer = false, test = false)
        val history = AiServices.history
        if (history.load().isNotEmpty()) return
        val now = nowSeconds()
        fun v(text: String, style: String? = null, answer: Boolean = false, message: String? = null) =
            AIHistoryEntry.Version(text = text, style = style, provider = "DeepSeek", at = now, answer = answer.takeIf { it }, message = message)
        listOf(
            AIHistoryEntry("demo-1", AIHistoryEntry.Kind.POLISH, now - 120, "那个文件我看了一下大概没啥问题就是第三页有个数好像不太对你再看看", "",
                listOf(v("文件我看过了，整体没问题，就是第三页有个数字好像不太对，麻烦你再核对一下。", style = "正式").copy(use = AIHistoryEntry.Use.REPLACED))),
            AIHistoryEntry("demo-2", AIHistoryEntry.Kind.ANSWER, now - 3600, "“看看”和“看一下”有区别吗", "",
                listOf(v("意思差不多。「看看」更随意；「看一下」稍客气，像请对方花点时间。回领导用「看一下」更稳妥。", style = "直击要害", answer = true))),
            AIHistoryEntry("demo-3", AIHistoryEntry.Kind.REPLY, now - 86_400, "周末有空一起吃饭吗？", "",
                listOf(v("好呀，周六中午可以吗？你定地方，我都行。", style = "口语", message = "周末有空一起吃饭吗？"))),
            AIHistoryEntry("demo-4", AIHistoryEntry.Kind.POLISH, now - 3 * 86_400, "明天的会改到下午三点了大家注意一下", "",
                listOf(v("通知：明天的会议改到下午三点，请大家留意时间。", style = "正式"))),
        ).reversed().forEach(history::record)
    }

    /**
     * 「最近 20 次」的示例（02 复查 #252、#254：AI 页那一行两行加小柱、最近 20 次那页）：14 次，前 4 次在昨天；
     * 2 次慢（橙）、2 次失败（红），1 次联网、1 次测试连接，其余成功（绿）。成功 12 次，平均 1.6 秒，最慢 4.2 秒。
     * [mixed] 为 false 时清掉，别带到后面的截图。
     */
    fun seedRecent(mixed: Boolean) {
        val store = AiServices.store
        UsageStats.clear(store, answer = false)
        if (!mixed) return
        val now = System.currentTimeMillis() / 1000.0 - UsageStats.REFERENCE_OFFSET
        fun ok(ms: Int, web: Int? = null, test: Boolean = false) =
            UsageStats.Request(ms = ms, ok = true, styleName = if (test) null else "正式", model = "deepseek-flash", webSearchMs = web, test = test.takeIf { it })
        fun failed(ms: Int, error: String) = UsageStats.Request(ms = ms, ok = false, error = error, styleName = "正式", model = "deepseek-flash")
        val runs = listOf(
            ok(820), ok(1150), ok(940), ok(3600),
            ok(1020), failed(15000, UsageStats.Failure.TIMEOUT), ok(2900, web = 1800), ok(880), ok(4200), ok(990),
            ok(1100), failed(600, UsageStats.Failure.NETWORK), ok(1050, test = true), ok(960),
        )
        runs.forEachIndexed { i, r ->
            val at = now - (runs.size - i) * 600.0 - (if (i < 4) 86_400.0 else 0.0)
            UsageStats.record(store, r.copy(at = at), answer = false)
        }
    }
}

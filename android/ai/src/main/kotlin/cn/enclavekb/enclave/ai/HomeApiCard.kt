package cn.enclavekb.enclave.ai

import java.util.Locale

/**
 * 首页接口卡要的内容（iOS App/HomeView.swift 的 apiCard、polishDetail、answerDetail、modelStatus）：
 * 润色、问答各一行「服务商 · 模型」，右上角连接状态。纯数据，App 的 HomeAi 把它和 AI 卡的次数一起做成 StateFlow。
 */
data class HomeApiCard(
    /** 润色接口的地址和模型都填了（iOS settings.isConfigured）。没填时界面写「还没设置」「填好 API Key 才能用 AI」。 */
    val configured: Boolean,
    /** 润色那行；没设置时为 null。 */
    val polish: Line?,
    /** 问答那行；没设置、或问答和润色用同一个接口时为 null（界面写 [sameAsPolish]）。 */
    val answer: Line?,
    val status: Status,
    /** 润色接口连不连得上：这次测的结果，没测过看上次存下的；从没测过为 null。首页「AI 还没连上」卡看它是不是 false。 */
    val polishOK: Boolean? = null,
) {
    /** provider：服务商（存过配置的写配置名）；detail：灰字，润色「模型 · 0.8 秒」，问答「可联网 · 1.4 秒」。 */
    data class Line(val provider: String, val detail: String)

    enum class StatusKind {
        /** 未设置：灰字，没有圆点。 */
        NOT_SET,
        /** 正在测试：橙色。 */
        TESTING,
        /** 连接正常：绿点。 */
        OK,
        /** 连接失败 / 润色连接失败 / 问答连接失败：红点。 */
        FAILED,
        /** 还没测试：灰字，没有圆点。 */
        UNTESTED,
    }

    data class Status(val kind: StatusKind, val text: String)

    /** 接口页「测试连接」这会儿的结果（App 的 ApiTest.states）；没测过为 null，看存下来的测试结果。 */
    enum class Test { RUNNING, OK, FAILED }

    companion object {
        val sameAsPolish: String get() = L("和润色用同一个", "Same as Polish", "整えると同じ")

        /**
         * polishTest、answerTest：这次打开 App 后测的结果（问答只在单独设了问答接口时有）。
         * providerName：服务商名字（App 里存过的配置写配置名，iOS ProviderName.of(baseURL, model:)）。
         */
        fun of(settings: AiSettings, store: AiStore, polishTest: Test?, answerTest: Test?, providerName: (AiConfig) -> String): HomeApiCard {
            val polishConfig = settings.polish
            if (!polishConfig.isConfigured) {
                return HomeApiCard(false, null, null, Status(StatusKind.NOT_SET, L("未设置", "Not set up", "未設定")))
            }
            val lastPolish = UsageStats.recent(store, answer = false).lastOrNull()
            val lastAnswer = UsageStats.recent(store, answer = true).lastOrNull()
            val separate = settings.usesAnswerEndpoint
            val polishLine = Line(
                providerName(polishConfig),
                listOfNotNull(polishConfig.model, lastPolish?.takeIf { it.ok }?.let { seconds(it.ms) }).joinToString(" · "),
            )
            val answerLine = if (separate) {
                Line(
                    providerName(settings.answer),
                    listOfNotNull(
                        if (settings.availableAnswerSearch(store) != null) L("可联网", "Web search", "検索可") else L("不联网", "No web search", "検索なし"),
                        lastAnswer?.takeIf { it.ok }?.let { seconds(it.ms) },
                    ).joinToString(" · "),
                )
            } else null
            val polishOK = when (polishTest) {
                Test.OK -> true
                Test.FAILED -> false
                else -> AiSettings.testOK(store, polishConfig)
            }
            return HomeApiCard(true, polishLine, answerLine, status(separate, polishTest, answerTest, polishOK, lastAnswer), polishOK)
        }

        /** 测试过才知道连不连得上；问答单独配了接口时两边都看，哪边连不上写哪边。 */
        private fun status(separate: Boolean, polishTest: Test?, answerTest: Test?, polishOK: Boolean?, lastAnswer: UsageStats.Request?): Status {
            if (polishTest == Test.RUNNING || (separate && answerTest == Test.RUNNING)) {
                return Status(StatusKind.TESTING, L("正在测试", "Testing", "テスト中"))
            }
            if (polishOK == false) {
                return Status(
                    StatusKind.FAILED,
                    if (separate) L("润色连接失败", "Polish failed", "整える接続失敗") else L("连接失败", "Connection failed", "接続失敗"),
                )
            }
            if (separate) {
                val answerFailed = when (answerTest) {
                    Test.FAILED -> true
                    null -> lastAnswer?.ok == false
                    else -> false
                }
                if (answerFailed) return Status(StatusKind.FAILED, L("问答连接失败", "Q&A failed", "質問接続失敗"))
            }
            return if (polishOK == true) Status(StatusKind.OK, L("连接正常", "Connected", "接続済み"))
            else Status(StatusKind.UNTESTED, L("还没测试", "Not tested", "未テスト"))
        }

        /** 「0.8 秒」。 */
        fun seconds(ms: Int): String {
            val value = String.format(Locale.US, "%.1f", ms / 1000.0)
            return L("$value 秒", "$value s", "$value 秒")
        }
    }
}

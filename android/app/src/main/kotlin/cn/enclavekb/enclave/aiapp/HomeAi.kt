package cn.enclavekb.enclave.aiapp

import androidx.compose.runtime.snapshotFlow
import cn.enclavekb.enclave.ai.AiStats
import cn.enclavekb.enclave.ai.HomeApiCard
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.ResumeTick
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/**
 * 首页的 AI 卡和接口卡要的数据（02 清单第 1 条，照 iOS App/HomeView.swift 的 Dashboard），给首页（07-10）直接收：
 *
 * ```
 * val ai by HomeAi.state.collectAsState()
 * ai.stats.today / ai.stats.week / ai.stats.averageSeconds / ai.stats.days（7 天柱状图，最后一天是今天）
 * ai.api.configured / ai.api.polish / ai.api.answer（null 时写 HomeApiCard.sameAsPolish）/ ai.api.status
 * ai.needsSetup（「AI 还没连上」卡；iOS 还要求同意了隐私政策，首页自己再 && 上）
 * ```
 *
 * 键盘执行完一次（[cn.enclavekb.enclave.ai.UsageStats.recordRun]）、接口页测试连接、改了接口设置，都会写设置存储，这里跟着变；
 * App 回到前台（[ResumeTick]）再算一次，过了零点「今天」换成新的一天。
 */
object HomeAi {
    data class Summary(
        /** AI 卡：今天 N 次、最近 7 天、本周 N 次 · 平均 N 秒。 */
        val stats: AiStats,
        /** 接口卡：润色、问答两行和右上角的连接状态。 */
        val api: HomeApiCard,
        /**
         * 「AI 还没连上」卡（iOS needsAISetup，不含隐私同意那一半）：润色接口没配好，或者上次测试失败。测试通过后就不显示。
         */
        val needsSetup: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 现在的值（不等 StateFlow），首页第一帧、测试用。AiServices 没初始化时（不会发生，Application 里就初始化了）给空的。 */
    fun load(today: LocalDate = LocalDate.now()): Summary {
        if (!AiServices.isReady) {
            val empty = AiStats((6 downTo 0).map { today.minusDays(it.toLong()) }, List(7) { 0 }, 0)
            val api = HomeApiCard(false, null, null, HomeApiCard.Status(HomeApiCard.StatusKind.NOT_SET, ""))
            return Summary(empty, api, true)
        }
        val settings = AiServices.settings
        val store = AiServices.store
        val api = HomeApiCard.of(
            settings, store,
            polishTest = test(ApiTest.states[false]),
            answerTest = test(ApiTest.states[true]),
            providerName = ::providerName,
        )
        return Summary(AiStats.load(store, today), api, needsSetup = !api.configured || api.polishOK == false)
    }

    private fun test(state: ApiTest.State?): HomeApiCard.Test? = when (state) {
        ApiTest.State.Running -> HomeApiCard.Test.RUNNING
        is ApiTest.State.Ok -> HomeApiCard.Test.OK
        is ApiTest.State.Failed -> HomeApiCard.Test.FAILED
        null -> null
    }

    /**
     * 设置存储（次数、最近 20 次、测试结果、接口设置都在里面）、接口页的测试状态、App 回到前台，哪个变了都重算。
     * 没人收的时候 5 秒后停。
     */
    val state: StateFlow<Summary> by lazy {
        combine(
            Prefs.data,
            snapshotFlow { ApiTest.states.toMap() },
            snapshotFlow { ResumeTick.value },
        ) { _, _, _ -> load() }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), load())
    }
}

package cn.enclavekb.enclave.dicts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * 同一时间只跑一次的活（热门词库自动更新的「查一次、有新版就下」，iOS `App/SingleRun.swift`）：
 * 在跑的时候又来一次，等那次跑完、用那次的结果。
 * 例外：在跑的是自动检查、这次是手动点的「检查更新」「重试」，自动那次跑完以后 rerunForManual 说它的结果对手动的不算数
 * （流量节省模式下自动的只查不下），就按手动再跑一次（iOS bug #50）。自动那次已经下完或者已经失败，手动的就用它的结果。
 * 等着的手动请求有好几个时只多跑一次：先轮到的那个开跑，其余的跟着它。
 *
 * 活在 [scope] 里跑：发起的那一方（比如离开了页面）被取消，只是它不等了，活照样跑完，别的等着的照样拿到结果。
 * 纯逻辑，单元测试用（SingleRunTest）。
 */
class SingleRun<T>(private val scope: CoroutineScope) {
    private class Current<T>(val id: Long, val manual: Boolean, val job: Deferred<T>)

    private val lock = Any()
    private var current: Current<T>? = null
    private var nextId = 0L

    /** 有没有正在跑的。 */
    val isRunning: Boolean get() = synchronized(lock) { current?.job?.isCompleted == false }

    suspend fun run(manual: Boolean, rerunForManual: (T) -> Boolean, body: suspend () -> T): T {
        while (true) {
            val (running, mine) = synchronized(lock) { claim(manual, body) }
            if (mine != null) {
                mine.job.start()
                return mine.job.await()
            }
            val result = running!!.job.await()
            if (!manual || running.manual || !rerunForManual(result)) return result
            // 自动的跑完了、结果对手动的不算数：按手动的再来一次（几个手动的同时等着时，先轮到的开跑，其余的等它）。
        }
    }

    /** 在锁里调：有在跑的就返回（它, null）；没有就建一个新的（还没开始跑）返回（null, 新的）。 */
    private fun claim(manual: Boolean, body: suspend () -> T): Pair<Current<T>?, Current<T>?> {
        current?.takeIf { !it.job.isCompleted }?.let { return it to null }
        val id = ++nextId
        val job = scope.async(start = CoroutineStart.LAZY) { body() }
        // 跑完就清：等着的请求醒来看到的就是「没在跑」，不会再等一遍已经跑完的这次。
        job.invokeOnCompletion { synchronized(lock) { if (current?.id == id) current = null } }
        val created = Current(id, manual, job)
        current = created
        return null to created
    }
}

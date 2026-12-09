package cn.enclavekb.enclave.dicts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS bug #50（0.98 审查 R2）照 iOS `Tests/SingleRunTests.swift`：热门词库自动检查正在跑时点「检查更新」「重试」，
 * 自动那次因为流量节省没下（这里的结果 false），要等它跑完再按手动跑一次，不能直接拿它的结果。
 * 自动那次下完了（true），手动的就用它的结果。其余情况照旧：在跑的时候再来一次，用那次的结果。
 * 安卓原来没有「同时只跑一次」，自动的和手动的会同时下同一个词库。
 */
class SingleRunTest {
    private val rerun: (Boolean) -> Boolean = { !it }

    /** 让已经排上的协程都走到它们第一个等待的地方。 */
    private suspend fun settle() = repeat(50) { yield() }

    private fun CoroutineScope.start(runs: SingleRun<Boolean>, manual: Boolean, body: suspend () -> Boolean) =
        async { runs.run(manual, rerun, body) }

    @Test fun manualWhileAutoRunningRunsAgainAfterIt() = runBlocking {
        val runs = SingleRun<Boolean>(this)
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val auto = start(runs, manual = false) { calls += "auto"; gate.await(); false }
        settle()
        val manual = start(runs, manual = true) { calls += "manual"; true }
        settle()
        // 自动的还没跑完：手动的在等，还没开跑。
        assertEquals(listOf("auto"), calls)
        gate.complete(Unit)
        assertFalse(auto.await())
        // 手动的拿到的是自己那次的结果，不是自动那次的。
        assertTrue(manual.await())
        assertEquals(listOf("auto", "manual"), calls)
        assertFalse(runs.isRunning)
    }

    @Test fun severalManualsWhileAutoRunningRunOnce() = runBlocking {
        val runs = SingleRun<Boolean>(this)
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val auto = start(runs, manual = false) { calls += "auto"; gate.await(); false }
        settle()
        val first = start(runs, manual = true) { calls += "manual"; true }
        val second = start(runs, manual = true) { calls += "manual"; true }
        settle()
        gate.complete(Unit)
        auto.await()
        assertTrue(first.await())
        assertTrue(second.await())
        assertEquals(listOf("auto", "manual"), calls)
        assertFalse(runs.isRunning)
    }

    @Test fun manualWhileAutoSucceedsUsesItsResult() = runBlocking {
        // 自动那次下完了（true）：手动的不再多拉一次清单，用它的结果。
        val runs = SingleRun<Boolean>(this)
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val auto = start(runs, manual = false) { calls += "auto"; gate.await(); true }
        settle()
        val manual = start(runs, manual = true) { calls += "manual"; false }
        settle()
        gate.complete(Unit)
        auto.await()
        assertTrue(manual.await())
        assertEquals(listOf("auto"), calls)
        assertFalse(runs.isRunning)
    }

    @Test fun otherOverlapsShareTheRunningResult() = runBlocking {
        // 自动碰上自动、手动碰上手动、手动在跑时来了自动的：都只跑一次，第二个拿第一个的结果。
        for ((firstManual, secondManual) in listOf(false to false, true to true, true to false)) {
            val runs = SingleRun<Boolean>(this)
            val gate = CompletableDeferred<Unit>()
            val calls = mutableListOf<String>()
            val first = start(runs, firstManual) { calls += "first"; gate.await(); true }
            settle()
            val second = start(runs, secondManual) { calls += "second"; false }
            settle()
            gate.complete(Unit)
            val case = "first manual $firstManual, second manual $secondManual"
            assertTrue(case, first.await())
            assertTrue(case, second.await())
            assertEquals(case, listOf("first"), calls)
            assertFalse(case, runs.isRunning)
        }
    }

    @Test fun runsAgainAfterFinishing() = runBlocking {
        // 跑完以后再来：照常再跑。
        val runs = SingleRun<Boolean>(this)
        val calls = mutableListOf<String>()
        assertFalse(runs.run(false, rerun) { calls += "one"; false })
        assertTrue(runs.run(false, rerun) { calls += "two"; true })
        assertEquals(listOf("one", "two"), calls)
    }

    @Test fun outcomeAndRerunRules() {
        // 有一项没下成就算失败；流量节省下自动的没下算 DEFERRED，两种 DEFERRED 手动的都要重跑。
        assertEquals(DictUpdatePolicy.Outcome.DONE, DictUpdatePolicy.outcome(failed = false, deferred = false))
        assertEquals(DictUpdatePolicy.Outcome.DEFERRED, DictUpdatePolicy.outcome(failed = false, deferred = true))
        assertEquals(DictUpdatePolicy.Outcome.FAILED, DictUpdatePolicy.outcome(failed = true, deferred = false))
        assertEquals(DictUpdatePolicy.Outcome.DEFERRED_AFTER_FAILURE, DictUpdatePolicy.outcome(failed = true, deferred = true))
        assertTrue(DictUpdatePolicy.rerunForManual(DictUpdatePolicy.Outcome.DEFERRED))
        assertTrue(DictUpdatePolicy.rerunForManual(DictUpdatePolicy.Outcome.DEFERRED_AFTER_FAILURE))
        assertFalse(DictUpdatePolicy.rerunForManual(DictUpdatePolicy.Outcome.DONE))
        assertFalse(DictUpdatePolicy.rerunForManual(DictUpdatePolicy.Outcome.FAILED))
    }
}

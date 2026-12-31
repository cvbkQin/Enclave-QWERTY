package cn.enclavekb.enclave.ai

import cn.enclavekb.enclave.ai.Withdrawal.Phase
import cn.enclavekb.enclave.ai.Withdrawal.Record
import cn.enclavekb.enclave.ai.Withdrawal.Step
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WithdrawalTest {
    private class Disk(var stored: Record = Withdrawal.EMPTY) : Withdrawal.Disk {
        var readable = true
        var fail: Phase? = null
        var threwAfterCommit = false
        var writes = 0
        override suspend fun read() = stored.takeIf { readable }
        override suspend fun replace(old: Record, new: Record) {
            writes++
            if (stored != old || new.phase == fail) throw IOException()
            stored = new
            if (threwAfterCommit) throw IOException()
        }
    }

    @Test fun failedPauseAlwaysTargetsCurrentChoiceIncludingAfterUnknownRead() = runTest {
        for ((previous, target) in listOf("a.test" to "b.test", "a.test" to null, null to "a.test")) {
            for (readable in listOf(true, false)) {
                val disk = Disk(Record("old", previous, Phase.RESTORED))
                val gate = Withdrawal(this, disk, disk.stored)
                disk.readable = readable
                disk.fail = Phase.CHOOSING
                gate.pause(target)
                assertFalse(gate.valid(gate.stamp(), target))
                runCurrent()
                if (!readable) {
                    val check = gate.state.value
                    assertEquals(Step.CHECK, check.step)
                    disk.readable = true
                    gate.retry(check)
                    runCurrent()
                    assertEquals(1, disk.writes)
                }
                val failed = gate.state.value
                assertEquals(Step.RETRY_PAUSE, failed.step)
                assertEquals(target, failed.target)
                for (host in listOf("a.test", "b.test")) {
                    assertEquals(target != null && target != host, gate.valid(gate.stamp(), host))
                }
                disk.fail = null
                gate.retry(failed)
                runCurrent()
                assertEquals(Step.CHOOSE, gate.state.value.step)
                assertEquals(target, disk.stored.address)
            }
        }
    }

    @Test fun restoreOnlyReopensNewRequestsAndNeverRevivesTheOldChoice() = runTest {
        val disk = Disk()
        val gate = Withdrawal(this, disk, disk.stored)
        val original = gate.stamp()
        gate.pause("a.test:443")
        assertFalse(gate.valid(original, "a.test:443"))
        assertTrue(gate.valid(original, "a.test:9443"))
        runCurrent()
        val stale = gate.state.value
        gate.recheck(stale)
        runCurrent()
        gate.choose(stale, true)
        assertEquals(Step.CHOOSE, gate.state.value.step)
        gate.choose(gate.state.value, false)
        runCurrent()
        assertEquals(Phase.RESTORED, disk.stored.phase)
        assertFalse(gate.valid(original, "a.test:443"))
        assertTrue(gate.valid(gate.stamp(), "a.test:443"))
        assertTrue(gate.valid(original, "a.test:9443"))
    }

    @Test fun onlyRecordedDecisionCanBeRetriedAfterRestart() = runTest {
        for (withdraw in listOf(true, false)) {
            val disk = Disk()
            val gate = Withdrawal(this, disk, disk.stored)
            gate.pause()
            runCurrent()
            val final = if (withdraw) Phase.WITHDRAWN else Phase.RESTORED
            disk.fail = final
            gate.choose(gate.state.value, withdraw)
            runCurrent()
            val restarted = Withdrawal(this, disk, disk.stored)
            val retry = restarted.state.value
            assertEquals(if (withdraw) Step.RETRY_WITHDRAW else Step.RETRY_RESTORE, retry.step)
            assertFalse(restarted.valid(restarted.stamp(), "unused.test"))
            restarted.choose(retry, !withdraw)
            assertSame(retry, restarted.state.value)
            disk.fail = null
            disk.threwAfterCommit = true
            restarted.retry(retry)
            runCurrent()
            assertEquals(final, disk.stored.phase)
            assertEquals(Step.IDLE, restarted.state.value.step)
        }
    }

    @Test fun staleResultCannotReplaceSessionAndRevocationBeforeHistoryWriteSurvivesReload() {
        val dir = kotlin.io.path.createTempDirectory("withdrawal").toFile()
        try {
            val store = MemoryAiStore()
            val history = AIHistory(java.io.File(dir, "test.json"), store)
            val queue = ArrayDeque<Runnable>()
            var allowed = "first"
            fun reopen() = SessionStore(store, history, java.util.concurrent.Executor { queue.add(it) }) { it == allowed }
            val sessions = reopen()
            val first = EditSession(EditSession.Mode.POLISH, "original").append("saved")
            val stale = first.append("late")
            val captured = sessions.revision()
            sessions.save(first)
            queue.removeFirst().run()
            assertFalse(sessions.accept(stale, captured, "first") { true })
            assertFalse(sessions.accept(stale, sessions.revision(), "first") { false })
            assertEquals(first, sessions.load())
            val accepted = EditSession(EditSession.Mode.POLISH, "second").append("second result")
            assertTrue(sessions.accept(accepted, sessions.revision(), "first") { true })
            allowed = "next"
            reopen().recover()
            queue.removeFirst().run()
            assertEquals(listOf(first.historyID), history.load().map { it.id })
            assertEquals(accepted, sessions.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun unknownWithdrawDiscardsBothOldActionsAndRecheckIsReadOnly() = runTest {
        val disk = Disk()
        val gate = Withdrawal(this, disk, disk.stored)
        gate.pause()
        runCurrent()
        val old = gate.state.value
        disk.readable = false
        gate.choose(old, true)
        runCurrent()
        assertEquals(Step.CHECK, gate.state.value.step)
        gate.choose(old, false)
        gate.choose(old, true)
        assertEquals(2, disk.writes)
        disk.readable = true
        gate.retry(gate.state.value)
        runCurrent()
        assertEquals(Step.RETRY_WITHDRAW, gate.state.value.step)
        assertEquals(2, disk.writes)
        assertFalse(gate.valid(gate.stamp(), "a.test"))
    }
}

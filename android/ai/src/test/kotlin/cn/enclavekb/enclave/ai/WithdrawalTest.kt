package cn.enclavekb.enclave.ai

import cn.enclavekb.enclave.ai.Withdrawal.Phase
import cn.enclavekb.enclave.ai.Withdrawal.Record
import cn.enclavekb.enclave.ai.Withdrawal.Step
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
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

    @Test fun higherPriorityPolicyTemporarilyBlocksEndpointDecisions() = runTest {
        val policy = Withdrawal(this, Disk(), Withdrawal.EMPTY)
        val ai = Withdrawal(this, Disk(), Withdrawal.EMPTY) { !policy.state.value.blocks(null) }
        ai.pause()
        runCurrent()
        val original = ai.state.value
        policy.pause()
        ai.choose(original, false)
        runCurrent()
        assertSame(original, ai.state.value)
        policy.choose(policy.state.value, false)
        runCurrent()
        ai.recheck(original)
        runCurrent()
        ai.choose(original, true)
        assertEquals(Step.CHOOSE, ai.state.value.step)
        ai.choose(ai.state.value, true)
        runCurrent()
        assertEquals(Phase.WITHDRAWN, ai.state.value.record.phase)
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

    @Test fun staleResultCannotReplaceSessionAndRevocationBeforeHistoryWriteSurvivesReload() = runTest {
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
            assertFalse(sessions.accept(stale, captured, "first", { true }) { fail() })
            assertFalse(sessions.accept(stale, sessions.revision(), "first", { false }) { fail() })
            assertEquals(first, sessions.load())
            val accepted = EditSession(EditSession.Mode.POLISH, "second").append("second result")
            assertTrue(sessions.accept(accepted, sessions.revision(), "first", { true }) { assertEquals(first, sessions.load()) })
            allowed = "next"
            reopen().recover()
            queue.removeFirst().run()
            assertEquals(listOf(first.historyID), history.load().map { it.id })
            assertEquals(accepted, sessions.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun queuedCommitIsNotVisibleWhilePermissionChanges() = runTest {
        val disk = MemoryAiStore()
        val queued = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val store = object : AiStore by disk {
            override suspend fun verifyResult(id: String, allowed: () -> Boolean): Boolean {
                queued.complete(Unit)
                release.await()
                return disk.verifyResult(id, allowed)
            }
        }
        val dir = kotlin.io.path.createTempDirectory("session-check").toFile()
        try {
            val history = AIHistory(java.io.File(dir, "example.json"), store)
            var allowed = true
            val sessions = SessionStore(store, history, java.util.concurrent.Executor { it.run() }) { allowed }
            val first = EditSession(EditSession.Mode.POLISH, "example").append("previous")
            sessions.save(first)
            var delivered = 0
            val late = async {
                sessions.accept(first.append("late"), sessions.revision(), "old", { true }) {
                    delivered++
                    UsageStats.recordRun(store, UsageStats.Request(1, true, model = "mock"), true, "sample-style")
                }
            }
            queued.await()
            assertEquals(first, sessions.load())
            fun restart() = SessionStore(disk, history, java.util.concurrent.Executor { it.run() }) { allowed }
            assertEquals(first, restart().load())
            allowed = false
            sessions.recover()
            release.complete(Unit)
            assertFalse(late.await())
            assertEquals(0, delivered)
            assertTrue(UsageStats.recent(store, false).isEmpty())
            assertEquals(0, DailyStats.week(store, DailyStats.POLISH_DONE))
            assertEquals(0, DailyStats.week(store, DailyStats.polishStyle("sample-style")))
            val reopened = restart()
            reopened.recover()
            assertEquals(first, reopened.load())
            assertEquals(first, sessions.load())
            assertEquals(1, history.load().size)
            allowed = true
            assertTrue(reopened.accept(first.append("current"), reopened.revision(), "new", { true }) {
                delivered++
                UsageStats.recordRun(store, UsageStats.Request(1, true, model = "mock"), true, "sample-style")
            })
            assertEquals(1, delivered)
            assertEquals(1, UsageStats.recent(store, false).size)
            assertEquals(1, DailyStats.week(store, DailyStats.POLISH_DONE))
            assertEquals(1, DailyStats.week(store, DailyStats.polishStyle("sample-style")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun unknownReadPreservesPriorPauseAndTheOnlyKnownDecision() = runTest {
        for (withdraw in listOf(true, false)) {
            val disk = Disk()
            val gate = Withdrawal(this, disk, disk.stored)
            gate.pause()
            runCurrent()
            val pause = disk.stored
            gate.observe(Withdrawal.EMPTY)
            disk.stored = Withdrawal.EMPTY
            gate.retry(gate.state.value)
            runCurrent()
            assertEquals(Step.CHECK, gate.state.value.step)
            assertFalse(gate.valid(gate.stamp(), "example.test"))
            disk.stored = pause
            gate.retry(gate.state.value)
            runCurrent()
            assertEquals(Step.CHOOSE, gate.state.value.step)
            disk.fail = if (withdraw) Phase.WITHDRAWING else Phase.RESTORING
            disk.readable = false
            gate.choose(gate.state.value, withdraw)
            runCurrent()
            assertEquals(Step.CHECK, gate.state.value.step)
            disk.readable = true
            gate.retry(gate.state.value)
            runCurrent()
            assertEquals(if (withdraw) Step.RETRY_WITHDRAW else Step.RETRY_RESTORE, gate.state.value.step)
            assertEquals(2, disk.writes)
        }
    }

    @Test fun statusForBothScopesNeedsVerifiedPauseBeforeClaimingSuccess() = runTest {
        for (scope in listOf("policy", "all AI")) {
            val disk = Disk()
            val gate = Withdrawal(this, disk, disk.stored)
            fun expect(signal: Withdrawal.Signal) = assertEquals(scope, signal, gate.state.value.signal)
            disk.fail = Phase.CHOOSING
            gate.pause()
            expect(Withdrawal.Signal.CHECK)
            runCurrent()
            expect(Withdrawal.Signal.CHECK)
            disk.fail = null
            disk.readable = false
            gate.retry(gate.state.value)
            runCurrent()
            expect(Withdrawal.Signal.CHECK)
            disk.readable = true
            gate.retry(gate.state.value)
            expect(Withdrawal.Signal.CHECK)
            runCurrent()
            expect(Withdrawal.Signal.PAUSED)
            disk.fail = Phase.RESTORED
            gate.choose(gate.state.value, false)
            runCurrent()
            expect(Withdrawal.Signal.PAUSED)
            disk.fail = null
            gate.retry(gate.state.value)
            runCurrent()
            expect(Withdrawal.Signal.OPEN)
        }
    }

    @Test fun quickReplacementAndRecoveryShareAuthorizationButManualCopyDoesNot() = runTest {
        val dir = kotlin.io.path.createTempDirectory("auto-use").toFile()
        try {
            val store = MemoryAiStore()
            val history = AIHistory(java.io.File(dir, "test.json"), store)
            val queue = ArrayDeque<Runnable>()
            var active = true
            fun open() = SessionStore(store, history, java.util.concurrent.Executor { queue.add(it) }) { active }
            val sessions = open()
            val result = EditSession(EditSession.Mode.POLISH, "sample").append("replacement")
            val used = result.markCurrentUsed("replaced")
            assertTrue(sessions.accept(result, sessions.revision(), "proof", { true }) { })
            assertTrue(sessions.markAutomatic(used, sessions.revision(), "proof"))
            assertEquals(2, queue.size)
            active = false
            open().recover()
            while (queue.isNotEmpty()) queue.removeFirst().run()
            assertTrue(history.load().isEmpty())
            assertEquals(used, open().load())
            assertFalse(sessions.markAutomatic(used, sessions.revision(), "proof"))
            sessions.save(used.markCopied())
            queue.removeFirst().run()
            assertEquals(listOf(used.historyID), history.load().map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun lostReadWhileChoosingInvalidatesBothButtons() = runTest {
        val disk = Disk()
        val gate = Withdrawal(this, disk, disk.stored)
        gate.pause()
        runCurrent()
        val old = gate.state.value
        gate.observe(null)
        assertEquals(Step.CHECK, gate.state.value.step)
        gate.choose(old, false)
        gate.choose(old, true)
        assertEquals(1, disk.writes)
        gate.retry(gate.state.value)
        runCurrent()
        assertEquals(Step.CHOOSE, gate.state.value.step)
        gate.choose(old, true)
        assertEquals(1, disk.writes)
        val current = gate.state.value
        gate.expire(current)
        gate.choose(current, false)
        assertEquals(1, disk.writes)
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

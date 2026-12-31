package cn.enclavekb.enclave.ai

import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * 政策和 AI 各持一份。暂停只加闸，不备份许可。恢复只移闸，绝不把旧许可写回去。
 * 界面持有的是一次性 State 对象。退到后台、重读或写盘后，旧按钮不能代表新选择。
 */
class Withdrawal(
    private val scope: CoroutineScope,
    private val disk: Disk,
    initial: Record?,
    private val onPause: () -> Unit = {},
    private val canChange: () -> Boolean = { true },
) {
    enum class Phase { CHOOSING, WITHDRAWING, RESTORING, WITHDRAWN, RESTORED }
    @Serializable
    data class Record(val id: String, val address: String?, val phase: Phase) {
        val paused get() = phase != Phase.WITHDRAWN && phase != Phase.RESTORED
        init {
            require(id.isNotBlank())
            require(address == null || ConsentStore.endpoint(address) == address)
        }
    }

    interface Disk {
        /** null 代表无法核对，首次使用返回 EMPTY。 */
        suspend fun read(): Record?
        /** 比较旧记录。最终撤回与实际删除在同一笔事务内，返回后还要独立重读。 */
        suspend fun replace(old: Record, new: Record)
    }

    enum class Signal { OPEN, CHECK, PAUSED }
    enum class Step { IDLE, SAVING, CHOOSE, RETRY_PAUSE, RETRY_WITHDRAW, RETRY_RESTORE, CHECK }
    class State(
        val record: Record, val step: Step, val target: String? = record.address,
        val uncertain: Phase? = null, val checking: Boolean = false,
    ) {
        val signal: Signal get() = when {
            step == Step.IDLE -> Signal.OPEN
            step == Step.CHECK || step == Step.RETRY_PAUSE ||
                step == Step.SAVING && (checking || record.phase == Phase.CHOOSING) -> Signal.CHECK
            else -> Signal.PAUSED
        }
        fun blocks(address: String?) = step != Step.IDLE &&
            (step == Step.CHECK || target == null || target == address)
    }

    private val mutable = MutableStateFlow(verified(initial))
    val state = mutable.asStateFlow()
    private val serial = Mutex()

    // 即使两个状态被 StateFlow 合并、写盘失败或立刻恢复，旧请求也不再有效。
    private var all = 0L
    private val changed = mutableMapOf<String, Long>()
    private var clock = 0L

    @Synchronized fun stamp(): Long = clock
    @Synchronized fun valid(start: Long, address: String? = null): Boolean =
        start >= all && start >= (changed[address] ?: 0L) && !state.value.blocks(address)

    @Synchronized private fun invalidate(address: String?) {
        clock++
        if (address == null) {
            all = clock
            changed.clear()
        } else changed[address] = clock
    }

    fun pause(address: String? = null) {
        val old = state.value
        if (old.step != Step.IDLE) return
        save(old, old.record, Record(UUID.randomUUID().toString(), address, Phase.CHOOSING))
    }

    /** 只作废本次弹层的操作身份，暂停记录保持不变。 */
    fun expire(view: State) {
        if (view.step == Step.CHOOSE) mutable.compareAndSet(view, State(view.record, Step.CHOOSE))
    }

    /** 可见期间收到新快照。与已核实的选择不一致时，两颗旧按钮同时作废。 */
    fun observe(record: Record?) {
        val current = state.value
        if (current.step in listOf(Step.IDLE, Step.CHOOSE) && current.record != record &&
            mutable.compareAndSet(current, State(current.record, Step.CHECK))) invalidate(null)
    }

    fun choose(view: State, withdraw: Boolean) {
        if (view.step != Step.CHOOSE) return
        val choice = if (withdraw) Phase.WITHDRAWING else Phase.RESTORING
        save(view, view.record, view.record.copy(phase = choice))
    }

    fun retry(view: State) {
        when (view.step) {
            Step.RETRY_PAUSE -> save(view, view.record, Record(UUID.randomUUID().toString(), view.target, Phase.CHOOSING))
            Step.RETRY_WITHDRAW -> finish(view, Phase.WITHDRAWING)
            Step.RETRY_RESTORE -> finish(view, Phase.RESTORING)
            Step.CHECK -> recheck(view)
            else -> Unit
        }
    }

    private fun finish(view: State, intent: Phase) {
        // 上次若连选择也未写成，仍须先落盘选择。不能跳过它直接撤回或恢复。
        save(view, view.record, view.record.copy(phase = if (view.record.phase == intent) terminal(intent) else intent))
    }

    private fun save(view: State, old: Record, next: Record) {
        if (!canChange() || !mutable.compareAndSet(view, State(next, Step.SAVING))) return
        if (next.phase == Phase.CHOOSING) {
            invalidate(next.address)
            onPause()
        }
        scope.launch {
            serial.withLock {
                if (write(old, next) && next.phase in intents) {
                    write(next, next.copy(phase = terminal(next.phase)))
                }
            }
        }
    }

    private suspend fun write(old: Record, next: Record): Boolean {
        runCatching { disk.replace(old, next) }
        // 包括写入抛异常但已提交。只凭异常或返回值都不能认定状态。
        val actual = runCatching { disk.read() }.getOrNull()
        when (actual) {
            next -> {
                if (next.phase !in intents) mutable.value = verified(next)
                return true
            }
            old -> mutable.value = retryState(old, next)
            else -> unknown(old, next)
        }
        return false
    }

    private fun retryState(old: Record, next: Record) = State(old, when (next.phase) {
        Phase.CHOOSING -> Step.RETRY_PAUSE
        Phase.WITHDRAWING, Phase.WITHDRAWN -> Step.RETRY_WITHDRAW
        else -> Step.RETRY_RESTORE
    }, next.address)

    private var attempted: Record? = null

    private fun unknown(old: Record, next: Record?) {
        invalidate(null)
        attempted = next
        mutable.value = State(old, Step.CHECK, uncertain = next?.phase)
    }

    /** 只读。已知有暂停的记录丢失不能等同于首次安装，可靠的本次决定不能退回重选。 */
    fun recheck(view: State) {
        if (view.step != Step.CHECK && view.step != Step.CHOOSE) return
        if (!mutable.compareAndSet(view, State(view.record, Step.SAVING, checking = true))) return
        scope.launch {
            serial.withLock {
                val read = runCatching { disk.read() }.getOrNull()
                val next = attempted
                val same = read == view.record
                val known = next != null || view.record != EMPTY
                if (read == null || known && !same && read != next || !known && read == EMPTY) {
                    unknown(view.record, next)
                } else {
                    attempted = null
                    mutable.value = if (next != null && same) retryState(read, next) else verified(read)
                }
            }
        }
    }

    companion object {
        val EMPTY = Record("initial", null, Phase.RESTORED)
        private val intents = setOf(Phase.WITHDRAWING, Phase.RESTORING)
        private fun terminal(intent: Phase) = if (intent == Phase.WITHDRAWING) Phase.WITHDRAWN else Phase.RESTORED
        private fun verified(record: Record?): State = when (record?.phase) {
            null -> State(EMPTY, Step.CHECK)
            Phase.CHOOSING -> State(record, Step.CHOOSE)
            Phase.WITHDRAWING -> State(record, Step.RETRY_WITHDRAW)
            Phase.RESTORING -> State(record, Step.RETRY_RESTORE)
            else -> State(record, Step.IDLE)
        }
    }
}

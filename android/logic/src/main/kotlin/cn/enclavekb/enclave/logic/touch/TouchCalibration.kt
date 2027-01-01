package cn.enclavekb.enclave.logic.touch

import cn.enclavekb.enclave.logic.store.KeyValueStore
import cn.enclavekb.enclave.logic.store.Lines

/**
 * 按手指习惯校准，对应 iOS 的 Shared/TouchCalibration.swift：记下每个字母键（全键盘、九宫格分开）平时按偏到哪儿，
 * 判定时把这个键的中心挪过去。只记打出去、没被删掉的键，记的是落点相对键中心偏了多少（按键宽高算的比例），不记打了什么字。
 * 键盘界面（主线程）调用。
 */
class TouchCalibration(private val store: KeyValueStore) {
    data class Stat(val count: Double, val dx: Double, val dy: Double)

    data class Shift(val dx: Double, val dy: Double) {
        companion object {
            val ZERO = Shift(0.0, 0.0)
        }
    }

    private class Sample(val key: String, val dx: Double, val dy: Double)

    var isEnabled: Boolean
        get() = store.getBoolean(ENABLED_KEY) ?: true
        set(value) = store.putBoolean(ENABLED_KEY, value)

    private var stats = HashMap<String, Stat>()
    private val pending = ArrayDeque<Sample>()
    private var dirty = 0

    /** 判定时用：键盘弹出时读一次，免得每个触摸都查一遍开关。 */
    var active = false
        private set

    /** 键盘弹出时：读开关和已学到的偏移（App 里可能刚重置过）。 */
    fun reload() {
        active = isEnabled
        stats = HashMap(load())
        pending.clear()
    }

    /** 键 id 由 TouchPrior.calibrationKey 给，offset 是落点减键中心、除以键宽高。 */
    fun observe(key: String, dx: Double, dy: Double) {
        if (!active || kotlin.math.abs(dx) >= MAX_SAMPLE_OFFSET || kotlin.math.abs(dy) >= MAX_SAMPLE_OFFSET) return
        pending.addLast(Sample(key, dx, dy))
        if (pending.size > MAX_PENDING) accept(pending.removeFirst())
    }

    /** 删除键：最后打的那个键不算（多半是按错了）。 */
    fun undo() {
        pending.removeLastOrNull()
    }

    /** 上屏、空格、标点等：前面打的键都确认没错。 */
    fun confirm() {
        if (pending.isEmpty()) return
        pending.forEach(::accept)
        pending.clear()
        if (dirty >= 20) save()
    }

    /** 键盘收起：没确认的不要，学到的写进去。 */
    fun flush() {
        pending.clear()
        if (dirty > 0) save()
    }

    /** 这个键的中心要挪多少（键宽高的比例），学得不够时为零。 */
    fun shift(key: String): Shift {
        val stat = stats[key]
        if (!active || stat == null || stat.count < MIN_SAMPLES) return Shift.ZERO
        // 次数少时打个折，越多越信。
        val trust = stat.count / (stat.count + 20)
        fun clamp(value: Double) = (value * trust).coerceIn(-MAX_SHIFT, MAX_SHIFT)
        return Shift(clamp(stat.dx), clamp(stat.dy))
    }

    val hasShifts: Boolean get() = active && stats.values.any { it.count >= MIN_SAMPLES }

    private fun accept(sample: Sample) {
        val old = stats[sample.key] ?: Stat(0.0, 0.0, 0.0)
        val count = minOf(old.count + 1, WINDOW)
        stats[sample.key] = Stat(count, old.dx + (sample.dx - old.dx) / count, old.dy + (sample.dy - old.dy) / count)
        dirty++
    }

    /** 存成一行一个键：「键<Tab>次数 dx dy」。 */
    fun load(): Map<String, Stat> = Lines.decodeMap(store.getString(STORE_KEY)).mapNotNull { (key, value) ->
        val parts = value.split(' ').mapNotNull { it.toDoubleOrNull() }
        if (parts.size == 3) key to Stat(parts[0], parts[1], parts[2]) else null
    }.toMap()

    private fun save() {
        store.putString(STORE_KEY, Lines.encodeMap(stats.mapValues { "${it.value.count} ${it.value.dx} ${it.value.dy}" }))
        dirty = 0
    }

    /** App 里「重置校准」。 */
    fun reset() {
        store.putString(STORE_KEY, null)
        stats.clear()
        pending.clear()
    }

    /** App 里显示：学了多少次按键、已经在挪的键有几个。 */
    val summary: kotlin.Pair<Int, Int>
        get() {
            val all = load().values
            return all.sumOf { it.count }.toInt() to all.count { it.count >= MIN_SAMPLES }
        }

    /** App「按键判定」页的格子：每个键学了多少次（键 id 同 [TouchPrior.calibrationKey]，「q:a」「9:2」）；满 [FULL_COUNT] 最深。 */
    val counts: Map<String, Double> get() = load().mapValues { it.value.count }

    companion object {
        /** 学满一个窗口，格子最深（iOS TouchCalibration.fullCount）。 */
        const val FULL_COUNT = 150.0
        const val STORE_KEY = "touch.calibration"
        const val ENABLED_KEY = "touch.calibration.enabled"
        /** 一个键至少按这么多次才开始挪。 */
        private const val MIN_SAMPLES = 8.0
        /** 均值只按最近这么多次算，换了握法也能慢慢跟上。 */
        const val WINDOW = FULL_COUNT
        /** 最多挪这么多（键宽高的比例），免得挪到隔壁键上。 */
        private const val MAX_SHIFT = 0.3
        /** 偏得太远的那一下多半是手滑，不算。 */
        private const val MAX_SAMPLE_OFFSET = 0.6
        /** 还没确认的按键（可能马上被删掉）。 */
        private const val MAX_PENDING = 30
    }
}

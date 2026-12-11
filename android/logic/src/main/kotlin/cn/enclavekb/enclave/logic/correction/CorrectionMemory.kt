package cn.enclavekb.enclave.logic.correction

import cn.enclavekb.enclave.logic.store.KeyValueStore
import cn.enclavekb.enclave.logic.store.Lines
import kotlin.math.abs

/**
 * 纠错的开关、拒绝记忆和学习，对应 iOS 的 Shared/Correction/CorrectionMemory.swift，全在本机。键名和 iOS 一样。
 */
class CorrectionMemory(private val store: KeyValueStore) {
    /** 「自动纠错」开关，全键盘、九宫格各一个，默认开。 */
    fun isEnabled(nineKey: Boolean): Boolean = store.getBoolean(if (nineKey) NINE_KEY else QWERTY) ?: true

    fun setEnabled(enabled: Boolean, nineKey: Boolean) = store.putBoolean(if (nineKey) NINE_KEY else QWERTY, enabled)

    /** 纠正的词上屏后马上按删除撤回过：同样的输入以后不再纠。 */
    fun isRejected(input: String): Boolean = input in rejected

    fun reject(input: String) {
        val list = rejected.filter { it != input } + input
        store.putString(REJECTED, Lines.encodeList(list.takeLast(REJECTED_LIMIT)))
    }

    private val rejected: List<String> get() = Lines.decodeList(store.getString(REJECTED))

    /** 门槛要多加多少（nats）：选过纠正的词就降低（下次更容易纠），总选原样的词就提高。 */
    fun bias(input: String): Double = biases[input] ?: 0.0

    /** 选了纠正的词。 */
    fun accepted(input: String) = adjust(input, -1.0)

    /** 纠正的词放在首选，却选了原样的词。 */
    fun declined(input: String) = adjust(input, 2.0)

    private val biases: Map<String, Double>
        get() = Lines.decodeMap(store.getString(BIAS)).mapNotNull { (k, v) -> v.toDoubleOrNull()?.let { k to it } }.toMap()

    private fun adjust(input: String, step: Double) {
        val all = biases.toMutableMap()
        all[input] = minOf(HIGH, maxOf(LOW, (all[input] ?: 0.0) + step))
        // 超出上限时先丢掉调整得最少的。
        if (all.size > BIAS_LIMIT) {
            all.entries.sortedBy { abs(it.value) }.take(all.size - BIAS_LIMIT).map { it.key }.forEach(all::remove)
        }
        store.putString(BIAS, Lines.encodeMap(all.mapValues { it.value.toString() }))
    }

    companion object {
        const val QWERTY = "correction.qwerty"
        const val NINE_KEY = "correction.nineKey"
        const val REJECTED = "correction.rejected"
        const val BIAS = "correction.bias"
        /** 撤回过的输入最多记这么多条，旧的先忘。 */
        private const val REJECTED_LIMIT = 300
        private const val BIAS_LIMIT = 500
        private const val LOW = -3.0
        private const val HIGH = 6.0
    }
}

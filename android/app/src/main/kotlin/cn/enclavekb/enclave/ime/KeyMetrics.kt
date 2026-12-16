package cn.enclavekb.enclave.ime

import java.io.File

/**
 * 按键耗时统计。engine 是引擎线程上处理一个键（送键 + 取拼音串和候选）的时间，
 * total 是从按下（键盘收到操作）到结果上屏、候选栏更新的时间。单位纳秒。
 */
class KeyMetrics(private val capacity: Int = 5000) {
    private val engine = ArrayList<Long>()
    private val total = ArrayList<Long>()

    /** 服务创建到引擎就绪（启动 + 新建会话 + 预热）。 */
    var engineReadyNs: Long? = null
    /** 服务创建到第一次出候选。 */
    var firstCandidatesNs: Long? = null

    val count: Int @Synchronized get() = engine.size

    @Synchronized
    fun record(engineNs: Long, totalNs: Long) {
        if (engine.size >= capacity) {
            engine.removeAt(0)
            total.removeAt(0)
        }
        engine += engineNs
        total += totalNs
    }

    @Synchronized
    fun summary(): Summary = Summary(
        count = engine.size,
        engineMedianMs = percentile(engine, 50.0) / 1e6,
        engineP95Ms = percentile(engine, 95.0) / 1e6,
        totalMedianMs = percentile(total, 50.0) / 1e6,
        totalP95Ms = percentile(total, 95.0) / 1e6,
        engineReadyMs = engineReadyNs?.let { it / 1e6 },
        firstCandidatesMs = firstCandidatesNs?.let { it / 1e6 },
    )

    @Synchronized
    fun reset() {
        engine.clear()
        total.clear()
    }

    data class Summary(
        val count: Int,
        val engineMedianMs: Double,
        val engineP95Ms: Double,
        val totalMedianMs: Double,
        val totalP95Ms: Double,
        val engineReadyMs: Double?,
        val firstCandidatesMs: Double?,
    ) {
        fun format(): String = buildString {
            append("按键 $count 次；引擎处理 中位数 %.2f ms、P95 %.2f ms；按下到上屏 中位数 %.2f ms、P95 %.2f ms".format(
                engineMedianMs, engineP95Ms, totalMedianMs, totalP95Ms))
            engineReadyMs?.let { append("；冷启动到引擎就绪 %.1f ms".format(it)) }
            firstCandidatesMs?.let { append("；冷启动到第一次出候选 %.1f ms".format(it)) }
        }

        /** 存成一行文字，主 App 读来显示。 */
        fun write(file: File) {
            file.parentFile?.mkdirs()
            file.writeText(format() + "\n")
        }
    }

    companion object {
        /** 最近秩法：排好序后取第 ceil(p/100*n) 个。没有数据时是 0。 */
        fun percentile(values: List<Long>, p: Double): Double {
            if (values.isEmpty()) return 0.0
            val sorted = values.sorted()
            val rank = kotlin.math.ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1].toDouble()
        }
    }
}

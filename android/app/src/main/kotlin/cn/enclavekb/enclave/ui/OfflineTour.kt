package cn.enclavekb.enclave.ui

/** 只有步骤、演示布局和预览阶段。无真实输入、剪贴板、配置或接口依赖。 */
internal data class OfflineTour(val step: Int = 1, val nine: Boolean, val preview: Boolean = false) {
    init { require(step in 1..14) }
    val chapter get() = when (step) {
        in 1..2 -> 1
        in 3..5 -> 2
        in 6..8 -> 3
        in 9..11 -> 4
        else -> 5
    }
    val complete get() = step == 14 && preview
    fun perform() = copy(preview = true)
    fun advance() = if (preview && !complete) copy(step = step + 1, preview = false) else this
    fun previous() = copy(step = (step - 1).coerceAtLeast(1), preview = false)
    fun restart() = copy(preview = false)
    fun replay() = OfflineTour(nine = nine)
}

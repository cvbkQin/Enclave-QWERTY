package cn.enclavekb.enclave.ai

import java.math.BigDecimal

/** 模型名按服务商顺序查完整列表，当前项优先。手填值不依赖已拉到的列表。 */
object ModelOptions {
    fun search(models: List<String>, current: String, query: String): List<String> {
        val needle = query.trim()
        val all = models.asSequence().map { it.trim() }.filter { it.isNotEmpty() && it.contains(needle, ignoreCase = true) }
            .distinct().toList()
        return ModelList.ordered(all, current)
    }

    enum class Invalid { TEMPERATURE, MAX_TOKENS }
    data class Result(val config: AiConfig?, val errors: Set<Invalid>)

    private val decimal = Regex("[0-9]+(?:[.][0-9]+)?")
    private val maximum = BigDecimal("1.5")

    /** 先按十进制检验，避免舍入后把越界值当成合法步长。固定温度不读取隐藏输入框。 */
    fun validate(base: AiConfig, temperature: String, maxTokens: String): Result {
        val errors = mutableSetOf<Invalid>()
        val value = temperature.trim().takeIf { it.length <= 32 && it.matches(decimal) }?.toBigDecimalOrNull()
        if (!base.usesFixedTemperature && (value == null || value > maximum || value.stripTrailingZeros().scale() > 1)) {
            errors += Invalid.TEMPERATURE
        }
        val tokens = maxTokens.trim().takeIf { it.all { c -> c in '0'..'9' } }?.toIntOrNull()
        if (tokens == null || tokens !in 256..8192 || tokens % 256 != 0) errors += Invalid.MAX_TOKENS
        if (errors.isNotEmpty()) return Result(null, errors)
        return Result(base.copy(
            temperature = if (base.usesFixedTemperature) base.temperature else checkNotNull(value).toDouble(),
            maxTokens = checkNotNull(tokens),
        ), emptySet())
    }
}

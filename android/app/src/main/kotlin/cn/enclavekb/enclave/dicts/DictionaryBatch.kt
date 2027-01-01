package cn.enclavekb.enclave.dicts

/** 一批只拥有尚未安装且本次确实可下载的条目。ID 顺序和批号在启动时固定。 */
internal class DictionaryBatch<T>(private val items: List<T>) {
    private val started = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile private var cancelled = false
    fun cancel() { cancelled = true }

    fun run(allowed: () -> Boolean, execute: (T, Int, () -> Boolean) -> Unit): Result {
        if (!started.compareAndSet(false, true)) return Result.DUPLICATE
        fun valid() = !cancelled && allowed()
        for ((i, item) in items.withIndex()) {
            if (!valid()) return Result.CANCELLED
            try {
                execute(item, i, ::valid)
            } catch (_: Exception) {
                return if (valid()) Result.FAILED else Result.CANCELLED
            }
            if (!valid()) return Result.CANCELLED
        }
        return Result.DONE
    }
    enum class Result { DONE, CANCELLED, FAILED, DUPLICATE }

    companion object {
        fun <T> plan(items: List<T>, installed: Set<String>, busy: Set<String>, id: (T) -> String,
                     available: (T) -> Boolean) = items.filter {
            id(it) !in installed && id(it) !in busy && available(it)
        }.distinctBy(id)
    }
}

data class BatchStatus(
    val family: String, val ids: List<String>, val index: Int = 0,
    val failed: Boolean = false, val cancelled: Boolean = false,
) {
    val active get() = !failed && !cancelled
    val current get() = ids[index]
    fun queued(id: String) = active && ids.indexOf(id) > index
}

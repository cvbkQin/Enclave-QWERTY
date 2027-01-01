package cn.enclavekb.enclave.rime

import cn.enclavekb.enclave.dicts.GrammarModel
import java.io.File
import kotlinx.coroutines.flow.update

/** 只由部署线程更新。毫秒来自 elapsedRealtime，页面进出不重新计时。 */
data class DeploymentProgress(
    val stage: Stage,
    val started: Long,
    val stepStarted: Long,
    val reason: Reason,
) {
    enum class Stage { PREPARE, BUILD, CHECK, SWITCH }
    enum class Reason { NORMAL, RECOVER, RECONFIGURE }
    fun elapsed(now: Long) = (now - started).coerceAtLeast(0) / 1000
    fun stepElapsed(now: Long) = (now - stepStarted).coerceAtLeast(0) / 1000
    fun slow(now: Long) = elapsed(now) >= 120
}

/** 编译后、换入前检查两个中文方案及其所需索引。旧目录未通过时只触发重建，不在此删除。 */
internal object DeploymentEvidence {
    private fun validHeader(file: File, kind: String): Boolean = file.inputStream().use { stream ->
        val bytes = ByteArray(64)
        java.io.DataInputStream(stream).readFully(bytes)
        val header = "Rime::$kind/".toByteArray()
        bytes.copyOf(header.size).contentEquals(header)
    }

    fun valid(build: File, grammar: Boolean): Boolean = runCatching {
        val defaults = File(build, "default.yaml").readLines().map { it.trim() }
        for (id in listOf("enclave", "enclave_t9")) {
            if ("- schema: $id" !in defaults) return false
            val lines = File(build, "$id.schema.yaml").readLines()
            if (lines.none { it.trim() == "schema_id: $id" } || ("grammar:" in lines) != grammar) return false
            if (grammar && lines.none { it.trim().removePrefix("language: ").trim('"', '\'') == GrammarModel.LANGUAGE }) return false
            if (!validHeader(File(build, "$id.prism.bin"), "Prism")) return false
        }
        validHeader(File(build, "enclave.table.bin"), "Table")
    }.getOrDefault(false)

    fun modelTag(active: Boolean, modified: Long, size: Long, installedAt: Long?) =
        if (active) "+gram@$modified-$size-${installedAt ?: 0L}" else ""
}

/** 未完成首轮、状态未知都不等于可重试。先判断正在运行或排队，再看本轮是否确认结束。 */
internal enum class DeploymentStatus {
    BUSY, INITIAL, UNCONFIRMED, FAILED, INTERRUPTED, READY;

    val canRetry get() = this == FAILED || this == INTERRUPTED

    /** 模型单独校验时只锁定会再触发部署的操作，不能把基础词库标成正在部署。 */
    fun forActions(modelVerifying: Boolean) = if (modelVerifying) BUSY else this
    val canRedeploy get() = canRetry || this == READY

    /** 同一设置值只是重试，只有确认失败或中断后才允许。变化时仍不能抢占运行中或状态未知的任务。 */
    fun canApplyFuzzy(changed: Boolean) = this != BUSY && this != UNCONFIRMED && (changed || canRetry)

    companion object {
        fun resolve(busy: Boolean, failureRetryable: Boolean?, interrupted: Boolean, current: Boolean) = when {
            busy -> BUSY
            failureRetryable == false -> UNCONFIRMED
            failureRetryable == true -> FAILED
            interrupted -> INTERRUPTED
            current -> READY
            else -> INITIAL
        }
    }
}

/** 按下时就占用，不能等到异步部署已经启动才挡第二次点击。 */
internal class DeployRequests {
    private val count = kotlinx.coroutines.flow.MutableStateFlow(0)
    val running: kotlinx.coroutines.flow.StateFlow<Int> = count

    fun tryManual() = count.compareAndSet(0, 1)
    fun startAutomatic() = count.update { it + 1 }
    fun finish() = count.update { it - 1 }
}

internal enum class DeploymentFailure {
    UNCONFIRMED, COMPILE, GENERAL, SYSTEM;

    companion object {
        fun resolve(retryable: Boolean, stage: DeploymentProgress.Stage?, code: String?) = when {
            !retryable -> UNCONFIRMED
            stage == DeploymentProgress.Stage.CHECK -> GENERAL
            code != null -> SYSTEM
            stage == DeploymentProgress.Stage.BUILD -> COMPILE
            else -> GENERAL
        }
    }
}

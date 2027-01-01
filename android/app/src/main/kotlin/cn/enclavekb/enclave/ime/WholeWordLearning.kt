package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.logic.engine.WholeWord

/** 仅主线程。输入连接的返回值不能证明内容写进去了，必须读回光标和前后文。 */
internal class WholeWordLearning(private val memory: WholeWord.Memory) {
    class Field(val position: Int, val before: String, val after: String)
    private class Receipt(
        val undo: WholeWord.Undo, val start: Field, var remaining: String, val time: Long,
    ) {
        fun matches(actual: Field?) = actual != null && actual.position == start.position + remaining.length &&
            actual.before == (start.before + remaining).takeLast(64) && actual.after == start.after
    }

    private var recent: Receipt? = null
    val pending get() = recent != null
    fun interrupt() { recent = null }
    fun clear() { interrupt(); memory.clear() }

    fun record(choice: WholeWord.Choice, before: Field?, after: Field?, accepted: Boolean, now: Long) {
        interrupt()
        if (!accepted || before == null || after == null || choice.text.isEmpty() ||
            after.position != before.position + choice.text.length || after.after != before.after ||
            after.before != (before.before + choice.text).takeLast(64)) return
        val undo = memory.record(choice) ?: return
        recent = Receipt(undo, before, choice.text, now)
    }

    fun deleted(before: Field?, after: Field?, now: Long) {
        val receipt = recent ?: return
        interrupt()
        if (now - receipt.time !in 0L..InputController.PICK_UNDO_MS || !receipt.matches(before)) return
        val last = lastCharacter(receipt.remaining)
        if (last.isEmpty()) return
        receipt.remaining = receipt.remaining.dropLast(last.length)
        if (!receipt.matches(after)) return
        if (receipt.remaining.isEmpty()) memory.rollback(receipt.undo) else recent = receipt
    }
}

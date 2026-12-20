package cn.enclavekb.enclave.ime

/** 仅保留可撤回的上屏及两侧短上下文。宿主读不到任意一侧时，退格只走普通删除。 */
internal class CommitCaret private constructor(val before: String, private val after: String, private val atStart: Boolean) {
    fun matches(left: String?, right: String?, selection: String?): Boolean =
        selection.isNullOrEmpty() && right == after && left != null &&
            (if (atStart) left == before else left.endsWith(before))

    fun afterDelete(): CommitCaret? {
        if (before.isEmpty()) return null
        val end = before.offsetByCodePoints(before.length, -1)
        return CommitCaret(before.substring(0, end), after, atStart)
    }

    companion object {
        const val CONTEXT = 32

        fun capture(text: String, left: String?, right: String?): CommitCaret? {
            if (left == null || right == null || text.isEmpty()) return null
            return CommitCaret(left + text, right, left.length < CONTEXT)
        }
    }
}

package cn.enclavekb.enclave.ime

import java.text.BreakIterator

/** 删除单位为用户看到的一个字符。输入连接要 UTF-16 长度，AI 撤销跟踪按码位计数。 */
internal fun lastCharacter(text: String): String {
    if (text.isEmpty()) return ""
    val boundaries = BreakIterator.getCharacterInstance()
    boundaries.setText(text)
    val start = boundaries.preceding(text.length)
    if (start < 0 || text[start].isLowSurrogate() || text.last().isHighSurrogate()) return ""
    return text.substring(start)
}

/** 仅保留可撤回的上屏及两侧短上下文。宿主读不到任意一侧时，退格只走普通删除。 */
internal class CommitCaret private constructor(val before: String, private val after: String, private val atStart: Boolean) {
    fun matches(left: String?, right: String?, selection: String?): Boolean =
        selection.isNullOrEmpty() && right == after && left != null &&
            (if (atStart) left == before else left.endsWith(before))

    fun afterDelete(): CommitCaret? {
        val removed = lastCharacter(before)
        if (removed.isEmpty()) return null
        return CommitCaret(before.dropLast(removed.length), after, atStart)
    }

    companion object {
        const val CONTEXT = 32

        fun capture(text: String, left: String?, right: String?): CommitCaret? {
            if (left == null || right == null || text.isEmpty()) return null
            return CommitCaret(left + text, right, left.length < CONTEXT)
        }
    }
}

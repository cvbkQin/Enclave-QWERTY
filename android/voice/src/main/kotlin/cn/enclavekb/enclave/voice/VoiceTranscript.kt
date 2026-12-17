package cn.enclavekb.enclave.voice

/**
 * 把一段段识别结果拼成一句话（07-7 长句分段识别）。纯逻辑，JVM 上有单元测试。
 *
 * - 只有标点、没有字的结果（SenseVoice 对噪音偶尔只吐一个「。」）丢掉；
 * - 英文、数字和英文接着英文、数字时中间加空格，中文直接接上；
 * - SenseVoice 开了 ITN，每段自己会带标点，这里不再补。
 */
class VoiceTranscript {
    private val sb = StringBuilder()

    val text: String get() = sb.toString()

    /** 加一段；返回 true 表示 [text] 变了。 */
    fun add(segment: String): Boolean {
        val s = segment.trim()
        if (!hasContent(s)) return false
        if (sb.isNotEmpty() && needsSpace(sb[sb.length - 1], s[0])) sb.append(' ')
        sb.append(s)
        return true
    }

    companion object {
        fun hasContent(s: String): Boolean {
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                if (Character.isLetterOrDigit(cp)) return true
                i += Character.charCount(cp)
            }
            return false
        }

        private fun isAsciiWord(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        /** 前一段以英文、数字或英文标点结尾，后一段以英文或数字开头。 */
        fun needsSpace(prev: Char, next: Char): Boolean =
            isAsciiWord(next) && (isAsciiWord(prev) || prev in ".,!?;:%)\"'")
    }
}

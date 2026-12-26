package cn.enclavekb.enclave.ai

/**
 * 只跟踪当前输入框、当前回复。仅在键盘显示时存在，不能序列化到 EditSession。
 * 比较前后两次看到的原文，只有本键盘的上屏和退格能解释变化时才继续。
 * 复制事件另行失效，不依赖一分钟的按钮展示期。
 */
class ReplyTyping(private var seen: String) {
    private val typed = StringBuilder()
    private var deleted = 0
    private var active = true

    fun note(text: String) {
        if (!active) return
        if (typed.length + text.length > 4096) active = false else typed.append(text)
    }

    fun delete(count: Int) {
        deleted += count
    }

    fun matches(field: String): Boolean {
        if (!active) return false
        if (seen == field) {
            // 应用清空后又打了相同的字时，不留可供下一次变化再用的额度。
            if (typed.isNotEmpty() && deleted == 0) return leave()
        } else {
            val head = field.commonPrefixWith(seen).length
            val tail = field.substring(head).commonSuffixWith(seen.substring(head)).length
            val inserted = field.substring(head, field.length - tail)
            val removed = seen.codePointCount(head, seen.length - tail)
            val skipped = typed.codePointCount(0, typed.length) - CardTextEditing.length(inserted)
            if (skipped < 0 || removed + skipped > deleted) return leave()
            var pos = 0
            for (ch in inserted) {
                pos = typed.indexOf(ch.toString(), pos)
                if (pos < 0) return leave()
                pos++
            }
        }
        seen = field
        typed.clear()
        deleted = 0
        return true
    }

    private fun leave(): Boolean {
        active = false
        return false
    }
}

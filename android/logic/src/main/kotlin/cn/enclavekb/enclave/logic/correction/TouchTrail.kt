package cn.enclavekb.enclave.logic.correction

/**
 * 纠错的触点解码，对应 iOS 的 Shared/Correction/TouchTrail.swift：记下每个字母 / 数字键的落点，
 * 纠错时按落点给「按到邻键」的改法加减罚分。键盘界面（主线程）记，引擎线程上读，所以加锁。
 * 和引擎的输入串按字符对齐，对不上就不用（照固定罚分）。
 */
class TouchTrail {
    /** 落点相对这个键（按手指习惯挪过的）中心的偏移，按键宽、键高算。 */
    data class Offset(val dx: Double, val dy: Double)

    private val keys = ArrayList<Char>()
    private val offsets = ArrayList<Offset>()

    /** 打出一个字母（全键盘，小写）或数字 2–9（九宫格）。 */
    @Synchronized
    fun record(key: Char, offset: Offset) {
        keys.add(key)
        offsets.add(offset)
        if (keys.size > LIMIT) {
            val drop = keys.size - LIMIT
            keys.subList(0, drop).clear()
            offsets.subList(0, drop).clear()
        }
    }

    /** 删除键：撤掉最后一个。 */
    @Synchronized
    fun dropLast() {
        if (keys.isNotEmpty()) {
            keys.removeAt(keys.size - 1)
            offsets.removeAt(offsets.size - 1)
        }
    }

    /** 上屏、换行、标点等：组字结束，清空。 */
    @Synchronized
    fun clear() {
        keys.clear()
        offsets.clear()
    }

    /** 和输入串对得上时，返回每个键的落点；对不上（中间切过页、粘贴、选过拼音……）返回 null。 */
    @Synchronized
    fun offsets(input: String): List<Offset>? {
        if (input.isEmpty() || keys.size < input.length) return null
        val start = keys.size - input.length
        for (i in input.indices) if (keys[start + i] != input[i]) return null
        return ArrayList(offsets.subList(start, offsets.size))
    }

    companion object {
        private const val LIMIT = 64
    }
}

package cn.enclavekb.enclave.logic.engine

/**
 * 引擎外层要用到的 librime 会话操作（:engine 的 RimeSession 的子集，:app 里套一层转过来）。
 * :logic 不依赖 :engine，单元测试用假的会话。只在引擎线程上调用。
 */
interface EngineSession {
    val isAlive: Boolean
    /** X11 键码（字母、数字就是 ASCII）。 */
    fun processKey(keycode: Int): Boolean
    fun commit(): String?
    fun preedit(): String?
    fun input(): String?
    fun candidates(start: Int, limit: Int): List<String>
    fun completePreedit(index: Int): String? = null
    fun selectCandidate(index: Int): Boolean
    fun deleteCandidate(index: Int): Boolean
    fun clear()
    fun property(name: String): String?
    fun destroy()

    companion object {
        const val BACKSPACE = 0xff08
    }
}

/** 分段选定的一个词：end 是它在原始输入里结束的位置（字节下标，可能带上后面的分词符）。 */
data class InputSelection(val end: Int, val text: String)

/** 候选里有纠正的词：typed 原样按的键，corrected 改过的键，place 放第几位，reading 引擎给改过的键的拼写。 */
data class PendingCorrection(val typed: String, val corrected: String, val place: Int, val reading: String)

/** 纠正的词上屏了：typed 是原样按的键，text 是上屏的字。 */
data class CommittedCorrection(val typed: String, val text: String)

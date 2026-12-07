package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.logic.predict.EnglishPredictor

/**
 * 英文状态下的单词补全和下一个词联想（iOS 的 KeyboardModel+Typing 里 updateEnglishSuggestions 那几段），数据在 :logic 的
 * [EnglishPredictor]。正在打一个词时给补全；刚打完一个词加了空格时给它后面常跟的词。在主线程用。
 */
class EnglishSuggestions(private val predictor: EnglishPredictor, private val enabled: () -> Boolean) {
    /** 点补全时要先删掉的半个词有几个字符。 */
    var replaces = 0
        private set
    var words: List<String> = emptyList()
        private set

    /** before：光标前的文字。 */
    fun update(before: CharSequence?): List<String> {
        val text = before?.toString().orEmpty()
        if (!enabled() || !predictor.isLoaded) return clear()
        val word = text.takeLastWhile(::isWordChar)
        words = when {
            word.isNotEmpty() -> predictor.complete(word).also { replaces = word.length }
            text.endsWith(" ") -> {
                replaces = 0
                val previous = text.dropLast(1).takeLastWhile(::isWordChar)
                if (previous.isEmpty()) emptyList() else predictor.next(previous)
            }
            else -> { replaces = 0; emptyList() }
        }
        return words
    }

    fun clear(): List<String> {
        replaces = 0
        words = emptyList()
        return words
    }

    /** 打完一个词（按了空格、标点、换行）：记住这个词，下次补全排前面。 */
    fun learnCurrentWord(before: CharSequence?) {
        val word = before?.toString().orEmpty().takeLastWhile(::isWordChar)
        if (word.length >= 2) predictor.learn(word)
    }

    private fun isWordChar(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '\''
}

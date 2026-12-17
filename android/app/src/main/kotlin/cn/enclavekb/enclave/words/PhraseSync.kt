package cn.enclavekb.enclave.words

import cn.enclavekb.enclave.logic.common.PhraseEntry
import cn.enclavekb.enclave.logic.common.PhraseTables
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import java.io.File
import cn.enclavekb.enclave.logic.common.CommonWord as LogicWord
import cn.enclavekb.enclave.logic.common.CommonWords as LogicWords
import cn.enclavekb.enclave.logic.common.KeyboardPhrase as LogicPhrase

/**
 * 常用词、常用语接给键盘（07-6 → 07-5 的 :logic）：键盘每次出现时写成 librime 的短语表（iOS 的 RimeEngine.updatePhrases），
 * 常用语带简码的排在最前。存取在 [WordStore]，这里只转换。
 */
object PhraseSync {
    fun entries(words: List<CommonWord> = WordStore.words.value): List<PhraseEntry> =
        LogicWords.phraseEntries(words.map { LogicWord(it.text, it.pinyin, it.shortcut) })

    fun priority(): List<PhraseEntry> =
        LogicWords.phraseShortcutEntries(WordStore.phrases.value.map { LogicPhrase(it.title, it.text, it.shortcut) })

    /**
     * 返回 true 表示短语表变了，键盘要重建会话才读得到。words：刚在键盘里改过的常用词（存进 DataStore 是异步的，
     * [WordStore.words] 还没跟上），默认读存着的。
     */
    fun write(userDir: File, doublePinyin: DoublePinyin?, words: List<CommonWord> = WordStore.words.value): Boolean =
        PhraseTables.write(userDir, entries(words), priority(), doublePinyin)

    /** 候选栏上标小圆点的词（iOS commonWordTexts）：常用词，加上填了简码的常用语（候选里的样子）。 */
    fun commonTexts(words: List<CommonWord> = WordStore.words.value, phrases: List<KeyboardPhrase> = WordStore.phrases.value): Set<String> =
        words.mapTo(HashSet()) { it.text } +
            phrases.filter { it.shortcut.isNotEmpty() }.map { LogicPhrase(text = it.text).flattened }

    /** 候选长按「置顶」（iOS performCandidateMenu .pin）：没有就加进常用词；词里没有汉字（注不出拼音）返回 null。 */
    fun pinned(word: String, words: List<CommonWord> = WordStore.words.value): List<CommonWord>? {
        if (words.any { it.text == word }) return words
        val pinyin = Pinyin.of(word)
        if (pinyin.isEmpty()) return null
        return words + CommonWord(text = word, pinyin = pinyin)
    }

    /**
     * 键盘里选了一个候选（07-11，iOS KeyboardModel.selectCandidate）：
     * 是常用词就记一次上屏（常用词页「本周上屏」）；是带换行的常用语（短语表里一行放不下，写成了空格），换回原文上屏（iOS expandPhrase）。
     */
    fun chosen(text: String): String {
        if (WordStore.words.value.any { it.text == text }) WordUsage.committed(text)
        return original(text, WordStore.phrases.value)
    }

    /**
     * 候选里的这个词是不是常用词、填了简码的常用语（iOS commonWordTexts，07-4）：点错删掉后它又排到首选时，不去删它的学习记录。
     * 在引擎线程上调用（只读 StateFlow 的值）。
     */
    fun isCommon(text: String): Boolean =
        WordStore.words.value.any { it.text == text } ||
            WordStore.phrases.value.any { it.shortcut.isNotEmpty() && LogicPhrase(text = it.text).flattened == text }

    /** 候选里的样子（换行、制表符写成空格）→ 常用语原文；不是这样的常用语就原样返回。 */
    fun original(text: String, phrases: List<KeyboardPhrase>): String {
        val match = phrases.firstOrNull { it.shortcut.isNotEmpty() && it.text != text && LogicPhrase(text = it.text).flattened == text }
        return match?.text ?: text
    }
}

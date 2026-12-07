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
    fun entries(): List<PhraseEntry> =
        LogicWords.phraseEntries(WordStore.words.value.map { LogicWord(it.text, it.pinyin, it.shortcut) })

    fun priority(): List<PhraseEntry> =
        LogicWords.phraseShortcutEntries(WordStore.phrases.value.map { LogicPhrase(it.title, it.text, it.shortcut) })

    /** 返回 true 表示短语表变了，键盘要重建会话才读得到。 */
    fun write(userDir: File, doublePinyin: DoublePinyin?): Boolean = PhraseTables.write(userDir, entries(), priority(), doublePinyin)
}

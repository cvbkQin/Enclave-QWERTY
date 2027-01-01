package cn.enclavekb.enclave.words

import android.icu.text.Transliterator
import cn.enclavekb.enclave.logic.common.CommonWords

/** 汉字注音（iOS CommonWordStore.pinyin(of:)）：「你好」→ ni hao；没有汉字返回空。用 ICU 的 Han-Latin，只注汉字部分。 */
object Pinyin {
    private val transliterator by lazy { Transliterator.getInstance("Han-Latin; Latin-ASCII") }

    @Synchronized
    fun of(text: String): String {
        if (!CommonWords.containsHanzi(text)) return ""
        return runCatching {
            CommonWords.cleanPinyin(transliterator.transliterate(text.filter { CommonWords.containsHanzi(it.toString()) }))
        }.getOrDefault("")
    }
}

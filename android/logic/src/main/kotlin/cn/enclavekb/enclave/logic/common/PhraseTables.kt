package cn.enclavekb.enclave.logic.common

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import java.io.File

/**
 * 常用词写成 librime 的短语表（iOS 的 RimeEngine.updatePhrases）：全拼、九宫格数字各一份，外加九宫格拼写栏显示拼音用的一份，
 * 放在用户目录。内容没变就不写；返回 true 表示有文件变了，调用的地方要重建会话让引擎重新读。
 */
object PhraseTables {
    const val QWERTY = "enclave_phrase.txt"
    const val NINE_KEY = "enclave_phrase_t9.txt"
    const val NINE_KEY_PINYIN = "enclave_phrase_t9_pinyin.txt"

    fun write(userDir: File, entries: List<PhraseEntry>, priority: List<PhraseEntry> = emptyList(), doublePinyin: DoublePinyin? = null): Boolean {
        val files = listOf(
            QWERTY to CommonWords.phraseTable(entries, false, priority, doublePinyin),
            NINE_KEY to CommonWords.phraseTable(entries, true, priority),
            NINE_KEY_PINYIN to CommonWords.nineKeyPinyinTable(priority + entries),
        )
        var changed = false
        userDir.mkdirs()
        for ((name, table) in files) {
            val file = File(userDir, name)
            if (file.isFile && file.readText() == table) continue
            file.writeText(table)
            changed = true
        }
        return changed
    }
}

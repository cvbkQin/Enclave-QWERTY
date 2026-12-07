package cn.enclavekb.enclave.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.icu.text.Transliterator
import android.os.PersistableBundle
import cn.enclavekb.enclave.clipboard.ClipItem
import cn.enclavekb.enclave.clipboard.ClipboardRecords
import cn.enclavekb.enclave.ime.keyboard.ClipPeek
import cn.enclavekb.enclave.ime.keyboard.QuickSource
import cn.enclavekb.enclave.ime.keyboard.QuickSplit
import cn.enclavekb.enclave.logic.common.CommonWords
import cn.enclavekb.enclave.logic.common.PhraseDisplay
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.WordStore

/**
 * 「常用 / 剪贴板」面板在安卓上的数据（07-9）：系统剪贴板（ClipboardManager，安卓 10 起只有默认输入法和前台 App 读得到）、
 * 剪贴板记录（[ClipboardRecords]）、常用语（[WordStore]）、面板的显示设置（[Prefs]，键名照 iOS）。
 */
class AndroidQuickSource(private val context: Context) : QuickSource {
    private val clipboard: ClipboardManager? get() = context.getSystemService(ClipboardManager::class.java)

    override val historyEnabled: Boolean get() = ClipboardRecords.isEnabled
    override val autoSaveActive: Boolean get() = ClipboardRecords.autoSaveActive
    override val maxItems: Int get() = ClipboardRecords.maxItems

    override fun clips(): List<ClipItem> = ClipboardRecords.load()
    override fun addClip(text: String): List<ClipItem> = ClipboardRecords.add(text)
    override fun removeClip(id: String) = ClipboardRecords.remove(id)
    override fun clearClips() = ClipboardRecords.clear()

    override fun phrases(): List<KeyboardPhrase> = WordStore.phrases.value

    /** 存进常用词（拼音按汉字自动注音，英文、数字没有拼音就空着，在 App 里补），也放到键盘常用语（iOS performClipAction .addToPhrases）。 */
    override fun addToPhrases(text: String): List<KeyboardPhrase> {
        val words = WordStore.words.value
        if (words.none { it.text == text }) WordStore.saveWords(words + CommonWord(text, pinyinOf(text)))
        val phrases = WordStore.phrases.value
        val next = if (phrases.any { it.text == text }) phrases else phrases + KeyboardPhrase(text)
        if (next !== phrases) WordStore.savePhrases(next)
        return next
    }

    private fun pinyinOf(text: String): String {
        if (!CommonWords.containsHanzi(text)) return ""
        return runCatching { CommonWords.cleanPinyin(Transliterator.getInstance("Han-Latin; Latin-ASCII").transliterate(text.filter { CommonWords.containsHanzi(it.toString()) })) }
            .getOrDefault("")
    }

    override var phraseDisplay: PhraseDisplay
        get() = PhraseDisplay.entries.firstOrNull { it.id == Prefs.snapshot[PrefKeys.phraseDisplay] } ?: PhraseDisplay.BOTH
        set(value) { Prefs.launchEdit { it[PrefKeys.phraseDisplay] = value.id } }

    override var quickSplit: Float
        get() = QuickSplit.stored(Prefs.snapshot[PrefKeys.quickSplit])
        set(value) { Prefs.launchEdit { it[PrefKeys.quickSplit] = value.toDouble() } }

    override var panelLeftAt: Long
        get() = Prefs.snapshot[PrefKeys.clipboardPanelLeftAt]?.let { (it * 1000).toLong() } ?: 0L
        set(value) { Prefs.launchEdit { it[PrefKeys.clipboardPanelLeftAt] = value / 1000.0 } }

    /** 键盘里改的要马上读得到（DataStore 写是异步的），先记在内存里。 */
    private var seen: Long? = null

    override var lastSeen: Long?
        get() = seen ?: Prefs.snapshot[PrefKeys.clipboardLastSeen]
        set(value) {
            seen = value
            Prefs.launchEdit { prefs ->
                if (value == null) {
                    prefs.remove(PrefKeys.clipboardLastSeen)
                } else {
                    prefs[PrefKeys.clipboardLastSeen] = value
                }
            }
        }

    /** 只看描述（不读内容）：有没有文字、时间戳、敏感标记。 */
    override fun peek(): ClipPeek? {
        val cm = clipboard ?: return null
        if (!cm.hasPrimaryClip()) return null
        val description = cm.primaryClipDescription ?: return null
        if (!hasText(description)) return null
        return ClipPeek(stamp(description), isSensitive(description.extras))
    }

    override fun readText(): String? {
        val clip = clipboard?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    override fun copy(text: String): ClipPeek? {
        val cm = clipboard ?: return null
        cm.setPrimaryClip(ClipData.newPlainText("Enclave", text))
        return peek()
    }

    private fun hasText(description: ClipDescription): Boolean =
        description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)

    /** 安卓没有 changeCount：用这次复制的时间戳（API 26 起有）区分不同的复制。 */
    private fun stamp(description: ClipDescription): Long = description.timestamp

    companion object {
        /** 安卓 13 起的 ClipDescription.EXTRA_IS_SENSITIVE，密码管理器、银行 App 复制密码时会带上；老系统上也有 App 照着带。 */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

        fun isSensitive(extras: PersistableBundle?): Boolean {
            if (extras == null) return false
            return extras.getBoolean(EXTRA_IS_SENSITIVE, false)
        }
    }
}

package cn.enclavekb.enclave.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.datastore.preferences.core.MutablePreferences
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.enclavekb.enclave.clipboard.ClipItem
import cn.enclavekb.enclave.clipboard.ClipboardRecords
import cn.enclavekb.enclave.ime.keyboard.ClipPeek
import cn.enclavekb.enclave.ime.keyboard.QuickSource
import cn.enclavekb.enclave.ime.keyboard.QuickSplit
import cn.enclavekb.enclave.logic.common.PhraseDisplay
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.WordStore
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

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

    override fun addToPhrases(text: String, saved: (List<KeyboardPhrase>, Boolean) -> Unit) {
        val owner = context as? LifecycleOwner ?: return
        owner.lifecycleScope.launch {
            val result = saveClipboardPhrase(text, Prefs::edit) ?: return@launch
            saved(result.phrases, result.added)
        }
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

    /**
     * 只看描述（不读内容）：有没有文字、时间戳、敏感标记。
     * 有的系统（厂商的剪贴板权限）读剪贴板时会抛异常：当作没有，不让复制事件把键盘弄崩（07-9 对齐 iOS bug #51 时补上）。
     */
    override fun peek(): ClipPeek? = runCatching {
        val cm = clipboard ?: return null
        if (!cm.hasPrimaryClip()) return null
        val description = cm.primaryClipDescription ?: return null
        if (!hasText(description)) return null
        ClipPeek(stamp(description), isSensitive(description.extras))
    }.getOrNull()

    /** 读不到（系统拒绝、抛异常、刚被清掉）时是 null：这一次不算看过（iOS bug #51）。空剪贴板读出来是 ""。 */
    override fun readText(): String? = runCatching {
        val clip = clipboard?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        clip.getItemAt(0).coerceToText(context)?.toString()
    }.getOrNull()

    override fun copy(text: String): ClipPeek? {
        val cm = clipboard ?: return null
        runCatching { cm.setPrimaryClip(ClipData.newPlainText("Enclave", text)) }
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

/** F13：只在常用语这一项里查重和追加。等 DataStore 确认落盘后才把结果交给面板。 */
internal data class SavedPhrase(val phrases: List<KeyboardPhrase>, val added: Boolean)

internal suspend fun saveClipboardPhrase(
    text: String,
    edit: suspend ((MutablePreferences) -> Unit) -> Unit,
): SavedPhrase? {
    if (text.isEmpty()) return null
    var result: SavedPhrase? = null
    try {
        edit { prefs ->
            val key = PrefKeys.keyboardPhrases
            val raw = prefs[key]
            val entries = if (raw == null) JsonArray(emptyList()) else Json.parseToJsonElement(raw) as? JsonArray ?: return@edit
            val phrases = KeyboardPhrase.listFromJson(entries)
            // 有一条读不出来也不覆盖原数据。重复收藏不改标题、简码和顺序。
            if (phrases.size != entries.size) return@edit
            if (phrases.any { it.text == text }) {
                result = SavedPhrase(phrases, added = false)
            } else {
                val phrase = KeyboardPhrase(text)
                prefs[key] = JsonArray(entries + phrase.toJson()).toString()
                result = SavedPhrase(phrases + phrase, added = true)
            }
        }
    } catch (_: IOException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    return result
}

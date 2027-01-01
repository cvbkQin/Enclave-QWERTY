package cn.enclavekb.enclave.ime.keyboard

import android.content.Context
import android.graphics.Paint
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import cn.enclavekb.enclave.settings.Prefs

/**
 * 键盘在安卓上的系统能力：震动和按键音跟系统设置走（系统里关了「触摸振动」「按键音」就没有）。
 *
 * 设置页（07-6）把设置存在 DataStore 的 settings.v1 里（[Prefs]），键盘的开关和布局都从那里读：
 * 震动、按键音（keyHaptics、keySound），布局、九宫格拼音位置、「，。」键位（[SETTINGS_KEYS]），键盘里切换时也写回那里。
 * 以前读的是 SharedPreferences「keyboard」，和设置页没接上，App 里切九宫格、关震动和按键音键盘都不理（12-07 真机）。
 * 只有键盘自己的东西（最近用过的 emoji、颜文字）还留在 SharedPreferences「keyboard」。
 */
class AndroidKeyboardPlatform(private val context: Context) : KeyboardPlatform {
    override fun text(id: Int): String = context.getString(id)

    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("keyboard", Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** 按键所在的视图（震动要从视图发）；键盘界面建好后由服务设。 */
    var view: View? = null

    override val scheduler = Scheduler { delay, block ->
        val runnable = Runnable(block)
        handler.postDelayed(runnable, delay)
        Cancellable { handler.removeCallbacks(runnable) }
    }

    override val keyPopup: Boolean get() = Prefs.currentSettings().keyPopup

    override fun feedback(kind: FeedbackKind) {
        val settings = Prefs.settings.value
        if (settings.keyHaptics) view?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (settings.keySound) {
            // 不带音量的 playSoundEffect 会看系统的「触摸提示音」开关。
            audio?.playSoundEffect(
                when (kind) {
                    FeedbackKind.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                    FeedbackKind.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                    FeedbackKind.RETURN -> AudioManager.FX_KEYPRESS_RETURN
                    else -> AudioManager.FX_KEYPRESS_STANDARD
                },
            )
        }
    }

    override val quick: QuickSource by lazy { cn.enclavekb.enclave.ime.AndroidQuickSource(context) }

    override fun syllableCost(syllable: String): Double? =
        cn.enclavekb.enclave.ime.InputLogic.get(context).syllableLM?.lookup(syllable.toByteArray(Charsets.US_ASCII))?.prefix

    override fun getString(key: String): String? =
        if (key in SETTINGS_KEYS) Prefs.settings.value.string(key) else prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        if (key in SETTINGS_KEYS) Prefs.setSettings(key, value) else prefs.edit().putString(key, value).apply()
    }

    override fun textWidth(text: String, fontSize: Float): Float {
        paint.textSize = fontSize * density
        return paint.measureText(text) / density
    }

    override fun emojiCatalog(): List<EmojiData.Section> = cached ?: synchronized(this) {
        cached ?: load().also { cached = it }
    }

    @Volatile private var cached: List<EmojiData.Section>? = null

    private fun load(): List<EmojiData.Section> = try {
        val text = context.assets.open("keyboard/emoji_panel.tsv").bufferedReader().use { it.readText() }
        val probe = Paint()
        EmojiData.parse(text) { probe.hasGlyph(it) }
    } catch (e: Exception) {
        Log.w("EnclaveIme", "读表情表失败", e)
        emptyList()
    }

    companion object {
        /** 存在 settings.v1 里、和设置页共用的键（键名、取值照 iOS Shared/Settings.swift）。 */
        val SETTINGS_KEYS = setOf(
            KeyboardModel.PREF_LAYOUT,
            KeyboardModel.PREF_DISPLAY,
            KeyboardModel.PREF_QUICK_PUNCT,
            "inputLanguage",
            "doublePinyinHintMode",
        )
    }
}

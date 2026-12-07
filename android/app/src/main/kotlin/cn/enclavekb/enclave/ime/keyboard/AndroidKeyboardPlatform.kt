package cn.enclavekb.enclave.ime.keyboard

import android.content.Context
import android.graphics.Paint
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * 键盘在安卓上的系统能力：震动和按键音跟系统设置走（系统里关了「触摸振动」「按键音」就没有），
 * 键盘自己的开关先存在 SharedPreferences「keyboard」里，键名照 iOS 的 Shared/Settings.swift（keyHaptics、keySound），07-6 接设置页。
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

    override fun feedback(kind: FeedbackKind) {
        if (prefs.getBoolean("keyHaptics", true)) view?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (prefs.getBoolean("keySound", true)) {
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

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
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
}

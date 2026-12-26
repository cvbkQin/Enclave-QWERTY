package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.ime.keyboard.KeyKind
import cn.enclavekb.enclave.ime.keyboard.KeySpec
import cn.enclavekb.enclave.ime.keyboard.KeyTouchListener
import cn.enclavekb.enclave.ime.keyboard.KeyboardModel
import cn.enclavekb.enclave.logic.touch.KeyRect

/**
 * 键盘界面（07-4）的触摸接到输入逻辑（07-5）：动态热区判键（[InputLogic.resolveTouch]），
 * 每次真正打出的键报给纠错和手指校准（[InputLogic.keyTouched]）。坐标都是键盘区里的 dp。主线程调用。
 */
class LogicTouchListener(
    private val logic: InputLogic,
    private val model: KeyboardModel,
    /** 算进还在排队、引擎没处理完的键之后的拼音（iOS QueuedEngine.expectedRawInput）：手快时不按旧的拼音判键。 */
    private val expectedRawInput: () -> String = { model.rawInput },
) : KeyTouchListener {
    private var cachedKeys: List<KeySpec>? = null
    private var cachedRects: List<KeyRect> = emptyList()

    private fun rects(keys: List<KeySpec>): List<KeyRect> {
        if (cachedKeys !== keys) {
            cachedKeys = keys
            cachedRects = keys.map(::rect)
        }
        return cachedRects
    }

    override fun resolve(x: Float, y: Float, hit: KeySpec, keys: List<KeySpec>): KeySpec {
        val rects = rects(keys)
        val index = keys.indexOf(hit)
        if (index < 0) return hit
        // 同 iOS KeyTouchView.key(at:)：拼音上下文用算进排队键的拼音（没在打时是空串，开头的字母也按拼音规律偏），
        // 双拼时按键对算。
        val raw = if (model.touchUsesPinyin) expectedRawInput() else null
        val chosen = logic.resolveTouch(x, y, rects[index], rects, raw, model.touchDoublePinyin)
        if (chosen === rects[index]) return hit
        return keys.getOrNull(rects.indexOf(chosen)) ?: hit
    }

    override fun onFired(key: KeySpec, x: Float, y: Float) {
        if (model.quick.privateField) return
        logic.keyTouched(rect(key), x, y, isDelete = key.kind == KeyKind.Delete)
    }

    private fun rect(key: KeySpec): KeyRect {
        val (kind, symbol) = when (val k = key.kind) {
            is KeyKind.Letter -> KeyRect.Kind.LETTER to k.letter
            is KeyKind.Nine -> if (k.digit.length == 1 && k.digit[0] in '2'..'9') KeyRect.Kind.NINE to k.digit else KeyRect.Kind.OTHER to k.digit
            else -> KeyRect.Kind.OTHER to key.id
        }
        val f = key.frame
        return KeyRect(kind, symbol, f.x, f.y, f.width, f.height)
    }
}

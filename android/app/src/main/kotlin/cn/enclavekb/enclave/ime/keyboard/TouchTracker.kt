package cn.enclavekb.enclave.ime.keyboard

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** 定时器（主线程上的 Handler；测试里换成假的）。 */
fun interface Scheduler {
    fun schedule(delayMs: Long, block: () -> Unit): Cancellable
}

fun interface Cancellable {
    fun cancel()
}

/** 触摸层要键盘做的事。坐标都是按键区里的 dp。 */
interface TouchHost {
    val layout: KeyLayoutResult
    val isComposing: Boolean
    /** 按下时的震动、按键音、按下的样子。feedback=false：手指滑过来换键，不再震。 */
    fun keyPressed(key: KeySpec, feedback: Boolean)
    fun keyReleased(id: String)
    /** 打出这个键（松手、另一根手指按下、删除键按下和连删）。x、y 是按下的位置。 */
    fun fire(key: KeySpec, x: Float, y: Float)
    /** Shift、123 这类按下就生效的键。返回切换后的排法（切了页手指底下可能换了键）。 */
    fun fireImmediately(key: KeySpec): KeyLayoutResult
    /** 弹出长按备选（一排）或九宫格十字；没有可弹的返回 false。held：长按出来的（不是划出来的）。 */
    fun showPopup(key: KeySpec, originX: Float, originY: Float, held: Boolean): Boolean
    /** 长按「中/英」弹出布局菜单。 */
    fun showLayoutMenu(key: KeySpec): Boolean
    fun movePopup(x: Float, y: Float)
    fun commitPopup()
    fun cancelPopup()
    fun setTrackpad(active: Boolean)
    fun moveCursor(steps: Int)
    /** 从 123 滑到符号上打完，回到字母页。 */
    fun returnToLetters()
    /** 07-8：回车键按下后划了 (dx, dy) 松手。是识意时往上、往左划另有作用，返回 true 就不再当回车。 */
    fun returnSwipe(dx: Float, dy: Float): Boolean = false
}

/**
 * 07-5 接动态热区和纠错的地方：按键位置和每次的触摸点都从这里出去。
 * resolve：手指落在 hit 的格子里（或缝里最近的是 hit），按拼音规律改判成别的键；默认不改。
 * onFired：一个键打出去了，落点是 (x, y)。
 */
interface KeyTouchListener {
    fun resolve(x: Float, y: Float, hit: KeySpec, keys: List<KeySpec>): KeySpec = hit
    fun onFired(key: KeySpec, x: Float, y: Float) {}
}

/**
 * 按键的触摸手感（iOS Keyboard/KeyTouchView.swift）：
 * 多指连打（新手指按下时先打出上一个没松开的字符键）、手指滑到别的键上跟着换、Shift 和 123 按下就生效、
 * 从 123 滑到符号上松手直接打出来、删除键长按连删并加速、空格长按或左右滑移动光标、字符键长按弹备选、
 * 九宫格按住往外划出十字、长按「中/英」出布局菜单。
 */
class TouchTracker(
    private val host: TouchHost,
    private val scheduler: Scheduler,
    var listener: KeyTouchListener? = null,
) {
    private class Tracking(var key: KeySpec, var startX: Float, var startY: Float) {
        var fired = false
        var timer: Cancellable? = null
        var repeats = 0
        var trackpadX: Float? = null
        var trackpadLastX = 0f
        var trackpadLastTime = 0L
        var slidFromLayer = false
        var popup = false
        // 07-8：最后的位置（回车键划动用）。
        var lastX = startX
        var lastY = startY
    }

    private val tracking = LinkedHashMap<Long, Tracking>()

    val isTracking: Boolean get() = tracking.isNotEmpty()

    fun keyAt(x: Float, y: Float): KeySpec? {
        val keys = host.layout.keys
        val hit = keys.firstOrNull { it.frame.contains(x, y) } ?: keys.minByOrNull { it.frame.distance2(x, y) } ?: return null
        return listener?.resolve(x, y, hit, keys) ?: hit
    }

    fun down(pointer: Long, x: Float, y: Float, timeMs: Long) {
        // 另一根手指按下：之前还没松开的字符键先打出来，快速连打不丢字。
        for (other in tracking.values) {
            if (!other.fired && other.key.kind.typesCharacter) {
                other.fired = true
                other.timer?.cancel()
                fire(other)
                host.keyReleased(other.key.id)
            }
        }
        if (host.layout.isOverlay(x, y)) return
        val key = keyAt(x, y) ?: return
        val state = Tracking(key, x, y)
        tracking[pointer] = state
        host.keyPressed(key, feedback = true)
        when (key.kind) {
            KeyKind.Globe, KeyKind.Shift -> {
                host.fireImmediately(key)
                state.fired = true
            }
            is KeyKind.Layer -> {
                state.fired = true
                val next = host.fireImmediately(key)
                // 切页后同名的键不在原处：手指底下已经不是它了，不再画按下。
                if (next.keys.firstOrNull { it.id == key.id }?.frame != key.frame) host.keyReleased(key.id)
            }
            KeyKind.Delete -> {
                state.fired = true
                fire(state)
                state.timer = scheduler.schedule(DELETE_DELAY) { repeatDelete(state) }
            }
            KeyKind.Space -> {
                state.timer = scheduler.schedule(TRACKPAD_DELAY) {
                    if (!state.fired && state in tracking.values && !host.isComposing) startTrackpad(state, state.startX, timeMs + TRACKPAD_DELAY)
                }
            }
            KeyKind.ToggleChinese -> {
                state.timer = scheduler.schedule(LONG_PRESS) {
                    if (!state.fired && state in tracking.values && host.showLayoutMenu(state.key)) {
                        state.popup = true
                        state.fired = true
                    }
                }
            }
            else -> if (key.kind.typesCharacter) scheduleAlternates(state)
        }
    }

    fun move(pointer: Long, x: Float, y: Float, timeMs: Long) {
        val state = tracking[pointer] ?: return
        state.lastX = x
        state.lastY = y
        if (state.popup) {
            host.movePopup(x, y)
            return
        }
        // 九宫格：按住往上下左右划，十字马上出来并选中那个方向。
        if (!state.fired && state.key.kind.flicks(host.isComposing) &&
            hypot(x - state.startX, y - state.startY) > max(FLICK_MIN, state.key.frame.width * FLICK_RATIO) &&
            host.showPopup(state.key, state.startX, state.startY, held = false)
        ) {
            state.timer?.cancel()
            state.popup = true
            state.fired = true
            host.movePopup(x, y)
            return
        }
        // 空格左右划（安卓上的习惯）：划出一小段就开始移光标，不用等长按。
        if (!state.fired && state.key.kind == KeyKind.Space && !host.isComposing && abs(x - state.startX) > TRACKPAD_SLIDE) {
            state.timer?.cancel()
            startTrackpad(state, state.startX, timeMs)
        }
        state.trackpadX?.let { lastX ->
            // 慢慢划每 10 dp 一个字，好对准；划得快每个字只要 4 dp。
            var speed = 0f
            if (timeMs > state.trackpadLastTime) speed = abs(x - state.trackpadLastX) / ((timeMs - state.trackpadLastTime) / 1000f)
            state.trackpadLastX = x
            state.trackpadLastTime = timeMs
            val width = max(TRACKPAD_SLOW - speed / 120f, TRACKPAD_FAST)
            val steps = ((x - lastX) / width).toInt()
            if (steps != 0) {
                host.moveCursor(steps)
                state.trackpadX = lastX + steps * width
            }
            return
        }
        val layerSlide = state.key.kind is KeyKind.Layer || state.slidFromLayer
        if (!((state.key.kind.typesCharacter && !state.fired) || layerSlide)) return
        if (host.layout.isOverlay(x, y)) return
        val next = keyAt(x, y) ?: return
        if (next.id == state.key.id || !next.kind.typesCharacter) return
        // 手指滑到别的字符键上：气泡跟着换，松手时打出最后停留的那个。
        host.keyReleased(state.key.id)
        host.keyPressed(next, feedback = false)
        if (layerSlide) {
            state.slidFromLayer = true
            state.fired = false
        }
        state.key = next
        state.startX = x
        state.startY = y
        state.timer?.cancel()
        scheduleAlternates(state)
    }

    fun up(pointer: Long) {
        val state = tracking.remove(pointer) ?: return
        state.timer?.cancel()
        when {
            state.popup -> host.commitPopup()
            state.trackpadX != null -> host.setTrackpad(false)
            !state.fired && state.key.kind == KeyKind.Return &&
                host.returnSwipe(state.lastX - state.startX, state.lastY - state.startY) -> {}
            !state.fired -> {
                fire(state)
                if (state.slidFromLayer) host.returnToLetters()
            }
        }
        host.keyReleased(state.key.id)
    }

    fun cancel(pointer: Long) {
        val state = tracking.remove(pointer) ?: return
        state.timer?.cancel()
        if (state.trackpadX != null) host.setTrackpad(false)
        if (state.popup) host.cancelPopup()
        host.keyReleased(state.key.id)
    }

    fun cancelAll() {
        tracking.keys.toList().forEach(::cancel)
    }

    private fun fire(state: Tracking) {
        listener?.onFired(state.key, state.startX, state.startY)
        host.fire(state.key, state.startX, state.startY)
    }

    private fun startTrackpad(state: Tracking, x: Float, timeMs: Long) {
        state.fired = true
        state.trackpadX = x
        state.trackpadLastX = x
        state.trackpadLastTime = timeMs
        host.setTrackpad(true)
    }

    /** 字符键按住 0.4 秒弹出备选。 */
    private fun scheduleAlternates(state: Tracking) {
        state.timer = scheduler.schedule(LONG_PRESS) {
            if (!state.fired && state in tracking.values && host.showPopup(state.key, state.startX, state.startY, held = true)) {
                state.popup = true
                state.fired = true
            }
        }
    }

    /** 删除键：按住 0.45 秒后开始连删，越删越快。 */
    private fun repeatDelete(state: Tracking) {
        if (state !in tracking.values) return
        fire(state)
        state.repeats += 1
        val interval = if (state.repeats > 20) 40L else if (state.repeats > 8) 70L else 100L
        state.timer = scheduler.schedule(interval) { repeatDelete(state) }
    }

    companion object {
        const val LONG_PRESS = 400L
        const val DELETE_DELAY = 450L
        const val TRACKPAD_DELAY = 350L
        const val TRACKPAD_SLIDE = 16f
        const val TRACKPAD_SLOW = 10f
        const val TRACKPAD_FAST = 4f
        const val FLICK_MIN = 24f
        const val FLICK_RATIO = 0.4f
    }
}

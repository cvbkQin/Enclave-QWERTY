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
    /**
     * 回答卡里回车是识意时（第 70 条，EA2）：按住 0.3 秒或拖过 16 弹出「上润色、左问答」的十字，先选中中间。
     * 不是识意、执行中、识意框空着返回 false，照常当回车。
     */
    fun showEnterCross(key: KeySpec, originX: Float, originY: Float): Boolean = false
    fun moveEnterCross(x: Float, y: Float) {}
    /** 松手执行选中的那个；滑出十字松手是取消。 */
    fun commitEnterCross() {}
    fun cancelEnterCross() {}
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
 * 九宫格按住往外划出十字、长按「中/英」出布局菜单、回答卡里按住或拖动回车出识意十字。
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
        /** 长按或左右划空格变成触控板后，手指移动换成光标移动（iOS bug #61，[TrackpadCursor]）。 */
        var trackpad: TrackpadCursor? = null
        var slidFromLayer = false
        var popup = false
        /** 回车的识意十字弹出来了（EA2）。 */
        var enterCross = false
        // 最后的位置（空格变触控板时从这里起算）。
        var lastX = startX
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
        // 另一个触点完成字符时可能同时退出部件模式并清除剩余触点。
        for (other in tracking.values.toList()) {
            if (other in tracking.values && !other.fired && other.key.kind.typesCharacter) {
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
                    // 从手指现在的位置起算：按住时手指微微挪过，不该一变成触控板就跳一个字。
                    if (!state.fired && state in tracking.values && !host.isComposing) startTrackpad(state, state.lastX, timeMs + TRACKPAD_DELAY)
                }
            }
            KeyKind.Return -> {
                state.timer = scheduler.schedule(ENTER_CROSS_DELAY) {
                    if (!state.fired && state in tracking.values && host.showEnterCross(state.key, state.startX, state.startY)) {
                        state.enterCross = true
                        state.fired = true
                    }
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
        if (state.popup) {
            host.movePopup(x, y)
            return
        }
        if (state.enterCross) {
            host.moveEnterCross(x, y)
            return
        }
        // 回答卡里的回车（识意）：拖过 16 马上弹十字，手指在哪选哪。
        if (!state.fired && state.key.kind == KeyKind.Return &&
            hypot(x - state.startX, y - state.startY) > ENTER_CROSS_DISTANCE &&
            host.showEnterCross(state.key, state.startX, state.startY)
        ) {
            state.timer?.cancel()
            state.enterCross = true
            state.fired = true
            host.moveEnterCross(x, y)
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
        state.trackpad?.let { cursor ->
            // 慢慢划每 10 dp 一个字，好对准；划得快每个字只要 4 dp（见 TrackpadCursor）。
            val steps = cursor.move(x, timeMs / 1000.0)
            if (steps != 0) host.moveCursor(steps)
            return
        }
        // 换页键（123、#@¥、返回）按下就换了页，新页面上手指底下可能正好是个符号：九宫格 #@¥ 的位置在符号页上
        // 压着「-」「/」。手指还在原来那颗键的范围里，只是点的时候轻微一动，不算滑过去；不然点一下 #@¥ 就打出「/」
        // 又跳回九宫格（12-11 用户录屏，iOS bug #62 同一处）。滑出这颗键才算从换页键滑到符号上。
        val layerSlide = (state.key.kind is KeyKind.Layer && !state.key.frame.contains(x, y)) || state.slidFromLayer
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
            state.enterCross -> host.commitEnterCross()
            state.trackpad != null -> host.setTrackpad(false)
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
        if (state.trackpad != null) host.setTrackpad(false)
        if (state.popup) host.cancelPopup()
        if (state.enterCross) host.cancelEnterCross()
        host.keyReleased(state.key.id)
    }

    /** 新码或重输只终止此前的退格手势。即使有迟到定时器，旧对象也不再在追踪集合中。 */
    fun cancelDeletes() {
        tracking.filterValues { it.key.kind == KeyKind.Delete }.keys.forEach(::cancel)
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
        state.trackpad = TrackpadCursor(x, timeMs / 1000.0)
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
        const val ENTER_CROSS_DELAY = 300L
        const val ENTER_CROSS_DISTANCE = 16f
        const val DELETE_DELAY = 450L
        const val TRACKPAD_DELAY = 350L
        const val TRACKPAD_SLIDE = 16f
        const val FLICK_MIN = 24f
        const val FLICK_RATIO = 0.4f
    }
}

package cn.enclavekb.enclave.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchTrackerTest {
    private class FakeScheduler : Scheduler {
        var now = 0L
        private val tasks = ArrayList<Triple<Long, () -> Unit, BooleanArray>>()
        override fun schedule(delayMs: Long, block: () -> Unit): Cancellable {
            val cancelled = booleanArrayOf(false)
            tasks += Triple(now + delayMs, block, cancelled)
            return Cancellable { cancelled[0] = true }
        }
        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = tasks.filter { !it.third[0] && it.first <= end }.minByOrNull { it.first } ?: break
                tasks.remove(next)
                now = next.first
                next.second()
            }
            now = end
        }
    }

    private class Host : TouchHost {
        var state = KeyLayoutState()
        override var layout = KeyLayout.build(state, 400f)
        override var isComposing = false
        val fired = ArrayList<String>()
        val events = ArrayList<String>()
        var cursor = 0
        var popup: AlternatesPopup? = null
        override fun keyPressed(key: KeySpec, feedback: Boolean) { events += "down ${key.id}" }
        override fun keyReleased(id: String) { events += "up $id" }
        override fun fire(key: KeySpec, x: Float, y: Float) { fired += key.id }
        override fun fireImmediately(key: KeySpec): KeyLayoutResult {
            fired += key.id
            val kind = key.kind
            if (kind is KeyKind.Layer) { state = state.copy(layer = kind.target); layout = KeyLayout.build(state, 400f) }
            return layout
        }
        override fun showPopup(key: KeySpec, originX: Float, originY: Float, held: Boolean): Boolean {
            val row = KeyLayout.alternates(key, 400f) ?: return false
            popup = AlternatesPopup.make(key, row, 400f)
            return true
        }
        override fun showLayoutMenu(key: KeySpec) = false
        override fun movePopup(x: Float, y: Float) { popup = popup?.copy(selected = popup!!.index(x)) }
        override fun commitPopup() { fired += "alt:" + popup!!.options[popup!!.selected]; popup = null }
        override fun cancelPopup() { popup = null }
        override fun setTrackpad(active: Boolean) { events += "trackpad $active" }
        override fun moveCursor(steps: Int) { cursor += steps }
        override fun returnToLetters() { state = state.copy(layer = KeyLayer.LETTERS); layout = KeyLayout.build(state, 400f); fired += "letters" }
    }

    private fun center(host: Host, id: String) = host.layout.keys.first { it.id == id }.cap.let { it.midX to it.midY }

    @Test
    fun tapFiresOnRelease() {
        val host = Host()
        val t = TouchTracker(host, FakeScheduler())
        val (x, y) = center(host, "q")
        t.down(1, x, y, 0)
        assertTrue(host.fired.isEmpty())
        t.up(1)
        assertEquals(listOf("q"), host.fired)
    }

    @Test
    fun secondFingerCommitsFirst() {
        val host = Host()
        val t = TouchTracker(host, FakeScheduler())
        val (qx, qy) = center(host, "q")
        val (wx, wy) = center(host, "w")
        t.down(1, qx, qy, 0)
        t.down(2, wx, wy, 10)
        assertEquals(listOf("q"), host.fired)
        t.up(1)
        t.up(2)
        assertEquals(listOf("q", "w"), host.fired)
    }

    @Test
    fun slideChangesKey() {
        val host = Host()
        val t = TouchTracker(host, FakeScheduler())
        val (qx, qy) = center(host, "q")
        val (ex, ey) = center(host, "e")
        t.down(1, qx, qy, 0)
        t.move(1, ex, ey, 50)
        t.up(1)
        assertEquals(listOf("e"), host.fired)
    }

    @Test
    fun longPressShowsAlternates() {
        val host = Host()
        val s = FakeScheduler()
        val t = TouchTracker(host, s)
        val (x, y) = center(host, "u")
        t.down(1, x, y, 0)
        s.advance(450)
        val popup = host.popup!!
        val seven = popup.options.indexOf("7")
        t.move(1, popup.frame.x + AlternatesPopup.CELL_WIDTH * seven + 5, y - 60, 500)
        t.up(1)
        assertEquals(listOf("alt:7"), host.fired)
    }

    @Test
    fun deleteRepeatsFaster() {
        val host = Host()
        val s = FakeScheduler()
        val t = TouchTracker(host, s)
        val (x, y) = center(host, "delete")
        t.down(1, x, y, 0)
        assertEquals(1, host.fired.size)
        s.advance(450 + 100 * 8)
        val count = host.fired.size
        assertTrue("连删了 $count 次", count >= 9)
        t.up(1)
        s.advance(1000)
        assertEquals(count, host.fired.size)
    }

    @Test
    fun spaceSlideMovesCursor() {
        val host = Host()
        val t = TouchTracker(host, FakeScheduler())
        val (x, y) = center(host, "space")
        t.down(1, x, y, 0)
        t.move(1, x - 20, y, 100)
        t.move(1, x - 60, y, 1000)
        t.up(1)
        assertTrue(host.cursor < -2)
        assertTrue(host.fired.isEmpty())
        assertTrue(host.events.contains("trackpad false"))
    }

    @Test
    fun slideFromLayerTypesSymbolAndReturns() {
        val host = Host()
        val t = TouchTracker(host, FakeScheduler())
        val (x, y) = center(host, "layer")
        t.down(1, x, y, 0)
        assertEquals(KeyLayer.NUMBERS, host.state.layer)
        val (sx, sy) = center(host, "s0-0")
        t.move(1, sx, sy, 100)
        t.up(1)
        assertEquals(listOf("layer", "s0-0", "letters"), host.fired)
    }

    /**
     * 点换页键时手指轻微一动（还在这颗键里）：只换页，不算滑到新页面手指底下的符号上（12-11 用户录屏：
     * 九宫格点「#@¥」，符号页只闪一下就打出「/」或「-」又跳回九宫格；iOS bug #62 同一处）。
     */
    @Test
    fun tapLayerWithJitterOnlySwitches() {
        for ((nine, id) in listOf(true to "symbols", true to "layer", false to "layer")) {
            val host = Host()
            host.state = KeyLayoutState(nineKey = nine)
            host.layout = KeyLayout.build(host.state, 400f)
            val t = TouchTracker(host, FakeScheduler())
            val key = host.layout.keys.first { it.id == id }
            val (x, y) = key.cap.let { it.midX to it.midY }
            t.down(1, x, y, 0)
            val switched = host.state.layer
            // 换页后手指底下是个能打字的键：原来手指一动就当成滑过去了。
            val under = host.layout.keys.firstOrNull { it.frame.contains(x + 3, y + 2) }
            t.move(1, x + 3, y + 2, 30)
            t.move(1, x - 2, y - 1, 60)
            t.up(1)
            assertEquals("九宫格 $nine 点 $id（新页面手指底下是 ${under?.id}）", listOf(id), host.fired)
            assertEquals(switched, host.state.layer)
        }
    }

    /** 从换页键滑出这颗键以后再滑回来：已经算滑过了，打出手指底下的符号。 */
    @Test
    fun slideOutOfLayerThenBackStillTypes() {
        val host = Host()
        val t = TouchTracker(host, FakeScheduler())
        val layer = host.layout.keys.first { it.id == "layer" }
        val (x, y) = layer.cap.let { it.midX to it.midY }
        t.down(1, x, y, 0)
        val (sx, sy) = center(host, "s0-0")
        t.move(1, sx, sy, 100)
        val under = host.layout.keys.first { it.frame.contains(x, y) }
        t.move(1, x, y, 200)
        t.up(1)
        if (under.kind.typesCharacter) assertEquals(listOf("layer", under.id, "letters"), host.fired)
        else assertEquals(listOf("layer", "s0-0", "letters"), host.fired)
    }

    /** 长按空格前手指微微挪过：变成触控板时从手指现在的位置起算，不一上来就跳一个字。 */
    @Test
    fun longPressSpaceStartsWhereFingerIs() {
        val host = Host()
        val s = FakeScheduler()
        val t = TouchTracker(host, s)
        val (x, y) = center(host, "space")
        t.down(1, x, y, 0)
        t.move(1, x + 12, y, 200)
        s.advance(TouchTracker.TRACKPAD_DELAY)
        assertTrue(host.events.contains("trackpad true"))
        t.move(1, x + 13, y, 400)
        assertEquals(0, host.cursor)
        t.move(1, x + 13 + 30, y, 900)
        assertTrue("挪了 ${host.cursor}", host.cursor >= 2)
        t.up(1)
        assertTrue(host.fired.isEmpty())
    }
}

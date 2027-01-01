package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.clipboard.ClipItem
import cn.enclavekb.enclave.clipboard.ClipboardHistory
import cn.enclavekb.enclave.logic.common.PhraseDisplay
import cn.enclavekb.enclave.words.KeyboardPhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickPanelStateTest {
    /** 假的系统剪贴板和记录。 */
    private class Source : QuickSource {
        var enabled = true
        var auto = false
        var clip: Pair<String, Boolean>? = null
        var stampCounter = 0L
        var currentStamp = 0L
        var reads = 0
        /** 读剪贴板被拒（有的系统能单独拒绝读剪贴板）：描述照样有，读出来是 null。 */
        var refuse = false
        val items = ArrayList<ClipItem>()
        var phraseList = listOf<KeyboardPhrase>()
        var now = 1_000_000L

        fun put(text: String, sensitive: Boolean = false) {
            clip = text to sensitive
            currentStamp = ++stampCounter
        }

        override val historyEnabled get() = enabled
        override val autoSaveActive get() = enabled && auto
        override val maxItems = 20
        override fun clips() = items.toList()
        override fun addClip(text: String): List<ClipItem> {
            if (!enabled) return clips()
            val next = ClipboardHistory.inserting(text, items, now, maxItems)
            items.clear(); items.addAll(next)
            return clips()
        }
        override fun removeClip(id: String) { items.removeAll { it.id == id } }
        override fun clearClips() { items.clear() }
        override fun phrases() = phraseList
        override fun addToPhrases(text: String, saved: (List<KeyboardPhrase>, Boolean) -> Unit) {
            val added = phraseList.none { it.text == text }
            if (added) phraseList = phraseList + KeyboardPhrase(text)
            saved(phraseList, added)
        }
        override var phraseDisplay = PhraseDisplay.BOTH
        override var quickSplit = QuickSplit.STANDARD
        override var panelLeftAt = 0L
        override var lastSeen: Long? = null
        override fun peek(): ClipPeek? = clip?.let { ClipPeek(currentStamp, it.second) }
        override fun readText(): String? { reads++; return if (refuse) null else clip?.first }
        override fun copy(text: String): ClipPeek? { put(text); return peek() }
    }

    private val source = Source()
    private val state = QuickPanelState(source, { _, _ -> Cancellable { } }) { source.now }

    /** 长按菜单的位置（02 复查 #211）：放不下先往上挪，挪到 AI 栏顶还放不下才压行高，最矮 34。 */
    @Test
    fun clipMenuMovesUpBeforeShrinking() {
        // CI 模拟器：面板高 215，AI 栏 44；菜单 5 行 40 高一共 221。
        val up = ClipMenuPlace.of(rowTop = 40f, rowBottom = 80f, areaTop = -44f, areaBottom = 211f, rows = 5)
        assertEquals(40f, up.rowHeight, 0.001f)
        assertEquals(-44f, up.y, 0.001f)
        assertTrue(up.y + 5 * 40 + 21 <= 211f)
        // 这一条下面放得下：放在下面。
        val below = ClipMenuPlace.of(rowTop = 0f, rowBottom = 30f, areaTop = -44f, areaBottom = 400f, rows = 5)
        assertEquals(36f, below.y, 0.001f)
        // 往上挪到顶也放不下：压行高，最矮 34。
        val squeezed = ClipMenuPlace.of(rowTop = 40f, rowBottom = 80f, areaTop = -38f, areaBottom = 150f, rows = 5)
        assertEquals(34f, squeezed.rowHeight, 0.001f)
        assertEquals(-38f, squeezed.y, 0.001f)
        val tight = ClipMenuPlace.of(rowTop = 40f, rowBottom = 80f, areaTop = -38f, areaBottom = 180f, rows = 5)
        assertEquals((180f + 38f - 21f) / 5, tight.rowHeight, 0.001f)
    }

    @Test
    fun helpReplyBumpsItemToFront() {
        source.addClip("第一条")
        source.now += 1000
        source.addClip("第二条")
        state.load()
        assertEquals(listOf("第二条", "第一条"), state.clips.map { it.text })
        state.menu = state.clips[1].id
        state.bump(state.clips[1])
        assertEquals(listOf("第一条", "第二条"), state.clips.map { it.text })
        assertNull(state.menu)
    }

    @Test
    fun openingSavesNewCopyOnce() {
        source.put("你好世界")
        state.load()
        assertTrue(state.hasNew)
        state.columnShown()
        assertEquals(listOf("你好世界"), state.clips.map { it.text })
        assertFalse(state.hasNew)
        // 同一次复制不再读。
        state.columnShown()
        assertEquals(1, source.reads)
    }

    @Test
    fun sensitiveAndDigitsAreNotSaved() {
        source.put("hunter2", sensitive = true)
        state.load()
        state.columnShown()
        assertEquals(0, source.reads)
        assertTrue(state.clips.isEmpty())
        assertTrue(state.showsPrompt)

        source.put("123456")
        state.load()
        state.columnShown()
        assertTrue(state.clips.isEmpty())
        assertTrue(state.sensitive)
        // 点「点一下粘贴」：上屏，不存。
        val committed = ArrayList<String>()
        state.pasteNew { committed += it }
        assertEquals(listOf("123456"), committed)
        assertTrue(state.clips.isEmpty())
        assertFalse(state.hasNew)
    }

    @Test
    fun sensitiveCopyReplacesOrdinaryPrompt() {
        source.put("普通消息")
        state.checkClipboard()
        source.put("敏感消息", sensitive = true)
        state.pasteNew { assertEquals("敏感消息", it) }
        assertTrue(source.items.isEmpty())
        state.keepHelpRead("敏感消息")
        assertTrue(source.items.isEmpty())
    }

    @Test
    fun privateFieldIsNotSaved() {
        state.privateField = true
        source.put("无痕里复制的")
        state.load()
        state.columnShown()
        assertEquals(0, source.reads)
        assertTrue(state.clips.isEmpty())
        assertTrue(state.showsPrompt)
        // 无痕框里点粘贴也不存。
        state.pasteNew { }
        assertTrue(source.items.isEmpty())
    }

    @Test
    fun privateCopyIsNotSavedWhenReturningToAnOrdinaryField() {
        source.auto = true
        state.privateField = true
        source.put("隐私消息")
        state.notePrivateCopy()
        state.privateField = false
        assertFalse(state.autoSave())
        state.columnShown()
        assertEquals(0, source.reads)
        state.pasteNew { assertEquals("隐私消息", it) }
        assertTrue(source.items.isEmpty())
        source.put("下一次复制")
        assertTrue(state.autoSave())
        assertEquals(listOf("下一次复制"), source.items.map { it.text })
    }

    @Test
    fun autoSaveNeedsSwitch() {
        source.put("自动保存")
        assertFalse(state.autoSave())
        source.auto = true
        assertTrue(state.autoSave())
        assertEquals(listOf("自动保存"), source.items.map { it.text })
        source.enabled = false
        source.put("关着记录")
        assertFalse(state.autoSave())
    }

    @Test
    fun menuActions() {
        source.put("一段话")
        state.load()
        state.columnShown()
        val item = state.clips.first()
        val committed = ArrayList<String>()
        assertNull(state.perform(QuickPanelState.ClipAction.PASTE, item) { committed += it })
        assertEquals(listOf("一段话"), committed)
        state.perform(QuickPanelState.ClipAction.ADD_TO_PHRASES, item) { }
        assertEquals(listOf("一段话"), state.phrases.map { it.text })
        // 自己复制进去的不算新复制的。
        state.perform(QuickPanelState.ClipAction.COPY, item) { }
        state.checkClipboard()
        assertFalse(state.hasNew)
        state.perform(QuickPanelState.ClipAction.DELETE, item) { }
        assertTrue(state.clips.isEmpty())
    }

    /** iOS bug #51：读不到时不算看过，打开剪贴板一栏、点提示行还会读；自动保存不再自己读同一次（不然每次复制事件都读一遍）。 */
    @Test
    fun refusedReadIsNotMarkedSeen() {
        source.auto = true
        source.refuse = true
        source.put("读不到的这一句")
        assertFalse(state.autoSave())
        assertTrue("读不到时不算看过", state.hasNew)
        assertNull(source.lastSeen)
        assertEquals(1, source.reads)
        // 自动保存不再自己读这一次。
        assertFalse(state.autoSave())
        assertEquals(1, source.reads)
        // 点提示行也读不到：不粘贴，这一行留着。
        val committed = ArrayList<String>()
        state.pasteNew { committed += it }
        assertTrue(committed.isEmpty())
        assertTrue(state.hasNew)
        assertNull(source.lastSeen)
        // 打开剪贴板一栏照读；这回读到了，存下来、算看过。
        source.refuse = false
        state.load()
        state.columnShown()
        assertEquals(listOf("读不到的这一句"), source.items.map { it.text })
        assertFalse(state.hasNew)
        assertEquals(source.currentStamp, source.lastSeen)
        // 空字符串（剪贴板被清空）算看过，不存。
        source.put("")
        state.load()
        state.columnShown()
        assertFalse(state.hasNew)
        assertEquals(source.currentStamp, source.lastSeen)
        assertEquals(1, source.items.size)
    }

    /** 键盘自己写进剪贴板的（复制一条记录、复制 AI 的结果）不算新复制的：自动保存、打开剪贴板一栏都不存它（iOS noteOwnCopy）。 */
    @Test
    fun ownCopyIsNotSaved() {
        source.auto = true
        source.put("第一条")
        assertTrue(state.autoSave())
        source.now += 1000
        source.put("第二条")
        assertTrue(state.autoSave())
        assertEquals(listOf("第二条", "第一条"), source.items.map { it.text })
        // 复制「第一条」：不挪到最前。
        state.perform(QuickPanelState.ClipAction.COPY, source.items.last()) { }
        assertFalse(state.autoSave())
        assertEquals(listOf("第二条", "第一条"), source.items.map { it.text })
        // AI 的结果写进剪贴板（服务里 host.copy 之后调 noteOwnCopy）：也不存。
        source.put("AI 写好的回复")
        state.noteOwnCopy()
        assertFalse(state.autoSave())
        state.load()
        state.columnShown()
        assertFalse(state.hasNew)
        assertEquals(listOf("第二条", "第一条"), source.items.map { it.text })
    }

    /**
     * 点帮回时读到的剪贴板（iOS startHelpReply）：自动保存关着也存进记录、记成看过，打开剪贴板一栏不再读这一次。
     * 记录关着、无痕输入框、纯数字照安卓的规则不存，但都算看过。
     */
    @Test
    fun helpReadIsSaved() {
        source.put("  周末有空一起吃饭吗？\n")
        state.checkClipboard()
        assertTrue(state.hasNew)
        state.keepHelpRead("周末有空一起吃饭吗？")
        assertEquals(listOf("周末有空一起吃饭吗？"), source.items.map { it.text })
        assertFalse(state.hasNew)
        assertEquals(source.currentStamp, source.lastSeen)
        state.load()
        state.columnShown()
        assertEquals("打开剪贴板一栏不再读这一次", 0, source.reads)
        assertEquals(1, source.items.size)

        source.put("482913")
        state.keepHelpRead("482913")
        assertEquals("纯数字不存", 1, source.items.size)
        assertEquals(source.currentStamp, source.lastSeen)

        source.put("无痕窗口里复制的")
        state.privateField = true
        state.keepHelpRead("无痕窗口里复制的")
        assertEquals("无痕输入框里不存", 1, source.items.size)
        state.privateField = false

        source.enabled = false
        source.put("记录关着时复制的")
        state.keepHelpRead("记录关着时复制的")
        assertEquals("记录关着不存", 1, source.items.size)
        assertFalse(state.hasNew)
        assertEquals(source.currentStamp, source.lastSeen)
    }

    /** 剪贴板一栏收成竖条时的圆点：有新复制的才亮，开了自动保存不亮（iOS clipboardDotShown）。 */
    @Test
    fun stripDotFollowsAutoSave() {
        source.put("面板开着时复制的", sensitive = true)
        state.load()
        assertTrue(state.dotShown)
        source.auto = true
        state.load()
        assertTrue(state.hasNew)
        assertFalse(state.dotShown)
    }

    @Test
    fun clearNeedsTwoTaps() {
        source.put("a")
        state.load()
        state.columnShown()
        state.tapClear()
        assertTrue(state.clearArmed)
        assertEquals(1, state.clips.size)
        state.tapClear()
        assertTrue(state.clips.isEmpty())
    }

    @Test
    fun newSinceLeftAndSplit() {
        source.panelLeftAt = source.now - 10
        source.put("新的")
        state.load()
        state.columnShown()
        assertTrue(state.isFresh(state.clips.first()))
        source.now += 5000
        state.left()
        state.load()
        assertFalse(state.isFresh(state.clips.first()))
        assertEquals(0f to true, QuickSplit.settle(0.1f))
        assertEquals(0.5f to true, QuickSplit.settle(0.52f))
        assertEquals(0.6f to false, QuickSplit.settle(0.6f))
        assertEquals("1/2", QuickSplit.fraction(0.51f))
        assertEquals(QuickSplit.STRIP_WIDTH to 266f, QuickSplit.widths(0f, 300f))
    }
}

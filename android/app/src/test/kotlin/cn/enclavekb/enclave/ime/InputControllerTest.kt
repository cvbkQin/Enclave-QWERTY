package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.rime.FakeRimeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import cn.enclavekb.enclave.logic.predict.Predictor
import cn.enclavekb.enclave.logic.store.MemoryStore
import java.io.File
import org.junit.Before
import org.junit.Test

class InputControllerTest {
    private lateinit var session: RimeSession
    private lateinit var controller: InputController

    @Before
    fun setUp() {
        val engine = FakeRimeEngine()
        assertTrue(engine.start("shared", "user", null))
        session = engine.createSession("enclave")!!
        controller = InputController { session }
    }

    @Test fun queuedPredictionDoesNotSelectFromNextBatch() {
        val out = controller.handle(KeyAction.ShowPredictions(listOf("旧联想")))
        val old = KeyAction.Candidate(0, out.batch, "旧联想", prediction = true)
        val composed = type("nihao")
        val ignored = controller.handle(old)
        assertNull(ignored.commit)
        assertNull(ignored.choice)
        assertEquals(composed.raw, ignored.raw)
        assertEquals(composed.candidates, ignored.candidates)
    }

    private fun type(text: String): InputOutput {
        var out = InputOutput()
        for (c in text) out = controller.handle(KeyAction.Letter(c))
        return out
    }

    @Test
    fun nihaoThenSpaceCommitsNihao() {
        val typing = type("nihao")
        assertEquals("nihao", typing.preedit)
        assertEquals("你好", typing.candidates.first())
        assertNull(typing.commit)
        val out = controller.handle(KeyAction.Space)
        assertEquals("你好", out.commit)
        assertFalse(out.isComposing)
    }

    @Test
    fun spaceWithoutCompositionCommitsSpace() {
        assertEquals(" ", controller.handle(KeyAction.Space).commit)
    }

    @Test
    fun tapCandidateCommitsIt() {
        type("ni")
        assertEquals("泥", controller.handle(KeyAction.Candidate(2)).commit)
    }

    @Test
    fun backspaceEditsCompositionThenDeletesText() {
        type("nih")
        val out = controller.handle(KeyAction.Backspace)
        assertEquals("ni", out.preedit)
        assertEquals(Passthrough.NONE, out.passthrough)
        controller.handle(KeyAction.Backspace)
        val last = controller.handle(KeyAction.Backspace)
        assertFalse(last.isComposing)
        assertEquals(Passthrough.DELETE, controller.handle(KeyAction.Backspace).passthrough)
    }

    @Test
    fun enterCommitsRawLettersWhileComposing() {
        type("nihao")
        assertEquals("nihao", controller.handle(KeyAction.Enter).commit)
        assertEquals(Passthrough.ENTER, controller.handle(KeyAction.Enter).passthrough)
    }

    @Test
    fun punctuationCommitsFirstCandidateFirst() {
        type("nihao")
        assertEquals("你好，", controller.handle(KeyAction.Punct("，", ",")).commit)
        assertEquals("。", controller.handle(KeyAction.Punct("。", ".")).commit)
    }

    @Test
    fun uppercaseOutsideCompositionGoesStraightThrough() {
        assertEquals("A", controller.handle(KeyAction.Letter('A')).commit)
    }

    @Test
    fun withoutEngineLettersAreCommittedDirectly() {
        val noEngine = InputController { null }
        assertEquals("n", noEngine.handle(KeyAction.Letter('n')).commit)
        assertEquals(Passthrough.DELETE, noEngine.handle(KeyAction.Backspace).passthrough)
    }

    @Test
    fun resetDropsComposition() {
        type("ni")
        assertFalse(controller.handle(KeyAction.Reset).isComposing)
        assertEquals(" ", controller.handle(KeyAction.Space).commit)
    }

    /** 联想（07-5）：上屏后候选栏换成联想词；空格上屏第一个联想词，删除只收起联想。 */
    @Test
    fun predictionsFollowCommit() {
        val file = File.createTempFile("predict", ".tsv").apply { writeText("你好\t啊 吗\n") }
        val predictor = Predictor(MemoryStore()).apply { load(file) }
        val withPrediction = InputController(hooks = LogicHooks(predictor = { predictor })) { session }
        "nihao".forEach { withPrediction.handle(KeyAction.Letter(it)) }
        val out = withPrediction.handle(KeyAction.Space)
        assertEquals("你好", out.commit)
        assertTrue(out.isPrediction)
        assertFalse(out.isComposing)
        assertEquals(listOf("啊", "吗"), out.candidates)
        assertEquals("啊", withPrediction.handle(KeyAction.Space).commit)
        "nihao".forEach { withPrediction.handle(KeyAction.Letter(it)) }
        withPrediction.handle(KeyAction.Space)
        val dismissed = withPrediction.handle(KeyAction.Backspace)
        assertEquals(Passthrough.NONE, dismissed.passthrough)
        assertTrue(dismissed.candidates.isEmpty())
        assertEquals(Passthrough.DELETE, withPrediction.handle(KeyAction.Backspace).passthrough)
        file.delete()
    }

    /** 数字键：没在打 v 时先上屏首选再出数字。 */
    @Test
    fun numberKeyCommitsFirstCandidate() {
        type("nihao")
        assertEquals("你好1", controller.handle(KeyAction.Number("1")).commit)
        assertEquals("2", controller.handle(KeyAction.Number("2")).commit)
    }

    @Test
    fun chosenHookSeesPickAndCanReplaceIt() {
        // 07-11：选了候选先交给 chosen（记常用词上屏、常用语换回原文），上屏的是它返回的。
        val seen = mutableListOf<String>()
        val c = InputController(hooks = LogicHooks(chosen = { seen += it; if (it == "你好") "你好\n世界" else it })) { session }
        for (ch in "nihao") c.handle(KeyAction.Letter(ch))
        assertEquals("你好\n世界", c.handle(KeyAction.Space).commit)
        assertEquals(listOf("你好"), seen)
    }

    // MARK: 07-4 行为对齐（iOS KeyboardModel+Typing）

    /** 九宫格选了拼音再删除：退回原来的数字（iOS undoLastChoice），不是删掉拼音的最后一个字母。 */
    @Test
    fun backspaceUndoesChosenPinyin() {
        val fake = SegmentSession()
        val c = InputController { fake }
        c.handle(KeyAction.Raw('6'))
        c.handle(KeyAction.Raw('4'))
        assertEquals("ni", c.handle(KeyAction.ReplaceInput("ni")).raw)
        val undone = c.handle(KeyAction.Backspace)
        assertEquals("64", undone.raw)
        assertTrue(undone.isComposing)
        // 再删就照常删键。
        assertEquals("6", c.handle(KeyAction.Backspace).raw)
    }

    /** 全键盘换了切法再删除：退回原来的切法（iOS chooseSegmentation 记一步）；退回分段选的词不算一步。 */
    @Test
    fun backspaceUndoesSegmentationButNotUnselect() {
        val fake = SegmentSession()
        val c = InputController { fake }
        "xian".forEach { c.handle(KeyAction.Letter(it)) }
        assertEquals("xi'an", c.handle(KeyAction.ReplaceInput("xi'an", keep = 0)).raw)
        assertEquals("xian", c.handle(KeyAction.Backspace).raw)
        // 选了一段词以后又打键、再删回来：先删键，删回选完的样子再撤回选词。
        val segmented = SegmentSession()
        val fresh = InputController { segmented }
        "nihao".forEach { fresh.handle(KeyAction.Letter(it)) }
        val partial = fresh.handle(KeyAction.Candidate(1))
        assertEquals("2\t你", partial.selected)
        fresh.handle(KeyAction.Letter('a'))
        assertEquals("nihaoa", fresh.handle(KeyAction.Letter('a')).raw.take(6))
        fresh.handle(KeyAction.Backspace)
        val back = fresh.handle(KeyAction.Backspace)
        assertEquals("nihao", back.raw)
        assertEquals("2\t你", back.selected)
        val undone = fresh.handle(KeyAction.Backspace)
        assertEquals("nihao", undone.raw)
        assertEquals("", undone.selected)
    }

    /** 点了不是首选的词马上删完（20 秒内）：它再排到首选时删掉学到的记录（iOS notePickDeleted、forgetRejectedPick）。 */
    @Test
    fun incognitoFollowsSchemaAndStopsMisPickLearning() {
        var privateInput = true
        val fake = SegmentSession()
        val options = mutableListOf<Boolean>()
        val tracked = object : RimeSession by fake {
            override fun setOption(option: String, value: Boolean) {
                if (option == "incognito") options.add(value)
            }
        }
        val c = InputController(hooks = LogicHooks(privateInput = { privateInput })) { tracked }
        "ni".forEach { c.handle(KeyAction.Letter(it)) }
        assertEquals("泥", c.handle(KeyAction.Candidate(2)).commit)
        assertFalse(c.hasReversibleCommit)
        assertEquals(Passthrough.DELETE, c.handle(KeyAction.Backspace).passthrough)
        c.handle(KeyAction.Schema(true))
        privateInput = false
        c.handle(KeyAction.Reset)
        assertEquals(listOf(true, true, false), options)
        assertTrue(fake.deleted.isEmpty())
    }

    @Test
    fun deletingAMisPickForgetsIt() {
        val fake = SegmentSession()
        var now = 1_000L
        val c = InputController { fake }.apply { clock = { now } }
        "ni".forEach { c.handle(KeyAction.Letter(it)) }
        assertEquals("泥", c.handle(KeyAction.Candidate(2)).commit)
        assertEquals(Passthrough.DELETE, c.handle(KeyAction.Backspace).passthrough)
        now += 3_000
        // 引擎学了「泥」，再打 ni 时它在首选：键盘把它删掉，首选回到「你」。
        val again = c.handle(KeyAction.Letter('n')).let { c.handle(KeyAction.Letter('i')) }
        assertEquals(listOf("泥"), fake.deleted)
        assertEquals("你", again.candidates.first())
    }

    /** 首选、常用词、点完又打了别的、隔太久：都不算点错。 */
    @Test
    fun misPickNeedsAQuickDeleteOfANonFirstWord() {
        var now = 1_000L
        val firstFake = SegmentSession()
        val first = InputController { firstFake }.apply { clock = { now } }
        "ni".forEach { first.handle(KeyAction.Letter(it)) }
        first.handle(KeyAction.Candidate(0))
        first.handle(KeyAction.Backspace)
        "ni".forEach { first.handle(KeyAction.Letter(it)) }
        assertTrue(firstFake.deleted.isEmpty())

        val commonFake = SegmentSession()
        val common = InputController(hooks = LogicHooks(isCommon = { it == "泥" })) { commonFake }.apply { clock = { now } }
        "ni".forEach { common.handle(KeyAction.Letter(it)) }
        common.handle(KeyAction.Candidate(2))
        common.handle(KeyAction.Backspace)
        "ni".forEach { common.handle(KeyAction.Letter(it)) }
        assertTrue(commonFake.deleted.isEmpty())

        val lateFake = SegmentSession()
        val late = InputController { lateFake }.apply { clock = { now } }
        "ni".forEach { late.handle(KeyAction.Letter(it)) }
        late.handle(KeyAction.Candidate(2))
        now += 25_000
        late.handle(KeyAction.Backspace)
        "ni".forEach { late.handle(KeyAction.Letter(it)) }
        assertTrue(lateFake.deleted.isEmpty())

        val movedFake = SegmentSession()
        val moved = InputController { movedFake }.apply { clock = { now } }
        "ni".forEach { moved.handle(KeyAction.Letter(it)) }
        moved.handle(KeyAction.Candidate(2))
        moved.handle(KeyAction.CaretMoved)
        moved.handle(KeyAction.Backspace)
        "ni".forEach { moved.handle(KeyAction.Letter(it)) }
        assertTrue(movedFake.deleted.isEmpty())
    }

    /** 光标挪走了：联想收起，删除是真的删字（不是只收起联想）。 */
    @Test
    fun caretMovedDropsPredictions() {
        val file = File.createTempFile("predict", ".tsv").apply { writeText("你好\t啊 吗\n") }
        val predictor = Predictor(MemoryStore()).apply { load(file) }
        val c = InputController(hooks = LogicHooks(predictor = { predictor })) { session }
        "nihao".forEach { c.handle(KeyAction.Letter(it)) }
        assertTrue(c.handle(KeyAction.Space).isPrediction)
        val moved = c.handle(KeyAction.CaretMoved)
        assertFalse(moved.isPrediction)
        assertTrue(moved.candidates.isEmpty())
        assertEquals(Passthrough.DELETE, c.handle(KeyAction.Backspace).passthrough)
        file.delete()
    }

    /** 「1+2=」的结果放进候选栏（服务算好送进来），点它上屏；正在拼时不换。 */
    @Test
    fun showPredictionsWhenIdle() {
        val shown = controller.handle(KeyAction.ShowPredictions(listOf("3")))
        assertTrue(shown.isPrediction)
        assertEquals(listOf("3"), shown.candidates)
        assertEquals("3", controller.handle(KeyAction.Candidate(0)).commit)
        type("ni")
        assertFalse(controller.handle(KeyAction.ShowPredictions(listOf("3"))).isPrediction)
    }

    /** 候选长按「删除」：删掉学到的词，词库自带的降回原位（restored）；3 秒内「撤销」把它重新学回来，拼写不变、不上屏（iOS CL1–CL4）。 */
    @Test
    fun longPressDeleteAndUndo() {
        val fake = SegmentSession()
        val c = InputController { fake }
        "ni".forEach { c.handle(KeyAction.Letter(it)) }
        c.handle(KeyAction.Candidate(2))
        "ni".forEach { c.handle(KeyAction.Letter(it)) }
        val learned = c.handle(KeyAction.LoadMoreCandidates)
        assertEquals("泥", learned.candidates.first())
        // 第几个对不上时按词找。
        val out = c.handle(KeyAction.DeleteCandidate(5, "泥"))
        assertEquals(listOf("泥"), fake.deleted)
        assertEquals(DeletedCandidate("泥", "泥", "ni", restored = true), out.deleted)
        assertEquals("你", out.candidates.first())
        val undone = c.handle(KeyAction.RestoreCandidate("泥", "ni"))
        assertNull(undone.commit)
        assertEquals("ni", undone.raw)
        assertEquals("泥", undone.candidates.first())
        // 没学过的词删不掉：不出撤销条。
        assertNull(c.handle(KeyAction.DeleteCandidate(2, "呢")).deleted)
    }

    /** 常用词变了（置顶、移除）：短语表重写、会话重建以后，正在拼的和分段选过的词原样输回去。 */
    @Test
    fun rebuildKeepsCompositionAcrossNewSession() {
        var current = SegmentSession()
        val c = InputController { current }
        "nihao".forEach { c.handle(KeyAction.Letter(it)) }
        assertEquals("2\t你", c.handle(KeyAction.Candidate(1)).selected)
        var ran = false
        val out = c.handle(KeyAction.Rebuild { ran = true; current = SegmentSession() })
        assertTrue(ran)
        assertEquals("nihao", out.raw)
        assertEquals("2\t你", out.selected)
        assertEquals(listOf("好", "号"), out.candidates)
        // 没在拼时只换会话。
        c.handle(KeyAction.Reset)
        assertFalse(c.handle(KeyAction.Rebuild { current = SegmentSession() }).isComposing)
    }
}

/**
 * 测试用的引擎会话：能分段选词（enclave_selected 照九宫格 lua 的格式）、选过的词提到首选、删掉学到的词。
 * 字母、数字、分隔符都收；候选按「还没选的那段」查表，查不到就是那段本身。
 */
private class SegmentSession : RimeSession {
    private val table = mapOf(
        "ni" to listOf("你", "呢", "泥"),
        "nihao" to listOf("你好", "你", "拟好"),
        "hao" to listOf("好", "号"),
        "xian" to listOf("先", "现"),
        "xi'an" to listOf("西安", "西"),
        "64" to listOf("你", "密"),
        "53" to listOf("了", "乐", "可"),
        "98" to listOf("于", "与", "宇", "余", "雨", "鱼"),
        "yu" to listOf("于", "与", "宇", "余", "雨", "鱼"),
    )
    /** 选过（学到）的词提到首选。 */
    private val learned = HashMap<String, String>()
    val deleted = mutableListOf<String>()
    private val raw = StringBuilder()
    private val selections = mutableListOf<Pair<Int, String>>()
    private var pendingCommit: String? = null

    override val isAlive = true
    private val selectedEnd get() = selections.lastOrNull()?.first ?: 0
    private val rest get() = raw.substring(selectedEnd)

    private fun all(): List<String> {
        val key = rest
        if (key.isEmpty()) return emptyList()
        val base = table[key] ?: listOf(key)
        val top = learned[key] ?: return base
        return listOf(top) + (base - top)
    }

    /** 选一个词用掉几个键：整段的词用完，单字用两个（ni、64）。 */
    private fun consumed(word: String): Int = if (word.length == 1 && rest.length > 2) 2 else rest.length

    override fun processKey(keycode: Int, mask: Int): Boolean = when {
        keycode == X11Keys.BACKSPACE && raw.isNotEmpty() -> {
            if (rest.isEmpty() && selections.isNotEmpty()) selections.removeAt(selections.lastIndex) else raw.deleteAt(raw.length - 1)
            true
        }
        keycode in 0x21..0x7e -> { raw.append(keycode.toChar()); true }
        else -> false
    }

    override fun commit(): String? = pendingCommit.also { pendingCommit = null }
    override fun preedit(): String? = if (raw.isEmpty()) null else selections.joinToString("") { it.second } + rest
    override fun input(): String? = raw.toString().ifEmpty { null }
    override fun candidates(start: Int, limit: Int): List<String> = all().drop(start).take(limit)
    override fun completePreedit(index: Int) = when (rest) {
        "53" -> if (all().getOrNull(index) == "可") "ke" else "le"
        "98", "yu" -> "yu"
        else -> null
    }

    override fun selectCandidate(index: Int): Boolean {
        val word = all().getOrNull(index) ?: return false
        learned[rest] = word
        val used = consumed(word)
        if (used < rest.length) {
            selections += (selectedEnd + used) to word
            return true
        }
        pendingCommit = selections.joinToString("") { it.second } + word
        raw.clear()
        selections.clear()
        return true
    }

    override fun deleteCandidate(index: Int): Boolean {
        val word = all().getOrNull(index) ?: return false
        if (learned[rest] != word) return false
        learned.remove(rest)
        deleted += word
        return true
    }

    override fun clear() {
        raw.clear()
        selections.clear()
    }

    override fun selectSchema(schemaId: String) = true
    override fun setOption(option: String, value: Boolean) {}
    override fun property(name: String): String? =
        if (name == "enclave_selected") selections.joinToString("\n") { "${it.first}\t${it.second}" } else null
    override fun destroy() {}
}

class HandChosenEmojiTest {
    @Test fun supplementaryDoesNotLearnAndDoesNotShiftAdjacentSelectionOrDeletion() {
        val session = SegmentSession()
        val chosen = mutableListOf<String>()
        val controller = InputController(hooks = LogicHooks(
            config = { cn.enclavekb.enclave.logic.engine.ComposingEngine.Config(
                emoji = cn.enclavekb.enclave.logic.predict.EmojiTable("雨\t🌧️\n可\t🉑")) },
            chosen = { chosen.add(it); it },
        )) { session }
        controller.reloadConfig()
        controller.handle(KeyAction.Schema(true))
        fun chooseYu(): InputOutput {
            controller.handle(KeyAction.Raw('9'))
            assertFalse("🌧️" in controller.handle(KeyAction.Raw('8')).candidates)
            return controller.handle(KeyAction.ReplaceInput("yu"))
        }
        val out = chooseYu()
        assertEquals(listOf("于", "与", "宇", "余", "雨", "🌧️", "鱼"), out.candidates)
        assertNull(controller.handle(KeyAction.DeleteCandidate(5, "🌧️")).deleted)
        assertEquals("🌧️", controller.handle(KeyAction.Candidate(5)).commit)
        assertFalse(controller.hasReversibleCommit)
        assertTrue(chosen.isEmpty())
        assertEquals(out.candidates, chooseYu().candidates)
        assertEquals("鱼", controller.handle(KeyAction.Candidate(6)).commit)
        assertEquals(listOf("鱼"), chosen)
        assertEquals("鱼", chooseYu().candidates.first())
        assertEquals("鱼", controller.handle(KeyAction.DeleteCandidate(0, "鱼")).deleted?.word)
        assertEquals(listOf("鱼"), session.deleted)
        controller.handle(KeyAction.Reset)
        chooseYu()
        controller.handle(KeyAction.Raw('2'))
        assertEquals(out.candidates, controller.handle(KeyAction.Backspace).candidates)
        assertEquals("98", controller.handle(KeyAction.Backspace).raw)
        assertFalse("🌧️" in controller.handle(KeyAction.ReplaceInput("yu", choice = false)).candidates)
        controller.handle(KeyAction.Reset)
        controller.handle(KeyAction.Raw('5'))
        val direct = controller.handle(KeyAction.Raw('3'))
        assertEquals("🉑", controller.handle(KeyAction.Candidate(direct.candidates.indexOf("🉑"))).commit)
        controller.handle(KeyAction.Raw('5'))
        assertEquals("可", controller.handle(KeyAction.Raw('3')).candidates.first())
    }
}

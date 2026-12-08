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
}

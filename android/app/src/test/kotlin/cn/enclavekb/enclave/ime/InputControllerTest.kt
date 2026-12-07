package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.rime.FakeRimeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
}

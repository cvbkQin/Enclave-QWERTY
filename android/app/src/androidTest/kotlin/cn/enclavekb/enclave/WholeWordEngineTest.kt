package cn.enclavekb.enclave

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.InputController
import cn.enclavekb.enclave.ime.InputOutput
import cn.enclavekb.enclave.ime.KeyAction
import cn.enclavekb.enclave.ime.LogicHooks
import cn.enclavekb.enclave.ime.WholeWordLookup
import cn.enclavekb.enclave.logic.engine.WholeWord
import cn.enclavekb.enclave.logic.pinyin.PinyinTable
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimeRuntime
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WholeWordEngineTest {
    @Test fun exactQueriesBatchSelectionAndFallback(): Unit = runBlocking {
        val deployer = RimeDeployer(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue(deployer.deploy())
        withContext(RimeRuntime.dispatcher) {
            assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.bundledVersion))
            val build = File(deployer.paths.user, "build")
            val engine = RimeRuntime.engine
            val main = checkNotNull(engine.createSession(RimeRuntime.SCHEMA_ID))
            val lookup = WholeWordLookup(engine::createSession)
            var privateMode = true
            val controller = InputController(hooks = LogicHooks(english = engine::createSession,
                privateInput = { privateMode })) { main }
            try {
                for (name in listOf("enclave_en", "enclave_en_t9")) {
                    assertTrue(name, WholeWordLookup.available(build, name))
                }
                assertFalse(WholeWordLookup.available(build, "absent"))
                val terms = "iPhone hello good home ChatGPT PDF app Wi-Fi can he AI USB iPad GitHub iOS OpenAI meeting world office zoom"
                for (nine in listOf(false, true)) {
                    controller.handle(KeyAction.Schema(nine))
                    for (word in terms.split(" ")) {
                        val spelling = WholeWord.Query.spelling(word)
                        val code = if (nine) spelling.map { PinyinTable.digitOfLetter.getValue(it) }.joinToString("") else spelling
                        val query = checkNotNull(WholeWord.Query.parse(code, nine, null))
                        assertTrue("index $nine $word", word in lookup.words(query))
                    }
                }
                fun type(raw: String): InputOutput {
                    var frame = controller.handle(KeyAction.ClearComposition)
                    for (key in raw) frame = controller.handle(KeyAction.Raw(key))
                    return frame
                }
                val initial = type("4663")
                val home = initial.candidates.indexOf("home")
                assertTrue(home in initial.english)
                assertTrue("good" in initial.candidates)
                val token = KeyAction.Candidate(home, initial.batch, "home")
                val page = controller.handle(KeyAction.LoadMoreCandidates)
                assertEquals(initial.candidates, page.candidates.take(initial.candidates.size))
                assertEquals(initial.batch, page.batch)
                assertEquals("home", controller.handle(token).commit)
                val next = type("4663")
                assertNull(controller.handle(token).commit)
                assertTrue(controller.engine.isComposing)
                assertNotEquals(initial.batch, next.batch)
                controller.handle(KeyAction.Schema(false))
                val full = type("iphone")
                val pick = full.candidates.indexOf("iPhone")
                assertTrue(pick in full.english)
                val output = controller.handle(KeyAction.Candidate(pick, full.batch, "iPhone"))
                assertEquals("iPhone", output.commit)
                assertNull(output.choice)
                privateMode = false
                val letters = type("home")
                val confirm = KeyAction.ConfirmSpelling(letters.batch, letters.raw)
                val typed = controller.handle(confirm, learn = true)
                assertEquals("home", typed.commit)
                assertNull("同形原码不计为主动选词", typed.choice)
                val again = type("home")
                val stale = controller.handle(confirm, learn = true)
                assertNull(stale.commit)
                assertNull(stale.choice)
                assertTrue(controller.engine.isComposing)
                val current = type("home")
                assertNotEquals(again.batch, current.batch)
                val word = current.candidates.indexOf("home")
                assertTrue(word in current.english)
                val chosen = controller.handle(KeyAction.Candidate(word, current.batch, "home"), learn = true)
                assertEquals(typed.commit, chosen.commit)
                assertEquals("home", chosen.choice?.word)
            } finally {
                controller.closeWords()
                controller.engine.close()
                lookup.close()
                main.destroy()
            }
        }
    }
}

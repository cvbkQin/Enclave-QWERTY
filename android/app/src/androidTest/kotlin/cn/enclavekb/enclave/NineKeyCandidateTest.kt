package cn.enclavekb.enclave

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.InputController
import cn.enclavekb.enclave.ime.InputOutput
import cn.enclavekb.enclave.ime.KeyAction
import cn.enclavekb.enclave.ime.LogicHooks
import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.predict.EmojiTable
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimeRuntime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 真实 APK 资源、librime、Lua、JNI、控制器。只在本用例的无痕会话中输入固定测试按键。 */
@RunWith(AndroidJUnit4::class)
class NineKeyCandidateTest {
    @Test fun completeCandidateAndRealSelections(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deployer = RimeDeployer(context)
        assertTrue(deployer.deploy())
        val table = EmojiTable(context.assets.open("logic/emoji/zh_emoji.tsv").bufferedReader().use { it.readText() })
        withContext(RimeRuntime.dispatcher) {
            assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.bundledVersion))
            val engine = RimeRuntime.engine
            val session = engine.createSession(RimeRuntime.SCHEMA_ID) ?: error("无 Rime 会话")
            val controller = InputController(
                probe = { engine.createSession(InputController.NINE_KEY_SCHEMA)?.apply { setOption("incognito", true) } },
                hooks = LogicHooks(config = { ComposingEngine.Config(emoji = table) }, privateInput = { true }),
            ) { session }
            try {
                controller.reloadConfig()
                controller.handle(KeyAction.Schema(true))
                fun type(raw: String): InputOutput {
                    var out = controller.handle(KeyAction.Reset)
                    for (c in raw) out = controller.handle(KeyAction.Raw(c))
                    return out
                }
                fun checkIcon(out: InputOutput, word: String, emoji: String): Int {
                    val index = out.candidates.indexOf(word)
                    assertTrue("缺少来源 $word：$out", index in 0..3)
                    assertEquals(emoji, out.candidates.getOrNull(index + 1))
                    return index + 1
                }
                val first = type("53")
                val icon = checkIcon(first, "可", "🉑")
                assertEquals("ke", session.completePreedit(icon - 1))
                assertEquals(first.candidates, controller.handle(KeyAction.DeleteCandidate(icon, "🉑")).candidates)
                val page = controller.handle(KeyAction.LoadMoreCandidates)
                assertEquals(first.candidates, page.candidates.take(first.candidates.size))
                assertEquals("🉑", controller.handle(KeyAction.Candidate(icon)).commit)
                assertFalse(controller.engine.isComposing)
                type("53")
                val ke = controller.handle(KeyAction.ReplaceInput("ke"))
                checkIcon(ke, "可", "🉑")
                assertEquals("53", controller.handle(KeyAction.Backspace).raw)
                assertFalse("🉑" in controller.handle(KeyAction.ReplaceInput("le")).candidates)
                for ((raw, word, emoji) in listOf(Triple("5394", "可以", "👌"), Triple("5353", "可乐", "🥤"))) {
                    val index = checkIcon(type(raw), word, emoji)
                    assertEquals(word, controller.handle(KeyAction.Candidate(index - 1)).commit)
                }
                for (raw in listOf("535", "539", "ke'xi")) assertFalse("🉑" in type(raw).candidates)
                val segmented = type("5394")
                val prefix = segmented.candidates.indexOf("可")
                assertTrue(prefix >= 0)
                val suffix = controller.handle(KeyAction.Candidate(prefix))
                assertTrue(suffix.selected.isNotEmpty())
                assertFalse("🉑" in suffix.candidates)
                // 以当前词库第 5 个完整单音构造测试映射，避免绑定各设备同码权重。
                type("98")
                val original = controller.handle(KeyAction.ReplaceInput("yu", choice = false))
                val fifth = session.candidates(0, 6)[4]
                assertEquals("yu", session.completePreedit(4))
                controller.engine.config = controller.engine.config.copy(emoji = EmojiTable("$fifth\t🐟"))
                type("98")
                val chosen = controller.handle(KeyAction.ReplaceInput("yu"))
                assertEquals(fifth, chosen.candidates[4])
                assertEquals("🐟", chosen.candidates[5])
                assertTrue(original.candidates.contains(fifth))
                assertEquals("🐟", controller.handle(KeyAction.Candidate(5)).commit)
                assertNull(session.input())
                assertFalse(controller.hasReversibleCommit)
            } finally {
                controller.engine.close()
                session.destroy()
            }
        }
    }
}

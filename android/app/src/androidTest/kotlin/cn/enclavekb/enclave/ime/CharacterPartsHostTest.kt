package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import cn.enclavekb.enclave.ime.keyboard.spoken
import cn.enclavekb.enclave.ime.keyboard.candidateLabel
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.rime.RimeDeployer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CharacterPartsHostTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val imeId = ComponentName(context, EnclaveImeService::class.java).flattenToShortString()

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }.also { pfd.close() }
    }

    private fun <T : Any> waitFor(what: String, timeoutMs: Long = 20_000, check: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            check()?.let { return it }
            SystemClock.sleep(20)
        }
        throw AssertionError("等不到：$what")
    }

    @Before
    fun setUp() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
    }

    @After
    fun tearDown() {
        shell("ime reset")
    }

    /** 按一个键，等它处理完（耗时记了一笔）再返回，像人一个一个按。 */
    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        instrumentation.runOnMainSync { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    @Test fun partsRequireExplicitActivationAndCoexistWithEnglish() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = waitFor("IME") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            val model = service.model
            fun layout(nine: Boolean) = instrumentation.runOnMainSync {
                model.setLayout(if (nine) cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting.NINE_KEY
                    else cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting.QWERTY)
            }
            fun typed(): String {
                var text = ""
                scenario.onActivity { text = it.editText.text.toString() }
                return text
            }
            fun roots(view: android.view.View): List<androidx.compose.ui.platform.ViewRootForTest> = when (view) {
                is androidx.compose.ui.platform.ViewRootForTest -> listOf(view)
                is android.view.ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
                else -> emptyList()
            }
            fun selectedNode(label: String, selected: Boolean) {
                waitFor("部件段位置及唯一选中状态") {
                    var found = false
                    instrumentation.runOnMainSync {
                        val root = service.window?.window?.decorView ?: return@runOnMainSync
                        val nodes = roots(root).flatMap { owner ->
                            owner.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter { node ->
                                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true &&
                                    node.config.getOrNull(SemanticsActions.OnClick) != null
                            }
                        }
                        found = nodes.singleOrNull()?.config?.getOrNull(SemanticsProperties.Selected) == selected
                    }
                    true.takeIf { found }
                }
            }
            fun announced(part: String) {
                val message = cn.enclavekb.enclave.ime.keyboard.PartsCopy.deselected(part)
                waitFor("退格撤销播报") {
                    var found = false
                    instrumentation.runOnMainSync {
                        val root = service.window?.window?.decorView ?: return@runOnMainSync
                        val nodes = roots(root).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
                        found = nodes.count { node ->
                            node.config.getOrNull(SemanticsProperties.StateDescription) == message &&
                                node.config.getOrNull(SemanticsProperties.LiveRegion) == androidx.compose.ui.semantics.LiveRegionMode.Polite
                        } == 1
                    }
                    true.takeIf { found }
                }
            }
            fun activate(label: String) {
                val old = service.metrics.count
                waitFor("可点选的唯一无障碍节点") {
                    var clicked = false
                    instrumentation.runOnMainSync {
                        val decor = service.window?.window?.decorView ?: return@runOnMainSync
                        val items = roots(decor).flatMap { owner ->
                            owner.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter {
                                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true &&
                                    it.config.getOrNull(SemanticsActions.OnClick) != null
                            }.map { owner to it }
                        }
                        if (items.isEmpty()) return@runOnMainSync
                        assertEquals(1, items.size)
                        val (owner, item) = items.single()
                        val provider = (owner as android.view.View).accessibilityNodeProvider ?: return@runOnMainSync
                        val node = provider.createAccessibilityNodeInfo(item.id) ?: return@runOnMainSync
                        if (node.contentDescription?.toString() != label || !node.isClickable) return@runOnMainSync
                        clicked = provider.performAction(item.id, AccessibilityNodeInfo.ACTION_CLICK, null)
                    }
                    true.takeIf { clicked }
                }
                waitFor("无障碍上屏") { true.takeIf { service.metrics.count > old } }
            }
            fun shot(name: String) {
                SystemClock.sleep(280)
                shell("mkdir -p /data/local/tmp/enclave-shots")
                instrumentation.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/enclave-shots/t146-$name.png").use {
                    java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() }
                }
            }
            fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
            waitFor("离线表") { model.partsTable }
            try {
                layout(false)
                "umami".forEach { press(service, KeyAction.Letter(it)) }
                val inline = checkNotNull(model.parts)
                assertTrue(inline.inline)
                assertTrue("umami" in model.candidates)
                val hit = inline.hits.first { it.word == "糜" }
                assertEquals("", typed())
                shot("mixed")
                main {
                    assertTrue("同批翻页后原部件仍可点选，批次一致=${inline.batch == model.candidateBatch}，对象一致=${model.parts === inline}",
                        model.commitPart(inline, hit))
                }
                waitFor("整字") { typed().takeIf { it == "糜" } }
                main { assertFalse(model.commitPart(inline, hit)) }
                "umami".forEach { press(service, KeyAction.Letter(it)) }
                main { model.selectCandidate(model.candidates.indexOf("umami")) }
                waitFor("整词") { typed().takeIf { it == "糜umami" } }
                layout(true)
                waitFor("九键空闲") { true.takeIf { model.canStartParts } }
                main {
                    val key = model.layout.keys.single { (it.kind as? cn.enclavekb.enclave.ime.keyboard.KeyKind.Nine)?.digit == "8" }
                    val x = key.cap.midX
                    val y = key.cap.midY
                    model.touch.down(1, x, y, 1)
                    model.touch.move(1, x, y + 50, 60)
                    model.touch.up(1)
                    assertTrue(model.inParts)
                    "546546546".forEach { model.perform(cn.enclavekb.enclave.ime.keyboard.KeyKind.Nine(it.toString())) }
                }
                val parts = checkNotNull(model.parts)
                val gold = parts.hits.first { it.word == "鑫" }
                assertEquals("糜umami", typed())
                shot("gold")
                assertFalse("+" in gold.spoken())
                activate(gold.spoken())
                waitFor("读屏选择鑫") { typed().takeIf { it == "糜umami鑫" } }
                main {
                    assertTrue(model.enterParts(model.partsGeneration))
                    "6868".forEach { model.perform(cn.enclavekb.enclave.ime.keyboard.KeyKind.Nine(it.toString())) }
                    model.showPartsPanel(checkNotNull(model.parts), 0)
                }
                val first = cn.enclavekb.enclave.ime.keyboard.PartsCopy.chooseN(1)
                val second = cn.enclavekb.enclave.ime.keyboard.PartsCopy.chooseN(2)
                selectedNode("$first · 68", true)
                selectedNode("$second · 68", false)
                main { model.choosePart(checkNotNull(model.parts), "mu", "木") }
                selectedNode("$second · 68", true)
                shot("filter")
                main {
                    model.choosePart(checkNotNull(model.parts), "mu", "目")
                    val match = checkNotNull(model.parts)
                    assertEquals("相", match.hits.single().word)
                    model.perform(cn.enclavekb.enclave.ime.keyboard.KeyKind.Delete)
                    assertEquals("目", model.deselectedPart)
                    assertFalse(model.commitPart(match, match.hits.single()))
                }
                announced("目")
                main {
                    model.showPartsPanel(checkNotNull(model.parts), 1)
                    model.choosePart(checkNotNull(model.parts), "mu", "目")
                    val current = checkNotNull(model.parts)
                    assertTrue(model.commitPart(current, current.hits.single()))
                }
                waitFor("选部件后点字") { typed().takeIf { it == "糜umami鑫相" } }
                layout(false)
                main {
                    model.landscape = true
                    model.doublePinyin = cn.enclavekb.enclave.logic.pinyin.DoublePinyin.FLYPY
                }
                waitFor("全键空闲") { true.takeIf { model.canStartParts } }
                main {
                    assertTrue(model.enterParts(model.partsGeneration))
                    "mumu".forEach { model.perform(cn.enclavekb.enclave.ime.keyboard.KeyKind.Letter(it.toString())) }
                    model.showPartsPanel(checkNotNull(model.parts), 0)
                    model.choosePart(checkNotNull(model.parts), "mu", "木")
                    model.choosePart(checkNotNull(model.parts), "mu", "目")
                    model.perform(cn.enclavekb.enclave.ime.keyboard.KeyKind.Delete)
                }
                announced("目")
                shot("full-undo")
                assertEquals("糜umami鑫相", typed())
                main { model.leaveParts(); model.landscape = false; model.doublePinyin = null }

                // 使用真正的候选节点及 ACTION_CLICK，保留上面的同批快照和失效动作的模型对照。
                "umami".forEach { press(service, KeyAction.Letter(it)) }
                val mixed = checkNotNull(model.parts)
                val character = mixed.hits.first { it.word == "糜" }
                activate(character.spoken())
                waitFor("混排实控点糜") { typed().takeIf { it == "糜umami鑫相糜" } }
                main { assertFalse(model.commitPart(mixed, character)) }
                "umami".forEach { press(service, KeyAction.Letter(it)) }
                val index = model.candidates.indexOf("umami")
                assertTrue(model.isWholeWord(index))
                activate(model.candidateLabel(index, "umami"))
                waitFor("混排实控点整词") { typed().takeIf { it == "糜umami鑫相糜umami" } }
                shot("mixed-committed")
            } finally {
                main { model.leaveParts(); model.landscape = false; model.doublePinyin = null }
                layout(false)
            }
        }
    }
}

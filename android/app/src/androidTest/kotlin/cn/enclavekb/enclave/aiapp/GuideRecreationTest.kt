package cn.enclavekb.enclave.aiapp

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.ComposeHostActivity
import cn.enclavekb.enclave.ui.EnclaveTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.text.input.TextFieldValue

@RunWith(AndroidJUnit4::class)
class GuideRecreationTest {
    private fun roots(view: View): List<ViewRootForTest> = when (view) {
        is ViewRootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun shot(name: String) {
        SystemClock.sleep(350)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.executeShellCommand("sh -c 'mkdir -p /data/local/tmp/enclave-shots && screencap -p /data/local/tmp/enclave-shots/$name.png'").use {
            java.io.FileInputStream(it.fileDescriptor).use { input -> input.readBytes() }
        }
    }

    @Test fun syntheticInteraction() {
        ActivityScenario.launch(ComposeHostActivity::class.java).use { scenario ->
            fun waitFor(check: (SemanticsNode) -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 10_000
                do {
                    var done = false
                    scenario.onActivity { activity ->
                        done = android.view.inspector.WindowInspector.getGlobalWindowViews().filter { it.isShown }.flatMap { roots(it) }.any { root ->
                            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any(check)
                        }
                    }
                    if (done) return
                    SystemClock.sleep(40)
                } while (SystemClock.uptimeMillis() < deadline)
                fail("Expected screen state did not appear")
            }
            fun find(label: String, click: Boolean = false) = waitFor {
                it.config.getOrNull(SemanticsProperties.Text)?.any { part -> part.text == label } == true &&
                    (!click || it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            }
            val guide = ProviderGuide.KIMI_WORLD
            var launches = 0
            fun mount() = scenario.onActivity { activity ->
                val owner = ViewModelProvider(activity)[EditorDraftOwner::class.java]
                val draft = owner.obtain(false, null) {
                    EditorDraft(false, null, 0.3, null, "synthetic-only").apply {
                        template.value = guide.template.raw
                        side.value = guide.side.name
                        url.value = TextFieldValue("https://" + guide.address)
                        name.value = "fixture"
                        model.value = "offline-example"
                        temperature.value = "1.1"
                        tokens.value = "2048"
                    }
                }
                assertTrue(draft.key.value == "synthetic-only")
                assertEquals(guide.template.raw, draft.template.value)
                assertEquals(guide.side.name, draft.side.value)
                activity.setContent {
                    EnclaveTheme {
                        ConfigEditorScreen(false, null, {}, openHelp = { url ->
                            assertEquals(guide.help, url)
                            launches++
                        })
                    }
                }
            }
            mount()
            fun field(tag: String, value: String) = waitFor {
                it.config.getOrNull(SemanticsProperties.TestTag) == "model.$tag" &&
                    it.config.getOrNull(SemanticsProperties.EditableText)?.text == value
            }
            field("url", "https://" + guide.address)
            waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == "model.url" &&
                it.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true }
            find(GuideCopy.title, true)
            find(GuideCopy.help, true)
            assertEquals(1, launches)
            scenario.recreate()
            mount()
            find("api.moonshot.ai")
            find(GuideCopy.back, true)
            field("url", "https://" + guide.address)
            field("id", "offline-example")
            field("temperature", "1.1")
            field("tokens", "2048")
            waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == "model.url" &&
                it.config.getOrNull(SemanticsProperties.Focused) == true }
            assertFalse(ApiTest.states.values.any { it == ApiTest.State.Running })
            assertEquals(1, launches)
            shot("a03-resumed")
        }
    }
}

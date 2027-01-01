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
        val dir = "/data/local/tmp/enclave-shots"
        for (command in listOf("mkdir -p $dir", "screencap -p $dir/$name.png")) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).use { it.readBytes() }
        }
    }

    @Test fun syntheticInteraction() = verifyReturn(fromCommonUrls = false)

    @Test fun onboardingDoesNotReopenPickerOrFocusDetachedBlankModel() = verifyReturn(fromCommonUrls = true)

    private fun verifyReturn(fromCommonUrls: Boolean) {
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
            var resumed = false
            fun mount() = scenario.onActivity { activity ->
                val owner = ViewModelProvider(activity)[EditorDraftOwner::class.java]
                val draft = owner.obtain(false, null) {
                    EditorDraft(false, null, 0.3, null, "synthetic-only").apply {
                        template.value = guide.template.raw
                        val start = if (fromCommonUrls) ProviderGuide.KIMI_CN else guide
                        side.value = start.side.name
                        url.value = TextFieldValue("https://" + start.address)
                        name.value = "fixture"
                        model.value = "offline-example"
                        temperature.value = "1.1"
                        tokens.value = "2048"
                    }
                }
                assertTrue(draft.key.value == "synthetic-only")
                if (resumed) {
                    assertEquals("fixture", draft.name.value)
                    assertEquals("https://" + guide.address, draft.url.value.text)
                    assertEquals(if (fromCommonUrls) "" else "offline-example", draft.model.value)
                    assertEquals(if (fromCommonUrls) "model" else "url", draft.focus)
                }
                assertEquals(guide.template.raw, draft.template.value)
                val initial = fromCommonUrls && !resumed
                assertEquals(if (initial) ProviderGuide.KIMI_CN.side.name else guide.side.name, draft.side.value)
                activity.setContent {
                    EnclaveTheme {
                        ConfigEditorScreen(false, null, {}, openCommonUrls = fromCommonUrls, openHelp = { url ->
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
            if (fromCommonUrls) find("api.moonshot.ai", true)
            field("url", "https://" + guide.address)
            val focus = if (fromCommonUrls) "model.id" else "model.url"
            waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == focus &&
                it.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true }
            waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == focus &&
                it.config.getOrNull(SemanticsProperties.Focused) == true }
            if (fromCommonUrls) {
                waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == focus &&
                    it.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(androidx.compose.ui.text.AnnotatedString("")) == true }
                waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == "model.fetch" }
            }
            find(GuideCopy.title, true)
            find(GuideCopy.help, true)
            assertEquals(1, launches)
            resumed = true
            scenario.recreate()
            mount()
            find("api.moonshot.ai")
            find(GuideCopy.back)
            scenario.onActivity {
                val visible = android.view.inspector.WindowInspector.getGlobalWindowViews().filter { it.isShown }
                    .flatMap { roots(it) }.flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
                assertTrue(visible.none { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "api.moonshot.cn" } == true
                })
            }
            find(GuideCopy.back, true)
            field("url", "https://" + guide.address)
            if (fromCommonUrls) waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == "model.fetch" }
            else field("id", "offline-example")
            field("temperature", "1.1")
            field("tokens", "2048")
            waitFor { it.config.getOrNull(SemanticsProperties.TestTag) == "model.url" &&
                it.config.getOrNull(SemanticsProperties.Focused) == true }
            assertFalse(ApiTest.states.values.any { it == ApiTest.State.Running })
            assertEquals(1, launches)
            shot(if (fromCommonUrls) "a03-common-resumed" else "a03-resumed")
        }
    }
}

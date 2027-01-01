package cn.enclavekb.enclave.aiapp

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.ComposeHostActivity
import cn.enclavekb.enclave.ui.EnclaveTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModelSearchScreenTest {
    private fun roots(view: View): List<ViewRootForTest> = when (view) {
        is ViewRootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun editorRetainsManualDraftAndFocusesTheFirstInvalidParameter() {
        var closed = false
        ActivityScenario.launch(ComposeHostActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent {
                EnclaveTheme { ConfigEditorScreen(true, null, { closed = true }) }
            } }
            fun requireNode(what: String, matches: (SemanticsNode) -> Boolean) {
                val end = SystemClock.uptimeMillis() + 10_000
                do {
                    var found = false
                    scenario.onActivity { activity ->
                        found = roots(activity.window.decorView).any { root ->
                            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any(matches)
                        }
                    }
                    if (found) return
                    SystemClock.sleep(35)
                } while (SystemClock.uptimeMillis() < end)
                fail(what)
            }
            fun field(tag: String, test: (SemanticsNode) -> Boolean) = requireNode(tag) {
                it.config.getOrNull(SemanticsProperties.TestTag) == "model.$tag" && test(it)
            }
            fun edit(tag: String, value: String) = field(tag) {
                it.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(value)) == true
            }
            fun click(tag: String) = field(tag) { it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true }
            fun focused(tag: String) = field(tag) { it.config.getOrNull(SemanticsProperties.Focused) == true }
            fun error(label: String) = requireNode("validation") {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
            }
            // 无协议的虚构地址在获取模型时被本地校验挡住，不能访问任何服务。
            edit("url", "synthetic-model-host")
            SystemClock.sleep(280)
            click("fetch")
            requireNode("manual") {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == ModelCopy.manual } == true &&
                    it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
            }
            focused("id")
            edit("id", "manual")
            edit("temperature", "1.55")
            edit("tokens", "257")
            for (tag in listOf("save", "connect", "probe")) {
                click(tag)
                focused("temperature")
                error(ModelCopy.temperatureError)
                assertFalse(closed)
            }
            edit("temperature", "1.5")
            click("save")
            focused("tokens")
            error(ModelCopy.tokenError)
            assertFalse(closed)
            field("id") { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "manual" }
        }
    }

    @Test fun searchSelectAndReturnToManualWithoutCallingAService() {
        val list = (1..120).map { "mock-%03d".format(java.util.Locale.ROOT, it) }
        var selected = ""
        var manual = false
        ActivityScenario.launch(ComposeHostActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent {
                EnclaveTheme { Column { ModelResults(list, "", list.first(), { id -> selected = id }, { manual = true }) } }
            } }
            fun wait(check: (SemanticsNode) -> Boolean) {
                val end = SystemClock.uptimeMillis() + 10_000
                do {
                    var done = false
                    scenario.onActivity { activity ->
                        done = roots(activity.window.decorView).any { root ->
                            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any(check)
                        }
                    }
                    if (done) return
                    SystemClock.sleep(30)
                } while (SystemClock.uptimeMillis() < end)
                fail("model selector did not respond")
            }
            fun search(value: String) = wait {
                it.config.getOrNull(SemanticsProperties.TestTag) == "model.search" &&
                    it.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(value)) == true
            }
            fun find(value: String, click: Boolean = false) = wait {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == value } == true &&
                    (!click || it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            }
            search("MOCK-061")
            find("mock-061")
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            SystemClock.sleep(300)
            val dir = "/data/local/tmp/enclave-shots"
            for (command in listOf("mkdir -p $dir", "screencap -p $dir/m02-search.png")) {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).use { it.readBytes() }
            }
            find("mock-061", true)
            assertEquals("mock-061", selected)
            search("missing")
            find(ModelCopy.none)
            find(ModelCopy.manual, true)
            assertTrue(manual)
        }
    }
}

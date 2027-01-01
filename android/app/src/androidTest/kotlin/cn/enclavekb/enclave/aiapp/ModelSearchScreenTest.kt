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
            ui.executeShellCommand("sh -c 'mkdir -p /data/local/tmp/enclave-shots && screencap -p /data/local/tmp/enclave-shots/m02-search.png'").use {
                java.io.FileInputStream(it.fileDescriptor).use { input -> input.readBytes() }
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

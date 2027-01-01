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
import cn.enclavekb.enclave.ai.StylePreset

@RunWith(AndroidJUnit4::class)
class StyleOrderTest {
    private fun roots(view: View): List<ViewRootForTest> = when (view) {
        is ViewRootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun shot(name: String) {
        SystemClock.sleep(350)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val dir = "/data/local/tmp/enclave-shots"
        fun command(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            ui.executeShellCommand(cmd)
        ).use { it.readBytes() }
        command("mkdir -p $dir")
        command("screencap -p $dir/$name.png")
        val png = command("cat $dir/$name.png")
        val signature = byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)
        check(png.size > signature.size && png.copyOf(signature.size).contentEquals(signature)) {
            "Missing screenshot for $name"
        }
    }

    @Test fun syntheticInteraction() {
        ActivityScenario.launch(ComposeHostActivity::class.java).use { scenario ->
            fun waitFor(check: (SemanticsNode) -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 10_000
                do {
                    var done = false
                    scenario.onActivity { activity ->
                        done = roots(activity.window.decorView).any { root ->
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
            val items = listOf(StylePreset("first", "First", "draft"), StylePreset("second", "Second", "sample"))
            var writes = 0
            var result = emptyList<String>()
            var closed = false
            scenario.onActivity { it.setContent {
                EnclaveTheme {
                    OrderEditor("Styles", items, { closed = true }) { ids ->
                        writes++
                        result = ids
                        writes > 1
                    }
                }
            } }
            find(StyleCopy.down, true)
            waitFor { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)
                ?.any { it == StyleCopy.position("First", 2, 2) + " · " + StyleCopy.week(0) } == true }
            find(StyleCopy.done, true)
            find(StyleCopy.failed)
            assertFalse(closed)
            assertEquals(listOf("second", "first"), result)
            shot("e04-order")
            find(StyleCopy.done, true)
            waitFor { closed }
            assertEquals(2, writes)
            assertEquals(listOf("second", "first"), result)
        }
    }
}

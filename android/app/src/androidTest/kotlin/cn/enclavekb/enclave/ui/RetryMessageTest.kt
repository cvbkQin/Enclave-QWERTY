package cn.enclavekb.enclave.ui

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


@RunWith(AndroidJUnit4::class)
class RetryMessageTest {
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
            var seconds by mutableIntStateOf(4)
            scenario.onActivity { it.setContent { EnclaveTheme { RetryMessage(2, seconds) } } }
            fun announced(label: String) = waitFor {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
            }
            announced(RetryCopy.waiting)
            shot("d07-wait")
            scenario.onActivity { seconds = 3 }
            announced(RetryCopy.waiting)
            scenario.onActivity { seconds = 0 }
            announced(RetryCopy.retry(2))
        }
    }
}

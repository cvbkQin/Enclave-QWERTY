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
import cn.enclavekb.enclave.R

@RunWith(AndroidJUnit4::class)
class OfflineTourScreenTest {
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
            var stage = "mount"
            fun waitFor(check: (SemanticsNode) -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 10_000
                do {
                    var done = false
                    scenario.onActivity { activity ->
                        done = android.view.inspector.WindowInspector.getGlobalWindowViews()
                            .filter { it.isShown }.flatMap { roots(it) }.any { root ->
                            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any(check)
                        }
                    }
                    if (done) return
                    SystemClock.sleep(40)
                } while (SystemClock.uptimeMillis() < deadline)
                fail("Expected screen state did not appear at $stage")
            }
            fun find(label: String, click: Boolean = false) = waitFor {
                it.config.getOrNull(SemanticsProperties.Text)?.any { part -> part.text == label } == true &&
                    (!click || it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            }
            var closed = false
            var nine = ""
            var full = ""
            fun mount() = scenario.onActivity { activity ->
                nine = activity.getString(R.string.layout_nine_short)
                full = activity.getString(R.string.layout_qwerty_short)
                activity.setContent { EnclaveTheme { OfflineTourScreen(false) { closed = true } } }
            }
            fun progress(i: Int) {
                stage = "progress $i"
                waitFor {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { t -> t.endsWith(TourCopy.progress(i)) } == true
                }
                stage = "action $i"
            }
            fun selectLayout(label: String) {
                stage = "layout"
                find(label, true)
                // 等待新的键盘节点挂载，避免把切换前的高亮动作发给已过期的画面。
                waitFor {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == label } == true &&
                        it.config.getOrNull(SemanticsProperties.Selected) == true
                }
            }
            mount()
            progress(1)
            shot("a04-full")
            selectLayout(nine)
            for (i in 1..14) {
                progress(i)
                if (i == 4) shot("a04-nine")
                if (i == 5) {
                    scenario.recreate()
                    mount()
                    progress(5)
                    find(TourCopy.previous, true)
                    progress(4)
                    find(TourCopy.next, true)
                    progress(5)
                }
                if (i == 10) find(TourCopy.simulated)
                if (i == 1) waitFor {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "tour.highlight" &&
                        it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
                } else find(TourCopy.next, true)
            }
            find(TourCopy.replay, true)
            progress(1)
            find(TourCopy.skip, true)
            assertTrue(closed)
            closed = false
            selectLayout(full)
            for (i in 1..14) {
                progress(i)
                fun clickTag(tag: String, long: Boolean = false) = waitFor {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag &&
                        (if (long) it.config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() == true
                         else it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                }
                if (i in listOf(3, 10, 11)) scenario.onActivity { activity ->
                    val nodes = roots(activity.window.decorView).flatMap {
                        it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
                    }
                    assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == "tour.highlight" })
                }
                when (i) {
                    3, 11 -> {
                        if (i == 3) shot("a04-before-copy")
                        clickTag("tour.preview", long = true)
                        clickTag("tour.selection")
                    }
                    4 -> clickTag("tour.highlight")
                    7 -> clickTag("tour.insert")
                    10 -> {
                        find(TourCopy.simulated)
                        shot("a04-search")
                        clickTag("tour.web")
                    }
                    14 -> { shot("a04-pin"); clickTag("tour.highlight") }
                    else -> find(TourCopy.next, true)
                }
            }
            find(TourCopy.finish, true)
            assertTrue(closed)

            // 两个入口共用的真正弹窗：跳过必须销毁本轮，再进从第 1 步开始。
            scenario.onActivity { activity -> activity.setContent { EnclaveTheme { TourEntry() } } }
            repeat(2) {
                find(TourCopy.title, true)
                progress(1)
                find(TourCopy.next, true)
                progress(2)
                find(TourCopy.skip, true)
                val deadline = SystemClock.uptimeMillis() + 5_000
                var gone = false
                while (!gone && SystemClock.uptimeMillis() < deadline) {
                    scenario.onActivity {
                        val nodes = android.view.inspector.WindowInspector.getGlobalWindowViews()
                            .filter { it.isShown }.flatMap { roots(it) }
                            .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
                        gone = nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == "tour.next" }
                    }
                    if (!gone) SystemClock.sleep(40)
                }
                assertTrue("跳过后应离开演示", gone)
            }
        }
    }
}

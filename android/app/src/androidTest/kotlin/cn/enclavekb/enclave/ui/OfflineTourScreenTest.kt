package cn.enclavekb.enclave.ui

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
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

    @Test fun narrowLabelsKeepTheWholeTextInEachLanguage() {
        val samples = listOf("回车", "Return", "改行", "常用语\n剪贴板", "Phrases\nClipboard", "定型文\nクリップボード")
        ActivityScenario.launch(ComposeHostActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EnclaveTheme {
                        Column {
                            for (sample in samples) {
                                val common = '\n' in sample
                                // 280 dp 演示板实际分配到的较小一档，包含键帽文字左右留白。
                                Box(Modifier.size(if (common) 52.dp else 45.dp, 33.dp)) {
                                    TourKeyLabel(sample, Color.Black, toolbar = common)
                                }
                            }
                        }
                    }
                }
            }
            val checked = mutableSetOf<String>()
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (checked.size < samples.size && SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    for (root in roots(activity.window.decorView)) {
                        for (node in root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
                            val results = mutableListOf<TextLayoutResult>()
                            val read = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: continue
                            if (!read(results)) continue
                            for (layout in results) {
                                val title = layout.layoutInput.text.text
                                if (title !in samples) continue
                                assertFalse("截断 $title", layout.hasVisualOverflow)
                                assertEquals(title, title.lines().size, layout.lineCount)
                                assertEquals(title, title.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
                                checked.add(title)
                            }
                        }
                    }
                }
                if (checked.size != samples.size) SystemClock.sleep(50)
            }
            assertEquals(samples.toSet(), checked)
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
            fun holdAndSwipeToInsert() {
                stage = "step 7 long press and swipe"
                var x = 0f
                var y = 0f
                waitFor {
                    if (it.config.getOrNull(SemanticsProperties.TestTag) != "tour.replace") return@waitFor false
                    val box = it.boundsInWindow
                    x = box.center.x
                    y = box.center.y
                    box.width > 0 && box.height > 0
                }
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val automation = instrumentation.uiAutomation
                val density = instrumentation.targetContext.resources.displayMetrics.density
                val start = SystemClock.uptimeMillis()
                fun pointer(action: Int, dy: Float) {
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y - dy * density, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                pointer(MotionEvent.ACTION_DOWN, 0f)
                try {
                    SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 260)
                    for (i in 1..7) {
                        pointer(MotionEvent.ACTION_MOVE, i * 8f)
                        SystemClock.sleep(28)
                    }
                } finally {
                    pointer(MotionEvent.ACTION_UP, 56f)
                }
                // 只有插入预览同时包含原文和润色稿，单击替换或直接下一步都不满足。
                find(TourCopy.original + "\n" + TourCopy.revised)
                shot("a04-swipe-insert")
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
                } else if (i == 7) {
                    find(TourCopy.next)
                    holdAndSwipeToInsert()
                    progress(8)
                    find(TourCopy.previous, true)
                    progress(7)
                    find(TourCopy.next, true)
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
                    7 -> {
                        clickTag("tour.insert")
                        find(TourCopy.original + "\n" + TourCopy.revised)
                        shot("a04-button-insert")
                    }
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

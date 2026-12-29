package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.clipboard.ClipItem
import cn.enclavekb.enclave.ime.KeyAction
import cn.enclavekb.enclave.words.KeyboardPhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhraseToastTest {
    private val tasks = mutableMapOf<Long, () -> Unit>()
    private var completion: ((List<KeyboardPhrase>, Boolean) -> Unit)? = null
    private val platform = object : KeyboardPlatform {
        override val scheduler = Scheduler { delay, block ->
            tasks[delay] = block
            Cancellable { tasks.remove(delay) }
        }
        override val quick = object : QuickSource by QuickSource.None {
            override fun addToPhrases(text: String, saved: (List<KeyboardPhrase>, Boolean) -> Unit) {
                completion = saved
            }
        }
        override fun feedback(kind: FeedbackKind) {}
        override fun getString(key: String): String? = null
        override fun putString(key: String, value: String) {}
        override fun textWidth(text: String, fontSize: Float) = text.length * fontSize
        override fun emojiCatalog() = emptyList<EmojiData.Section>()
    }
    private val model = KeyboardModel(platform, object : KeyboardOutput {
        override fun send(action: KeyAction) {}
        override fun commitText(text: String) = error("收藏不应上屏")
        override fun moveCursor(steps: Int) {}
        override fun switchInputMethod() {}
        override fun hideKeyboard() {}
        override fun mic(down: Boolean) {}
        override fun openApp() {}
    })

    @Test
    fun showsTwoLinesOnlyAfterCommitAndOneForDuplicate() {
        val item = ClipItem("虚构正文", 1)
        val phrases = listOf(KeyboardPhrase(item.text))
        model.openQuickPanel()
        model.clipAction(QuickPanelState.ClipAction.ADD_TO_PHRASES, item)
        assertNull(model.toast)
        assertEquals(emptyList<KeyboardPhrase>(), model.quick.phrases)
        checkNotNull(completion)(phrases, true)
        assertEquals(phrases, model.quick.phrases)
        assertEquals(R.string.ime_added_to_phrases.toString(), model.toast)
        assertEquals(R.string.ime_added_to_phrases_detail.toString(), model.toastDetail)
        tasks.getValue(2500L).invoke()
        assertNull(model.toast)
        assertNull(model.toastDetail)

        completion = null
        model.clipAction(QuickPanelState.ClipAction.ADD_TO_PHRASES, item)
        checkNotNull(completion)(phrases, false)
        assertEquals(R.string.ime_already_in_phrases.toString(), model.toast)
        assertNull(model.toastDetail)
        tasks.getValue(2000L).invoke()
        assertNull(model.toast)
    }
}

package cn.enclavekb.enclave.ime

import androidx.datastore.preferences.core.mutablePreferencesOf
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardPhraseTest {
    private val old = listOf(KeyboardPhrase("已有", "保留标题", "abc"), KeyboardPhrase("另一条"))
    private val original = KeyboardPhrase.listToJson(old).toString()
    private val words = CommonWord.listToJson(listOf(CommonWord("仅有常用词", "ci"))).toString()
    private val prefs = mutablePreferencesOf(
        PrefKeys.keyboardPhrases to original,
        PrefKeys.commonWords to words,
    )

    @Test
    fun appendOnlyToPhrasesAndKeepOriginalOrderAndMetadata() = runBlocking {
        val text = "虚构内容\n第二行"
        var expected = old
        for (body in listOf("已有", text, text, "仅有常用词", "另一条")) {
            val isNew = expected.none { it.text == body }
            if (isNew) expected = expected + KeyboardPhrase(body)
            val result = saveClipboardPhrase(body) { update -> update(prefs) }
            assertEquals(isNew, result?.added)
            assertEquals(expected, result?.phrases)
            assertEquals(expected, KeyboardPhrase.listFromJson(Json.parseToJsonElement(prefs[PrefKeys.keyboardPhrases]!!)))
            assertEquals(words, prefs[PrefKeys.commonWords])
        }
    }

    @Test
    fun malformedDataAndEmptyTextDoNotOverwriteOrReportSuccess() = runBlocking {
        assertNull(saveClipboardPhrase("") { update -> update(prefs) })
        assertEquals(original, prefs[PrefKeys.keyboardPhrases])
        for (bad in listOf("[", "{}", "[{}]", "[null]")) {
            prefs[PrefKeys.keyboardPhrases] = bad
            assertNull(saveClipboardPhrase("测试") { update -> update(prefs) })
            assertEquals(bad, prefs[PrefKeys.keyboardPhrases])
        }
    }

    @Test
    fun failedCommitDoesNotReportSuccessEvenWhenTheEditBlockRan() = runBlocking {
        val result = saveClipboardPhrase("新内容") { update ->
            val draft = prefs.toMutablePreferences()
            update(draft)
            assertEquals(3, KeyboardPhrase.listFromJson(Json.parseToJsonElement(draft[PrefKeys.keyboardPhrases]!!)).size)
            throw IOException("simulated write failure")
        }
        assertNull(result)
        assertEquals(original, prefs[PrefKeys.keyboardPhrases])
    }
}

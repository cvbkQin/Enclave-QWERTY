package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.keyboard.HostField
import cn.enclavekb.enclave.logic.predict.EnglishPredictor
import cn.enclavekb.enclave.logic.predict.Predictor
import cn.enclavekb.enclave.logic.store.Lines
import cn.enclavekb.enclave.logic.store.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishLearningTest {
    private val store = MemoryStore()
    private val settings = Predictor(store)
    private val predictor = EnglishPredictor(store).apply {
        load { name -> if (name == "en_words") "qztango\tqztango\t10".toByteArray() else null }
    }
    private var field = HostField.TEXT
    private var privateField = false
    private var target = AiController.Target.HOST
    private val access get() = englishWordAccess(settings.englishEnabled, field, privateField, target)
    private val suggestions = EnglishSuggestions(predictor) { access != EnglishWordAccess.NONE }

    @Test
    fun disabledOrRestrictedFieldsDoNotSuggestOrLearn() {
        for (enabled in listOf(true, false)) {
            settings.englishEnabled = enabled
            for (host in HostField.entries) {
                field = host
                if (enabled && host !in listOf(HostField.EMAIL, HostField.URL, HostField.PASSWORD)) continue
                assertEquals(EnglishWordAccess.NONE, access)
                assertTrue(suggestions.update("qz").isEmpty())
                exerciseLearning()
            }
        }
        assertNull(store.getString(EnglishPredictor.LEARNED_KEY))
    }

    @Test
    fun incognitoAndInternalEditorsAllowCompletionWithoutLearning() {
        for (editor in AiController.Target.entries) {
            target = editor
            privateField = editor == AiController.Target.HOST
            assertEquals(listOf("qztango"), suggestions.update("qz"))
            assertEquals(EnglishWordAccess.SUGGEST_ONLY, access)
            exerciseLearning()
        }
        target = AiController.Target.HOST
        field = HostField.NUMBER
        privateField = true // 数字密码框
        assertEquals(EnglishWordAccess.NONE, access)
        assertNull(store.getString(EnglishPredictor.LEARNED_KEY))
    }

    @Test
    fun recheckAtSelectionAndPreservePreviouslyLearnedWords() {
        assertEquals(listOf("qztango"), suggestions.update("qzt"))
        repeat(2) { exerciseLearning() }
        val saved = store.getString(EnglishPredictor.LEARNED_KEY)
        assertEquals(mapOf("qzpheno" to "2", "qztango" to "2"), Lines.decodeMap(saved))
        for (host in listOf(HostField.TEXT, HostField.EMAIL, HostField.URL, HostField.PASSWORD)) {
            field = HostField.TEXT
            settings.englishEnabled = true
            assertEquals(listOf("qztango"), suggestions.update("qzt"))
            field = host
            settings.englishEnabled = host != HostField.TEXT
            exerciseLearning()
            assertEquals(saved, store.getString(EnglishPredictor.LEARNED_KEY))
        }
        val reopened = EnglishPredictor(store).apply { load { null } }
        assertEquals(listOf("qzpheno"), reopened.complete("qzp"))
    }

    @Test
    fun onlyWordBoundariesAndValidCandidatesLearn() {
        val keys = listOf(KeyAction.Space, KeyAction.Enter, KeyAction.Punct("，", ","), KeyAction.Punct("!", "!"))
        for (key in keys) access.learnEnglish(suggestions, predictor, key) { "qzpheno" }
        val others = listOf(KeyAction.Letter('a'), KeyAction.Backspace, KeyAction.Paste("qx"), KeyAction.Candidate(9))
        for (key in others) access.learnEnglish(suggestions, predictor, key) { error("不应读取前文") }
        predictor.flush()
        assertEquals(mapOf("qzpheno" to "4"), Lines.decodeMap(store.getString(EnglishPredictor.LEARNED_KEY)))
    }

    // 同时经过直接输入和点候选的写入入口。受限时连光标前的单词也不为学习而读取。
    private fun exerciseLearning() {
        access.learnEnglish(suggestions, predictor, KeyAction.Space) {
            assertEquals(EnglishWordAccess.LEARN, access)
            "qzpheno"
        }
        access.learnEnglish(suggestions, predictor, KeyAction.Candidate(0)) { error("候选不读前文") }
        predictor.flush()
    }
}

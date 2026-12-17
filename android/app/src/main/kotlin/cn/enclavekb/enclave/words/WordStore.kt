package cn.enclavekb.enclave.words

import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/**
 * 常用词、键盘常用语的存储（iOS `Shared/CommonWords.swift` 的 CommonWordStore）：
 * JSON 存在 DataStore 的 commonWords.v2、commonWords.keyboard.v2，格式和 iOS 一样。键盘（07-5 接候选）读 [words]、[phrases]。
 */
object WordStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val words: StateFlow<List<CommonWord>> by lazy {
        Prefs.data.map { decodeWords(it[PrefKeys.commonWords]) }
            .stateIn(scope, SharingStarted.Eagerly, decodeWords(Prefs.snapshot[PrefKeys.commonWords]))
    }

    val phrases: StateFlow<List<KeyboardPhrase>> by lazy {
        Prefs.data.map { decodePhrases(it[PrefKeys.keyboardPhrases]) }
            .stateIn(scope, SharingStarted.Eagerly, decodePhrases(Prefs.snapshot[PrefKeys.keyboardPhrases]))
    }

    fun saveWords(list: List<CommonWord>) {
        val text = Json.encodeToString(JsonArray.serializer(), CommonWord.listToJson(list))
        Prefs.launchEdit { it[PrefKeys.commonWords] = text }
    }

    fun savePhrases(list: List<KeyboardPhrase>) {
        val text = Json.encodeToString(JsonArray.serializer(), KeyboardPhrase.listToJson(KeyboardPhrase.merged(list)))
        Prefs.launchEdit { it[PrefKeys.keyboardPhrases] = text }
    }

    suspend fun replaceAll(words: List<CommonWord>, phrases: List<KeyboardPhrase>) {
        val w = Json.encodeToString(JsonArray.serializer(), CommonWord.listToJson(words))
        val p = Json.encodeToString(JsonArray.serializer(), KeyboardPhrase.listToJson(KeyboardPhrase.merged(phrases)))
        Prefs.edit {
            it[PrefKeys.commonWords] = w
            it[PrefKeys.keyboardPhrases] = p
        }
    }

    private fun decodeWords(text: String?) =
        text?.let { runCatching { CommonWord.listFromJson(Json.parseToJsonElement(it)) }.getOrNull() }.orEmpty()

    private fun decodePhrases(text: String?) =
        text?.let { runCatching { KeyboardPhrase.listFromJson(Json.parseToJsonElement(it)) }.getOrNull() }.orEmpty()
}

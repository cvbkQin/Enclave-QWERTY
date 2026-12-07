package cn.enclavekb.enclave.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.logic.store.KeyValueStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * :logic（07-5）的存储接口接到 DataStore 上（07-6）。键名和 iOS 一样：
 * - 繁体、模糊拼音、双拼这几项在 iOS 是 EnclaveSettings 的字段，存在 settings.v1 那份 JSON 里，这里照样读写那份 JSON（设置页、备份用的也是它）；
 *   模糊拼音在 JSON 里是数组，:logic 这边用逗号隔开的一行。
 * - 别的键（联想、纠错、emoji、手指校准、英文学到的词……）直接存 DataStore 的同名键。
 * 读的是内存里已经解好的快照（每个键都会读，不能每次解一遍 JSON），不卡键盘；写是异步的。
 */
object DataStoreKeyValueStore : KeyValueStore {
    private val settingsBools = setOf("traditionalOutput", "doublePinyinMixFull")
    private const val FUZZY = "fuzzyPinyin"
    private const val DOUBLE = "doublePinyin"

    override fun getBoolean(key: String): Boolean? =
        if (key in settingsBools) Prefs.settings.value.optBool(key)
        else Prefs.snapshot[booleanPreferencesKey(key)]

    override fun putBoolean(key: String, value: Boolean) {
        if (key in settingsBools) Prefs.setSettings(key, value)
        else Prefs.launchEdit { it[booleanPreferencesKey(key)] = value }
    }

    override fun getString(key: String): String? = when (key) {
        FUZZY -> Prefs.settings.value.fuzzyPinyin.joinToString(",") { it.raw }.ifEmpty { null }
        DOUBLE -> Prefs.settings.value.doublePinyin?.raw
        else -> Prefs.snapshot[stringPreferencesKey(key)]
    }

    override fun putString(key: String, value: String?) {
        when (key) {
            FUZZY -> Prefs.setSettings(FUZZY, JsonArray(value.orEmpty().split(',').filter { it.isNotEmpty() }.map(::JsonPrimitive)))
            DOUBLE -> Prefs.setSettings(DOUBLE, value)
            else -> Prefs.launchEdit { if (value == null) it.remove(stringPreferencesKey(key)) else it[stringPreferencesKey(key)] = value }
        }
    }
}

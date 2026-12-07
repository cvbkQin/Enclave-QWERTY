package cn.enclavekb.enclave.logic.store

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.FuzzyPinyin
import cn.enclavekb.enclave.logic.pinyin.SchemaOptions

/**
 * 输入逻辑用到的设置，键名照 iOS 的 Shared/Settings.swift（EnclaveSettings 的字段名）。07-6 做设置页时写同样的键，
 * 这里只读；没设过时用和 iOS 一样的默认值。
 */
class LogicSettings(private val store: KeyValueStore) {
    /** 繁体输出（B5）：候选、联想、上屏都转成繁体。 */
    var traditionalOutput: Boolean
        get() = store.getBoolean("traditionalOutput") ?: false
        set(value) = store.putBoolean("traditionalOutput", value)

    /** 模糊拼音：逗号隔开的组（zh,ang）。 */
    var fuzzyPinyin: Set<FuzzyPinyin>
        get() = store.getString("fuzzyPinyin").orEmpty().split(',').mapNotNull(FuzzyPinyin::fromId).toSet()
        set(value) = store.putString("fuzzyPinyin", FuzzyPinyin.entries.filter { it in value }.joinToString(",") { it.id }.ifEmpty { null })

    /** 双拼方案（flypy / ziranma），全拼时为 null。 */
    var doublePinyin: DoublePinyin?
        get() = DoublePinyin.fromId(store.getString("doublePinyin"))
        set(value) = store.putString("doublePinyin", value?.id)

    var doublePinyinMixFull: Boolean
        get() = store.getBoolean("doublePinyinMixFull") ?: false
        set(value) = store.putBoolean("doublePinyinMixFull", value)

    /** emoji 候选（设置 · 拼音），默认开。 */
    var emojiSuggestions: Boolean
        get() = store.getBoolean("emojiSuggestions.enabled") ?: true
        set(value) = store.putBoolean("emojiSuggestions.enabled", value)

    /** 部署词库时对方案的改动。 */
    val schemaOptions: SchemaOptions get() = SchemaOptions(fuzzyPinyin, doublePinyin, doublePinyinMixFull)
}

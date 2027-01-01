package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.logic.engine.CharacterParts
import cn.enclavekb.enclave.logic.engine.CharacterPartsTable
import java.util.UUID

/** 每轮交互用唯一标识。触控和读屏闭包都持有它，不能按新列表的同一格提交。 */
internal class PartsSession(
    val query: CharacterParts,
    val inline: Boolean,
    val target: AiController.Target?,
    val batch: Long,
    val revision: UUID = query.revision,
) {
    val hits = query.visible
    val current get() = revision == query.revision
    fun refresh() = PartsSession(query, inline, target, batch)
}

internal fun CharacterPartsTable.Hit.reading(): String {
    if (pronunciation.isBlank() || android.os.Build.VERSION.SDK_INT < 29) return pronunciation
    return readings.getOrPut(word to pronunciation) {
        val marked = runCatching { transliterator?.transliterate(word)?.lowercase() }.getOrNull() ?: return@getOrPut pronunciation
        val plain = java.text.Normalizer.normalize(marked, java.text.Normalizer.Form.NFC)
            .replace(Regex("[ǖǘǚǜü]"), "v")
        val check = java.text.Normalizer.normalize(plain, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        if (check == pronunciation) marked else pronunciation
    }
}

private val readings = object : LinkedHashMap<Pair<String,String>,String>() {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String,String>,String>?) = size > 256
}
private val transliterator by lazy {
    if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
        android.icu.text.Transliterator.getInstance("Han-Latin")
    }.getOrNull() else null
}

internal fun CharacterPartsTable.Hit.spoken(): String {
    val value = reading()
    val sound = if (value.isEmpty()) "" else cn.enclavekb.enclave.ai.L("，读音 $value", ", pronounced $value", "、読みは $value")
    val piece = forms.first()
    val shape = if (forms.size == 3 && forms.all { it == piece }) {
        cn.enclavekb.enclave.ai.L("，三个$piece", ", made of three $piece", "。$piece が 3 つ")
    } else {
        cn.enclavekb.enclave.ai.L("，" + forms.joinToString("、"), ", made of " + forms.joinToString(", "), "。" + forms.joinToString("、"))
    }
    return word + sound + shape
}

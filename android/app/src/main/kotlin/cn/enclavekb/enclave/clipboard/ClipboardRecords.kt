package cn.enclavekb.enclave.clipboard

import android.content.Context
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 剪贴板记录和它的开关（iOS ClipboardHistory 里碰存储的部分）。键盘和 App 共用：开关存在 [Prefs]（键名照 iOS），
 * 记录存在 files/clipboard/history.json。[count] 给 App 设置页显示条数。
 */
object ClipboardRecords {
    private lateinit var file: ClipboardFile
    private val countFlow = MutableStateFlow(0)
    val count: StateFlow<Int> get() = countFlow

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = ClipboardFile(File(context.filesDir, "clipboard/history.json"), { maxItems })
    }

    /** 「剪贴板记录」开关，默认开。 */
    val isEnabled: Boolean get() = Prefs.bool(PrefKeys.clipboardEnabled)

    /** 「自动保存复制的内容」，默认关（要先在同意卡上点「开启」）。 */
    val autoSave: Boolean get() = Prefs.bool(PrefKeys.clipboardAutoSave)

    val autoSaveActive: Boolean get() = isEnabled && autoSave

    val maxItems: Int get() = ClipboardHistory.limit(Prefs.snapshot[PrefKeys.clipboardMaxCount])

    /** 关掉记录：已有的一起删掉，自动保存也跟着关；再打开时自动保存还是关（iOS CA3 ④）。 */
    fun setEnabled(value: Boolean) {
        Prefs.launchEdit {
            it[PrefKeys.clipboardEnabled.key] = value
            if (!value) it[PrefKeys.clipboardAutoSave.key] = false
        }
        if (!value) clear()
    }

    fun setAutoSave(value: Boolean, consentAt: Long? = null) {
        Prefs.launchEdit {
            it[PrefKeys.clipboardAutoSave.key] = value
            if (consentAt != null) it[PrefKeys.clipboardConsentAt] = consentAt / 1000.0
        }
    }

    /** 改最多保存条数：改小时顺手删掉最早的几条（App 里先确认过）。 */
    fun setMaxItems(value: Int) {
        if (value !in ClipboardHistory.limitOptions) return
        kotlinx.coroutines.runBlocking { Prefs.edit { it[PrefKeys.clipboardMaxCount] = value } }
        file.trim(value)
        refreshCount()
    }

    fun load(): List<ClipItem> = file.load().also { countFlow.value = it.size }

    /** 关着记录时不存。 */
    fun add(text: String): List<ClipItem> {
        if (!isEnabled) return load()
        return file.add(text).also { countFlow.value = it.size }
    }

    fun remove(id: String) {
        file.remove(id)
        refreshCount()
    }

    fun clear() {
        file.clear()
        countFlow.value = 0
    }

    fun refreshCount() {
        load()
    }
}

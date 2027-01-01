package cn.enclavekb.enclave.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.settings.EnclaveSettings
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.WordStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** 备份恢复和存储之间的那一层（iOS BackupService 读写 UserDefaults、钥匙串的部分）。 */
object BackupService {
    /** 安卓能存的 Key 账户（「我的配置」每条的账户另按列表算，见 [BackupFormat.savedKeyAccounts]）。 */
    interface KeyStore {
        val accounts: Set<String>
        fun get(account: String): String?
        fun set(account: String, value: String)
        fun remove(account: String)
    }

    /** 07-8 的 Key 存在 [AiServices.secrets]（Android Keystore 加密）：润色、问答、语音，和「我的配置」每条一个。 */
    object AiKeyStore : KeyStore {
        override val accounts: Set<String> get() = setOf(KeyAccounts.POLISH, KeyAccounts.ANSWER, KeyAccounts.VOICE)
        override fun get(account: String): String? = if (AiServices.isReady) AiServices.secrets.get(account) else null
        override fun set(account: String, value: String) { if (AiServices.isReady) AiServices.secrets.set(account, value) }
        override fun remove(account: String) { if (AiServices.isReady) AiServices.secrets.set(account, null) }
    }

    var keyStore: KeyStore? = AiKeyStore

    /**
     * 现在有的 Key（导出面板「同时带上接口 Key」下面那行，iOS BackupService.keySummary）：个数和「润色 DeepSeek · 问答 Kimi · 我的配置 2 个」。
     * 文字由界面拼（[KeySummary]），这里只给数据。
     */
    data class KeySummary(val count: Int, val polish: String?, val answer: String?, val saved: Int, val voice: Boolean)

    fun keySummary(): KeySummary {
        if (!AiServices.isReady) return KeySummary(0, null, null, 0, false)
        val data = currentData()
        val settings = AiServices.settings
        val polish = data.keys[KeyAccounts.POLISH]?.let { settings.polish.providerName() }
        val answer = data.keys[KeyAccounts.ANSWER]?.takeIf { settings.usesAnswerEndpoint }?.let { settings.answer.providerName() }
        val saved = BackupFormat.savedKeyAccounts(data.savedApis).count { it in data.keys }
        return KeySummary(data.keys.size, polish, answer, saved, KeyAccounts.VOICE in data.keys)
    }

    private fun accounts(store: KeyStore, savedApis: JsonElement?) = store.accounts + BackupFormat.savedKeyAccounts(savedApis)

    fun currentData(): BackupData {
        val prefs = Prefs.snapshot
        val defaults = LinkedHashMap<String, JsonElement>()
        for (name in BackupFormat.settingsDefaultsKeys) {
            val value: JsonElement? = when (name) {
                "history.retentionDays" -> prefs[intPreferencesKey(name)]?.let(::JsonPrimitive)
                "appLanguage" -> prefs[stringPreferencesKey(name)]?.let(::JsonPrimitive)
                else -> prefs[booleanPreferencesKey(name)]?.let(::JsonPrimitive)
            }
            if (value != null) defaults[name] = value
        }
        val store = keyStore
        val savedApis = prefs[PrefKeys.savedApisRaw]?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        return BackupData(
            settings = Prefs.currentSettings(),
            defaults = defaults,
            commonWords = WordStore.words.value,
            phrases = WordStore.phrases.value,
            savedApis = savedApis,
            keys = store?.let { s -> accounts(s, savedApis).mapNotNull { a -> s.get(a)?.takeIf { v -> v.isNotEmpty() }?.let { v -> a to v } }.toMap() }.orEmpty(),
            history = if (AiServices.isReady) AiServices.history.load() else null,
        )
    }

    /** 恢复后写回：设置、那几个开关、常用词、常用语、Key；恢复了 AI 历史时（[history]）写回历史，没写成返回 false。 */
    suspend fun save(data: BackupData, history: Boolean = false): Boolean {
        val savedBefore = Prefs.snapshot[PrefKeys.savedApisRaw]?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        Prefs.edit { prefs ->
            prefs[stringPreferencesKey(EnclaveSettings.KEY)] = data.settings.encode()
            for (name in BackupFormat.settingsDefaultsKeys) {
                val value = data.defaults[name] as? JsonPrimitive
                when (name) {
                    "history.retentionDays" -> value?.intOrNull?.let { prefs[intPreferencesKey(name)] = it } ?: prefs.remove(intPreferencesKey(name))
                    "appLanguage" -> value?.contentOrNull?.let { prefs[stringPreferencesKey(name)] = it } ?: prefs.remove(stringPreferencesKey(name))
                    else -> value?.booleanOrNull?.let { prefs[booleanPreferencesKey(name)] = it } ?: prefs.remove(booleanPreferencesKey(name))
                }
            }
            data.savedApis?.let { prefs[PrefKeys.savedApisRaw] = Json.encodeToString(JsonElement.serializer(), it) }
        }
        WordStore.replaceAll(data.commonWords, data.phrases)
        keyStore?.let { store ->
            val accounts = accounts(store, data.savedApis)
            data.keys.forEach { (a, v) -> if (a in accounts) store.set(a, v) }
            BackupFormat.droppedSavedKeyAccounts(savedBefore, data.savedApis).forEach(store::remove)
        }
        return !history || !AiServices.isReady || data.history?.let(AiServices.history::replaceAll) != false
    }

    fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}"

    fun appVersion(): String = cn.enclavekb.enclave.AppVersion.display

    /** 「飞地输入法备份 2026-12-07.enclave」：前半句跟着界面语言（传进来）。 */
    fun defaultFileName(prefix: String, date: Date = Date()): String =
        "$prefix ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)}.${BackupFormat.FILE_EXTENSION}"

    /** 导出现在学到的词；拼音词库打不开时抛 [BackupError.LEARNED_WORDS]。 */
    private suspend fun learnedSnapshot(): String =
        LearnedWords.snapshot(Deploy.deployer) ?: throw BackupException(BackupError.LEARNED_WORDS)

    /**
     * 导出到用户在「存储到」里选好的文件。系统选完位置时已经建好一个空文件：没导出成（学到的词导不出、写不进去）就把它删掉，
     * 不在用户的文件夹里留个 0 字节的备份（iOS 先打好包、再弹分享面板，出错时什么都不留）。
     */
    suspend fun export(context: Context, uri: Uri, items: Set<BackupItem>, password: String?) = withContext(Dispatchers.IO) {
        try {
            val learned = if (BackupItem.LEARNED_WORDS in items) learnedSnapshot() else null
            val bytes = BackupFormat.makeArchive(currentData().copy(learnedWords = learned), items, password, appVersion(), deviceName(), System.currentTimeMillis() / 1000.0)
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
        } catch (e: Throwable) {
            runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
            throw e
        }
        Prefs.edit {
            it[PrefKeys.backupLastExport] = System.currentTimeMillis()
            it[PrefKeys.backupItems] = items.map(BackupItem::raw).toSet()
        }
    }

    suspend fun open(context: Context, uri: Uri): BackupFile = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "backup.enclave"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw BackupException(BackupError.NOT_BACKUP)
        BackupFormat.open(bytes, name)
    }

    /**
     * 恢复（BV4，iOS BackupService.restore）：先把备份全部读出来、校验过；选了学到的词就先导出现在的一份。
     * 再在 filesDir/backup/ 留一份现在的数据（不含 Key，只留最近 3 份）。学到的词先合并（交给拼音引擎，
     * 失败了别的都还没动），再写回其他各项。
     */
    suspend fun restore(context: Context, file: BackupFile, items: Set<BackupItem>, password: String?, mode: MergeMode): BackupFormat.RestoreResult =
        withContext(Dispatchers.IO) {
            val parsed = BackupFormat.restore(file, items, password, mode, currentData(), keyStore?.accounts.orEmpty())
            val learnedBefore = parsed.learnedWords?.let { learnedSnapshot() }
            val current = currentData().copy(learnedWords = learnedBefore)
            val folder = File(context.filesDir, "backup").apply { mkdirs() }
            runCatching {
                val archive = BackupFormat.makeArchive(current.copy(keys = emptyMap()), BackupItem.entries.toSet(), null, appVersion(), deviceName(), System.currentTimeMillis() / 1000.0)
                File(folder, "before-restore-${System.currentTimeMillis() / 1000}.${BackupFormat.FILE_EXTENSION}").writeBytes(archive)
                folder.listFiles { f -> f.name.startsWith("before-restore-") }.orEmpty().sortedByDescending { it.name }.drop(3).forEach { it.delete() }
            }
            var report = parsed.report
            parsed.learnedWords?.let { text ->
                val before = BackupFormat.learnedCount(learnedBefore!!)
                val replace = mode == MergeMode.REPLACE
                val merged = LearnedWords.import(Deploy.deployer, text, replace, if (replace) 0 else before)
                    ?: throw BackupException(BackupError.LEARNED_WORDS)
                val added = BackupFormat.learnedCount(merged) - (if (replace) 0 else before)
                report = listOf(ReportRow(ReportRow.Kind.LEARNED_WORDS, added = maxOf(0, added))) + report
            }
            // 现在的历史读不出来时不覆盖它：历史没恢复，数目写 0（iOS AIHistory.restore 同样返回 0）。
            if (!save(parsed.data, history = parsed.report.any { it.kind == ReportRow.Kind.HISTORY })) {
                report = report.map { if (it.kind == ReportRow.Kind.HISTORY) it.copy(added = 0) else it }
            }
            BackupFormat.RestoreResult(parsed.data, report, parsed.keysRestored, parsed.learnedWords)
        }

    val lastExport: Long? get() = Prefs.snapshot[PrefKeys.backupLastExport]

    val savedItems: Set<BackupItem>
        get() = Prefs.snapshot[PrefKeys.backupItems]?.mapNotNull(BackupItem::of)?.toSet() ?: BackupItem.defaultOn
}

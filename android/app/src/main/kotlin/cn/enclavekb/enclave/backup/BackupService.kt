package cn.enclavekb.enclave.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.BuildConfig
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
    /** 安卓能存的 Key 账户：07-8 做了 Keystore 之后在这里登记（[keyStore]）。 */
    interface KeyStore {
        val accounts: Set<String>
        fun get(account: String): String?
        fun set(account: String, value: String)
    }

    var keyStore: KeyStore? = null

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
        return BackupData(
            settings = Prefs.currentSettings(),
            defaults = defaults,
            commonWords = WordStore.words.value,
            phrases = WordStore.phrases.value,
            savedApis = prefs[PrefKeys.savedApisRaw]?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() },
            keys = store?.accounts?.mapNotNull { a -> store.get(a)?.let { a to it } }?.toMap().orEmpty(),
        )
    }

    /** 恢复后写回：设置、那几个开关、常用词、常用语、Key。 */
    suspend fun save(data: BackupData) {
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
        keyStore?.let { store -> data.keys.forEach { (a, v) -> if (a in store.accounts) store.set(a, v) } }
    }

    fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}"

    fun appVersion(): String = BuildConfig.VERSION_NAME

    /** 「飞地输入法备份 2026-12-07.enclave」：前半句跟着界面语言（传进来）。 */
    fun defaultFileName(prefix: String, date: Date = Date()): String =
        "$prefix ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)}.${BackupFormat.FILE_EXTENSION}"

    suspend fun export(context: Context, uri: Uri, items: Set<BackupItem>, password: String?) = withContext(Dispatchers.IO) {
        val bytes = BackupFormat.makeArchive(currentData(), items, password, appVersion(), deviceName(), System.currentTimeMillis() / 1000.0)
        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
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

    /** 恢复（BV4）：先在 filesDir/backup/ 留一份现在的数据（不含 Key，只留最近 3 份），再写回。 */
    suspend fun restore(context: Context, file: BackupFile, items: Set<BackupItem>, password: String?, mode: MergeMode): BackupFormat.RestoreResult =
        withContext(Dispatchers.IO) {
            val current = currentData()
            val result = BackupFormat.restore(file, items, password, mode, current, keyStore?.accounts.orEmpty())
            val folder = File(context.filesDir, "backup").apply { mkdirs() }
            runCatching {
                val archive = BackupFormat.makeArchive(current.copy(keys = emptyMap()), BackupItem.entries.toSet(), null, appVersion(), deviceName(), System.currentTimeMillis() / 1000.0)
                File(folder, "before-restore-${System.currentTimeMillis() / 1000}.${BackupFormat.FILE_EXTENSION}").writeBytes(archive)
                folder.listFiles { f -> f.name.startsWith("before-restore-") }.orEmpty().sortedByDescending { it.name }.drop(3).forEach { it.delete() }
            }
            save(result.data)
            result
        }

    val lastExport: Long? get() = Prefs.snapshot[PrefKeys.backupLastExport]

    val savedItems: Set<BackupItem>
        get() = Prefs.snapshot[PrefKeys.backupItems]?.mapNotNull(BackupItem::of)?.toSet() ?: BackupItem.defaultOn
}

package cn.enclavekb.enclave.aiapp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.ai.AIHistory
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.AiStore
import cn.enclavekb.enclave.ai.EditSession
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.Loc
import cn.enclavekb.enclave.ai.SavedApis
import cn.enclavekb.enclave.ai.SecretStore
import cn.enclavekb.enclave.ai.SessionStore
import cn.enclavekb.enclave.ai.WebSearchMode
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.AppLanguage
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import cn.enclavekb.enclave.ai.ConsentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * :ai 在 App 和键盘里的落地（07-8）：设置读写、API Key、历史文件、接口配置列表。
 * App 和键盘在同一个进程里，共用这一份。
 */
object AiServices {
    lateinit var store: AiStore
        private set
    lateinit var secrets: SecretStore
        private set
    lateinit var history: AIHistory
        private set
    lateinit var savedApis: SavedApis
        private set

    val isReady: Boolean get() = ::store.isInitialized

    fun init(context: Context) {
        if (isReady) return
        val app = context.applicationContext
        store = PrefsAiStore()
        secrets = KeystoreSecrets(File(app.noBackupFilesDir, "secrets/api-keys.json"))
        history = AIHistory(File(app.filesDir, "History/${AIHistory.FILE_NAME}"), store)
        sessions = SessionStore(store, history, java.util.concurrent.Executors.newSingleThreadExecutor(),
            cn.enclavekb.enclave.settings.SendAccess::permitsHistory)
        // 「我的预设」：和 iOS 备份里的 savedAPIs 同一份 JSON（备份已经原样带着 backup.savedAPIs.raw）。
        savedApis = SavedApis(
            read = { store.getString(PrefKeys.savedApisRaw.name) },
            write = { store.putString(PrefKeys.savedApisRaw.name, it) },
            secrets = secrets,
        )
        cn.enclavekb.enclave.settings.SendAccess.monitor()
        refreshLanguage(app)
        // 叫用户打开 App 的句子里的 App 名跟手机语言（iOS bug #58，07-4 的 SystemAppName）。
        cn.enclavekb.enclave.ai.Loc.systemAppName = { cn.enclavekb.enclave.ime.keyboard.systemAppName(app) }
        // 问答联网没选过：按地区定下来（iOS EnclaveApp：中国大陆默认「禁止」，其他地区默认「开」）。之后照用户选的。
        if (settings.webSearchMode == null) {
            setString("webSearchMode", (if (cn.enclavekb.enclave.Region.isMainland) WebSearchMode.OFF else WebSearchMode.ON).raw)
        }
    }

    /** :ai 里 L() 的语言跟着 App 内语言（跟随系统时看系统）。 */
    fun refreshLanguage(context: Context) {
        val system = context.resources.configuration.locales[0] ?: Locale.getDefault()
        Loc.setLanguageTag(
            when (AppLanguage.resolved(system)) {
                AppLanguage.ZH -> "zh"
                AppLanguage.JA -> "ja"
                AppLanguage.EN -> "en"
                AppLanguage.SYSTEM -> system.language
            },
        )
    }

    /** 现在的 AI 设置（整份设置 JSON 里的 AI 字段，和 iOS 同名）。 */
    val settings: AiSettings get() = AiSettings(Prefs.currentSettings().json)

    val settingsFlow: StateFlow<cn.enclavekb.enclave.settings.EnclaveSettings> get() = Prefs.settings

    /**
     * 改一个 AI 设置字段（null 删掉，回到默认）。不等写完：[settings] 要等 DataStore 写完、[Prefs.data] 收到才是新值，
     * 写完马上要用的话自己拿着新值（比如 applySavedApi 用配置本身，不读 [settings]）。界面收 [settingsFlow]，到了会自己刷新。
     */
    fun set(key: String, value: JsonElement?) {
        Prefs.setSettings(key, value)
    }

    suspend fun setNow(key: String, value: JsonElement?) {
        Prefs.updateSettings { it.with(key, value) }
    }

    fun setString(key: String, value: String?) = set(key, value?.let(::JsonPrimitive))
    fun setBool(key: String, value: Boolean?) = set(key, value?.let(::JsonPrimitive))
    fun setNumber(key: String, value: Number?) = set(key, value?.let(::JsonPrimitive))

    val polishKey: String? get() = secrets.get(KeyAccounts.POLISH)?.takeIf { it.isNotBlank() }
    val answerKeyRaw: String? get() = secrets.get(KeyAccounts.ANSWER)?.takeIf { it.isNotBlank() }

    /** 问答用的 Key：单独设了问答接口用它自己的，否则和润色同一个。 */
    /**
     * 这一次按住说话用不用云端（选了云端、有 Key），见 [cn.enclavekb.enclave.ai.CloudVoiceSettings]。
     * 没同意隐私政策时不把录音发出去，退回本机识别（05 隐私政策：同意前不主动联网）。
     */
    fun cloudVoice() =
        if (isReady && cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed()) cn.enclavekb.enclave.ai.CloudVoiceSettings.active(store, secrets) else null

    fun answerKey(settings: AiSettings = this.settings): String? = if (settings.usesAnswerEndpoint) answerKeyRaw else polishKey

    // MARK: 当前会话（iOS SessionStore）：键盘被系统回收后回来还在。

    lateinit var sessions: SessionStore
        private set

    /** 先在主线程切断对应的生成、编辑和重试。 */
    private fun stopHistory(id: String?) {
        val ai = cn.enclavekb.enclave.ime.EnclaveImeService.active?.ai ?: return
        if (id == null || ai.session?.historyID == id) ai.clearHistory()
    }

    private suspend fun removeStored(id: String?) = sessions.removeAndConfirm(id)

    /** 界面等待落盘结果。失败或无法确认时不报成功。 */
    suspend fun removeHistory(id: String?): AIHistory.Deletion {
        if (!isReady) return AIHistory.Deletion.UNKNOWN
        stopHistory(id)
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { removeStored(id) }.getOrDefault(AIHistory.Deletion.UNKNOWN)
        }
    }

    fun clearHistory() {
        stopHistory(null)
        sessions.clear()
    }

    fun deleteHistory(id: String) {
        stopHistory(id)
        sessions.delete(id)
    }
}

/**
 * [AiStore] 接到设置存储（DataStore）上：键名照 iOS。写入先进内存，马上读得到（DataStore 写完要等一下），再写盘。
 * history.retentionDays 照备份格式存成整数。
 *
 * 内存里那份要留到 [Prefs.snapshot] 也读得到新值才去掉：DataStore 写完到 [Prefs.data] 收到新值之间还隔一下，
 * 写完就去掉的话，这一下读到的是旧值（比如新建配置保存后马上回到接口页，列表里还没有它）。
 */
class PrefsAiStore : AiStore {
    private val pending = ConcurrentHashMap<String, Any>()
    private object Removed
    /** 一次只跑一个：先写的先交给 DataStore，同一个键连写两次不会后写的先落盘。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private class ConsentWrite(val values: Map<String, String?>) {
        val verified = CompletableDeferred<Boolean>()
    }
    @Volatile private var legacy: ConsentWrite? = null

    /** 兼容旧调用入口。四个字段同时提交，后一次授权不得被排队中的清除覆盖。 */
    @Synchronized
    override fun putConsent(values: Map<String, String?>, grant: Boolean) {
        val prior = legacy
        val update = ConsentWrite(values)
        legacy = update
        scope.launch {
            var saved = false
            try {
                prior?.verified?.await()
                Prefs.edit { prefs ->
                    if (grant) cn.enclavekb.enclave.settings.SendAccess.renewAddress(prefs)
                    for ((name, value) in values) {
                        val key = stringPreferencesKey(name)
                        if (value == null) prefs.remove(key) else prefs[key] = value
                    }
                }
                saved = withTimeoutOrNull(5_000) {
                    Prefs.data.first { prefs -> values.all { (name, value) -> prefs[stringPreferencesKey(name)] == value } }
                } != null
            } catch (_: java.io.IOException) {
                // 不确认未核实的授权。
            } finally {
                synchronized(this@PrefsAiStore) { if (legacy === update) legacy = null }
                update.verified.complete(saved)
            }
        }
    }

    override suspend fun consentSettled(): Boolean {
        while (true) {
            val write = legacy ?: return true
            if (!write.verified.await()) return false
        }
    }

    override fun getString(key: String): String? {
        legacy?.let { if (key in it.values) return it.values[key] }
        pending[key]?.let { return if (it === Removed) null else it as? String }
        if (key == PrefKeys.historyRetentionDays.name) return Prefs.snapshot[PrefKeys.historyRetentionDays]?.toString()
        return Prefs.snapshot[stringPreferencesKey(key)]
    }

    private val sessionLock = Mutex()
    @Volatile private var sessionWrite: kotlinx.coroutines.Job? = null
    private val sessionKey = stringPreferencesKey(SessionStore.SESSION_KEY)
    private val markerKey = stringPreferencesKey(SessionStore.MARKER_KEY)
    private val checkKey = stringPreferencesKey("ai.session.verification")

    private fun MutablePreferences.setSession(encoded: String?, marker: String?) {
        if (encoded == null) remove(sessionKey) else this[sessionKey] = encoded
        if (marker == null) remove(markerKey) else this[markerKey] = marker
    }

    /** 核实是否能安全保存这一次的结果。只写随机编号，不碰已交付会话，也无需失败回滚。 */
    override suspend fun verifyResult(id: String, allowed: () -> Boolean): Boolean = sessionLock.withLock {
        try {
            if (!allowed()) return@withLock false
            var accepted = false
            Prefs.edit { prefs ->
                if (allowed()) {
                    prefs[checkKey] = id
                    accepted = true
                }
            }
            accepted && Prefs.persisted()[checkKey] == id && allowed()
        } catch (_: java.io.IOException) {
            false
        }
    }

    /** 手动编辑和已经明确交付的结果同步可见，正文和补写凭证同一事务落盘。 */
    @Synchronized
    override fun putSession(encoded: String?, marker: String?) {
        val writes = mapOf(sessionKey.name to (encoded ?: Removed), markerKey.name to (marker ?: Removed))
        pending.putAll(writes)
        val previous = sessionWrite
        sessionWrite = scope.launch {
            try {
                previous?.join()
                sessionLock.withLock {
                    Prefs.edit { it.setSession(encoded, marker) }
                    withTimeoutOrNull(5_000) {
                        Prefs.data.first { it[sessionKey] == encoded && it[markerKey] == marker }
                    }
                }
            } catch (_: java.io.IOException) {
                // 保留磁盘上上次成功的会话。
            } finally {
                writes.forEach { (name, value) -> pending.remove(name, value) }
            }
        }
    }

    override fun clearSessionMarker(expected: String) {
        // 新保存可能仍在等上一次写入。先等本轮落定，再在事务内比较，避免错清或过早清除。
        val saving = sessionWrite
        scope.launch {
            saving?.join()
            sessionLock.withLock {
                try {
                    Prefs.edit { if (it[markerKey] == expected) it.remove(markerKey) }
                } catch (_: java.io.IOException) {
                    // 保留标记，下一次恢复会核对历史，已写入的不会重复添加。
                }
            }
        }
    }

    override suspend fun sessionRemoved(id: String?): Boolean = withTimeoutOrNull(5_000) {
        sessionWrite?.join()
        val disk = Prefs.persisted()
        val text = disk[sessionKey]
        if (text == null) disk[markerKey] == null
        else id != null && EditSession.decode(text)?.historyID?.let { it != id } == true
    } == true

    override fun putString(key: String, value: String?) {
        if (key in ConsentStore.keys) {
            putConsent(ConsentStore.keys.associateWith { if (it == key) value else getString(it) })
            return
        }
        if (key == PrefKeys.historyRetentionDays.name) {
            val days = value?.toIntOrNull()
            write(key, value, { prefs -> if (days == null) prefs.remove(PrefKeys.historyRetentionDays) else prefs[PrefKeys.historyRetentionDays] = days }) {
                it[PrefKeys.historyRetentionDays] == days
            }
        } else {
            val k = stringPreferencesKey(key)
            write(key, value, { prefs -> if (value == null) prefs.remove(k) else prefs[k] = value }) { it[k] == value }
        }
    }

    override fun getBoolean(key: String): Boolean? {
        pending[key]?.let { return if (it === Removed) null else it as? Boolean }
        return Prefs.snapshot[booleanPreferencesKey(key)]
    }

    override fun putBoolean(key: String, value: Boolean?) {
        val k = booleanPreferencesKey(key)
        write(key, value, { prefs -> if (value == null) prefs.remove(k) else prefs[k] = value }) { it[k] == value }
    }

    /** 先记进内存，写盘，等 [Prefs.data] 读到新值（最多等 5 秒）再从内存去掉；这期间又写了同一个键就留着后写的那个。 */
    private fun write(key: String, value: Any?, edit: (MutablePreferences) -> Unit, landed: (Preferences) -> Boolean) {
        val marker = value ?: Removed
        pending[key] = marker
        scope.launch {
            try {
                Prefs.edit(edit)
                withTimeoutOrNull(5_000) { Prefs.data.first { landed(it) } }
            } finally {
                pending.remove(key, marker)
            }
        }
    }
}

/**
 * API Key 存在本机（iOS Keychain 的位置）：Android Keystore 里一把不能导出的 AES-256 密钥，GCM 加密后写进
 * noBackupFilesDir（不进系统备份、换机迁移，App 本来也关了 allowBackup）。不写日志、不进诊断。
 */
class KeystoreSecrets(private val file: File) : SecretStore {
    private val cache = HashMap<String, String>()
    private var loaded = false

    @Synchronized
    override fun get(account: String): String? {
        load()
        return cache[account]
    }

    @Synchronized
    override fun set(account: String, value: String?) {
        load()
        if (value.isNullOrEmpty()) cache.remove(account) else cache[account] = value
        save()
    }

    /** 仅用于切换文本接口。写入失败时不把新账户值留在内存中。 */
    @Synchronized
    internal fun replaceAccount(account: String, value: String?): Boolean {
        require(account == KeyAccounts.POLISH || account == KeyAccounts.ANSWER)
        load()
        val previous = cache[account]
        if (value.isNullOrEmpty()) cache.remove(account) else cache[account] = value
        if (save()) return true
        if (previous == null) cache.remove(account) else cache[account] = previous
        return false
    }

    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        try {
            val obj = Json.parseToJsonElement(file.readText()) as? JsonObject ?: return
            for ((account, element) in obj) {
                val sealed = (element as? JsonPrimitive)?.contentOrNull ?: continue
                decrypt(sealed)?.let { cache[account] = it }
            }
        } catch (e: Exception) {
            Log.w(TAG, "read keys failed: ${e.javaClass.simpleName}")
        }
    }

    private fun save(): Boolean {
        try {
            val obj = JsonObject(cache.mapValues { JsonPrimitive(encrypt(it.value)) })
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(obj.toString())
            // 同目录原子替换失败时，保留原件。
            return tmp.renameTo(file)
        } catch (e: Exception) {
            Log.w(TAG, "write keys failed: ${e.javaClass.simpleName}")
            return false
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun decrypt(text: String): String? = runCatching {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val TAG = "EnclaveKeys"
        private const val ALIAS = "enclave.apiKeys"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
    }
}

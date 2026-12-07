package cn.enclavekb.enclave.aiapp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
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
        // 「我的预设」：和 iOS 备份里的 savedAPIs 同一份 JSON（备份已经原样带着 backup.savedAPIs.raw）。
        savedApis = SavedApis(
            read = { store.getString(PrefKeys.savedApisRaw.name) },
            write = { store.putString(PrefKeys.savedApisRaw.name, it) },
            secrets = secrets,
        )
        refreshLanguage(app)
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

    /** 改一个 AI 设置字段（null 删掉，回到默认）。不等写完；读 [settings] 立刻能看到（见 [pending]）。 */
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
    /** 这一次按住说话用不用云端（选了云端、有 Key），见 [cn.enclavekb.enclave.ai.CloudVoiceSettings]。 */
    fun cloudVoice() = if (isReady) cn.enclavekb.enclave.ai.CloudVoiceSettings.active(store, secrets) else null

    fun answerKey(settings: AiSettings = this.settings): String? = if (settings.usesAnswerEndpoint) answerKeyRaw else polishKey

    // MARK: 当前会话（iOS SessionStore）：键盘被系统回收后回来还在。

    private const val SESSION_KEY = "ai.session"

    fun loadSession(): EditSession? = EditSession.decode(store.getString(SESSION_KEY))

    fun saveSession(session: EditSession?) {
        store.putString(SESSION_KEY, session?.let(EditSession::encode))
        session?.let { s -> Thread { runCatching { history.record(s) } }.start() }
    }
}

/**
 * [AiStore] 接到设置存储（DataStore）上：键名照 iOS。写入先进内存，马上读得到（DataStore 写完要等一下），再写盘。
 * history.retentionDays 照备份格式存成整数。
 */
class PrefsAiStore : AiStore {
    private val pending = ConcurrentHashMap<String, Any>()
    private object Removed

    override fun getString(key: String): String? {
        pending[key]?.let { return if (it === Removed) null else it as? String }
        if (key == PrefKeys.historyRetentionDays.name) return Prefs.snapshot[PrefKeys.historyRetentionDays]?.toString()
        return Prefs.snapshot[stringPreferencesKey(key)]
    }

    override fun putString(key: String, value: String?) {
        pending[key] = value ?: Removed
        Prefs.launchEdit { prefs ->
            if (key == PrefKeys.historyRetentionDays.name) {
                val days = value?.toIntOrNull()
                if (days == null) prefs.remove(PrefKeys.historyRetentionDays) else prefs[PrefKeys.historyRetentionDays] = days
            } else {
                val k = stringPreferencesKey(key)
                if (value == null) prefs.remove(k) else prefs[k] = value
            }
        }.invokeOnCompletion { pending.remove(key, value ?: Removed) }
    }

    override fun getBoolean(key: String): Boolean? {
        pending[key]?.let { return if (it === Removed) null else it as? Boolean }
        return Prefs.snapshot[booleanPreferencesKey(key)]
    }

    override fun putBoolean(key: String, value: Boolean?) {
        pending[key] = value ?: Removed
        Prefs.launchEdit { prefs ->
            val k = booleanPreferencesKey(key)
            if (value == null) prefs.remove(k) else prefs[k] = value
        }.invokeOnCompletion { pending.remove(key, value ?: Removed) }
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

    private fun save() {
        try {
            val obj = JsonObject(cache.mapValues { JsonPrimitive(encrypt(it.value)) })
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            Log.w(TAG, "write keys failed: ${e.javaClass.simpleName}")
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

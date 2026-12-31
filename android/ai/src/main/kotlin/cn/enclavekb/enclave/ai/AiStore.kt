package cn.enclavekb.enclave.ai

/**
 * :ai 要用的存储（iOS 的 App Group UserDefaults，SharedStorage.defaults）。键名照 iOS。
 * App 和键盘里接到 DataStore 上（见 :app 的 AiPrefs），单元测试用 [MemoryAiStore]。
 */
interface AiStore {
    fun getString(key: String): String?
    /** value 为 null 时删掉。 */
    fun putString(key: String, value: String?)
    fun putConsent(values: Map<String, String?>, grant: Boolean = false) {
        values.forEach { (key, value) -> putString(key, value) }
    }
    suspend fun consentSettled(): Boolean = true
    /** 只为待交付结果核对随机编号，不写新稿或补写标记。 */
    suspend fun verifyResult(id: String, allowed: () -> Boolean): Boolean = allowed()
    fun putSession(encoded: String?, marker: String?) {
        putString(SessionStore.MARKER_KEY, null)
        putString(SessionStore.SESSION_KEY, encoded)
        if (marker != null) putString(SessionStore.MARKER_KEY, marker)
    }
    fun getBoolean(key: String): Boolean?
    /** value 为 null 时删掉。 */
    fun putBoolean(key: String, value: Boolean?)
}

class MemoryAiStore : AiStore {
    private val values = HashMap<String, Any>()

    @Synchronized override fun getString(key: String) = values[key] as? String
    @Synchronized override fun putString(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
    @Synchronized override fun getBoolean(key: String) = values[key] as? Boolean
    @Synchronized override fun putBoolean(key: String, value: Boolean?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

/**
 * API Key 的存储（iOS 的 Keychain）。安卓上用 Android Keystore 的 AES 密钥加密后存在本机（:app 的 KeystoreSecrets），
 * 不进系统自动备份。账户名照 iOS：润色 `apiKey`、问答 `apiKey.answer`、每条接口配置 `apiKey.saved.<id>`、
 * 云端语音 `voice.apiKey`（安卓专有）。
 */
interface SecretStore {
    fun get(account: String): String?
    /** value 为 null 或空时删掉。 */
    fun set(account: String, value: String?)
}

class MemorySecretStore : SecretStore {
    private val values = HashMap<String, String>()

    @Synchronized override fun get(account: String) = values[account]
    @Synchronized override fun set(account: String, value: String?) {
        if (value.isNullOrEmpty()) values.remove(account) else values[account] = value
    }
}

object KeyAccounts {
    const val POLISH = "apiKey"
    const val ANSWER = "apiKey.answer"
    const val VOICE = "voice.apiKey"
    fun saved(id: String) = "apiKey.saved.$id"
}

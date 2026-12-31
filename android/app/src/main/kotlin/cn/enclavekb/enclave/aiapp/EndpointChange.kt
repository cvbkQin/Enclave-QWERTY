package cn.enclavekb.enclave.aiapp

import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ai.newId
import cn.enclavekb.enclave.settings.EnclaveSettings
import cn.enclavekb.enclave.settings.Prefs
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** 明文设置与加密账户分开存储。在二者均核实前禁止旧操作或新操作拿到混搭的发送目标。 */
internal object EndpointChange {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val busy = AtomicInteger()
    private val generation = AtomicLong()
    private val pending = listOf("polish", "answer").map { stringPreferencesKey("ai.updating.$it") }
    private val settings = stringPreferencesKey(EnclaveSettings.KEY)

    fun ticket(): Long = generation.get()
    fun ready(ticket: Long) = ticket == generation.get() && busy.get() == 0 &&
        pending.none { Prefs.snapshot[it] != null }

    fun apply(item: SavedApi?, answer: Boolean) {
        val secret = item?.apiKey(AiServices.secrets)
        val account = if (answer) KeyAccounts.ANSWER else KeyAccounts.POLISH
        switch(item, answer) { (AiServices.secrets as KeystoreSecrets).replaceAccount(account, secret) }
    }

    internal fun switch(item: SavedApi?, answer: Boolean, writeKey: suspend () -> Boolean): Job {
        busy.incrementAndGet()
        generation.incrementAndGet()
        return scope.launch {
            try {
                lock.withLock {
                    val id = newId()
                    val guard = pending[if (answer) 1 else 0]
                    // 先封住崩溃重启的窗口。中断后须再次明确应用配置才解锁。
                    var alreadyPending = false
                    Prefs.edit {
                        alreadyPending = it[guard] != null
                        it[guard] = id
                    }
                    if (Prefs.persisted()[guard] != id) return@withLock
                    val saved = writeKey()
                    var encoded: String? = null
                    Prefs.edit { prefs ->
                        if (prefs[guard] != id) return@edit
                        if (saved) {
                            val original = EnclaveSettings.decode(prefs[settings])
                            encoded = original.using(item, answer).encode()
                            prefs[settings] = checkNotNull(encoded)
                        }
                        // 写密钥明确失败时加密文件与原缓存均未替换，保留旧配置。
                        if (saved || !alreadyPending) prefs.remove(guard)
                    }
                    withTimeoutOrNull(5_000) { Prefs.data.first { prefs ->
                        if (saved) prefs[guard] == null && prefs[settings] == encoded
                        else prefs[guard] == id.takeIf { alreadyPending }
                    } }
                }
            } catch (_: java.io.IOException) {
                // 不能确认两边一致时保留持久标记，不能用新凭据去请求旧地址。
            } finally {
                generation.incrementAndGet()
                busy.decrementAndGet()
            }
        }
    }

    private fun EnclaveSettings.using(item: SavedApi?, answer: Boolean): EnclaveSettings {
        val url = item?.baseURL.orEmpty()
        val model = item?.model.orEmpty()
        return if (answer) {
            val next = with("answerBaseURL", url).with("answerModel", model)
            if (item == null) next else next.with("separateAnswer", true)
                .with("answerTemperature", item.temperature).with("answerMaxTokens", item.maxTokens)
        } else {
            var next = with("baseURL", url).with("model", model)
            item?.temperature?.let { next = next.with("temperature", it) }
            item?.maxTokens?.let { next = next.with("maxTokens", it) }
            next
        }
    }
}

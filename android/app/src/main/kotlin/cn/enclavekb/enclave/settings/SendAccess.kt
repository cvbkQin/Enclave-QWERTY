package cn.enclavekb.enclave.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.MemoryAiStore
import cn.enclavekb.enclave.ai.Withdrawal
import cn.enclavekb.enclave.ai.Withdrawal.Phase
import cn.enclavekb.enclave.ai.Withdrawal.Record
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.aiapp.EndpointChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

/** 同进程即时拦截。DataStore 一笔事务写最终状态和实际许可，启动前从同一份快照恢复。 */
object SendAccess {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val policyDisk = Ledger("privacy.withdrawal", true)
    private val aiDisk = Ledger("consent.withdrawal", false)
    val policy: Withdrawal by lazy {
        Withdrawal(scope, policyDisk, policyDisk.verified(Prefs.snapshot), onPause = { ai.expire(ai.state.value) })
    }
    val ai: Withdrawal by lazy {
        Withdrawal(scope, aiDisk, aiDisk.verified(Prefs.snapshot)) {
            val prefs = Prefs.snapshot
            PrivacyConsent.isAgreed(prefs) && policyOpen(prefs)
        }
    }

    internal fun monitor() {
        scope.launch {
            Prefs.data.collect { prefs ->
                if (Prefs.snapshot === prefs) observe(prefs)
            }
        }
    }

    internal fun renewAddress(prefs: MutablePreferences) = aiDisk.renew(prefs)
    internal fun renewPolicy(prefs: MutablePreferences) = policyDisk.renew(prefs)

    fun observe(prefs: Preferences) {
        val policyRecord = policyDisk.verified(prefs)
        val aiRecord = aiDisk.verified(prefs)
        if (prefs !== Prefs.snapshot) return
        policy.observe(policyRecord)
        ai.observe(aiRecord)
    }

    fun policyOpen(prefs: Preferences) = !policy.state.value.blocks(null) && policyDisk.verified(prefs)?.paused == false

    internal fun policyWithdrawn() = policyDisk.withdrawn(Prefs.snapshot)
    internal fun aiWithdrawn() = aiDisk.withdrawn(Prefs.snapshot)

    private class Ledger(name: String, val privacy: Boolean) : Withdrawal.Disk {
        private val key = stringPreferencesKey(name)
        private val witness = stringPreferencesKey("$name.id")
        private val renewed = stringPreferencesKey("$name.renewed")

        fun get(prefs: Preferences): Record? {
            val raw = prefs[key] ?: return Withdrawal.EMPTY.takeIf { prefs[witness] == null }

            return runCatching { Json.decodeFromString(Record.serializer(), raw) }.getOrNull()
                ?.takeIf { (!privacy || it.address == null) && prefs[witness] == it.id }
        }

        fun withdrawn(prefs: Preferences): Boolean {
            val record = get(prefs) ?: return false
            return record.phase == Phase.WITHDRAWN && record.id != prefs[renewed]
        }

        fun renew(prefs: MutablePreferences) {
            val record = get(prefs) ?: return
            if (record.phase == Phase.WITHDRAWN) prefs[renewed] = record.id
        }

        fun verified(prefs: Preferences): Record? {
            val record = get(prefs) ?: return null
            if (record.phase != Phase.WITHDRAWN || prefs[renewed] == record.id) return record
            val removed = when {
                privacy -> PrivacyConsent.removed(prefs)
                record.address == null -> ConsentStore.keys.all { prefs[stringPreferencesKey(it)] == null } && prefs[generations] == null
                else -> {
                    val copy = MemoryAiStore()
                    ConsentStore.keys.forEach { copy.putString(it, prefs[stringPreferencesKey(it)]) }
                    !ConsentStore.isConsented(copy, record.address!!)
                }
            }
            return record.takeIf { removed }
        }

        override suspend fun read(): Record? {
            val actual = verified(Prefs.persisted()) ?: return null
            // 键盘使用同步快照。读到本次提交后才放开下一次操作。
            withTimeout(5_000) { Prefs.data.first { verified(it) == actual } }
            return actual
        }

        override suspend fun replace(old: Record, new: Record) {
            if (!privacy) check(AiServices.store.consentSettled())
            Prefs.edit { prefs ->
                check(get(prefs) == old)
                if (!privacy) check(PrivacyConsent.isAgreed(prefs) && policyOpen(prefs))
                if (new.phase == Phase.CHOOSING && !privacy) {
                    rotate(prefs, new.address, new.id)
                }
                if (new.phase == Phase.WITHDRAWN) {
                    if (privacy) PrivacyConsent.clear(prefs) else updateGrants(prefs) { store ->
                        if (new.address == null) ConsentStore.revoke(store) else ConsentStore.revoke(store, new.address!!)
                    }
                }
                if (!privacy && new.phase == Phase.WITHDRAWN) {
                    if (new.address == null) prefs.remove(generations) else rotate(prefs, new.address, new.id)
                }
                prefs[witness] = new.id
                prefs.remove(renewed)
                prefs[key] = Json.encodeToString(Record.serializer(), new)
            }
            if (privacy && new.phase == Phase.WITHDRAWN) PrivacyConsent.stopDownloads()
        }
    }

    private fun updateGrants(prefs: MutablePreferences, update: (MemoryAiStore) -> Unit) {
        val store = MemoryAiStore()
        ConsentStore.keys.forEach { store.putString(it, prefs[stringPreferencesKey(it)]) }
        update(store)
        ConsentStore.keys.forEach {
            val key = stringPreferencesKey(it)
            val value = store.getString(it)
            if (value == null) prefs.remove(key) else prefs[key] = value
        }
    }

    // 最多两个有效地址的随机代号。补写凭证不带域名、内容或凭据。
    private val generations = stringPreferencesKey("consent.generations")
    private fun versions(prefs: Preferences) = prefs[generations].orEmpty().lines()
        .filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') }

    private fun rotate(prefs: MutablePreferences, target: String?, id: String) {
        val old = versions(prefs)
        val keys = MemoryAiStore()
        ConsentStore.keys.forEach { keys.putString(it, prefs[stringPreferencesKey(it)]) }
        val records = ConsentStore.rows(keys, AiServices.settings)
        prefs[generations] = records.joinToString("\n") { row ->
            val value = if (target == null || target == row.endpoint) id else old[row.endpoint].orEmpty()
            row.endpoint + "\t" + value
        }
    }

    private fun version(endpoint: String, prefs: Preferences): String {
        val generation = versions(prefs)[endpoint].orEmpty()
        return java.util.UUID.nameUUIDFromBytes((generation + "/" + endpoint).toByteArray()).toString()
    }

    private fun allowsText(prefs: Preferences, endpoint: String): Boolean {
        val record = aiDisk.verified(prefs) ?: return false
        return PrivacyConsent.isAgreed(prefs) && policyOpen(prefs) && !ai.state.value.blocks(endpoint) &&
            (!record.paused || record.address != null && record.address != endpoint)
    }

    fun historyStamp(endpoints: List<String>): String {
        val prefs = Prefs.snapshot
        return listOf(policyDisk.verified(prefs)?.id, PrivacyConsent.agreedAt(prefs), EndpointChange.version(prefs),
            endpoints.joinToString(",") { version(it, prefs) }).joinToString("/")
    }

    fun permitsHistory(stamp: String): Boolean {
        val prefs = Prefs.snapshot
        if (!PrivacyConsent.isAgreed(prefs) || !policyOpen(prefs)) return false
        val parts = stamp.split('/')
        if (parts.size != 4 || parts[0] != policyDisk.verified(prefs)?.id ||
            parts[1] != PrivacyConsent.agreedAt(prefs)?.toString() || parts[2] != EndpointChange.version(prefs) ||
            !EndpointChange.ready(EndpointChange.ticket(), prefs)) return false
        val rows = ConsentStore.rows(AiServices.store, AiServices.settings)
        return parts[3].split(',').all { token ->
            rows.any { version(it.endpoint, prefs) == token && allowsText(prefs, it.endpoint) }
        }
    }

    /** 从用户动作开始计，不在确认、重试、转交或写回时续期。 */
    class Ticket {
        private val config = EndpointChange.ticket()
        private val target = EndpointChange.version(Prefs.snapshot)
        private val initialPolicy = policy.state.value
        private val initialAi = ai.state.value
        private val agreement = PrivacyConsent.agreedAt()
        private val policyStamp = policy.stamp()
        private val aiStamp = ai.stamp()
        private val initial = ConsentStore.rows(AiServices.store, AiServices.settings).associateBy { it.endpoint }

        fun current(endpoint: String, prefs: Preferences = Prefs.snapshot): Boolean {
            return EndpointChange.ready(config, prefs) && target == EndpointChange.version(prefs) && !initialPolicy.blocks(null) && !initialAi.blocks(endpoint) &&
                agreement != null && agreement == PrivacyConsent.agreedAt(prefs) &&
                allowsText(prefs, endpoint) && policy.valid(policyStamp) && ai.valid(aiStamp, endpoint)
        }

        fun approved(endpoint: String): Boolean {
            if (!current(endpoint)) return false
            val row = ConsentStore.rows(AiServices.store, AiServices.settings).find { it.endpoint == endpoint } ?: return false
            val known = initial[endpoint]
            return known == null || row.date == known.date
        }

        suspend fun grant(endpoint: String, valid: () -> Boolean): Boolean {
            if (!AiServices.store.consentSettled() || !current(endpoint) || !valid()) return false
            val paired = ConsentStore.paired(AiServices.settings, endpoint)
            return try {
                Prefs.edit { prefs ->
                    check(current(endpoint, prefs) && valid())
                    aiDisk.renew(prefs)
                    updateGrants(prefs) { ConsentStore.grant(it, endpoint, paired) }
                    rotate(prefs, endpoint, cn.enclavekb.enclave.ai.newId())
                }
                withTimeout(5_000) {
                    Prefs.data.first { !current(endpoint, it) || approved(endpoint) }
                }
                valid() && approved(endpoint)
            } catch (_: java.io.IOException) {
                false
            } catch (_: IllegalStateException) {
                false
            }
        }
    }
}

package cn.enclavekb.enclave.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 接口配置（iOS SavedAPI）：名字、服务商模板、地址、模型、温度、最多字数。润色、问答两页共用一个列表，各自用其中一条。
 * 列表存在设置里（JSON，和 iOS 的 savedAPIs 同样的字段，备份里原样带上）；Key 只存在本机的 [SecretStore]（每条一个账户名）。
 */
@Serializable
data class SavedApi(
    val id: String = newId(),
    val name: String,
    val baseURL: String,
    val model: String,
    val savedAt: Double = nowSeconds(),
    val template: String? = null,
    val temperature: Double? = null,
    val maxTokens: Int? = null,
) {
    val keyAccount: String get() = KeyAccounts.saved(id)

    fun apiKey(secrets: SecretStore): String? = secrets.get(keyAccount)

    /** 列表上只显示 Key 的尾号 4 位。 */
    fun keySuffix(secrets: SecretStore): String? = apiKey(secrets)?.takeIf { it.isNotEmpty() }?.takeLast(4)

    fun config(fallback: AiSettings? = null) = AiConfig(
        baseURL, model,
        temperature ?: fallback?.temperature ?: 0.3,
        maxTokens ?: fallback?.maxTokens ?: 1024,
    )

    fun matches(baseURL: String, model: String, apiKey: String?, secrets: SecretStore): Boolean =
        SavedApis.normalized(this.baseURL) == SavedApis.normalized(baseURL) &&
            AiConfig.liveModel(this.baseURL, this.model) == AiConfig.liveModel(baseURL, model) &&
            apiKey(secrets).orEmpty() == apiKey.orEmpty()

    companion object {
        /** 默认名字：「api.deepseek.com · deepseek-flash」。 */
        fun defaultName(baseURL: String, model: String): String {
            val host = AiConfig.host(baseURL) ?: baseURL
            val m = model.trim()
            return if (m.isEmpty()) host else "$host · $m"
        }
    }
}

/** 接口配置列表的读写。raw：存着的 JSON（读）；write：写回（App 里写进设置存储）。 */
class SavedApis(private val read: () -> String?, private val write: (String) -> Unit, private val secrets: SecretStore) {
    val all: List<SavedApi>
        get() = read()?.let { runCatching { AiJson.decodeFromString(listSerializer, it) }.getOrNull() }.orEmpty()

    private fun save(list: List<SavedApi>) = write(AiJson.encodeToString(listSerializer, list))

    /** 现在用的地址和模型存过的话，显示存的名字。不比 Key。 */
    fun name(baseURL: String, model: String): String? {
        val url = normalized(baseURL)
        val m = model.trim()
        if (url.isEmpty() || m.isEmpty()) return null
        return all.firstOrNull { normalized(it.baseURL) == url && it.model == m }?.name?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun add(item: SavedApi, apiKey: String?): SavedApi {
        val fixed = item.copy(baseURL = normalized(item.baseURL), model = item.model.trim())
        secrets.set(fixed.keyAccount, apiKey)
        save(all + fixed)
        return fixed
    }

    fun update(item: SavedApi, apiKey: String?) {
        val list = all.toMutableList()
        val index = list.indexOfFirst { it.id == item.id }
        if (index < 0) return
        val fixed = item.copy(baseURL = normalized(item.baseURL), model = item.model.trim())
        list[index] = fixed
        secrets.set(fixed.keyAccount, apiKey)
        save(list)
    }

    fun delete(id: String) {
        val list = all
        val item = list.firstOrNull { it.id == id } ?: return
        secrets.set(item.keyAccount, null)
        save(list.filter { it.id != id })
    }

    fun move(from: Int, to: Int) {
        val list = all.toMutableList()
        if (from !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(from))
        save(list)
    }

    /** 不和已有名字重复：「DeepSeek」已经有了就叫「DeepSeek 2」。 */
    fun uniqueName(base: String): String {
        val names = all.map { it.name }.toSet()
        if (base !in names) return base
        var n = 2
        while ("$base $n" in names) n++
        return "$base $n"
    }

    companion object {
        val listSerializer = ListSerializer(SavedApi.serializer())

        fun normalized(url: String): String = url.trim().trimEnd('/')

        /**
         * 新存的配置要不要直接用上（iOS SavedAPIStore.usesNewConfig）：这一页还没有接口时用上；列表原来是空的也用上（bug #54 后续）。
         * 列表空着、设置里却还有接口，多半是删掉唯一一条配置时没清掉留下的：这时新存的这一条是唯一能选的，直接用上。
         */
        fun usesNewConfig(listWasEmpty: Boolean, pageConfigured: Boolean): Boolean = listWasEmpty || !pageConfigured
    }
}

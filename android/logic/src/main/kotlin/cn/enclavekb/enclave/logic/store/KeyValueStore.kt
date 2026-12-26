package cn.enclavekb.enclave.logic.store

/**
 * 设置和学习数据的存储接口（iOS 上是 App Group 的 UserDefaults，SharedStorage.defaults）。
 * :logic 不依赖安卓：键盘里用 SharedPreferences 的实现，07-6 做设置页时可以换成 DataStore；键名和 iOS 一样。
 * 只存字符串和布尔，列表、字典由用的地方编码成一行一条的文本（见 [Lines]）。
 */
interface KeyValueStore {
    fun getBoolean(key: String): Boolean?
    fun putBoolean(key: String, value: Boolean)
    fun getString(key: String): String?
    /** value 为 null 时删掉这一项。 */
    fun putString(key: String, value: String?)
}

/** 放在内存里的实现：单元测试用，或者还没接上存储时。 */
class MemoryStore : KeyValueStore {
    private val values = HashMap<String, Any>()

    @Synchronized override fun getBoolean(key: String) = values[key] as? Boolean
    @Synchronized override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    @Synchronized override fun getString(key: String) = values[key] as? String
    @Synchronized override fun putString(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

/** 列表和字典编码成文本：一行一条，字典是「键<Tab>值」。条目里的换行、制表符换成空格。 */
object Lines {
    private fun clean(text: String) = text.replace('\n', ' ').replace('\t', ' ')

    fun encodeList(list: List<String>): String = list.joinToString("\n") { clean(it) }

    fun decodeList(text: String?): List<String> = text?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    fun encodeMap(map: Map<String, String>): String = map.entries.joinToString("\n") { "${clean(it.key)}\t${clean(it.value)}" }

    fun decodeMap(text: String?): Map<String, String> {
        if (text.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (line in text.split('\n')) {
            val tab = line.indexOf('\t')
            if (tab > 0) result[line.substring(0, tab)] = line.substring(tab + 1)
        }
        return result
    }
}

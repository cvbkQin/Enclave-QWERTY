package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.logic.engine.WholeWord
import java.io.File

/** 只读会话与中文主会话、纠错试打隔离。仅在 Rime 引擎线程访问。 */
internal class WholeWordLookup(private val create: (String) -> RimeSession?) {
    private var current: RimeSession? = null
    private var schema = ""

    fun words(q: WholeWord.Query): List<String> {
        val desired = if (q.nine) "enclave_en_t9" else "enclave_en"
        if (schema != desired || current?.isAlive != true) {
            close()
            current = create(desired)?.apply {
                setOption("ascii_mode", false)
                setOption("incognito", true)
            }
            schema = desired
        }
        val session = current ?: return emptyList()
        session.clear()
        return try {
            if (!q.lookup.all { session.processKey(it.code) } || session.input() != q.lookup) emptyList()
            else session.candidates(0, 32).filter(q::matches)
        } finally {
            session.clear()
        }
    }

    fun close() {
        current?.takeIf { it.isAlive }?.destroy()
        current = null
    }

    companion object {
        fun available(build: File, id: String) =
            listOf("$id.schema.yaml", "$id.prism.bin", "enclave_en.table.bin").all {
                val file = File(build, it)
                file.isFile && file.length() > 0
            }
    }
}

package cn.enclavekb.enclave.voice

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 下载或导入 SenseVoice 模型：边写边算 sha256，对上了才改名成正式文件；没对上删掉重来。
 * 下载支持断点续传（.part 文件 + Range），换网或退出后再点下载接着下。
 * 所有方法都会阻塞，要在后台线程调用。
 */
class ModelInstaller(private val filesDir: File) {
    /** done、total 是字节数，total 是所有文件加起来。 */
    fun interface Progress {
        fun onProgress(file: String, done: Long, total: Long)
    }

    @Volatile var cancelled = false

    fun download(progress: Progress) {
        cancelled = false
        val dir = SenseVoiceModel.dir(filesDir).apply { mkdirs() }
        var before = 0L
        for (spec in SenseVoiceModel.files) {
            val target = File(dir, spec.name)
            if (target.isFile && target.length() == spec.size) {
                before += spec.size
                continue
            }
            var lastError: Exception? = null
            for (base in SenseVoiceModel.baseUrls) {
                try {
                    downloadOne(URL(base + spec.name), spec, target) { done ->
                        progress.onProgress(spec.name, before + done, SenseVoiceModel.totalSize)
                    }
                    lastError = null
                    break
                } catch (e: CancelledException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            lastError?.let { throw IOException("下载 ${spec.name} 失败：${it.message}", it) }
            before += spec.size
        }
    }

    private fun downloadOne(url: URL, spec: SenseVoiceModel.ModelFile, target: File, onBytes: (Long) -> Unit) {
        val part = File(target.path + ".part")
        var offset = if (part.isFile) part.length() else 0L
        if (spec.size in 1..<offset) { part.delete(); offset = 0 }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
        }
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                offset = 0 // 服务器不支持续传，从头来
            } else if (code != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("HTTP $code")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            if (offset > 0) part.inputStream().use { feed(digest, it) }
            java.io.FileOutputStream(part, offset > 0).use { out ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(256 * 1024)
                    var done = offset
                    while (true) {
                        if (cancelled) throw CancelledException()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        onBytes(done)
                    }
                }
            }
            finish(part, target, spec, digest)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 从手机里导入：用户在文件选择器里选模型包里的 model.int8.onnx 和 tokens.txt（文件名不论，按 sha256 认）。
     * 返回认出来的文件名；不认识的文件忽略。
     */
    fun import(name: String, open: () -> InputStream): String? {
        val dir = SenseVoiceModel.dir(filesDir).apply { mkdirs() }
        val tmp = File(dir, "import-${System.nanoTime()}.part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            open().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                }
            }
            val hex = digest.digest().toHex()
            val spec = SenseVoiceModel.files.firstOrNull { it.sha256 == hex } ?: return null
            val target = File(dir, spec.name)
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("改名失败：$name")
            return spec.name
        } finally {
            tmp.delete()
        }
    }

    fun delete() {
        SenseVoiceModel.dir(filesDir).deleteRecursively()
    }

    private fun finish(part: File, target: File, spec: SenseVoiceModel.ModelFile, digest: MessageDigest) {
        val hex = digest.digest().toHex()
        if (hex != spec.sha256) {
            part.delete()
            throw IOException("${spec.name} 校验不对（sha256 $hex）")
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("改名失败：${spec.name}")
    }

    private fun feed(digest: MessageDigest, input: InputStream) {
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }

    class CancelledException : IOException("已取消")
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

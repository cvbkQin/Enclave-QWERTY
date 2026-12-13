package cn.enclavekb.enclave.voice

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 下载或导入一个本地识别模型（[VoiceModel]）：边写边算 sha256，对上了才改名成正式文件；没对上删掉重来。
 * 下载支持断点续传（.part 文件 + Range），换网或退出后再点下载接着下。
 * 所有方法都会阻塞，要在后台线程调用。
 */
class ModelInstaller(private val filesDir: File, val model: VoiceModel) {
    /** done、total 是字节数，total 是所有文件加起来。 */
    fun interface Progress {
        fun onProgress(file: String, done: Long, total: Long)
    }

    @Volatile var cancelled = false

    fun download(progress: Progress) {
        cancelled = false
        val dir = model.dir(filesDir).apply { mkdirs() }
        checkSpace(dir)
        var before = 0L
        for (spec in model.files) {
            val target = File(dir, spec.name)
            if (target.isFile && target.length() == spec.size) {
                before += spec.size
                continue
            }
            // 每个地址试一遍算一轮；网络抖动时隔几秒再来一轮，已下的部分留着接着下（07-7）。
            var lastError: Exception? = null
            rounds@ for (round in 0 until RETRY_DELAYS_MS.size + 1) {
                if (round > 0) sleepUnlessCancelled(RETRY_DELAYS_MS[round - 1])
                for (base in model.baseUrls) {
                    try {
                        downloadOne(URL(base + spec.name), spec, target) { done ->
                            progress.onProgress(spec.name, before + done, model.totalSize)
                        }
                        lastError = null
                        break@rounds
                    } catch (e: CancelledException) {
                        throw e
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
            }
            lastError?.let { throw IOException("下载 ${spec.name} 失败：${it.message}", it) }
            before += spec.size
        }
    }

    /** 还要下载的字节数（已下好的文件和 .part 里已下的部分不算）。 */
    fun remainingBytes(): Long {
        val dir = model.dir(filesDir)
        return model.files.sumOf { spec ->
            val target = File(dir, spec.name)
            if (target.isFile && target.length() == spec.size) 0L
            else spec.size - File(dir, spec.name + ".part").let { if (it.isFile) it.length().coerceAtMost(spec.size) else 0L }
        }
    }

    /** 手机空间不够就先说清楚，免得下到一半失败（多留 50 MB 余量）。 */
    private fun checkSpace(dir: File) {
        val need = remainingBytes() + 50_000_000L
        val free = dir.usableSpace
        if (free in 1 until need) {
            throw NoSpaceException("手机存储空间不够：还要 ${need / 1_000_000} MB，现在只剩 ${free / 1_000_000} MB")
        }
    }

    private fun sleepUnlessCancelled(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (cancelled) throw CancelledException()
            Thread.sleep(200)
        }
    }

    private fun downloadOne(url: URL, spec: VoiceModel.ModelFile, target: File, onBytes: (Long) -> Unit) {
        val part = File(target.path + ".part")
        var offset = if (part.isFile) part.length() else 0L
        if (spec.size in 1..<offset) { part.delete(); offset = 0 }
        if (offset == spec.size) {
            // 上次已经下完、只差校验和改名（比如校验时 App 被关了）：不用再请求，请求 Range 会得到 416。
            val digest = MessageDigest.getInstance("SHA-256")
            part.inputStream().use { feed(digest, it) }
            onBytes(offset)
            finish(part, target, spec, digest)
            return
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            // 要原样的字节：Hugging Face 上不走 LFS 的小文件（X-ASR 的 tokens.txt）默认 gzip 传，gzip 下续传的 Range 对不上原文件。
            setRequestProperty("Accept-Encoding", "identity")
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
        val dir = model.dir(filesDir).apply { mkdirs() }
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
            val spec = model.files.firstOrNull { it.sha256 == hex } ?: return null
            val target = File(dir, spec.name)
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("改名失败：$name")
            return spec.name
        } finally {
            tmp.delete()
        }
    }

    fun delete() {
        model.dir(filesDir).deleteRecursively()
    }

    private fun finish(part: File, target: File, spec: VoiceModel.ModelFile, digest: MessageDigest) {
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

    class NoSpaceException(message: String) : IOException(message)

    private companion object {
        /** 第一轮失败后隔 3 秒、再隔 10 秒各重来一轮。 */
        val RETRY_DELAYS_MS = longArrayOf(3_000, 10_000)
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

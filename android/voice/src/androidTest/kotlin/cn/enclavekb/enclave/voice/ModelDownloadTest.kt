package cn.enclavekb.enclave.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 下载地址能不能用：每个地址对每个文件发 HEAD，看状态码和大小（不真下 200 多 MB）。
 * 真的下载走一遍 tokens.txt（小文件），验证续传、校验、改名这条路。
 */
@RunWith(AndroidJUnit4::class)
class ModelDownloadTest {
    @Test
    fun sourcesRespond() {
        for (m in VoiceModel.entries) {
            // 每个模型：有一个地址每个文件都对（状态 200、大小对上）就算能下。
            val ok = m.baseUrls.any { base ->
                m.files.all { spec ->
                    val conn = (URL(base + spec.name).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        // 和 ModelInstaller 一样要原样的字节：X-ASR 的 tokens.txt 不是 LFS 文件，默认 gzip 传，Content-Length 就没了。
                        setRequestProperty("Accept-Encoding", "identity")
                        connectTimeout = 15_000
                        readTimeout = 15_000
                    }
                    val (code, len) = try { conn.responseCode to conn.contentLengthLong } catch (e: Exception) { -1 to -1L } finally { conn.disconnect() }
                    SenseVoiceRecognizerTest.report("source ${base}${spec.name}", "HTTP $code len=$len")
                    code == 200 && len == spec.size
                }
            }
            assertTrue("${m.id} 没有一个下载地址能用", ok)
        }
    }

    @Test
    fun downloadsTokensWithChecksum() {
        for (m in VoiceModel.entries) {
            val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "dl-test")
            dir.deleteRecursively()
            val spec = m.files.first { it.name == "tokens.txt" }
            val target = m.file(dir, spec.name)
            // 只下 tokens.txt：先把别的文件伪装成已下好（大小对上即跳过），省掉一两百 MB。
            for (other in m.files.filter { it.name != "tokens.txt" }) {
                m.file(dir, other.name).apply {
                    parentFile!!.mkdirs()
                    java.io.RandomAccessFile(this, "rw").use { it.setLength(other.size) }
                }
            }
            ModelInstaller(dir, m).download { _, _, _ -> }
            assertTrue("${m.id} tokens.txt", target.isFile && target.length() == spec.size)
            dir.deleteRecursively()
        }
    }
}

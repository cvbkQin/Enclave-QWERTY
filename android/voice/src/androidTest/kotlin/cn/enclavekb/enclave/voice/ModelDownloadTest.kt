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
        var anyOk = false
        for (base in SenseVoiceModel.baseUrls) {
            for (spec in SenseVoiceModel.files) {
                val conn = (URL(base + spec.name).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 15_000
                    readTimeout = 15_000
                }
                val (code, len) = try { conn.responseCode to conn.contentLengthLong } catch (e: Exception) { -1 to -1L } finally { conn.disconnect() }
                SenseVoiceRecognizerTest.report("source ${base}${spec.name}", "HTTP $code len=$len")
                if (code == 200 && len == spec.size) anyOk = true
            }
        }
        assertTrue("没有一个下载地址能用", anyOk)
    }

    @Test
    fun downloadsTokensWithChecksum() {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "dl-test")
        dir.deleteRecursively()
        val spec = SenseVoiceModel.files.first { it.name == "tokens.txt" }
        val target = File(SenseVoiceModel.dir(dir), spec.name)
        // 只下 tokens.txt：先把模型文件伪装成已下好（大小对上即跳过），省掉 200 多 MB。
        val model = SenseVoiceModel.files.first { it.name != "tokens.txt" }
        File(SenseVoiceModel.dir(dir), model.name).apply {
            parentFile!!.mkdirs()
            java.io.RandomAccessFile(this, "rw").use { it.setLength(model.size) }
        }
        ModelInstaller(dir).download { _, _, _ -> }
        assertTrue(target.isFile && target.length() == spec.size)
        dir.deleteRecursively()
    }
}

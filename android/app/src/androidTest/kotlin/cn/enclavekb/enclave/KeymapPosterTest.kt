package cn.enclavekb.enclave

import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ui.KeymapPoster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin as SchemeRules

/**
 * 分享双拼键位图（07-6，对照清单第 14 条）：两个方案、浅色深色各画一张，查宽 1200 像素、高在正常范围、文件名照方案起；
 * 再经 FileProvider 拿 content:// 地址读回同一张图（清单文件里的 provider 和 share_paths 配对了，分享面板才读得到）。
 * 图存到 /data/local/tmp/enclave-shots/keymap-*.png，CI 和键盘截图一起拉下来，给 02 对照 iOS。
 */
@RunWith(AndroidJUnit4::class)
class KeymapPosterTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }.also { pfd.close() }
    }

    /** App 写不了 /data/local/tmp：交给 shell 的 dd 从标准输入收。 */
    private fun saveShot(name: String, bytes: ByteArray) {
        val (stdout, stdin) = instrumentation.uiAutomation.executeShellCommandRw("dd of=$DIR/$name.png")
        ParcelFileDescriptor.AutoCloseOutputStream(stdin).use { it.write(bytes) }
        ParcelFileDescriptor.AutoCloseInputStream(stdout).use { it.readBytes() }
    }

    private fun chinese(): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.SIMPLIFIED_CHINESE)
        return context.createConfigurationContext(config)
    }

    @Test
    fun rendersAndShares() {
        shell("mkdir -p $DIR")
        val zh = chinese()
        for (id in listOf("flypy", "ziranma")) {
            val rules = SchemeRules.fromId(id)
            assertNotNull(id, rules)
            val title = zh.getString(if (id == "flypy") R.string.dp_flypy_title else R.string.dp_ziranma)
            for (dark in listOf(false, true)) {
                val file = KeymapPoster.write(zh, rules!!, title, dark)
                assertEquals("文件名", "${title}键位图.png", file.name)
                val bitmap = BitmapFactory.decodeFile(file.path)
                assertNotNull("读回 PNG", bitmap)
                assertEquals("宽", 1200, bitmap.width)
                assertTrue("高 ${bitmap.height}", bitmap.height in 1200..3000)
                // 页面底色：浅色 #FAFAFC，深色 #121212（左上角是页边距，没画别的）。
                assertEquals("底色", if (dark) 0xFF121212.toInt() else 0xFFFAFAFC.toInt(), bitmap.getPixel(4, 4))
                bitmap.recycle()

                val uri = FileProvider.getUriForFile(context, context.packageName + ".share", file)
                assertEquals("content", uri.scheme)
                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                assertEquals("经 FileProvider 读回", file.length(), bytes.size.toLong())
                saveShot("keymap-$id-${if (dark) "dark" else "light"}", bytes)
            }
        }
    }

    private companion object {
        const val DIR = "/data/local/tmp/enclave-shots"
    }
}

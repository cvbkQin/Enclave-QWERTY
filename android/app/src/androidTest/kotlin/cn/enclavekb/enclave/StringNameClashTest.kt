package cn.enclavekb.enclave

import android.content.Context
import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * App 的中文写在 res/values（默认），没有 values-zh-*。键名要是和依赖库的字符串重名（比如 Compose 的 state_off），
 * 库自带的 values-zh-rCN 等就会在中文手机上盖掉 App 的中文：「模糊拼音 › 未开启」变成了「已关闭」（02 复查 r9，07-6）。
 * 这里把 App 自己的每条字符串（R.string 只含本模块的）在各种中文地区下取一遍，和默认的比，不一样就是撞名了。
 */
@RunWith(AndroidJUnit4::class)
class StringNameClashTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun localized(locale: Locale): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config)
    }

    @Test
    fun chineseLocalesUseAppStrings() {
        // 没有哪个库会带的语言：取到的就是 App 的默认（中文）。
        val base = localized(Locale.forLanguageTag("xx"))
        val locales = listOf("zh-CN", "zh-TW", "zh-HK", "zh").map { Locale.forLanguageTag(it) }.map { it to localized(it) }
        val clashes = mutableListOf<String>()
        for (field in R.string::class.java.fields) {
            val id = field.getInt(null)
            val expected = base.getString(id)
            for ((locale, ctx) in locales) {
                val got = ctx.getString(id)
                if (got != expected) clashes += "${field.name}（${locale.toLanguageTag()}）：「$got」，应为「$expected」"
            }
        }
        assertTrue("和依赖库撞名的字符串（改个键名）：\n" + clashes.joinToString("\n"), clashes.isEmpty())
    }
}

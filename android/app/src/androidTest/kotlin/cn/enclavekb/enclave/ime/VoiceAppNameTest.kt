package cn.enclavekb.enclave.ime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ime.keyboard.systemAppName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * iOS bug #36、#58 的同类（07 转 07-8）：键盘语音提示里「到 … App › 语音输入」的 App 名用桌面上的名字（跟手机语言），
 * 不写死成 App 语言的「飞地输入法」/「Enclave」。AI 里的说法（:ai 的 Loc.systemAppName）也接到同一个名字上。
 */
@RunWith(AndroidJUnit4::class)
class VoiceAppNameTest {
    @Test
    fun voiceHintsUseLauncherName() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launcher = context.packageManager.getApplicationLabel(context.applicationInfo).toString()
        val name = systemAppName(context)
        assertEquals("和桌面上的 App 名一样", launcher, name)
        for (id in listOf(R.string.ime_voice_no_permission_detail, R.string.ime_voice_no_model_detail, R.string.ime_voice_model_failed_detail)) {
            val text = context.getString(id, name)
            assertTrue("提示里要有桌面上的名字、不留占位符：$text", name in text && "%" !in text)
        }
        cn.enclavekb.enclave.aiapp.AiServices.init(context)
        assertEquals("AI 提示里的 App 名也是桌面上的名字", launcher, cn.enclavekb.enclave.ai.Loc.systemAppName())
    }
}

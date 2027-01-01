package cn.enclavekb.enclave.ime.keyboard

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import cn.enclavekb.enclave.R

/**
 * 键盘里指回 App 的句子（词库没部署、还没有键盘常用语）用的 App 名（iOS bug #36 的同类，照 07-10 e0fc50b 的做法）：
 * 桌面上的 App 名跟手机语言，不跟 App 里选的语言（键盘的文字跟 App 语言）。App 选英文、手机是中文时，
 * 桌面上叫「飞地输入法」，句子里也写「飞地输入法」；手机是法文时桌面用默认的中文名。
 * 取系统登记的名字（applicationInfo.loadLabel，和桌面用的同一个）；取不到时用不换语言的 applicationContext 读 app_name。
 */
fun systemAppName(context: Context): String = runCatching {
    context.applicationInfo.loadLabel(context.packageManager).toString()
}.getOrNull()?.takeIf { it.isNotBlank() } ?: context.applicationContext.getString(R.string.app_name)

/**
 * 放进句子的写法：中文句子照 iOS 紧挨着写（「在飞地输入法 App 的…」），名字是拉丁字母时前面空一格（「在 Enclave App 的…」）。
 * 英文、日文句子里本来就留了空格，原样放。
 */
fun appNameInSentence(name: String, chineseText: Boolean): String =
    if (chineseText && name.firstOrNull()?.let { it.code < 0x80 } == true) " $name" else name

/** 键盘里用：换了手机语言（配置变了）时重读。 */
@Composable
fun systemAppNameInSentence(): String {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(configuration) {
        appNameInSentence(systemAppName(context), context.resources.configuration.locales[0].language == "zh")
    }
}

package cn.enclavekb.enclave.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import cn.enclavekb.enclave.settings.Appearance
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.util.Locale

/** 颜色照 iOS（App/AppComponents.swift、DashboardKit.swift）：主色 #5B4BE8，深色 #8B80F9；分组页底色是浅灰、卡片白。 */
object EnclaveColors {
    val purple = Color(0xFF5B4BE8)
    val purpleDark = Color(0xFF8B80F9)
    val orange = Color(0xFFD97706)
    val green = Color(0xFF34C759)
    val red = Color(0xFFFF3B30)
}

@Composable
fun EnclaveTheme(content: @Composable () -> Unit) {
    val settings by Prefs.settings.collectAsState()
    val dark = when (settings.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val colors = if (dark) {
        darkColorScheme(
            primary = EnclaveColors.purpleDark,
            onPrimary = Color.White,
            primaryContainer = Color(0xFF2E2766),
            onPrimaryContainer = Color(0xFFE3DFFF),
            secondaryContainer = Color(0xFF2E2766),
            background = Color(0xFF000000),
            surface = Color(0xFF000000),
            surfaceContainer = Color(0xFF1C1C1E),
            surfaceContainerLow = Color(0xFF1C1C1E),
            surfaceContainerHigh = Color(0xFF2C2C2E),
            surfaceContainerHighest = Color(0xFF3A3A3C),
        )
    } else {
        lightColorScheme(
            primary = EnclaveColors.purple,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFECEAFD),
            onPrimaryContainer = Color(0xFF2B2170),
            secondaryContainer = Color(0xFFECEAFD),
            background = Color(0xFFF2F2F7),
            surface = Color(0xFFF2F2F7),
            surfaceContainer = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainerHigh = Color(0xFFF7F7FA),
            surfaceContainerHighest = Color(0xFFE9E9EE),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

/**
 * 界面语言（iOS `Shared/Loc.swift`）：跟随系统 / 简体中文 / English / 日本語，在 App 里选，马上生效。
 * 跟随系统时和 iOS 一样：系统是中文用中文、日文用日文，其他用英文（安卓默认资源是中文，所以别的语言要换成英文）。
 */
enum class AppLanguage(val raw: String) {
    SYSTEM("system"), ZH("zh"), EN("en"), JA("ja");

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: SYSTEM

        val setting: AppLanguage get() = if (Prefs.isReady) of(Prefs.snapshot[PrefKeys.appLanguage]) else SYSTEM

        /** 实际用的语言。 */
        fun resolved(system: Locale): AppLanguage = when (val chosen = setting) {
            SYSTEM -> when (system.language) {
                "zh" -> ZH
                "ja" -> JA
                else -> EN
            }
            else -> chosen
        }

        /** 给 Activity / 输入法服务换上选的语言。 */
        fun wrap(base: Context): Context {
            val system = base.resources.configuration.locales[0]
            val locale = when (resolved(system)) {
                ZH -> Locale.SIMPLIFIED_CHINESE
                EN -> Locale.ENGLISH
                JA -> Locale.JAPANESE
                SYSTEM -> system
            }
            if (locale == system) return base
            // 只覆盖语言，别的跟系统走（第 63 条）。原来拿整份配置的副本去覆盖，深浅色、横竖屏也一起钉在了换皮这一刻：
            // 系统之后切深浅色、转屏，这份资源不跟。输入法的键盘窗口第一次取到的就是这份，一直缓存着，
            // 系统深色时启动、收着键盘切到浅色，再弹出来还是深色。
            val config = Configuration()
            config.setLocale(locale)
            return base.createConfigurationContext(config)
        }

        /** ExtDictCatalog.Text 用的语言代码。 */
        fun code(context: Context): String = when (context.resources.configuration.locales[0].language) {
            "en" -> "en"
            "ja" -> "ja"
            else -> "zh"
        }
    }
}

package cn.enclavekb.enclave.aiapp

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ui.ActionRow
import cn.enclavekb.enclave.ui.Group
import java.net.URI
import java.util.Locale

/** 只从已选服务商、地区和标准地址的交集取出常量。表单内容绝不进入帮助 URL。 */
internal enum class ProviderGuide(
    val template: ConfigTemplate,
    val side: ConfigTemplate.Side,
    val address: String,
    val help: String,
) {
    DEEPSEEK(ConfigTemplate.DEEPSEEK, ConfigTemplate.Side.UNIVERSAL,
        "api.deepseek.com/v1", "https://api-docs.deepseek.com/"),
    KIMI_CN(ConfigTemplate.KIMI, ConfigTemplate.Side.CHINA,
        "api.moonshot.cn/v1", "https://platform.kimi.com/docs/get-api-key"),
    KIMI_WORLD(ConfigTemplate.KIMI, ConfigTemplate.Side.GLOBAL,
        "api.moonshot.ai/v1", "https://platform.kimi.ai/docs/get-your-api-key"),
    BAILIAN_CN(ConfigTemplate.QWEN_BAILIAN, ConfigTemplate.Side.CHINA,
        "dashscope.aliyuncs.com/compatible-mode/v1", "https://help.aliyun.com/zh/model-studio/get-api-key/"),
    BAILIAN_WORLD(ConfigTemplate.QWEN_BAILIAN, ConfigTemplate.Side.GLOBAL,
        "dashscope-intl.aliyuncs.com/compatible-mode/v1", "https://www.alibabacloud.com/help/en/model-studio/get-api-key"),
    GLM_CN(ConfigTemplate.GLM, ConfigTemplate.Side.CHINA,
        "open.bigmodel.cn/api/paas/v4", "https://docs.bigmodel.cn/cn/guide/start/quick-start"),
    GLM_WORLD(ConfigTemplate.GLM, ConfigTemplate.Side.GLOBAL,
        "api.z.ai/api/paas/v4", "https://docs.z.ai/api-reference/introduction");

    val region: String get() = when (this) {
        BAILIAN_CN -> GuideCopy.beijingName
        BAILIAN_WORLD -> GuideCopy.singaporeName
        else -> when (side) {
            ConfigTemplate.Side.CHINA -> GuideCopy.china
            ConfigTemplate.Side.GLOBAL -> GuideCopy.global
            ConfigTemplate.Side.UNIVERSAL -> GuideCopy.universal
        }
    }
    val step: String get() = when (this) {
        DEEPSEEK -> GuideCopy.deepSeek
        KIMI_CN -> GuideCopy.kimiChina
        KIMI_WORLD -> GuideCopy.kimiGlobal
        BAILIAN_CN -> GuideCopy.beijing
        BAILIAN_WORLD -> GuideCopy.singapore
        GLM_CN -> GuideCopy.glmChina
        GLM_WORLD -> GuideCopy.glmGlobal
    }

    companion object {
        fun match(raw: String?, region: String?, url: String): ProviderGuide? {
            val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val host = parsed.host?.lowercase(Locale.ROOT) ?: return null
            if (!"https".equals(parsed.scheme, ignoreCase = true) || parsed.rawUserInfo != null ||
                parsed.port != -1 || parsed.rawQuery != null || parsed.rawFragment != null ||
                !parsed.rawAuthority.equals(host, ignoreCase = true)) return null
            val address = host + parsed.rawPath.removeSuffix("/")
            return entries.firstOrNull { it.template.raw == raw && it.side.name == region && it.address == address }
        }

        fun storedTemplate(selected: String?, region: String?, url: String, detected: ConfigTemplate): String {
            if (selected != detected.raw) return ConfigTemplate.CUSTOM.raw
            if (entries.any { it.template == detected } && match(selected, region, url) == null) {
                return ConfigTemplate.CUSTOM.raw
            }
            return detected.raw
        }

        fun existing(raw: String?, url: String): String? =
            entries.firstOrNull { match(raw, it.side.name, url) == it }?.side?.name
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProviderGuideEntry(guide: ProviderGuide, closed: () -> Unit = {}, open: ((String) -> Unit)? = null) {
    var showing by rememberSaveable(guide.name) { mutableStateOf(false) }
    var failed by remember(guide) { mutableStateOf(false) }
    val context = LocalContext.current
    Group { ActionRow(GuideCopy.title) { failed = false; showing = true } }
    fun dismiss() { showing = false; closed() }
    if (!showing) return
    ModalBottomSheet(onDismissRequest = ::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(guide.template.title + " · " + guide.region, style = MaterialTheme.typography.titleLarge)
            Text(guide.address.substringBefore('/'), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(guide.step, GuideCopy.official, GuideCopy.returnStep, GuideCopy.test).forEachIndexed { i, step ->
                    Text("${i + 1}. $step")
                }
                if (failed) Text(GuideCopy.failure, color = MaterialTheme.colorScheme.error)
                Button(modifier = Modifier.fillMaxWidth().semantics { contentDescription = GuideCopy.open }, onClick = {
                    failed = runCatching {
                        if (open != null) open(guide.help)
                        else context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guide.help)).addCategory(Intent.CATEGORY_BROWSABLE))
                    }.isFailure
                }) { Text(GuideCopy.help) }
                TextButton(onClick = ::dismiss, modifier = Modifier.fillMaxWidth()) { Text(GuideCopy.back) }
            }
        }
    }
}

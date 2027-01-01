package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.L
import java.net.URI
import java.util.Locale

/**
 * 常用服务商（iOS App/Provider.swift 的 ConfigTemplate）：按地址认是哪家，列出每家中国大陆、非中国大陆的地址和推荐模型。
 * rawValue 存在接口配置的 template 字段里，和 iOS 一样，不能改名。
 * 不列 OpenAI、Gemini、Claude 等海外服务商（用户 11-26 定，T102）；海外服务商照样可以手填地址，算自定义。
 */
enum class ConfigTemplate(val raw: String) {
    DEEPSEEK("deepseek"), KIMI("kimi"), QWEN_BAILIAN("qwenBailian"), QWEN_AI("qwenAI"), GLM("glm"), HUNYUAN("hunyuan"),
    DOUBAO("doubao"), WENXIN("wenxin"), MINIMAX("minimax"), STEPFUN("stepfun"), SILICONFLOW("siliconflow"),
    OLLAMA("ollama"), LMSTUDIO("lmstudio"), CUSTOM("custom");

    enum class Side { GLOBAL, CHINA, UNIVERSAL }

    data class Endpoint(val side: Side, val url: String) {
        val host: String get() = runCatching { URI(url).let { u -> if (u.port > 0) "${u.host}:${u.port}" else u.host } }.getOrNull() ?: url
        val sideTitle: String
            get() = when (side) {
                Side.GLOBAL -> L("非中国大陆", "Outside Mainland China", "中国本土以外")
                Side.CHINA -> L("中国大陆", "Mainland China", "中国本土")
                Side.UNIVERSAL -> L("通用", "All regions", "共通")
            }
    }

    val title: String
        get() = when (this) {
            DEEPSEEK -> "DeepSeek"
            KIMI -> "Kimi"
            QWEN_BAILIAN -> L("千问（阿里云百炼）", "Qwen (Alibaba Cloud Model Studio)", "Qwen（Alibaba Cloud Model Studio）")
            QWEN_AI -> L("千问 AI 平台", "Qwen AI Platform", "Qwen AI プラットフォーム")
            GLM -> L("智谱 GLM", "Zhipu GLM", "Zhipu GLM")
            HUNYUAN -> L("腾讯混元", "Tencent Hunyuan", "Tencent Hunyuan")
            DOUBAO -> L("豆包（火山方舟）", "Doubao (Volcano Ark)", "Doubao（Volcano Ark）")
            WENXIN -> L("文心（百度千帆）", "ERNIE (Baidu Qianfan)", "ERNIE（Baidu Qianfan）")
            MINIMAX -> "MiniMax"
            STEPFUN -> L("阶跃星辰", "StepFun", "StepFun")
            SILICONFLOW -> L("硅基流动", "SiliconFlow", "SiliconFlow")
            OLLAMA -> "Ollama"
            LMSTUDIO -> "LM Studio"
            CUSTOM -> L("自定义", "Custom", "カスタム")
        }

    val endpoints: List<Endpoint>
        get() = when (this) {
            DEEPSEEK -> listOf(Endpoint(Side.UNIVERSAL, "https://api.deepseek.com/v1"))
            KIMI -> listOf(Endpoint(Side.GLOBAL, KIMI_GLOBAL), Endpoint(Side.CHINA, KIMI_CHINA))
            QWEN_BAILIAN -> listOf(Endpoint(Side.GLOBAL, QWEN_GLOBAL), Endpoint(Side.CHINA, QWEN_CHINA))
            QWEN_AI -> listOf(Endpoint(Side.CHINA, "https://maas.qianwenaiapi.com/compatible-mode/v1"))
            GLM -> listOf(Endpoint(Side.GLOBAL, "https://api.z.ai/api/paas/v4"), Endpoint(Side.CHINA, "https://open.bigmodel.cn/api/paas/v4"))
            HUNYUAN -> listOf(Endpoint(Side.CHINA, "https://tokenhub.tencentmaas.com/v1"))
            DOUBAO -> listOf(Endpoint(Side.GLOBAL, "https://ark.ap-southeast.bytepluses.com/api/v3"), Endpoint(Side.CHINA, "https://ark.cn-beijing.volces.com/api/v3"))
            WENXIN -> listOf(Endpoint(Side.CHINA, "https://qianfan.baidubce.com/v2"))
            MINIMAX -> listOf(Endpoint(Side.GLOBAL, "https://api.minimax.io/v1"), Endpoint(Side.CHINA, "https://api.minimax.cn/v1"))
            STEPFUN -> listOf(Endpoint(Side.GLOBAL, "https://api.stepfun.ai/v1"), Endpoint(Side.CHINA, "https://api.stepfun.com/v1"))
            SILICONFLOW -> listOf(Endpoint(Side.GLOBAL, "https://api.siliconflow.com/v1"), Endpoint(Side.CHINA, "https://api.siliconflow.cn/v1"))
            OLLAMA -> listOf(Endpoint(Side.UNIVERSAL, "http://$SAMPLE_IP:11434/v1"))
            LMSTUDIO -> listOf(Endpoint(Side.UNIVERSAL, "http://$SAMPLE_IP:1234/v1"))
            CUSTOM -> emptyList()
        }

    /** 推荐模型（润色用快的；问答见 [answerModel]）。 */
    val model: String
        get() = when (this) {
            DEEPSEEK -> "deepseek-flash"
            KIMI -> "kimi-k3.1-pro-highspeed"
            QWEN_BAILIAN, QWEN_AI -> "qwen-flash"
            GLM -> "glm-5-flash"
            HUNYUAN -> "hy3"
            OLLAMA -> "qwen2.5:7b"
            else -> ""
        }

    val answerModel: String
        get() = when (this) {
            KIMI -> "kimi-k3.1-pro"
            QWEN_BAILIAN, QWEN_AI -> "qwen-plus"
            GLM -> "glm-5.3"
            else -> model
        }

    /** 名称的默认值：服务商名（千问两个平台都叫「千问」）。 */
    val defaultName: String
        get() = when (this) {
            QWEN_BAILIAN, QWEN_AI -> L("千问", "Qwen", "Qwen")
            DOUBAO -> L("豆包", "Doubao", "Doubao")
            WENXIN -> L("文心", "ERNIE", "ERNIE")
            else -> title
        }

    /** 平台名（配置页顶上服务商卡的灰字）。豆包非中国大陆是 BytePlus。 */
    fun platform(side: Side?): String = when (this) {
        DEEPSEEK -> L("DeepSeek 开放平台", "DeepSeek platform", "DeepSeek プラットフォーム")
        KIMI -> L("月之暗面", "Moonshot AI", "Moonshot AI")
        QWEN_BAILIAN -> L("阿里云百炼", "Alibaba Cloud Model Studio", "Alibaba Cloud Model Studio")
        QWEN_AI -> L("千问 AI 平台", "Qwen AI Platform", "Qwen AI プラットフォーム")
        GLM -> if (side == Side.GLOBAL) "Z.ai" else L("智谱开放平台", "Zhipu platform", "Zhipu プラットフォーム")
        HUNYUAN -> L("腾讯云 TokenHub", "Tencent Cloud TokenHub", "Tencent Cloud TokenHub")
        DOUBAO -> if (side == Side.GLOBAL) "BytePlus ModelArk" else L("火山方舟", "Volcano Ark", "Volcano Ark")
        WENXIN -> L("百度智能云千帆", "Baidu AI Cloud Qianfan", "Baidu AI Cloud Qianfan")
        MINIMAX -> L("MiniMax 开放平台", "MiniMax platform", "MiniMax プラットフォーム")
        STEPFUN -> L("阶跃星辰开放平台", "StepFun platform", "StepFun プラットフォーム")
        SILICONFLOW -> "SiliconCloud"
        OLLAMA, LMSTUDIO -> L("自己电脑上", "On your computer", "自分のパソコン")
        CUSTOM -> L("自定义", "Custom", "カスタム")
    }

    /** logo：一个字 + 底色（iOS ProviderLogo / TemplateLogo）。 */
    val logoLetter: String
        get() = when (this) {
            DEEPSEEK -> "D"
            KIMI -> "K"
            QWEN_BAILIAN, QWEN_AI -> L("通", "Q", "Q")
            GLM -> L("智", "Z", "Z")
            HUNYUAN -> L("混", "H", "H")
            DOUBAO -> L("豆", "D", "D")
            WENXIN -> L("文", "E", "E")
            MINIMAX -> "M"
            STEPFUN -> L("阶", "S", "S")
            SILICONFLOW -> L("硅", "S", "S")
            OLLAMA -> "O"
            LMSTUDIO -> "L"
            CUSTOM -> "+"
        }

    /** logo 底色（ARGB）；Kimi、Ollama、LM Studio 是黑底（深色下深灰），用 [dark] 区分。 */
    fun logoColor(dark: Boolean): Long = when (this) {
        DEEPSEEK -> 0xFF4D6BFE
        KIMI -> if (dark) 0xFF3A3A3C else 0xFF111111
        QWEN_BAILIAN, QWEN_AI -> 0xFF615CED
        GLM -> 0xFF3366FF
        HUNYUAN -> 0xFF0052D9
        DOUBAO -> 0xFF1F6BFF
        WENXIN -> 0xFF2932E1
        MINIMAX -> 0xFFE5484D
        STEPFUN -> 0xFF0E9F9A
        SILICONFLOW -> 0xFF7C3AED
        OLLAMA, LMSTUDIO -> if (dark) 0xFF3A3A3C else 0xFF111111
        CUSTOM -> 0xFF8E8E93
    }

    val isLocal: Boolean get() = this == OLLAMA || this == LMSTUDIO
    /** 认得出的云服务商：Key 空着就不去拉模型（NC2 ⑪）。 */
    val needsKey: Boolean get() = this != CUSTOM && !isLocal
    /** Kimi、智谱会先思考，思考也算在最多字数里。 */
    val maxTokens: Int get() = if (this == KIMI || this == GLM) 4096 else 1024

    /** 地址是这家的哪一边：只有一个地址的就是那一边；两个的按主机名比；对不上是 null。 */
    fun side(of: String): Side? {
        val list = endpoints
        if (list.size == 1) return list[0].side
        val host = runCatching { URI(of.trim()).host?.lowercase() }.getOrNull() ?: return null
        return list.firstOrNull { runCatching { URI(it.url).host }.getOrNull() == host }?.side
    }

    /** 按手机地区默认填哪个地址（中国大陆用国内站）。 */
    val baseURL: String
        get() {
            val side = if (Locale.getDefault().country.equals("CN", ignoreCase = true)) Side.CHINA else Side.GLOBAL
            return (endpoints.firstOrNull { it.side == side } ?: endpoints.firstOrNull { it.side == Side.UNIVERSAL } ?: endpoints.firstOrNull())?.url.orEmpty()
        }

    companion object {
        const val KIMI_CHINA = "https://api.moonshot.cn/v1"
        const val KIMI_GLOBAL = "https://api.moonshot.ai/v1"
        const val QWEN_CHINA = "https://dashscope.aliyuncs.com/compatible-mode/v1"
        const val QWEN_GLOBAL = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"
        const val SAMPLE_IP = "192.168.1.100"

        fun of(raw: String?) = entries.firstOrNull { it.raw == raw }

        /** 「常用 API 地址」里「服务商」一组（iOS catalog）。 */
        val catalog = listOf(DEEPSEEK, KIMI, QWEN_BAILIAN, QWEN_AI, GLM, HUNYUAN, DOUBAO, WENXIN, MINIMAX, STEPFUN, SILICONFLOW)
        /** 「自己电脑上」一组。 */
        val local = listOf(OLLAMA, LMSTUDIO)

        /** 按地址认是哪家。 */
        fun detect(baseURL: String): ConfigTemplate {
            val url = baseURL.lowercase()
            return when {
                url.isBlank() -> CUSTOM
                "qianwenaiapi.com" in url -> QWEN_AI
                "volces.com" in url || "bytepluses.com" in url -> DOUBAO
                "qianfan.baidubce.com" in url -> WENXIN
                "minimax.io" in url || "minimax.cn" in url || "minimaxi.com" in url -> MINIMAX
                "stepfun.ai" in url || "stepfun.com" in url -> STEPFUN
                "siliconflow.cn" in url || "siliconflow.com" in url -> SILICONFLOW
                "deepseek.com" in url -> DEEPSEEK
                "moonshot." in url -> KIMI
                "dashscope" in url -> QWEN_BAILIAN
                "bigmodel.cn" in url || "z.ai" in url -> GLM
                "tencentmaas.com" in url || "hunyuan" in url -> HUNYUAN
                ":11434" in url -> OLLAMA
                ":1234/" in url || url.endsWith(":1234") -> LMSTUDIO
                else -> CUSTOM
            }
        }
    }
}

import XCTest
import StoreKit

/// 服务商预设：中国大陆店面和其他地区填不同的地址，认得出现有设置。
final class ProviderTests: XCTestCase {
    private let key = "storefront.country"
    private var saved: String?

    override func setUp() {
        super.setUp()
        saved = UserDefaults.standard.string(forKey: key)
    }

    override func tearDown() {
        UserDefaults.standard.set(saved, forKey: key)
        super.tearDown()
    }

    private func storefront(_ code: String?) { UserDefaults.standard.set(code, forKey: key) }

    func testMainlandPresets() {
        storefront("CHN")
        XCTAssertTrue(Storefront.isMainlandChina)
        XCTAssertEqual(Provider.kimi.preset?.baseURL, "https://api.moonshot.cn/v1")
        XCTAssertEqual(Provider.qwen.preset?.baseURL, "https://dashscope.aliyuncs.com/compatible-mode/v1")
        XCTAssertEqual(Provider.glm.preset?.baseURL, "https://open.bigmodel.cn/api/paas/v4")
        XCTAssertEqual(Provider.deepseek.preset?.baseURL, "https://api.deepseek.com/v1")
    }

    func testGlobalPresets() {
        storefront("USA")
        XCTAssertFalse(Storefront.isMainlandChina)
        XCTAssertEqual(Provider.kimi.preset?.baseURL, "https://api.moonshot.ai/v1")
        XCTAssertEqual(Provider.qwen.preset?.baseURL, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1")
        XCTAssertEqual(Provider.glm.preset?.baseURL, "https://api.z.ai/api/paas/v4")
        // 没读到过店面按非大陆。
        storefront(nil)
        XCTAssertEqual(Provider.kimi.preset?.baseURL, "https://api.moonshot.ai/v1")
    }

    /// 问答页 Kimi 用 K3，润色用高速版。
    func testAnswerPreset() {
        XCTAssertEqual(Provider.kimi.answerPreset?.model, Provider.kimiAnswerModel)
        XCTAssertNotEqual(Provider.kimi.preset?.model, Provider.kimiAnswerModel)
        XCTAssertEqual(Provider.qwen.answerPreset?.model, Provider.qwen.preset?.model)
        XCTAssertNil(Provider.custom.preset)
    }

    /// 问答页四家都能联网（0.93 起去掉了不能联网的 DeepSeek）。
    func testAnswerProvidersCanSearch() {
        XCTAssertTrue(Provider.answerShown.allSatisfy(\.canSearch))
        XCTAssertEqual(Provider.hunyuan.answerPreset?.model, "hy3")
        var settings = EnclaveSettings()
        settings.baseURL = Provider.hunyuanURL
        XCTAssertEqual(settings.searchProvider, .hunyuan)
    }

    func testDetect() {
        XCTAssertEqual(Provider.detect("https://api.deepseek.com/v1"), .deepseek)
        XCTAssertEqual(Provider.detect("https://api.moonshot.ai/v1"), .kimi)
        XCTAssertEqual(Provider.detect("https://dashscope-intl.aliyuncs.com/compatible-mode/v1"), .qwen)
        // 千问 AI 平台的地址（含地域子域）也算千问，问答能联网。
        XCTAssertEqual(Provider.detect("https://cn-beijing.maas.qianwenaiapi.com/compatible-mode/v1"), .qwen)
        XCTAssertEqual(Provider.detect("https://maas.qianwenaiapi.com/compatible-mode/v1"), .qwen)
        XCTAssertEqual(Provider.detect("https://notqianwenaiapi.com/v1"), .custom)
        var qwen = EnclaveSettings()
        qwen.baseURL = "https://cn-beijing.maas.qianwenaiapi.com/compatible-mode/v1"
        XCTAssertEqual(qwen.searchProvider, .qwen)
        XCTAssertEqual(Provider.detect("https://api.z.ai/api/paas/v4"), .glm)
        XCTAssertEqual(Provider.detect("https://tokenhub.tencentmaas.com/v1"), .hunyuan)
        XCTAssertEqual(Provider.detect("http://192.168.1.5:11434/v1"), .ollama)
        XCTAssertEqual(Provider.detect("https://example.com/v1"), .custom)
        XCTAssertEqual(ProviderName.of("https://example.com/v1"), "example.com")
    }

    /// 国内站、国际站的地址都认；模型改了就算自定义；地址末尾的 / 不影响。
    func testMatching() {
        storefront("CHN")
        let model = Provider.kimi.preset!.model
        XCTAssertEqual(Provider.matching(baseURL: Provider.kimiGlobal, model: model), .kimi)
        XCTAssertEqual(Provider.matching(baseURL: Provider.kimiChina + "/", model: model), .kimi)
        XCTAssertNil(Provider.matching(baseURL: Provider.kimiChina, model: "my-model"))
        // Ollama 不再单列（11-01），归到「自定义」：哪张都不选中。
        XCTAssertNil(Provider.matching(baseURL: "http://10.0.0.2:11434/v1", model: "anything"))
        XCTAssertEqual(Provider.matching(baseURL: Provider.glmChina, model: Provider.glm.preset!.model), .glm)
        XCTAssertEqual(Provider.matching(baseURL: Provider.kimiChina, model: Provider.kimiAnswerModel, answer: true), .kimi)
    }

    func testConfigTemplates() {
        XCTAssertEqual(ConfigTemplate.detect("https://maas.qianwenaiapi.com/compatible-mode/v1"), .qwenAI)
        XCTAssertEqual(ConfigTemplate.detect("https://cn-beijing.maas.qianwenaiapi.com/compatible-mode/v1"), .qwenAI)
        XCTAssertEqual(ConfigTemplate.detect("https://dashscope.aliyuncs.com/compatible-mode/v1"), .qwenBailian)
        XCTAssertEqual(ConfigTemplate.detect("https://tokenhub.tencentmaas.com/v1"), .hunyuan)
        XCTAssertEqual(ConfigTemplate.detect("http://192.168.1.5:8000/v1"), .custom)
        XCTAssertEqual(ConfigTemplate.qwenAI.provider, .qwen)
        XCTAssertEqual(ConfigTemplate.qwenAI.model, "qwen-flash")
    }

    /// 常用 API 地址（T102）：新加的几家按地址认；列表里每个地址都认回自己那一家、那一边。
    func testCommonURLCatalog() {
        XCTAssertEqual(ConfigTemplate.detect("https://ark.cn-beijing.volces.com/api/v3"), .doubao)
        XCTAssertEqual(ConfigTemplate.detect("https://ark.ap-southeast.bytepluses.com/api/v3"), .doubao)
        XCTAssertEqual(ConfigTemplate.detect("https://qianfan.baidubce.com/v2"), .wenxin)
        XCTAssertEqual(ConfigTemplate.detect("https://api.minimax.io/v1"), .minimax)
        XCTAssertEqual(ConfigTemplate.detect("https://api.stepfun.com/v1"), .stepfun)
        XCTAssertEqual(ConfigTemplate.detect("https://api.siliconflow.cn/v1"), .siliconflow)
        XCTAssertEqual(ConfigTemplate.detect("http://10.0.0.2:1234/v1"), .lmstudio)
        XCTAssertEqual(ConfigTemplate.detect("http://10.0.0.2:11434/v1"), .ollama)
        XCTAssertEqual(ConfigTemplate.detect("http://10.0.0.2:12345/v1"), .custom)
        for template in ConfigTemplate.allCases where template != .custom {
            XCTAssertFalse(template.endpoints.isEmpty, template.rawValue)
            for endpoint in template.endpoints {
                XCTAssertEqual(ConfigTemplate.detect(endpoint.url), template, endpoint.url)
                XCTAssertEqual(template.side(of: endpoint.url), endpoint.side, endpoint.url)
            }
        }
        XCTAssertEqual(ConfigTemplate.kimi.side(of: "https://api.moonshot.cn/v1/"), .china)
        XCTAssertNil(ConfigTemplate.kimi.side(of: "https://example.com/v1"))
        XCTAssertEqual(Provider.side(of: Provider.qwenGlobal), .global)
        XCTAssertNil(Provider.side(of: "https://api.deepseek.com/v1"))
        XCTAssertEqual(Provider.kimi.baseURL(side: .global), Provider.kimiGlobal)
        XCTAssertEqual(Provider.glm.baseURL(side: .china), Provider.glmChina)
        XCTAssertEqual(ProviderName.of("https://api.minimax.cn/v1"), "MiniMax")
        // 新加的几家没有推荐模型、不算能联网。
        XCTAssertEqual(ConfigTemplate.doubao.model, "")
        XCTAssertFalse(ConfigTemplate.minimax.provider.canSearch)
        XCTAssertTrue(ConfigTemplate.kimi.needsKey)
        XCTAssertFalse(ConfigTemplate.ollama.needsKey)
        XCTAssertFalse(ConfigTemplate.custom.needsKey)
    }

    /// 硅基流动是聚合平台，大陆店面不列（05 备案核对）；默认地址跟店面走。
    func testCatalogByStorefront() {
        storefront("CHN")
        XCTAssertFalse(ConfigTemplate.catalog.contains(.siliconflow))
        XCTAssertEqual(ConfigTemplate.minimax.baseURL, "https://api.minimax.cn/v1")
        XCTAssertEqual(ConfigTemplate.hunyuan.baseURL, Provider.hunyuanURL)
        storefront("USA")
        XCTAssertTrue(ConfigTemplate.catalog.contains(.siliconflow))
        XCTAssertEqual(ConfigTemplate.minimax.baseURL, "https://api.minimax.io/v1")
        XCTAssertEqual(ConfigTemplate.deepseek.baseURL, "https://api.deepseek.com/v1")
        // 只有国内站的照样填国内站。
        XCTAssertEqual(ConfigTemplate.wenxin.baseURL, "https://qianfan.baidubce.com/v2")
    }

    func testUniqueConfigName() {
        let list = [SavedAPI(name: "DeepSeek", baseURL: "a", model: "m"), SavedAPI(name: "DeepSeek 2", baseURL: "b", model: "m")]
        XCTAssertEqual(SavedAPIStore.uniqueName("DeepSeek", in: list), "DeepSeek 3")
        XCTAssertEqual(SavedAPIStore.uniqueName("Kimi", in: list), "Kimi")
    }

    /// 删掉正在用的配置时这一页不再用它（bug #54）：只清这一页的地址和模型，另一页不动；问答页清了以后问答照旧走润色的接口。
    func testClearEndpointOnlyClearsThatPage() {
        var settings = EnclaveSettings()
        settings.baseURL = "https://api.deepseek.com/v1"
        settings.model = "deepseek-flash"
        settings.separateAnswer = true
        settings.answerBaseURL = "https://api.moonshot.cn/v1"
        settings.answerModel = "kimi-k3"

        var polishCleared = settings
        polishCleared.clearEndpoint(answer: false)
        XCTAssertFalse(polishCleared.isConfigured)
        XCTAssertTrue(polishCleared.usesAnswerEndpoint)
        XCTAssertEqual(polishCleared.answerModel, "kimi-k3")

        var answerCleared = settings
        answerCleared.clearEndpoint(answer: true)
        XCTAssertTrue(answerCleared.isConfigured)
        XCTAssertFalse(answerCleared.usesAnswerEndpoint)
        XCTAssertTrue(answerCleared.separateAnswer)
        XCTAssertEqual(answerCleared.forAnswers.model, "deepseek-flash")
    }

    /// 新存的配置什么时候直接用上（bug #54 后续）：这一页没有接口时；列表原来是空的时候（删掉唯一一条后设置里还挂着它）。
    /// 这一页已经用着列表里的一条时不换。
    func testNewConfigIsUsedWhenTheListWasEmpty() {
        XCTAssertTrue(SavedAPIStore.usesNewConfig(listWasEmpty: true, pageConfigured: false))
        XCTAssertTrue(SavedAPIStore.usesNewConfig(listWasEmpty: true, pageConfigured: true))
        XCTAssertTrue(SavedAPIStore.usesNewConfig(listWasEmpty: false, pageConfigured: false))
        XCTAssertFalse(SavedAPIStore.usesNewConfig(listWasEmpty: false, pageConfigured: true))
    }
}

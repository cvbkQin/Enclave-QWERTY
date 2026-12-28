import XCTest

/// 「测试联网」看返回判断能不能联网。
final class WebSearchProbeTests: XCTestCase {
    /// 2026-11-03 10:00 北京时间。
    private let now = Date(timeIntervalSince1970: 1_793_671_200)

    private func json(_ text: String) -> Data { Data(text.utf8) }

    func testZhipuWebSearchField() {
        let body = #"{"choices":[{"message":{"content":"上海今天多云。"}}],"web_search":[{"title":"上海天气","link":"https://x"}]}"#
        XCTAssertEqual(WebSearchProbe.verdict(provider: .glm, response: json(body), now: now), .online)
    }

    func testQwenSearchInfo() {
        let body = #"{"choices":[{"message":{"content":"多云。"}}],"search_info":{"search_results":[{"title":"t"}]}}"#
        XCTAssertEqual(WebSearchProbe.verdict(provider: .qwen, response: json(body), now: now), .online)
    }

    func testEmptySearchFieldDoesNotCount() {
        let body = #"{"choices":[{"message":{"content":"我无法获取实时信息。"}}],"web_search":[]}"#
        XCTAssertEqual(WebSearchProbe.verdict(provider: .glm, response: json(body), now: now), .offline)
    }

    func testFallsBackToTodaysDate() {
        let online = #"{"choices":[{"message":{"content":"今天是 11 月 3 日，上海多云，18 度。"}}]}"#
        XCTAssertEqual(WebSearchProbe.verdict(provider: .hunyuan, response: json(online), now: now), .online)
        let offline = #"{"choices":[{"message":{"content":"抱歉，我无法获取今天的日期和实时天气。"}}]}"#
        XCTAssertEqual(WebSearchProbe.verdict(provider: .hunyuan, response: json(offline), now: now), .offline)
    }

    func testThinkingIsIgnored() {
        let body = #"{"choices":[{"message":{"content":"<think>大概是11月3日</think>我不知道今天几号。"}}]}"#
        XCTAssertEqual(WebSearchProbe.verdict(provider: .qwen, response: json(body), now: now), .offline)
    }

    func testDateFormats() {
        XCTAssertTrue(WebSearchProbe.mentionsDate("2026-11-03 上海晴", now))
        XCTAssertTrue(WebSearchProbe.mentionsDate("Today is Nov 3, sunny", now))
        XCTAssertTrue(WebSearchProbe.mentionsDate("11月3号", now))
        XCTAssertFalse(WebSearchProbe.mentionsDate("11月4日", now))
    }

    func testStoreByURLAndModel() {
        let url = "https://example-probe.test/v1/"
        WebSearchProbe.store(.online, baseURL: url, model: "m1")
        XCTAssertEqual(WebSearchProbe.stored(baseURL: "https://example-probe.test/v1", model: "m1"), .online)
        XCTAssertNil(WebSearchProbe.stored(baseURL: url, model: "m2"))
    }

    /// F11：首页和键盘用的 answerSearch 跟着实测走。测过不能联网的没有，没测过按服务商，换模型不沿用上一个的结果。
    func testAnswerSearchFollowsProbe() {
        let url = "https://f11-probe.dashscope.aliyuncs.com/compatible-mode/v1"
        var settings = EnclaveSettings()
        settings.baseURL = "https://api.deepseek.com/v1"
        settings.model = "main"
        settings.separateAnswer = true
        settings.answerBaseURL = url
        settings.answerModel = "f11-a"
        WebSearchProbe.store(.offline, baseURL: url, model: "f11-a")
        WebSearchProbe.store(.online, baseURL: url, model: "f11-c")
        XCTAssertNil(settings.answerSearch)
        settings.answerModel = "f11-b"
        XCTAssertEqual(settings.answerSearch, .qwen)
        settings.answerModel = "f11-c"
        XCTAssertEqual(settings.answerSearch, .qwen)
        WebSearchProbe.store(.online, baseURL: url, model: "f11-a")
        settings.answerModel = "f11-a"
        XCTAssertEqual(settings.answerSearch, .qwen)
        // 不认得的服务商，存过「可联网」也没有联网接口可用。
        WebSearchProbe.store(.online, baseURL: "https://f11-probe.invalid/v1", model: "x")
        settings.answerBaseURL = "https://f11-probe.invalid/v1"
        settings.answerModel = "x"
        XCTAssertNil(settings.answerSearch)
    }
}

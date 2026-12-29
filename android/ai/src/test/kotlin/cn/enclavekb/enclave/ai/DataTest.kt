package cn.enclavekb.enclave.ai

import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTest {
    @Test fun settingsDefaultsAndAnswerEndpoint() {
        val empty = AiSettings()
        assertEquals("润色", empty.selectedStyle!!.name)
        assertEquals("直击要害", empty.selectedAnswerStyle!!.name)
        assertEquals(2, empty.tendency)
        assertTrue(empty.helpAuto)
        val s = AiSettings(buildJsonObject {
            put("baseURL", "https://api.deepseek.com/v1"); put("model", "deepseek-chat")
            put("separateAnswer", true); put("answerBaseURL", "https://open.bigmodel.cn/api/paas/v4"); put("answerModel", "glm-5.3")
            put("helpAuto", false); put("helpPinned", true)
        })
        assertEquals("deepseek-flash", s.model)
        assertEquals(4096, s.answer.maxTokens)
        assertEquals(SearchProvider.GLM, s.answerSearch)
        assertTrue(s.helpAuto)
        // 旧默认风格升级成新的。
        val legacy = AiSettings(buildJsonObject {
            putJsonArray("styles") {
                listOf("聊天" to "场景是微信等即时聊天。语气自然口语化，句子简短，不要用书面套话。", "邮件" to "场景是工作邮件。语气礼貌、清晰、专业，结构分明。", "汇报" to "场景是向上级汇报工作。先说结论，再说要点，简洁具体。")
                    .forEach { (n, p) -> addJsonObject { put("id", newId()); put("name", n); put("prompt", p) } }
            }
        })
        assertEquals(5, legacy.styles.size)
    }

    @Test fun pinsFollowListOrder() {
        val s = AiSettings()
        val a = s.answerStyles[1].id
        val p = s.styles[2].id
        val json = buildJsonObject {
            put("styles", AiSettings.stylesJson(s.styles))
            putJsonArray("pinnedStyleIDs") { add(a) }
        }
        val pinned = AiSettings(json).togglePin(p)!!
        assertEquals(listOf(p, a), pinned)
    }

    @Test fun providerAndConsent() {
        assertTrue(AiConfig.isQwen("https://dashscope-intl.aliyuncs.com/compatible-mode/v1"))
        assertTrue(AiConfig.isQwen("https://ws1.cn-beijing.maas.qianwenaiapi.com/compatible-mode/v1"))
        assertFalse(AiConfig.isQwen("https://api.deepseek.com/v1"))
        assertEquals("192.168.1.20:11434", ConsentStore.endpoint("http://192.168.1.20:11434/v1"))
        assertEquals("api.deepseek.com", ConsentStore.endpoint("api.deepseek.com/v1"))
        val store = MemoryAiStore()
        ConsentStore.grant(store, "a.com"); ConsentStore.grant(store, "b.com"); ConsentStore.grant(store, "c.com")
        assertTrue(ConsentStore.isConsented(store, "b.com"))
        assertFalse(ConsentStore.isConsented(store, "a.com"))
    }

    @Test fun sessionAndHistoryMatchIosFormat() {
        var session = EditSession(EditSession.Mode.POLISH, "那个明天的会我去不了", historyID = "H1", startedAt = 1765090000.0)
        session = session.append("明天的会我去不了。").noteCurrent("正式", "DeepSeek", EditSession.Source.POLISH, 820, at = 1765090001.0)
        session = session.appendAsk("会议是指……", answer = true, replacingLast = false, source = EditSession.AskSource("会议是什么", "原文"))
        session = session.markCurrentUsed("inserted", at = 1765090009.0)
        val entry = AIHistoryEntry.of(session)!!
        assertEquals(AIHistoryEntry.Kind.ANSWER, entry.kind)
        assertEquals("会议是什么", entry.original)
        assertEquals(AIHistoryEntry.Use.INSERTED, entry.versions[1].use)
        assertEquals(1, entry.usedIndex)
        val text = AiJson.encodeToString(AIHistoryEntry.listSerializer, listOf(entry))
        assertTrue(text.contains("\"kind\":\"answer\""))
        assertTrue(text.contains("\"use\":\"inserted\""))
        assertTrue(text.contains("\"date\":1.76509E9"))
        // iOS 导出的历史（secondsSince1970、没有的字段不写）能读。
        val ios = """[{"id":"X","kind":"reply","date":1765000000.5,"original":"周末吃饭吗","context":"","versions":[{"text":"好呀","edited":false,"source":"reply","message":"周末吃饭吗","at":1765000001}]}]"""
        val read = AiJson.decodeFromString(AIHistoryEntry.listSerializer, ios)
        assertTrue(read[0].hasReply)
        assertEquals(AIHistoryEntry.Kind.REPLY, read[0].versionKind(0))
    }

    @Test fun clearingHistoryDiscardsDelayedWritesButAllowsNewSessions() {
        val history = AIHistory(File(createTempDirectory(), "history.json"), MemoryAiStore())
        val session = EditSession(EditSession.Mode.POLISH, "abc").append("ABC")
        val delayed = history.pendingWrite(session)
        history.clear()
        delayed()
        assertTrue(history.load().isEmpty())
        history.record(EditSession(EditSession.Mode.POLISH, "new").append("NEW"))
        assertEquals(1, history.load().size)
    }

    @Test fun newMessageStartsFreshHistoryEvenWithAnEmptyField() {
        val dir = createTempDirectory()
        try {
            val history = AIHistory(File(dir, "history.json"), MemoryAiStore())
            val old = EditSession(EditSession.Mode.WRITE, "旧问题", startedAt = nowSeconds() - 60)
                .appendAsk("旧回答", answer = true, replacingLast = false)
            history.record(old)
            val source = EditSession.ReplySource("周末来吗")
            val pending = EditSession.forReply(source.message, "", old, again = false)
            assertTrue(old.continues(""))
            assertTrue(pending.historyID != old.historyID)
            assertEquals(listOf(old.historyID), history.load().map { it.id })
            val first = pending.append("好").markReply(source)
            history.record(first)
            val next = EditSession.forReply(source.message, "", first, again = false)
                .append("没问题").markReply(source.copy(request = "换一种说法"))
            history.record(next)
            val entries = history.load()
            assertEquals(listOf(first.historyID, old.historyID), entries.map { it.id })
            assertEquals(listOf(AIHistoryEntry.Kind.REPLY, AIHistoryEntry.Kind.ANSWER), entries.map { it.kind })
            assertEquals(source.message, entries.first().original)
            assertEquals(listOf("好", "没问题"), entries.first().versions.map { it.text })
            assertEquals("旧回答", entries.last().shown)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun replyUsesLatestNumericVersionOrExplicitRedo() {
        val polish = EditSession(EditSession.Mode.POLISH, "草稿").append("润色结果")
        val fresh = EditSession.forReply("新消息", "草稿", polish, again = false)
        assertTrue(fresh.historyID != polish.historyID)
        assertEquals("草稿", fresh.original)
        // 旧会话可能混了几句，翻回较早版本也按最近一次帮回判断。
        val mixed = polish.copy(versions = List(11) { "第 $it 版" }, currentIndex = 9,
            replySources = mapOf("10" to EditSession.ReplySource("新消息"), "9" to EditSession.ReplySource("旧消息")))
        assertEquals(mixed, EditSession.forReply("新消息", "", mixed, again = false))
        assertEquals(mixed, EditSession.forReply("旧消息", "", mixed, again = true))
        assertTrue(mixed.historyID != EditSession.forReply("旧消息", "", mixed, again = false).historyID)
    }

    @Test fun historyStoreKeepsNewestAndPrunes() {
        val dir = createTempDirectory()
        val history = AIHistory(File(dir, "History/ai-history.json"), MemoryAiStore())
        history.retention = AIHistory.Retention.FOREVER
        val old = AIHistoryEntry("old", AIHistoryEntry.Kind.POLISH, nowSeconds() - 40 * 86_400, "a", "", listOf(AIHistoryEntry.Version("x")))
        val new = old.copy(id = "new", date = nowSeconds())
        history.record(old); history.record(new)
        assertEquals(listOf("new", "old"), history.load().map { it.id })
        history.retention = AIHistory.Retention.MONTH
        history.prune()
        assertEquals(listOf("new"), history.load().map { it.id })
        history.isEnabled = false
        history.record(new.copy(id = "off"))
        assertEquals(1, history.load().size)
    }

    private fun createTempDirectory(): File = kotlin.io.path.createTempDirectory("hist").toFile()

    @Test fun sessionContinuesAfterLightEdit() {
        val s = EditSession(EditSession.Mode.POLISH, "x").append("这是一段写给客户的好评，产品很好用。")
        assertTrue(s.continues("这是一段写给客户的好评，产品很好用！"))
        assertTrue(s.continues("这是一段写给客户的好评产品很好用啊"))
        assertFalse(s.continues("完全不相关的另外一段话写在这里"))
    }

    @Test fun commandParser() {
        assertEquals(CommandParser.Command("内容", "改短"), CommandParser.parse("内容 // 改短"))
        assertEquals(CommandParser.Command("看 https://a.com", ""), CommandParser.parse("看 https://a.com"))
        assertEquals(CommandParser.Command("看 https://a.com", "总结"), CommandParser.parse("看 https://a.com // 总结"))
    }

    @Test fun webSearchHelpers() {
        assertEquals("上海今天天气 2026年12月7日", WebSearch.query("上海今天天气", LocalDate.of(2026, 12, 7)))
        assertEquals("复利是什么", WebSearch.query("复利是什么"))
        val now = Instant.parse("2026-12-07T02:00:00Z")
        assertTrue(WebSearchProbe.mentionsDate("今天是12月7日，上海多云", now))
        assertTrue(WebSearchProbe.mentionsDate("Today is Dec 7.", now))
        assertFalse(WebSearchProbe.mentionsDate("我不知道今天几号", now))
        assertEquals(WebSearchProbe.Verdict.ONLINE, WebSearchProbe.verdict("""{"choices":[{"message":{"content":"x"}}],"web_search":[{"title":"a"}]}""", now))
        assertEquals(WebSearchProbe.Verdict.OFFLINE, WebSearchProbe.verdict("""{"choices":[{"message":{"content":"不知道"}}],"search_info":{"search_results":[]}}""", now))
        val store = MemoryAiStore()
        WebSearchProbe.store(store, WebSearchProbe.Verdict.ONLINE, "https://x.com/v1/", "m", now)
        assertEquals(WebSearchProbe.Verdict.ONLINE, WebSearchProbe.stored(store, "https://X.com/v1", "m"))
    }

    @Test fun modelListAndHelpReply() {
        assertEquals("https://x.com/v1/models", ModelList.url("https://x.com/v1/chat/completions"))
        assertEquals("http://10.0.0.2:11434/api/tags", ModelList.url("http://10.0.0.2:11434/v1"))
        assertEquals(listOf("a", "b"), ModelList.parse("""{"data":[{"id":"a"},{"id":"b"},{"id":"a"}]}"""))
        assertEquals(listOf("qwen2.5:7b"), ModelList.parse("""{"models":[{"name":"qwen2.5:7b"}]}"""))
        assertTrue(ModelList.supportsWebSearch("qwen3.5-plus", SearchProvider.QWEN))
        assertFalse(ModelList.supportsWebSearch("qwen2.5-72b", SearchProvider.QWEN))
        assertEquals(L("向量", "Embedding", "埋め込み"), ModelList.nonChatKind("text-embedding-v4"))
        assertFalse(HelpReply.suits("SF1234567890"))
        assertFalse(HelpReply.suits("https://a.com"))
        assertTrue(HelpReply.suits("周末一起吃饭吗？"))
        assertEquals("好的", HelpReply.single("1. 「好的」"))
        assertEquals(0.68, HelpWait.progress(0.75), 0.02)
    }

    @Test fun cardTextEditing() {
        assertEquals("你好😀的" to 3, CardTextEditing.replacing(1..1, "你😀的", "好😀"))
        assertEquals("😀的", CardTextEditing.substring(1..2, "你😀的"))
        val range = CardTextEditing.wordRange(1, "hello world")!!
        assertEquals("hello", CardTextEditing.substring(range, "hello world"))
        assertEquals(5..5, CardTextEditing.wordRange(5, "hello world"))
    }
}

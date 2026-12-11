package cn.enclavekb.enclave.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 拼出来的提示词要和 iOS Prompts.swift 逐字一样（几段对照 Swift 多行字符串的规则手写）。 */
class PromptsTest {
    private val style = StylePreset(name = "正式", prompt = "风格：正式。")

    @Test fun systemPrompt() {
        val text = Prompts.system(style)
        assertTrue(text.startsWith("你是嵌在用户输入法里的写作助手。用户会把你的输出直接发给别人。\n规则：\n- 只输出最终正文"))
        assertTrue(text.endsWith("- 不要编造用户没有提供的事实（时间、人名、数字等）。\n风格：正式。"))
    }

    @Test fun polishWithAndWithoutStyle() {
        val plain = Prompts.polish("原话", null)[1].content
        assertTrue(plain.contains("原文里的事实、数字、人名都要保留。\n\n<原文>\n原话\n</原文>"))
        assertTrue(plain.endsWith("</原文>"))
        val styled = Prompts.polish("原话", style)[1].content
        assertTrue(styled.contains("都要保留。\n\n<本次风格>（必须体现，和上面的规则冲突时以它为准）\n风格：正式。\n</本次风格>\n事实不变，措辞、语气、长短和排版按这个风格改，和原文差别大也没关系。\n\n<原文>"))
    }

    @Test fun revise() {
        val same = Prompts.revise("a", "a", "改短", null)[1].content
        assertTrue(same.startsWith("<当前版本>"))
        val changed = Prompts.revise("a", "b", "改短", style)[1].content
        assertTrue(changed.startsWith("<最初草稿>（用户最初的意图，仅供参考）\na\n</最初草稿>\n<当前版本>"))
        assertTrue(changed.contains("只输出修改后的完整正文。\n<本次风格>「正式」\n风格：正式。\n</本次风格>"))
    }

    @Test fun askBlocks() {
        val m = Prompts.ask("几点了", "原文", forceAnswer = true, today = "2026-12-07")
        assertTrue(m[0].content.contains("问答的正文：简短直接，几句话说清楚。\n"))
        assertTrue(m[0].content.endsWith("不要编造原文没有的事实。\n\n今天是 2026-12-07。"))
        assertEquals("<输入框原文>\n原文\n</输入框原文>\n<用户的话>\n几点了\n</用户的话>\n\n这次按「问答」处理：第一行写「问答」，然后回答。", m[1].content)
        val searching = Prompts.ask("q", "", null, search = true, tendency = 4, today = "2026-12-07")[0].content
        assertTrue(searching.contains("\n\n今天是 2026-12-07。你可以联网。只有遇到下面列出的情况才联网"))
        assertTrue(searching.contains("5. 你不确定的具体事实"))
        assertTrue(searching.endsWith("列表以外的问题直接回答。"))
        val results = Prompts.ask("q", "", null, results = "[1] x", today = "2026-12-07")
        assertTrue(results[0].content.contains("不要编造原文没有的事实。\n今天是 2026-12-07。下面 <搜索资料> 是刚联网搜到的"))
        assertTrue(results[1].content.endsWith("<搜索资料>\n[1] x\n</搜索资料>\n\n这次按「问答」处理：第一行写「问答」，然后回答。"))
    }

    @Test fun searchRulesByTendency() {
        assertTrue(Prompts.searchRules(1).contains("联网的情况：1. 用户明确说要查、搜、要最新的；2. 今天的天气、实时价格、汇率、比分。其他情况拿不准时，直接回答。"))
        assertFalse(Prompts.searchRules(2).contains("4. "))
    }

    @Test fun splitAndProbe() {
        assertNull(Prompts.splitAsk("问", final = false, fallback = false))
        assertEquals(Prompts.AskSplit(true, "正文"), Prompts.splitAsk("【问答】\n正文", final = false, fallback = false))
        assertEquals(Prompts.AskSplit(false, "Hello"), Prompts.splitAsk("改写：Hello", final = false, fallback = true))
        assertEquals(Prompts.AskSplit(true, "没写类型的一大段回答"), Prompts.splitAsk("没写类型的一大段回答", final = true, fallback = true))
        assertEquals(Prompts.SearchProbe.PENDING, Prompts.searchProbe("联", final = false))
        assertEquals(Prompts.SearchProbe.SEARCH, Prompts.searchProbe("联网", final = false))
        assertEquals(Prompts.SearchProbe.NO, Prompts.searchProbe("问答", final = false))
    }

    @Test fun helpReplyPrompt() {
        val m = HelpReply.messages("周末一起吃饭吗", null, meaning = "可以", request = "热情点")[1].content
        assertEquals("<对方的话>\n周末一起吃饭吗\n</对方的话>\n风格：自然、像本人。\n\n<用户想表达的意思>\n可以\n</用户想表达的意思>\n\n要求：热情点", m)
    }
}

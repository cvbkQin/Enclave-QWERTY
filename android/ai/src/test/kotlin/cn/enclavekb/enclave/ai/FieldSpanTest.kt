package cn.enclavekb.enclave.ai

import cn.enclavekb.enclave.ai.FieldSpan.Around
import cn.enclavekb.enclave.ai.FieldSpan.Around.Edge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** AI 读输入框里的哪一段（FieldSpan）：100 / 200 字上限、按整句截、替换和撤销前核对。照 iOS Tests/FieldSpanTests.swift（T131）。 */
class FieldSpanTest {
    private fun fixture(name: String): String {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "Tests/Fixtures").isDirectory) dir = dir.parentFile
        return File(dir ?: error("找不到 Tests/Fixtures"), "Tests/Fixtures/$name.txt").readText()
    }

    private fun follows(text: String, around: Around, before: String, after: String, selected: String = "") =
        FieldSpan.caretFollows(text, around, before, after, selected)

    @Test
    fun limits() {
        assertEquals(100 to 150, FieldSpan.limits(longText = false))
        assertEquals(200 to 250, FieldSpan.limits(longText = true))
    }

    @Test
    fun shortTextIsReadWhole() {
        val span = FieldSpan.of("abc。def", "ghi", longText = false)
        assertEquals("abc。defghi", span.text)
        assertEquals(7, span.beforeCount)
        assertEquals(3, span.afterCount)
    }

    @Test
    fun shortFieldReadsEverything() {
        val span = FieldSpan.of("你好，", "世界", longText = false)
        assertEquals("你好，世界", span.text)
        assertEquals(3, span.beforeCount)
        assertEquals(2, span.afterCount)
        assertTrue(span.matches("你好，", "世界"))
        assertFalse(span.matches("你好", "世界"))
    }

    /** 2000 字的长文本：只读光标前最后几句整句，开头是「第 N 句」，不超过上限。 */
    @Test
    fun longFixtureCutsAtSentence() {
        val text = fixture("长文本测试-2000字")
        val normal = FieldSpan.of(text, "", longText = false)
        assertEquals(76, normal.beforeCount)
        assertEquals(0, normal.afterCount)
        assertTrue(normal.text.startsWith("第55句："))
        assertTrue(text.endsWith(normal.text))

        val long = FieldSpan.of(text, "", longText = true)
        assertEquals(190, long.beforeCount)
        assertTrue(long.text.startsWith("第52句："))
    }

    @Test
    fun uniqueFixture() {
        val text = fixture("长文本测试-不重复")
        val normal = FieldSpan.of(text, "", longText = false)
        assertEquals(85, normal.beforeCount)
        assertTrue(normal.text.startsWith("第53句："))
        val long = FieldSpan.of(text, "", longText = true)
        assertEquals(176, long.beforeCount)
        assertTrue(long.text.startsWith("第49句："))
    }

    @Test
    fun longFieldCutsAtSentence() {
        val first = "第".repeat(60) + "。"
        val second = "二".repeat(80) + "。"
        val span = FieldSpan.of(first + second, "", longText = false)
        assertEquals(second, span.text)
        assertEquals(0, span.afterCount)
    }

    /** 不到上限的长度都不硬截；全文没有任何断点、又超过 lookahead 时才硬截 100 字。 */
    @Test
    fun hardCutWithoutBoundary() {
        val span = FieldSpan.of("一二三四五六七八九十".repeat(20), "", longText = false)
        assertEquals(100, span.beforeCount)
    }

    /** 没有句末时退到逗号。 */
    @Test
    fun fallsBackToClause() {
        val span = FieldSpan.of("这是一句话，".repeat(30), "", longText = false)
        assertEquals(96, span.beforeCount)
        assertTrue(span.text.startsWith("这是一句话，"))
    }

    /** 系统给的光标前文字从半句话开始（以标点开头）：跳到第一个句末之后。 */
    @Test
    fun skipsTruncatedHead() {
        val span = FieldSpan.of("，后半句。完整的一句。", "", longText = false)
        assertEquals("完整的一句。", span.text)
        assertEquals(6, span.beforeCount)
        assertEquals("整句", FieldSpan.of("，半句。整句", "", longText = false).text)
    }

    @Test
    fun matches() {
        val span = FieldSpan.of("前面的字。要改的一句", "光标后", longText = false)
        assertTrue(span.matches("前面的字。要改的一句", "光标后"))
        // 系统这次只给了一截光标前文字。
        assertTrue(span.matches("要改的一句", "光标后"))
        assertFalse(span.matches("别的内容", "光标后"))
        assertFalse(span.matches("前面的字。要改的一句", "不一样"))
    }

    @Test
    fun writtenSpan() {
        val span = FieldSpan.written("新写的")
        assertEquals(3, span.beforeCount)
        assertEquals(0, span.afterCount)
        assertTrue(span.matches("前面新写的", ""))
    }

    @Test
    fun emojiCountsAsOne() {
        assertEquals(2, FieldSpan.written("好😀").beforeCount)
    }

    /** 替换时按 UTF-16 字符标出要换的那段：表情是 1 个码位、2 个字符。 */
    @Test
    fun charCountsCoverEmoji() {
        val span = FieldSpan.of("好😀，", "再见👋", longText = false)
        assertEquals(3, span.beforeCount)
        assertEquals(4, span.beforeChars)
        assertEquals(3, span.afterCount)
        assertEquals(4, span.afterChars)
        assertTrue(span.matches("好😀，", "再见👋"))
        val written = FieldSpan.written("好😀")
        assertEquals(3, written.beforeChars)
        assertEquals(0, written.afterChars)
    }

    // MARK: 撤销、重做前核对光标（iOS bug #59）

    /** 刚替换完：光标前是 AI 写的那段，光标后没变。 */
    @Test
    fun undoAllowedRightAfterEdit() {
        assertTrue(follows("改好的句子。", Around("前文", ""), "前文改好的句子。", ""))
        assertTrue(follows("改好的句子。", Around("前文", "后文"), "前文改好的句子。", "后文"))
    }

    /** 替换完又打了字：按字数删会删掉新打的字和结果的一部分，不能撤销。 */
    @Test
    fun undoBlockedAfterTyping() {
        assertFalse(follows("改好的句子。", Around("前文", ""), "前文改好的句子。再", ""))
    }

    /** 点到结果中间：光标前不以结果结尾，光标后也变了。 */
    @Test
    fun undoBlockedAfterCaretMoved() {
        assertFalse(follows("改好的句子。", Around("前文", ""), "前文改好的", "句子。"))
    }

    /** 光标前还以结果结尾，但光标后变了（「好好」里第一个「好」是插入的，点到了最后）。 */
    @Test
    fun undoBlockedWhenAfterChanged() {
        assertFalse(follows("好", Around("", "好"), "好好", ""))
    }

    /** 选中了字：删除删的是选中的字。 */
    @Test
    fun undoBlockedWithSelection() {
        assertFalse(follows("改好的句子。", Around("前文", ""), "前文改好的句子。", "", selected = "句子。"))
    }

    /** 系统只给光标前后一截、长短不一：给的这截对得上、又像真截断（够长，或截在句末、换行）就算。 */
    @Test
    fun undoAllowedWithTruncatedContext() {
        assertTrue(follows("第一段。\n第二段。", Around("开头。", "后面还有。很长的文字"), "第二段。", "后面还有。"))
        // 光标后截在半句中间、又不够长：像是挪了光标，不算（0.99 复审 Q4）。
        assertFalse(follows("第一段。\n第二段。", Around("开头。", "后面还有很长的文字"), "第二段。", "后面还有"))
        assertTrue(follows("第一段。\n第二段。", Around("开头。", "后面还有"), "很早以前写的开头。第一段。\n第二段。", "后面还有很长的文字"))
        // 光标前一个字都没给：核对不了，不撤销。
        assertFalse(follows("第一段。\n", Around("开头", ""), "", ""))
        assertFalse(follows("第一段。\n", Around("", ""), "", ""))
    }

    /** 0.99 审查 B2：「好的」后面插入「好的」（在末尾），光标点到两个「好的」中间：撤销不能亮。 */
    @Test
    fun undoBlockedBetweenSameWordsAtEnd() {
        val around = Around("好的", "")
        assertFalse(follows("好的", around, "好的", "好的"))
        assertTrue(follows("好的", around, "好的好的", ""))
        // 「你好你好」：上屏位置前面也是同样的字。
        assertFalse(follows("你好", Around("你好", ""), "你好", "你好"))
    }

    /** 0.99 审查 B2：撤销了插入（text 为空）再重做，光标挪走了不能点。 */
    @Test
    fun redoInsertNeedsSamePlace() {
        val around = Around("前文", "")
        assertTrue(follows("", around, "前文", ""))
        assertFalse(follows("", around, "前", "文"))
        assertFalse(follows("", around, "前文再打", ""))
        assertTrue(follows("", Around("前文", "后文"), "前文", "后文"))
        assertFalse(follows("", Around("前文", "后文"), "随便什么", "后文"))
        assertFalse(follows("", Around("前文", "后文"), "前文", "别的"))
    }

    /** 空输入框插入、撤销后：光标前后都要还是空的，打了字就不重做。 */
    @Test
    fun redoInEmptyField() {
        val around = Around("", "")
        assertTrue(follows("", around, "", ""))
        assertFalse(follows("", around, "随便", ""))
        assertTrue(follows("插入的", around, "插入的", ""))
        assertFalse(follows("插入的", around, "新打的插入的", ""))
    }

    /** 只留前后 40 字核对。 */
    @Test
    fun aroundKeepsNearbyText() {
        val long = "长".repeat(100)
        val around = Around("开头$long", long + "结尾")
        assertEquals(Edge.Text("长".repeat(Around.KEEP)), around.before)
        assertEquals(Edge.Text("长".repeat(Around.KEEP)), around.after)
        assertEquals(Edge.Unknown, Around(null, "").before)
        // 按码位留：表情不切一半。
        assertEquals(Edge.Text("😀".repeat(Around.KEEP)), Around("😀".repeat(50), "").before)
    }

    // MARK: 替换前读那段前后（0.99 审查 B3）

    /** 系统给的光标前后那截被整段读掉：记成「到这里为止」（0.99 复审 R1、N18）。 */
    @Test
    fun aroundOfWholeWindowStops() {
        val span = FieldSpan.of("前面的字。要改的一句", "光标后", longText = false)
        val around = span.around("前面的字。要改的一句", "光标后")
        assertEquals(Around(Edge.Stop, Edge.Stop), around)
        assertTrue(follows("改好的", around, "改好的", ""))
        assertFalse(follows("改好的", around, "改好的再打", ""))
    }

    /** 0.99 复审 N18：短输入框整段替换后，用户在别处又打出一模一样的 AI 结果，光标停在那里：撤销不能亮。 */
    @Test
    fun wholeFieldReplaceNotFollowedElsewhere() {
        val around = Around(Edge.Stop, Edge.Stop)
        assertFalse(follows("改好的", around, "改好的。又打了改好的", ""))
        assertFalse(follows("改好的", around, "改好的", "后面又打的"))
        // 隔着换行（系统只给本段）照样能撤销。
        assertTrue(follows("改好的", around, "上一段。\n改好的", "\n下一段"))
    }

    /** 0.99 复审 N12：「哈哈|哈哈」插入后撤销，光标挪到「哈|哈哈哈」：重做不能亮。 */
    @Test
    fun redoNotAcceptedBetweenRepeatedChars() {
        val around = Around("哈哈", "哈哈")
        assertFalse(follows("", around, "哈", "哈哈哈"))
        assertTrue(follows("", around, "哈哈", "哈哈"))
        val long = "长".repeat(Around.KEEP)
        assertTrue(FieldSpan.ends(long, "开头。$long"))
        assertTrue(FieldSpan.ends("第二句", "第一句。第二句"))
        assertFalse(FieldSpan.ends("二句", "第一句。第二句"))
    }

    /** 0.99 复审 N15：长文本光标在句中，读完以后光标后变了（挪了光标）：替换前核对对不上。 */
    @Test
    fun longTextMatchesChecksAfter() {
        val text = fixture("长文本测试-2000字")
        val span = FieldSpan.of(text, "后文。", longText = false)
        assertTrue(span.matches(text, "后文。"))
        assertTrue(span.matches(text, "后文。还有更多"))
        assertFalse(span.matches(text, "别的字"))
    }

    /** 0.99 复审 R1：多段文字，系统只给本段。替换完系统给多了（带上第二段）：撤销照样能点，下一次替换照样对得上。 */
    @Test
    fun aroundInMultiParagraphField() {
        val span = FieldSpan.of("第一", "段。", longText = false)
        assertTrue(span.matches("第一", "段。"))
        val around = span.around("第一", "段。")
        assertEquals(Edge.Stop, around.before)
        assertEquals(Edge.Stop, around.after)
        assertTrue(follows("改好的一段。", around, "前一段。\n改好的一段。", "\n第二段。"))
        assertTrue(follows("改好的一段。", around, "改好的一段。", ""))
        val written = FieldSpan.written("改好的一段。", after = around.after)
        assertTrue(written.matches("改好的一段。", "\n第二段。"))
    }

    /** 系统给的光标前后本来就是空的：才算输入框开头、末尾。 */
    @Test
    fun aroundAtRealEdges() {
        val span = FieldSpan.of("", "", longText = false)
        assertEquals(Around("", ""), span.around("", ""))
        val end = FieldSpan.of("整段。", "", longText = false)
        val around = end.around("整段。", "")
        assertEquals(Edge.Stop, around.before)
        assertEquals(Edge.Text(""), around.after)
        assertFalse(follows("改好。", around, "改好。", "后来打的"))
    }

    /** 长文本光标在句中：那段前面、光标后的字都记下（用改之前读到的）。改完以后光标挪到「后文。」后面：撤销灰掉。 */
    @Test
    fun aroundOfLongFieldMidText() {
        val text = fixture("长文本测试-2000字")
        val span = FieldSpan.of(text, "后文。", longText = false)
        assertEquals(0, span.afterCount)
        val around = span.around(text, "后文。")
        val kept = text.substring(0, text.length - span.beforeChars)
        assertEquals(Edge.knownBefore(kept), around.before)
        assertEquals(Edge.Text("后文。"), around.after)
        assertTrue(follows("新句子。", around, kept + "新句子。", "后文。"))
        assertFalse(follows("新句子。", around, kept + "新句子。后文。", ""))
    }

    /** 系统这次给的光标前比那段还短：不知道那段前面是什么，只核对光标前是写进去的字。 */
    @Test
    fun aroundWithTruncatedBefore() {
        val span = FieldSpan.of("前面的字。要改的一句", "", longText = false)
        assertTrue(span.matches("要改的一句", ""))
        val around = span.around("要改的一句", "")
        assertEquals(Edge.Unknown, around.before)
        assertEquals(Edge.Text(""), around.after)
        assertTrue(follows("改好的", around, "随便什么改好的", ""))
        assertFalse(follows("改好的", around, "改好的再打", ""))
    }

    // MARK: 替换前核对：读的时候光标在末尾（0.99 审查 B2 同类）

    /** 「好的好的」读完，光标点到两个中间：替换不能删错。 */
    @Test
    fun matchesNeedsEndWhenReadAtEnd() {
        val span = FieldSpan.of("好的好的", "", longText = false)
        assertFalse(span.matches("好的", "好的"))
        assertTrue(span.matches("好的好的", ""))
        // 系统给短了、又不是从句末开始：像是挪到了重复字中间，不算（0.99 复审 N12）。
        assertFalse(span.matches("的好的", ""))
        val sentence = FieldSpan.of("第一句。好的好的", "", longText = false)
        assertTrue(sentence.matches("好的好的", ""))
    }

    /** 写进去时在末尾的那段，下次替换照样要光标在末尾；不知道的照旧不核对光标后。 */
    @Test
    fun writtenSpanAtEnd() {
        assertFalse(FieldSpan.written("新写的", after = Edge.Text("")).matches("前面新写的", "后"))
        assertTrue(FieldSpan.written("新写的", after = Edge.Text("")).matches("前面新写的", ""))
        assertTrue(FieldSpan.written("新写的").matches("前面新写的", "后"))
    }

    // MARK: 0.99 复审 PR #271（Q1、Q3、Q4、Q8）

    /** Q1：选中「明天」让 AI 改写，之后点到句末取消选中再替换：对不上，不替换整句。 */
    @Test
    fun selectionSpanNeedsCaretAfterIt() {
        val span = FieldSpan.written("明天")
        assertFalse(span.matches("我们明天去公园", ""))
        assertTrue(span.matches("我们明天", "去公园"))
    }

    /** Q3：短输入框整段替换后，另起一段又打了一模一样的 AI 结果：撤销不能亮。 */
    @Test
    fun undoNotAcceptedAfterSameTextOnNewLine() {
        val around = Around(Edge.Stop, Edge.Text(""))
        assertFalse(follows("改好的", around, "改好的\n改好的", ""))
        assertFalse(follows("改好的", around, "改好的\n\n改好的", ""))
        assertTrue(follows("改好的", around, "前一段。\n改好的", ""))
    }

    /** Q4：「哈哈|哈哈」插入、撤销后光标右挪一格到「哈哈哈|哈」：重做不能亮。 */
    @Test
    fun redoNotAcceptedAfterCaretMovedRight() {
        val around = Around("哈哈", "哈哈")
        assertFalse(follows("", around, "哈哈哈", "哈"))
        assertTrue(follows("", around, "哈哈", "哈哈"))
        val span = FieldSpan.of("哈哈", "哈哈", longText = false)
        assertFalse(span.matches("哈哈哈", "哈"))
        assertTrue(FieldSpan.starts("第一句。", "第一句。第二句"))
        assertTrue(FieldSpan.starts("第一句", "第一句\n第二句"))
        assertFalse(FieldSpan.starts("第一", "第一句。第二句"))
    }

    /** Q8：英文「. 」后面截断、全角「．」后面截断都算句末。 */
    @Test
    fun latinSentenceEndCountsAsCut() {
        assertTrue(FieldSpan.ends("World is big.", "Hello there. World is big."))
        assertTrue(FieldSpan.ends("第二句", "第一句．第二句"))
        assertFalse(FieldSpan.ends("orld is big.", "Hello there. World is big."))
        assertTrue(FieldSpan.starts("Hello there. ", "Hello there. World is big."))
    }

    // MARK: 0.99 复审 PR #274（S1、S2、S10）

    /** S1：「好的，好的」选中第一个「好的」改写，取消选中点到句末再替换：对不上。 */
    @Test
    fun selectionSpanChecksTextBeforeIt() {
        val first = FieldSpan.written("好的", before = Edge.Text(""))
        assertFalse(first.matches("好的，好的", ""))
        assertTrue(first.matches("好的", "，好的"))
        val second = FieldSpan.written("好的", before = Edge.knownBefore("好的，"))
        assertFalse(second.matches("好的", "，好的"))
        assertTrue(second.matches("好的，好的", ""))
        val written = FieldSpan.written("收到", before = Edge.knownBefore("好的，"))
        assertTrue(written.matches("好的，收到", ""))
        assertFalse(written.matches("收到", "，好的，收到"))
    }

    /** S2：整段替换以后回车再打一遍同样的字：改完以后经键盘打过字（净字数不为 0）就不认 Stop，撤销灰。 */
    @Test
    fun undoNotAcceptedAfterRetypingSameText() {
        val around = Around(Edge.Stop, Edge.Text(""))
        assertFalse(FieldSpan.caretFollows("改好的", around, "改好的", "", "", typed = true))
        assertFalse(FieldSpan.caretFollows("改好的", around, "改好的\n别的\n改好的", "", "", typed = true))
        assertTrue(FieldSpan.caretFollows("改好的", around, "改好的", "", "", typed = false))
        val known = Around("前文。", "")
        assertTrue(FieldSpan.caretFollows("改好的", known, "前文。改好的", "", "", typed = true))
        assertFalse(FieldSpan.caretFollows("改好的", known, "前文。改好的\n改好的", "", "", typed = true))
        val unknown = Around(Edge.Unknown, Edge.Text(""))
        assertFalse(FieldSpan.caretFollows("改好的", unknown, "改好的", "", "", typed = true))
        val span = FieldSpan.of("改好的", "", longText = false)
        assertTrue(span.matches("改好的", ""))
        assertFalse(span.matches("改好的", "", typed = true))
    }

    // MARK: 0.99 复审 PR #276（U1、U2）

    /** U1：选中第二个「好的」改写，取消选中、点到第一个后面再替换：看不到前面是不是「好的。」，不算对上。 */
    @Test
    fun selectionSpanNeedsTextBeforeVisible() {
        val period = FieldSpan.written("好的", before = Edge.knownBefore("好的。"))
        assertFalse(period.matches("好的", "。好的"))
        assertTrue(period.matches("好的。好的", ""))
        val newline = FieldSpan.written("好的", before = Edge.knownBefore("好的\n"))
        assertFalse(newline.matches("好的", "\n好的"))
        assertTrue(newline.matches("好的\n好的", ""))
        val multi = FieldSpan.written("第一段。第二句。", before = Edge.knownBefore("开头。"))
        assertFalse(multi.matches("第二句。", ""))
        assertTrue(follows("第一段。\n第二段。", Around("开头。", ""), "第二段。", ""))
    }

    /** U2：插入以后回车再打一遍同样的字：改完又打过字时要原样看到「前面的字 + 那段」。 */
    @Test
    fun undoAfterRetypingWithKnownTextBefore() {
        val start = Around("", "")
        assertFalse(FieldSpan.caretFollows("改好的", start, "改好的", "", "", typed = true))
        assertTrue(FieldSpan.caretFollows("改好的", start, "改好的", "", "", typed = false))
        val known = Around("前文。", "")
        assertFalse(FieldSpan.caretFollows("改好的", known, "改好的", "", "", typed = true))
        assertFalse(FieldSpan.caretFollows("改好的", known, "前文。改好的\n改好的", "", "", typed = true))
        assertTrue(FieldSpan.caretFollows("改好的", known, "很早的。前文。改好的", "", "", typed = true))
        assertFalse(FieldSpan.caretFollows("改好的", known, "文。改好的", "", "", typed = true))
    }

    /** #277 W3：选中得到的段（光标后核对不了）要原样看到「前面的字 + 那段」，截在句末、换行后都不算。 */
    @Test
    fun selectionSpanNeedsWholeTextBefore() {
        val third = FieldSpan.written("好的", before = Edge.knownBefore("好的。好的。"))
        assertFalse(third.matches("好的。好的", "。好的"))
        assertTrue(third.matches("好的。好的。好的", ""))
        val lines = FieldSpan.written("收到", before = Edge.knownBefore("收到\n收到\n"))
        assertFalse(lines.matches("收到\n收到", "\n收到"))
        assertTrue(lines.matches("收到\n收到\n收到", ""))
        val start = FieldSpan.written("收到\n收到", before = Edge.Text(""))
        assertFalse(start.matches("收到", "\n收到"))
        assertTrue(start.matches("收到\n收到", ""))
    }

    /** #277 W4：撤销、重做能核对光标后，系统这次只给本句、本段时照旧容忍截短。 */
    @Test
    fun undoStillToleratesTruncatedBefore() {
        assertTrue(follows("插入的。", Around("前一句。", ""), "插入的。", ""))
        val paragraph = Around("上一段\n", "")
        assertTrue(follows("新一段", paragraph, "新一段", ""))
        assertFalse(FieldSpan.caretFollows("新一段", paragraph, "新一段", "", "", typed = true))
    }

    /** S10：截在英文句号和后面的空格之间（「.|␣」）也算句末。 */
    @Test
    fun cutBetweenPeriodAndSpaceCountsAsSentenceEnd() {
        assertTrue(FieldSpan.ends(" World is big.", "Hello there. World is big."))
        assertTrue(FieldSpan.starts("Hello there.", "Hello there. World is big."))
        assertFalse(FieldSpan.ends("14 apples", "About 3.14 apples"))
        assertFalse(FieldSpan.starts("About 3.", "About 3.14 apples"))
    }

    /**
     * 安卓才有的：系统按 UTF-16 截光标前后，可能把表情切成半个。核对不能越界，切开的那截照「给短了」算。
     */
    @Test
    fun halfEmojiAtCutDoesNotCrash() {
        val tail = "好😀"
        val half = "好" + "😀".substring(0, 1)
        assertFalse(FieldSpan.starts(half, tail))
        assertTrue(FieldSpan.starts("好", "好\n😀"))
    }

    @Test
    fun recentKeepsTwenty() {
        val store = MemoryAiStore()
        repeat(25) { UsageStats.record(store, UsageStats.Request(ms = it, ok = true), answer = false) }
        val list = UsageStats.recent(store, answer = false)
        assertEquals(20, list.size)
        assertEquals(5, list.first().ms)
        assertTrue(UsageStats.recent(store, answer = true).isEmpty())
    }
}

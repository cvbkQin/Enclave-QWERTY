package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.ime.DeletedCandidate
import cn.enclavekb.enclave.ime.InputOutput
import cn.enclavekb.enclave.ime.KeyAction
import cn.enclavekb.enclave.ime.ShiftState
import cn.enclavekb.enclave.logic.engine.PendingCorrection
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardModelTest {
    private class Platform : KeyboardPlatform {
        override var keyPopup = true
        var clipboardChecks = 0
        override val quick = object : QuickSource by QuickSource.None {
            override fun peek(): ClipPeek? { clipboardChecks++; return null }
            override fun readText(): String? { clipboardChecks++; return null }
        }
        val prefs = HashMap<String, String>()
        /** 排了但不跑的定时任务（要跑的测试自己调）。 */
        val scheduled = ArrayList<Pair<Long, () -> Unit>>()
        override val scheduler = Scheduler { delay, block -> scheduled += delay to block; Cancellable { } }
        override fun feedback(kind: FeedbackKind) {}
        override fun getString(key: String) = prefs[key]
        override fun putString(key: String, value: String) { prefs[key] = value }
        override fun textWidth(text: String, fontSize: Float) = text.length * fontSize
        override fun emojiCatalog() = emptyList<EmojiData.Section>()
    }

    private class Output : KeyboardOutput {
        val sent = ArrayList<KeyAction>()
        val committed = ArrayList<String>()
        val pinned = ArrayList<String>()
        val removed = ArrayList<String>()
        override fun send(action: KeyAction) { sent += action }
        override fun pinCommonWord(word: String) { pinned += word }
        override fun removeCommonWord(word: String) { removed += word }
        override fun commitText(text: String) { committed += text }
        override fun moveCursor(steps: Int) {}
        override fun switchInputMethod() {}
        override fun hideKeyboard() {}
        override fun mic(down: Boolean) {}
        override fun openApp() {}
    }

    private val platform = Platform()
    private val output = Output()
    private val model = KeyboardModel(platform, output).apply { keysWidth = 384f }

    @Test
    fun settingsChangedInAppApplyOnNextStart() {
        // App 的设置页写 settings.v1，键盘下次弹出时跟上（12-07 真机：App 里选九宫格键盘不变）。
        assertEquals(KeyboardLayoutSetting.QWERTY, model.layoutSetting)
        platform.prefs[KeyboardModel.PREF_LAYOUT] = "nineKey"
        platform.prefs[KeyboardModel.PREF_DISPLAY] = "side"
        platform.prefs[KeyboardModel.PREF_QUICK_PUNCT] = "left"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT, restarting = true)
        assertEquals(KeyboardLayoutSetting.QWERTY, model.layoutSetting)
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertEquals(KeyboardLayoutSetting.NINE_KEY, model.layoutSetting)
        assertEquals(PinyinDisplay.SIDE, model.pinyinDisplay)
        assertEquals(QuickPunctSide.LEFT, model.quickPunctSide)
        assertTrue(model.showsNineKey)
    }

    @Test
    fun inputLanguageAppliedOnStart() {
        // iOS applyInputLanguage：英文为主每次弹出从英文开始，中/英键照常能切。
        platform.prefs[KeyboardModel.PREF_INPUT_LANGUAGE] = "englishFirst"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertFalse(model.chinese)
        model.perform(KeyKind.ToggleChinese)
        assertTrue(model.chinese)
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertFalse(model.chinese)
        // 改回中文：切回中文一次。
        platform.prefs[KeyboardModel.PREF_INPUT_LANGUAGE] = "chinese"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertTrue(model.chinese)
        model.perform(KeyKind.ToggleChinese)
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertFalse("中文为主时保持上次的中英", model.chinese)
    }

    @Test
    fun englishOnlyHasNoChinese() {
        platform.prefs[KeyboardModel.PREF_INPUT_LANGUAGE] = "englishOnly"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertFalse(model.chinese)
        model.perform(KeyKind.ToggleChinese)
        assertFalse(model.chinese)
        val ids = model.layout.keys.map { it.id }
        assertTrue("中/英键换成逗号：$ids", "comma" in ids && "chinese" !in ids)
        assertFalse("没有「，。」键：$ids", "quickPunct" in ids)
        // 邮箱框出来以后也不切回中文。
        model.startInput(HostField.EMAIL, HostReturn.DEFAULT)
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertFalse(model.chinese)
    }

    @Test
    fun touchContextFollowsIos() {
        // iOS pinyinContextForTouch / touchDoublePinyin：中文字母页、没按 Shift 才看拼音；双拼按方案算，九宫格不按双拼。
        assertTrue(model.touchUsesPinyin)
        assertEquals(null, model.touchDoublePinyin)
        model.doublePinyin = DoublePinyin.FLYPY
        assertEquals(DoublePinyin.FLYPY, model.touchDoublePinyin)
        assertTrue(model.touchUsesPinyin)
        model.doublePinyinMixFull = true
        assertFalse("双拼也认全拼时只按手指习惯", model.touchUsesPinyin)
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        assertEquals(null, model.touchDoublePinyin)
        assertTrue(model.touchUsesPinyin)
        model.setLayout(KeyboardLayoutSetting.QWERTY)
        model.doublePinyinMixFull = false
        model.shift = ShiftState.ONCE
        assertFalse(model.touchUsesPinyin)
        model.shift = ShiftState.OFF
        model.switchLayer(KeyLayer.NUMBERS)
        assertFalse(model.touchUsesPinyin)
    }

    @Test
    fun doublePinyinKeyHints() {
        // iOS keyHintScheme：全拼、九宫格、英文、Shift、数字页都不写提示；固定档一直是 All。
        assertEquals(null, model.keyHintScheme)
        model.doublePinyin = DoublePinyin.FLYPY
        assertEquals(DoublePinyin.FLYPY, model.keyHintScheme)
        assertEquals(DoublePinyin.HintPhase.All, model.keyHintPhase)
        model.shift = ShiftState.ONCE
        assertEquals(null, model.keyHintScheme)
        model.shift = ShiftState.OFF
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        assertEquals(null, model.keyHintScheme)
        model.setLayout(KeyboardLayoutSetting.QWERTY)
        // 「跟着按键变」：没在拼是该按声母；按了一个键该按韵母；配成一对又回到声母。
        platform.prefs[KeyboardModel.PREF_HINT_MODE] = "dynamic"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertEquals(DoublePinyin.HintPhase.Initial, model.keyHintPhase)
        model.apply(InputOutput(preedit = "n", candidates = listOf("你"), raw = "n"))
        assertEquals(DoublePinyin.HintPhase.Final('n'), model.keyHintPhase)
        model.apply(InputOutput(preedit = "ni", candidates = listOf("你"), raw = "ni"))
        assertEquals(DoublePinyin.HintPhase.Initial, model.keyHintPhase)
        // 分段选过「你」之后，从选过的那段后面算。
        model.apply(InputOutput(preedit = "你 h", candidates = listOf("好"), raw = "nih", selected = "2\t你"))
        assertEquals(DoublePinyin.HintPhase.Final('h'), model.keyHintPhase)
        platform.prefs[KeyboardModel.PREF_HINT_MODE] = "off"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertEquals(null, model.keyHintScheme)
    }

    @Test
    fun doublePinyinPractice() {
        // 07-4（iOS practiceActive）：App 的练习框里，双拼全键盘中文才算练习；提示按框里已经按对的键走。
        platform.prefs[KeyboardModel.PREF_HINT_MODE] = "dynamic"
        model.startInput(HostField.TEXT, HostReturn.GO)
        model.practiceField = true
        assertFalse("全拼不算练习", model.practiceActive)
        model.doublePinyin = DoublePinyin.FLYPY
        assertTrue(model.practiceActive)
        assertEquals(DoublePinyin.HintPhase.Initial, model.keyHintPhase)
        model.practiceTyped = "l"
        assertEquals(DoublePinyin.HintPhase.Final('l'), model.keyHintPhase)
        // 老按错的韵母：「跟着按键变」时排前、写深；固定档不分轻重。
        model.doublePinyinWeakUnits = setOf("iang")
        assertEquals(setOf("iang"), model.keyHintWeak)
        platform.prefs[KeyboardModel.PREF_HINT_MODE] = "fixed"
        model.startInput(HostField.TEXT, HostReturn.GO, restarting = true)
        model.reloadSettings()
        assertEquals(DoublePinyin.HintPhase.All, model.keyHintPhase)
        assertEquals(emptySet<String>(), model.keyHintWeak)
        // 英文、九宫格、在拼、框里多于两个字都不算。
        model.perform(KeyKind.ToggleChinese)
        assertFalse(model.practiceActive)
        model.perform(KeyKind.ToggleChinese)
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        assertFalse(model.practiceActive)
        model.setLayout(KeyboardLayoutSetting.QWERTY)
        model.practiceTyped = "abc"
        assertFalse(model.practiceActive)
        model.practiceTyped = ""
        model.apply(InputOutput(preedit = "n", candidates = listOf("你"), raw = "n"))
        assertFalse(model.practiceActive)
        model.apply(InputOutput())
        assertTrue(model.practiceActive)
        model.practiceField = false
        assertFalse(model.practiceActive)
    }

    @Test
    fun doublePinyinCommitFullPinyin() {
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "nihao"))
        assertFalse("全拼时拼音行不能点", model.canCommitFullPinyin)
        model.doublePinyin = DoublePinyin.FLYPY
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "nihc"))
        assertTrue(model.canCommitFullPinyin)
        // 第一次组字说一次，之后不再说。
        assertTrue(model.showsFullPinyinTip)
        assertEquals("1", platform.prefs[KeyboardModel.PREF_FULL_PINYIN_TIP])
        model.commitFullPinyin()
        assertFalse(model.showsFullPinyinTip)
        assertEquals(KeyAction.ClearComposition, output.sent.last())
        assertEquals("nihao", output.committed.last())
        model.apply(InputOutput())
        model.apply(InputOutput(preedit = "你 hao", candidates = listOf("好"), raw = "nihc", selected = "2\t你"))
        assertFalse(model.showsFullPinyinTip)
        model.commitFullPinyin()
        assertEquals("分段选过的字原样带上", "你hao", output.committed.last())
        // 双拼的按键串没有别的切法（iOS pinyinSegmentations）：横屏的拼音键点了上屏全拼，不按全拼切法重输按键。
        model.apply(InputOutput(preedit = "xi an", candidates = listOf("西安"), raw = "xijj"))
        assertEquals(emptyList<String>(), model.pinyinSegmentations)
        assertTrue(model.canCommitFullPinyin)
        model.doublePinyin = null
        model.apply(InputOutput(preedit = "xi an", candidates = listOf("西安"), raw = "xian"))
        assertTrue("全拼照旧有切法", model.pinyinSegmentations.size > 1)
        model.doublePinyin = DoublePinyin.FLYPY
        // 只剩选过的字、没有拼音字母时不能点。
        model.apply(InputOutput(preedit = "你好", candidates = listOf("你好"), raw = "nihc", selected = "4\t你好"))
        assertFalse(model.canCommitFullPinyin)
    }

    @Test
    fun nineKeyChoosePinyin() {
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        assertEquals(KeyAction.Schema(true), output.sent.last())
        assertEquals("nineKey", platform.prefs[KeyboardModel.PREF_LAYOUT])
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "64426"))
        assertEquals("ni", model.pinyinOptions.first())
        model.choosePinyin("ni")
        assertEquals(KeyAction.ReplaceInput("ni'426"), output.sent.last())
        // 选过拼音之后接着选第二个字的读法。
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "ni'426"))
        assertEquals("hao", model.pinyinOptions.first())
        model.choosePinyin("hao")
        assertEquals(KeyAction.ReplaceInput("ni'hao"), output.sent.last())
    }

    @Test
    fun nineKeySelectionsKept() {
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        model.apply(InputOutput(preedit = "你 hao", candidates = listOf("好"), raw = "64426", selected = "2\t你"))
        assertEquals("你", model.selectedWords)
        model.choosePinyin("hao")
        assertEquals(KeyAction.ReplaceInput("64'hao"), output.sent.last())
    }

    /**
     * 九宫格拼音行最左边只写按了的键，和回车上屏的一样（iOS bug #60）：按一下 4、划出 G 都是 g，不是首选的整拼 gao；
     * 按全了是整拼；分段选过的字原样留着。全键盘照旧是引擎的拼写。
     */
    @Test
    fun nineKeyPinyinRowShowsTypedKeys() {
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        model.apply(InputOutput(preedit = "gao", candidates = listOf("高"), raw = "4"))
        assertEquals("g", model.shownPinyin)
        model.apply(InputOutput(preedit = "gao", candidates = listOf("高"), raw = "g"))
        assertEquals("g", model.shownPinyin)
        model.apply(InputOutput(preedit = "gao", candidates = listOf("高"), raw = "426"))
        assertEquals("gao", model.shownPinyin)
        model.apply(InputOutput(preedit = "你 hao", candidates = listOf("好"), raw = "644", selected = "2\t你"))
        assertEquals("你 h", model.shownPinyin)
        model.setLayout(KeyboardLayoutSetting.QWERTY)
        model.apply(InputOutput(preedit = "gao", candidates = listOf("高"), raw = "g"))
        assertEquals("gao", model.shownPinyin)
    }

    @Test
    fun shiftOnceThenOffAndDoubleTapLocks() {
        var now = 0L
        model.clock = { now }
        model.perform(KeyKind.Shift)
        assertEquals(ShiftState.ONCE, model.shift)
        model.perform(KeyKind.Letter("a"))
        assertEquals(KeyAction.Letter('A'), output.sent.last())
        assertEquals(ShiftState.OFF, model.shift)
        now = 1000
        model.perform(KeyKind.Shift)
        now = 1200
        model.perform(KeyKind.Shift)
        assertEquals(ShiftState.LOCKED, model.shift)
        model.perform(KeyKind.Letter("b"))
        assertEquals(ShiftState.LOCKED, model.shift)
    }

    @Test
    fun nineKeyPunctCycles() {
        var now = 0L
        model.clock = { now }
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        model.perform(KeyKind.Nine("'"))
        now = 300
        model.perform(KeyKind.Nine("'"))
        assertEquals(listOf("，", "。"), output.committed)
        assertTrue(KeyAction.Backspace in output.sent)
        // 隔了 0.8 秒以上（iOS cyclePunctuation）：重新从「，」开始。
        now = 1_200
        model.perform(KeyKind.Nine("'"))
        assertEquals(listOf("，", "。", "，"), output.committed)
    }

    @Test
    fun fieldTypesSwitchPages() {
        model.startInput(HostField.NUMBER, HostReturn.DONE)
        assertEquals(KeyLayer.DIGITS, model.layer)
        assertTrue(model.nineGrid)
        model.startInput(HostField.EMAIL, HostReturn.SEND)
        assertFalse(model.chinese)
        assertEquals(KeyLayer.LETTERS, model.layer)
        assertEquals("send", model.returnLook.title)
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertTrue(model.chinese)
        assertEquals(null, model.returnLook.title)
    }

    @Test
    fun restartSameFieldKeepsQuickPanel() {
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        model.openQuickPanel()
        assertEquals(KeysPanel.QUICK, model.panel)
        // 宿主对同一个框 restartInput：面板留着。
        model.startInput(HostField.TEXT, HostReturn.DEFAULT, restarting = true)
        assertEquals(KeysPanel.QUICK, model.panel)
        // 框的类型变了（比如变成密码框）：收起。
        model.startInput(HostField.PASSWORD, HostReturn.DEFAULT, restarting = true)
        assertEquals(null, model.panel)
        // 换了一个框（不是 restarting）：收起。
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        model.openQuickPanel()
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertEquals(null, model.panel)
    }

    @Test
    fun quickPunctAndAlternates() {
        val layout = model.layout
        val punct = layout.keys.first { it.id == "quickPunct" }
        assertTrue(model.showPopup(punct, punct.cap.midX, punct.cap.midY, held = true))
        assertTrue(model.popup is KeyPopup.Alternates)
        model.commitPopup()
        assertEquals(KeyAction.Punct("，", "，"), output.sent.last())
        // 往上划：十字只有上，打句号。
        assertTrue(model.showPopup(punct, punct.cap.midX, punct.cap.midY, held = false))
        model.movePopup(punct.cap.midX, punct.cap.midY - 40)
        model.commitPopup()
        assertEquals(KeyAction.Punct("。", "。"), output.sent.last())
    }

    /** 数字、符号页打完空格回到字母；九宫格的数字键盘留着（iOS spaceKey，07-4）。 */
    @Test
    fun spaceReturnsToLettersFromNumbersAndSymbols() {
        model.switchLayer(KeyLayer.NUMBERS)
        model.perform(KeyKind.Space)
        assertEquals(KeyLayer.LETTERS, model.layer)
        assertEquals(KeyAction.Space, output.sent.last())
        model.switchLayer(KeyLayer.SYMBOLS)
        model.perform(KeyKind.Space)
        assertEquals(KeyLayer.LETTERS, model.layer)
        model.switchLayer(KeyLayer.DIGITS)
        model.perform(KeyKind.Space)
        assertEquals(KeyLayer.DIGITS, model.layer)
    }

    /** 九宫格拼音栏：一样长的读法按最常用的词排，长的在前、单个字母在最后（iOS rankedByLikelihood，07-4）。 */
    @Test
    fun nineKeyPinyinOptionsRankedByLikelihood() {
        val costs = mapOf("hao" to 1.0, "gan" to 2.0, "ha" to 3.0)
        val ranked = object : KeyboardPlatform by platform {
            override fun syllableCost(syllable: String) = costs[syllable]
        }
        platform.prefs[KeyboardModel.PREF_LAYOUT] = "nineKey"
        val nine = KeyboardModel(ranked, output).apply { keysWidth = 384f }
        nine.startInput(HostField.TEXT, HostReturn.DEFAULT)
        nine.apply(InputOutput(preedit = "426", candidates = listOf("好"), raw = "426"))
        val options = nine.pinyinOptions
        assertEquals(listOf("hao", "gan", "gao", "han"), options.take(4))
        assertEquals(listOf("ha", "ga"), options.drop(4).take(2))
        assertEquals(listOf("g", "h", "i"), options.takeLast(3))
    }

    /** 退回分段选的词不算一步选择（删除不去撤它），选拼音算（07-4）。 */
    @Test
    fun unselectIsNotAChoiceStep() {
        platform.prefs[KeyboardModel.PREF_LAYOUT] = "nineKey"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        model.apply(InputOutput(preedit = "你hao", candidates = listOf("好"), raw = "64426", selected = "2\t你"))
        model.unselectLastWord()
        assertEquals(KeyAction.ReplaceInput("64426", keep = 0, choice = false), output.sent.last())
        model.choosePinyin("hao")
        assertTrue((output.sent.last() as KeyAction.ReplaceInput).choice)
    }

    /** 英文不用拼音引擎，弹出时不换方案（bug #35）；切回中文才按布局换。 */
    @Test
    fun englishDoesNotSwitchSchema() {
        platform.prefs[KeyboardModel.PREF_LAYOUT] = "nineKey"
        platform.prefs[KeyboardModel.PREF_INPUT_LANGUAGE] = "englishFirst"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertFalse(model.chinese)
        model.syncSchema()
        assertTrue(output.sent.none { it is KeyAction.Schema })
        model.perform(KeyKind.ToggleChinese)
        assertEquals(KeyAction.Schema(true), output.sent.last())
    }

    /** 长按「中/英」弹出菜单、没选就松手：什么都不做（同 iOS），不当成点了一下。 */
    @Test
    fun layoutMenuReleasedWithoutChoiceDoesNothing() {
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        assertTrue(model.showLayoutMenu(model.layout.keys.first { it.id == "chinese" }))
        model.commitPopup()
        assertTrue(model.chinese)
        assertEquals(null, model.popup)
    }

    /**
     * 候选长按（iOS CL1–CL4）：拼音候选「删除 | 置顶」，没有汉字的只有「删除」，常用词只有「从常用词移除」，
     * 填了简码的常用语不弹；气泡开着时点候选只关气泡；删了换成 3 秒撤销条，按键就收掉。
     */
    @Test
    fun candidateLongPressMenu() {
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        model.commonWordTexts = setOf("飞地", "北京市朝阳区")
        model.removableWords = setOf("飞地")
        model.apply(InputOutput(preedit = "ni", candidates = listOf("你", "ni", "飞地", "北京市朝阳区"), raw = "ni"))
        model.showCandidateMenu(0, 10f)
        assertEquals(listOf(CandidateMenuAction.DELETE, CandidateMenuAction.PIN), model.candidateMenu?.actions)
        model.showCandidateMenu(1, 10f)
        assertEquals(listOf(CandidateMenuAction.DELETE), model.candidateMenu?.actions)
        model.showCandidateMenu(2, 10f)
        assertEquals(listOf(CandidateMenuAction.REMOVE_COMMON), model.candidateMenu?.actions)
        model.dismissCandidateMenu()
        model.showCandidateMenu(3, 10f)
        assertNull(model.candidateMenu)

        model.showCandidateMenu(0, 10f)
        val sent = output.sent.size
        model.selectCandidate(1)
        assertNull(model.candidateMenu)
        assertEquals(sent, output.sent.size)

        model.showCandidateMenu(2, 10f)
        model.performCandidateMenu(CandidateMenuAction.REMOVE_COMMON)
        assertEquals(listOf("飞地"), output.removed)
        model.showCandidateMenu(0, 10f)
        model.performCandidateMenu(CandidateMenuAction.PIN)
        assertEquals(listOf("你"), output.pinned)

        model.showCandidateMenu(0, 10f)
        model.performCandidateMenu(CandidateMenuAction.DELETE)
        assertEquals(KeyAction.DeleteCandidate(0, "你"), output.sent.last())
        assertNull(model.candidateMenu)
        val deleted = DeletedCandidate("你", "你", "ni", restored = true)
        model.apply(InputOutput(preedit = "ni", candidates = listOf("呢", "你"), raw = "ni", deleted = deleted))
        assertEquals(deleted, model.candidateUndo)
        model.undoCandidateDelete()
        assertEquals(KeyAction.RestoreCandidate("你", "ni"), output.sent.last())
        assertNull(model.candidateUndo)

        // 3 秒到了收掉；没到时按键也收掉。
        model.apply(InputOutput(preedit = "ni", candidates = listOf("呢", "你"), raw = "ni", deleted = deleted))
        platform.scheduled.last { it.first == KeyboardModel.CANDIDATE_UNDO_MS }.second()
        assertNull(model.candidateUndo)
        model.apply(InputOutput(preedit = "ni", candidates = listOf("呢", "你"), raw = "ni", deleted = deleted))
        model.perform(KeyKind.Letter("a"))
        assertNull(model.candidateUndo)
    }

    /**
     * 拼音行上的纠正读法（iOS correctedReading，0.94 纠错显示规格）：全键盘插进切法（拼不成时排第一），改过的字母标出来；
     * 九宫格读法对得上数字才列；双拼标出改过的键所在的整个音节，灰字写「v 改成 c」；点了按改过的串重输。
     */
    @Test
    fun correctedReadingInPinyinRow() {
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        model.apply(InputOutput(preedit = "ni hoa", candidates = listOf("你好", "你"), raw = "nihoa",
            correction = PendingCorrection("nihoa", "nihao", 1, "ni hao")))
        assertEquals(CorrectedReading("ni'hao", setOf(4, 5), 1), model.correctedReading)
        assertEquals("ni'hao", model.pinyinRowSegmentations.first())
        assertEquals(CorrectionNote.Swapped, model.correctionNote)
        model.chooseCorrectedReading("ni'hao")
        assertEquals(KeyAction.ReplaceInput("ni'hao", keep = 0), output.sent.last())

        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "64436",
            correction = PendingCorrection("64436", "64426", 1, "ni hao")))
        assertEquals(CorrectedReading("ni'hao", setOf(4), 1), model.correctedReading)
        assertEquals(CorrectionNote.Typo('3', '2'), model.correctionNote)
        // 读法拼回数字对不上：不列。
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "64436",
            correction = PendingCorrection("64436", "64436", 1, "ni hao")))
        assertNull(model.correctedReading)

        model.setLayout(KeyboardLayoutSetting.QWERTY)
        model.doublePinyin = DoublePinyin.FLYPY
        model.apply(InputOutput(preedit = "ni hao", candidates = listOf("你好"), raw = "nihv",
            correction = PendingCorrection("nihv", "nihc", 1, "ni hao")))
        assertEquals(CorrectedReading("ni'hao", setOf(3, 4, 5), 1), model.correctedReading)
        assertTrue(model.doublePinyinCorrection != null)
        assertEquals(setOf(3), KeyboardModel.typedChangedKeys(model.doublePinyinCorrection!!))
        model.chooseCorrectedReading("ni'hao")
        assertEquals(KeyAction.ReplaceInput("nihc", keep = 0), output.sent.last())
    }

    @Test fun quickEntryCancelsOldTapsAndDismissesPredictionsWithoutSelecting() {
        val old = model.quickGeneration
        model.pendingKeys(true)
        assertFalse(model.showsQuickEntry)
        model.apply(InputOutput(preedit = "ke"))
        model.pendingKeys(false)
        assertFalse(model.showsQuickEntry)
        model.apply(InputOutput())
        model.toggleQuickEntry(old, false)
        assertNull(model.panel)
        val previous = model.quickGeneration
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        model.toggleQuickEntry(previous, false)
        assertNull(model.panel)
        model.apply(InputOutput(candidates = listOf("示例"), isPrediction = true))
        assertFalse(model.showsQuickEntry)
        model.toggleQuickEntry(model.quickGeneration, false)
        assertNull(model.panel)
        assertEquals(listOf("示例"), model.predictions)
        // T153：有联想时由右端 × 收起，回到工具栏后才能重新点入口。
        model.dismissPredictions()
        model.toggleQuickEntry(model.quickGeneration, false)
        assertEquals(KeysPanel.QUICK, model.panel)
        assertTrue(model.predictions.isEmpty())
        assertEquals(KeyAction.DismissPredictions, output.sent.last())
        assertTrue(output.committed.isEmpty())
        model.toggleQuickEntry(model.quickGeneration, true)
        assertNull(model.panel)
    }

    @Test fun predictionsInvalidateHeldEntryEvenIfTheToolbarReturnsBeforeRelease() {
        for (open in listOf(false, true)) {
            if (open) model.openQuickPanel()
            val before = model.quickGeneration
            val checks = platform.clipboardChecks
            val actions = output.sent.toList()
            val panel = model.panel
            // 英文直接更新；同一帧内由空变为补全、下一词，再清空。
            model.predictions = listOf("example")
            assertFalse(model.showsQuickEntry)
            model.predictions = listOf("next")
            assertFalse(model.showsQuickEntry)
            model.predictions = emptyList()
            assertTrue(model.showsQuickEntry)
            model.toggleQuickEntry(before, open)
            assertEquals(panel, model.panel)
            assertEquals(checks, platform.clipboardChecks)
            assertEquals(actions, output.sent)
            assertTrue(output.committed.isEmpty())
            model.toggleQuickEntry(model.quickGeneration, open)
            assertEquals(if (open) null else KeysPanel.QUICK, model.panel)
            model.closePanel()
        }
    }

    @Test fun partsEntryKeepsEveryOriginalUOptionAndUsesSameGeometry() {
        model.partsTable = cn.enclavekb.enclave.logic.engine.CharacterPartsTable(byteArrayOf())
        model.doublePinyin = DoublePinyin.FLYPY
        for (width in listOf(272.6f, 312.6f, 367.6f, 404.6f)) {
            model.keysWidth = width
            val key = model.layout.keys.single { (it.kind as? KeyKind.Letter)?.letter == "u" }
            assertTrue(model.showPopup(key, key.cap.midX, key.cap.midY, true))
            val popup = (model.popup as KeyPopup.Alternates).popup
            assertEquals(listOf("ü", "ù", "ǔ", "ú", "ū", "u", "7", "拆"), popup.options)
            assertTrue(popup.minX >= 3.99f && popup.frame.maxX <= width - 3.99f)
            assertEquals(5, popup.index(key.cap.midX))
            assertEquals(6, popup.index(key.cap.midX + popup.cellWidth))
            model.movePopup(key.cap.midX + 2 * popup.cellWidth, key.cap.midY)
            model.commitPopup()
            assertTrue(model.inParts)
            model.perform(KeyKind.Return)
        }
        model.practiceField = true
        assertFalse(model.canStartParts)
    }

    @Test fun repeatedDeleteCannotConsumeTheNextFingersNewCode() {
        for (nine in listOf(true, false)) for (reset in listOf(false, true)) {
            val clock = Platform()
            val sink = Output()
            val keyboard = KeyboardModel(clock, sink).apply {
                keysWidth = 375f
                if (nine) setLayout(KeyboardLayoutSetting.NINE_KEY) else doublePinyin = DoublePinyin.FLYPY
                partsTable = cn.enclavekb.enclave.logic.engine.CharacterPartsTable(byteArrayOf())
            }
            fun down(pointer: Long, kind: KeyKind, time: Long) {
                val key = keyboard.layout.keys.first { it.kind == kind }
                keyboard.touch.down(pointer, key.cap.midX, key.cap.midY, time)
            }
            assertTrue(keyboard.enterParts(keyboard.partsGeneration))
            val previous = if (nine) KeyKind.Nine("5") else KeyKind.Letter("j")
            val next = if (nine) KeyKind.Nine("6") else KeyKind.Letter("k")
            keyboard.perform(previous)
            down(1, KeyKind.Delete, 0)
            val stale = clock.scheduled.last { it.first == TouchTracker.DELETE_DELAY }.second
            if (reset) keyboard.perform(KeyKind.Emoticon)
            down(2, next, 100)
            keyboard.touch.up(2)
            stale()
            val fresh = if (nine) "6" else "k"
            assertEquals(fresh, keyboard.parts?.query?.raw)
            keyboard.touch.up(1)
            repeat(2) { keyboard.perform(previous) }
            down(3, KeyKind.Delete, 500)
            clock.scheduled.last { it.first == TouchTracker.DELETE_DELAY }.second()
            assertEquals(fresh, keyboard.parts?.query?.raw)
            keyboard.touch.up(3)
            down(4, KeyKind.Delete, 1200)
            keyboard.touch.up(4)
            assertEquals("", keyboard.parts?.query?.raw)
            assertTrue(sink.sent.none { it == KeyAction.Backspace || it == KeyAction.Enter })
        }
    }

    @Test fun lateDeleteAndReturnNeverCrossPartsBoundaries() {
        for (event in listOf("exit", "language", "field", "reenter", "held-return", "hold", "ordinary")) {
            val clock = Platform()
            val sink = Output()
            val keyboard = KeyboardModel(clock, sink).apply {
                keysWidth = 375f
                setLayout(KeyboardLayoutSetting.NINE_KEY)
                partsTable = cn.enclavekb.enclave.logic.engine.CharacterPartsTable(byteArrayOf())
            }
            fun down(pointer: Long, kind: KeyKind) {
                val key = keyboard.layout.keys.first { it.kind == kind }
                keyboard.touch.down(pointer, key.cap.midX, key.cap.midY, 0)
            }
            if (event != "ordinary") {
                assertTrue(keyboard.enterParts(keyboard.partsGeneration))
                keyboard.perform(KeyKind.Nine("5"))
            }
            sink.sent.clear()
            if (event == "held-return") {
                down(1, KeyKind.Return)
                keyboard.leaveParts()
            } else {
                down(1, KeyKind.Delete)
                val tick = clock.scheduled.last { it.first == TouchTracker.DELETE_DELAY }.second
                when (event) {
                    "exit", "reenter" -> { down(2, KeyKind.Return); keyboard.touch.up(2) }
                    "language" -> { down(2, KeyKind.ToggleChinese); keyboard.touch.up(2) }
                    "field" -> keyboard.startInput(HostField.TEXT, HostReturn.DEFAULT)
                }
                if (event == "reenter") {
                    assertTrue(keyboard.enterParts(keyboard.partsGeneration))
                    keyboard.perform(KeyKind.Nine("6"))
                }
                // 故意交付已取消的闹钟。即便迟到也不得影响下一输入框或新一轮查字。
                tick()
                if (event == "ordinary" || event == "hold") clock.scheduled.last { it.first == 100L }.second()
                if (event == "reenter") assertEquals("6", keyboard.parts?.query?.raw)
            }
            keyboard.touch.up(1)
            assertEquals(event, if (event == "ordinary") 3 else 0, sink.sent.count { it == KeyAction.Backspace })
            assertFalse(KeyAction.Enter in sink.sent)
            keyboard.leaveParts()
            val old = sink.sent.size
            down(3, KeyKind.Delete)
            keyboard.touch.up(3)
            assertEquals(old + 1, sink.sent.size)
            assertEquals(KeyAction.Backspace, sink.sent.last())
        }
    }

    @Test fun ninePartsFlickHeldDeleteAndStaleChoice() {
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        model.partsTable = cn.enclavekb.enclave.logic.engine.CharacterPartsTable(
            "6868\t林\tlin\tmu mu\t木 木\t10\t3\n".toByteArray())
        val key = model.layout.keys.single { (it.kind as? KeyKind.Nine)?.digit == "8" }
        val x = key.cap.midX
        val y = key.cap.midY
        val count = output.sent.size
        model.touch.down(1L, x, y, 100)
        model.touch.move(1L, x, y + 50f, 150)
        val options = (model.popup as KeyPopup.Cross).popup.options
        assertEquals(listOf("T","U","V","拆"), CrossDirection.entries.map { options[it]?.uppercase() })
        model.touch.move(1L, x, y, 170)
        model.touch.up(1L)
        assertFalse(model.inParts)
        model.touch.down(2L, x, y, 200)
        model.touch.move(2L, x, y + 50f, 250)
        model.touch.up(2L)
        assertTrue(model.inParts)
        assertFalse(model.showsQuickEntry)
        "6868".forEach { model.perform(KeyKind.Nine(it.toString())) }
        val old = checkNotNull(model.parts)
        assertEquals("林", old.hits.single().word)
        val delete = model.layout.keys.single { it.kind == KeyKind.Delete }
        model.keyPressed(delete, false)
        repeat(8) { model.perform(KeyKind.Delete) }
        model.keyReleased(delete.id)
        assertTrue(model.inParts && model.parts?.query?.raw == "")
        assertFalse(model.commitPart(old, old.hits.single()))
        model.perform(KeyKind.Delete)
        assertFalse(model.inParts)
        assertEquals(count, output.sent.size)
    }

    @Test fun pagingKeepsTheSameInlinePartButOldInputCannotCommit() {
        model.partsTable = cn.enclavekb.enclave.logic.engine.CharacterPartsTable(
            "6264\t糜\tmi\tma mi\t麻 米\t588\t3\n".toByteArray())
        val first = InputOutput(preedit = "umami", candidates = listOf("umami"), raw = "umami",
            batch = 8, english = setOf(0), partPrefix = true)
        model.apply(first)
        val old = checkNotNull(model.parts)
        val hit = old.hits.single()
        val epoch = model.partsGeneration
        model.apply(first.copy(candidates = listOf("umami", "测试")))
        assertTrue(model.commitPart(old, hit))
        assertEquals(epoch, model.partsGeneration)
        val sent = output.sent.single() as KeyAction.CommitPart
        assertTrue(model.acceptsPart(sent))
        model.apply(first.copy(batch = 9))
        assertFalse(model.commitPart(old, hit))
        assertFalse(model.acceptsPart(sent))
        val next = checkNotNull(model.parts)
        model.apply(first.copy(batch = 9, partPrefix = false))
        assertFalse(model.commitPart(next, hit))
        assertNull(model.parts)
        assertEquals(1, output.sent.size)
    }

    @Test fun oldPredictionCannotBecomeAChineseOrEnglishCandidate() {
        model.apply(InputOutput(candidates = listOf("old"), isPrediction = true, batch = 4))
        val old = model.predictionRevision
        model.selectPrediction(0, old)
        assertEquals(KeyAction.Candidate(0, 4, "old", prediction = true), output.sent.last())
        val count = output.sent.size
        model.apply(InputOutput(preedit = "home", candidates = listOf("home"), raw = "home", batch = 5, english = setOf(0)))
        model.selectPrediction(0, old)
        assertFalse(model.confirmSpelling(4, "home"))
        model.showCandidateMenu(0, 0f)
        assertNull(model.candidateMenu)
        assertEquals(count, output.sent.size)
        model.selectCandidate(0, 5)
        assertEquals(KeyAction.Candidate(0, 5, "home"), output.sent.last())
        assertTrue(model.confirmSpelling(5, "home"))
        assertEquals(KeyAction.ConfirmSpelling(5, "home"), output.sent.last())
    }

    @Test fun candidatesStayInControlThroughCollapseSelectionAndPredictionChanges() {
        for (width in listOf(320f, 375f, 740f)) {
            model.keysWidth = width
            model.landscape = width > 400f
            model.apply(InputOutput(preedit = "ni", candidates = listOf("你", "妮")))
            assertFalse(model.showsQuickEntry)
            model.toggleCandidates()
            assertFalse(model.showsQuickEntry)
            model.toggleCandidates()
            assertFalse(model.showsQuickEntry)
            model.apply(InputOutput(candidates = listOf("好", "们"), isPrediction = true))
            assertFalse(model.showsQuickEntry)
            model.selectPrediction(1)
            assertEquals(KeyAction.Candidate(1), output.sent.last())
            model.apply(InputOutput(candidates = listOf("3"), isPrediction = true))
            assertFalse(model.showsQuickEntry)
            model.dismissPredictions()
            assertEquals(KeyAction.DismissPredictions, output.sent.last())
            assertTrue(model.showsQuickEntry)
        }
    }

    @Test fun englishOnlySuggestionsHideTheEntryOnEveryFullKeyboardLayer() {
        platform.prefs[KeyboardModel.PREF_INPUT_LANGUAGE] = "englishOnly"
        model.startInput(HostField.TEXT, HostReturn.DEFAULT)
        for (layer in listOf(KeyLayer.LETTERS, KeyLayer.NUMBERS, KeyLayer.SYMBOLS)) {
            model.switchLayer(layer)
            assertTrue(model.showsQuickEntry)
            model.predictions = listOf("example")
            assertFalse(model.showsQuickEntry)
            model.predictions = listOf("next")
            assertFalse(model.showsQuickEntry)
            model.dismissPredictions()
            assertTrue(model.showsQuickEntry)
        }
    }

    @Test fun nineKeyShortcutAndMicStayIndependentAndSuggestionsCancelTheFade() {
        model.clock = { 1_000L }
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        model.perform(KeyKind.QuickWords)
        assertEquals(KeysPanel.QUICK, model.panel)
        model.closePanel()
        model.perform(KeyKind.ToggleChinese)
        model.predictions = listOf("example")
        assertFalse(model.showsQuickEntry)
        model.predictions = emptyList()
        assertTrue(model.showsQuickEntry)
        assertFalse(model.consumeQuickFade())
        model.mic(true)
        model.toggleQuickEntry(model.quickGeneration, false)
        assertNull(model.panel)
        model.mic(false)
        model.perform(KeyKind.ToggleChinese)
        assertTrue(model.nineGrid)
        assertFalse(model.showsQuickEntry)
    }

    @Test fun fullKeyboardEntryAndManualFade() {
        assertTrue(model.showsQuickEntry)
        assertFalse(model.consumeQuickFade())
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        assertFalse(model.showsQuickEntry)
        model.perform(KeyKind.ToggleChinese)
        assertTrue(model.showsQuickEntry)
        assertTrue(model.consumeQuickFade())
        assertFalse(model.consumeQuickFade())
        for (layer in listOf(KeyLayer.NUMBERS, KeyLayer.SYMBOLS)) {
            model.switchLayer(layer)
            assertTrue(model.showsQuickEntry)
        }
        model.switchLayer(KeyLayer.DIGITS)
        assertFalse(model.showsQuickEntry)
        model.startInput(HostField.PHONE, HostReturn.DEFAULT)
        assertFalse(model.showsQuickEntry)
        model.startInput(HostField.URL, HostReturn.DEFAULT)
        assertTrue(model.showsQuickEntry)
        assertFalse(model.consumeQuickFade())
        model.openPanel(KeysPanel.EMOJI)
        assertFalse(model.showsQuickEntry)
    }

    @Test fun disablingPopupsKeepsPressedColorAndClearsOldBubble() {
        val key = model.layout.keys.first { it.kind.typesCharacter }
        model.keyPressed(key, false)
        assertTrue(key.id in model.bubbles)
        platform.keyPopup = false
        model.reloadSettings()
        assertTrue(model.bubbles.isEmpty())
        model.keyReleased(key.id)
        model.keyPressed(key, false)
        assertTrue(model.pressedState(key.id).value)
        assertFalse(model.showsKeyBubbles)
        assertTrue(model.bubbles.isEmpty())
        model.keyReleased(key.id)
        platform.keyPopup = true
        model.reloadSettings()
        model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        assertFalse(model.showsKeyBubbles)
        model.perform(KeyKind.ToggleChinese)
        assertTrue(model.showsKeyBubbles)
    }
}

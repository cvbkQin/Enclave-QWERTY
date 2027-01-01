package cn.enclavekb.enclave.ime

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import cn.enclavekb.enclave.clipboard.ClipboardHistory
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.ui.AppLanguage
import android.content.res.Resources
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import android.content.ClipData
import android.net.Uri
import cn.enclavekb.enclave.MainActivity
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.ai.AiHost
import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.ime.keyboard.AndroidKeyboardPlatform
import cn.enclavekb.enclave.ime.keyboard.EnclaveKeyboard
import cn.enclavekb.enclave.ime.keyboard.HostField
import cn.enclavekb.enclave.ime.keyboard.HostReturn
import cn.enclavekb.enclave.ime.keyboard.KeyKind
import cn.enclavekb.enclave.ime.keyboard.KeyLayer
import cn.enclavekb.enclave.ime.keyboard.KeyboardModel
import cn.enclavekb.enclave.ime.keyboard.KeyboardOutput
import cn.enclavekb.enclave.ime.keyboard.KeysPanel
import cn.enclavekb.enclave.logic.predict.EnglishPredictor
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimeRuntime
import cn.enclavekb.enclave.words.PhraseSync
import cn.enclavekb.enclave.words.WordStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 输入法服务。Compose 要从视图树上找 LifecycleOwner 和 SavedStateRegistryOwner，
 * InputMethodService 自己没有，所以这里自己实现，并挂到输入法窗口的 decorView 上。
 *
 * 按键在主线程排队（[keys]），一个一个送到引擎线程（[RimeRuntime.dispatcher]）处理，
 * 结果回到主线程上屏、更新候选栏，界面不等引擎。
 */
class EnclaveImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    // 07-4 三语：键盘上的字跟 App 里「语言」设置走（跟随系统 / 中文 / English / 日本語，同 iOS）。
    // 服务的 resources 换成选的语言；配置变了（转屏、深色）或换了语言才重建，不是每次按键都查。
    private var localizedResources: Resources? = null
    private var localizedFor: Pair<Configuration, AppLanguage>? = null
    /** 现在键盘用的语言（界面按它重组）。 */
    private var uiLocale by mutableStateOf("")

    override fun getResources(): Resources {
        val base = super.getResources()
        val language = AppLanguage.setting
        val cached = localizedFor
        if (cached != null && cached.second == language && cached.first == base.configuration) {
            return localizedResources ?: base
        }
        val wrapped = AppLanguage.wrap(baseContext)
        localizedResources = if (wrapped === baseContext) base else wrapped.resources
        localizedFor = Configuration(base.configuration) to language
        return localizedResources ?: base
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var deployer: RimeDeployer
    private val platform: AndroidKeyboardPlatform by lazy { AndroidKeyboardPlatform(this) }

    /** 键盘界面的状态和按键逻辑（07-4）。 */
    val model: KeyboardModel by lazy { KeyboardModel(platform, output) }
    private var editorInfo: EditorInfo? = null
    private var session: RimeSession? = null
    // 输入逻辑（:logic，07-5）：纠错、联想、emoji、繁体、英文补全等。
    private val logic by lazy { InputLogic.get(this) }
    // 只在引擎线程上切换，避免前一输入框的按键读到下一框的学习设置。
    private var enginePrivate = false
    private val controller = InputController(
        session = { ensureSession() },
        probe = { createProbeSession() },
        hooks = LogicHooks(
            config = {
                val config = logic.engineConfig(deployer.deployedVersion)
                if (enginePrivate) config.copy(memory = null, touchTrail = null) else config
            },
            privateInput = { enginePrivate },
            predictor = { if (enginePrivate) null else logic.predictor },
            traditional = { if (logic.settings.traditionalOutput) logic.traditional else null },
            memory = { if (enginePrivate) null else logic.memory },
            chosen = {
                if (enginePrivate) cn.enclavekb.enclave.words.PhraseSync.original(it, WordStore.phrases.value)
                else cn.enclavekb.enclave.words.PhraseSync.chosen(it)
            },
            isCommon = cn.enclavekb.enclave.words.PhraseSync::isCommon,
            english = { schema ->
                val build = java.io.File(deployer.paths.user, "build")
                if (!WholeWordLookup.available(build, schema)) null
                else RimeRuntime.engine.createSession(schema)
            },
        ),
    )
    private val wholeWordLearning = WholeWordLearning(controller.preferences)
    private val canLearnWholeWord: Boolean
        get() = model.chinese && model.hostField == HostField.TEXT && !model.practiceActive &&
            englishAccess == EnglishWordAccess.LEARN

    private fun wordField(): WholeWordLearning.Field? {
        if (!canLearnWholeWord) return null
        val ic = currentInputConnection ?: return null
        val pos = aiHost.selection() ?: return null
        if (pos.first != pos.second || !ic.getSelectedText(0).isNullOrEmpty()) return null
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return null
        val after = ic.getTextAfterCursor(32, 0)?.toString() ?: return null
        if (ic !== currentInputConnection || pos != aiHost.selection()) return null
        return WholeWordLearning.Field(pos.first, before, after)
    }

    private val englishAccess: EnglishWordAccess
        get() = englishWordAccess(logic.predictor.englishEnabled, model.hostField, model.quick.privateField, ai.target)
    private val englishSuggestions by lazy { EnglishSuggestions(logic.english) { englishAccess != EnglishWordAccess.NONE } }
    // 第三项：按下时打字去哪（07-8：对方输入框、识意框还是回答卡），引擎处理完照它上屏。
    private data class PendingKey(
        val action: KeyAction, val pressedAt: Long, val target: AiController.Target, val field: Long,
    )
    private var field = 0L
    private val keys = Channel<PendingKey>(Channel.UNLIMITED)
    /** 排进 [keys]、引擎还没处理完的键，顺序和 [keys] 一样（主线程用）：动态热区按算进它们的拼音判键。 */
    private val queuedKeys = ArrayDeque<KeyAction>()
    val metrics = KeyMetrics()
    private var createdAt = 0L
    private val voice by lazy {
        // 语音的提示用按键区顶上的提示条（07-7，02 定）。
        VoiceInput(this, onNotice = { model.showToast(it.text, it.detail) }) {
            if (!ai.insert(it)) {
                currentInputConnection?.commitText(it, 1)
                noteTyped(it)
                // 07-8：AI 栏上出「润色这段」。
                ai.voiceCommitted(it)
            }
        }
    }

    /** 键盘里的 AI（07-8）：AI 栏、回答卡、识意框、帮回。 */
    val ai: AiController by lazy { AiController(aiHost, lifecycleScope) }
    /** 键盘自己刚改过对方输入框的时间：之后 0.5 秒内的光标通知不算用户点了输入框。 */
    private var lastOwnEdit = 0L
    /** 帮回读剪贴板、复制回答用（只在用户点了才用）。复制事件由 07-9 的 clipListener 统一接。 */
    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }

    override fun onCreate() {
        super.onCreate()
        createdAt = SystemClock.elapsedRealtimeNanos()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        deployer = RimeDeployer(this)
        active = this
        AiServices.init(this)
        model.ai = ai
        lifecycleScope.launch {
            model.partsTable = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = assets.open("keyboard/character_parts.tsv").use { it.readBytes() }
                    cn.enclavekb.enclave.logic.engine.CharacterPartsTable(bytes)
                }.getOrNull()
            }
        }
        getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(clipListener)
        lifecycleScope.launch {
            // 07-6：App 在后台重新部署时键盘照旧用旧词库；部署完（换上了新词库）双拼方案、提示跟着变。
            // 拷贝时每个文件都发一次进度，只看开始、结束（不然主线程上一直读版本文件）。
            RimeDeployer.state.map { if (it is RimeDeployer.State.Copying) RimeDeployer.State.Building else it }
                .distinctUntilChanged()
                .collect { refreshDeployed() }
        }
        lifecycleScope.launch {
            // 07-9：键盘开着时常用词、常用语变了（剪贴板长按「加到常用语」），马上重写短语表，接着打拼音就能打出来
            // （iOS refreshCandidatesAfterPhraseChange）。正在拼的不打断，等下次弹出时照旧重写。键盘没显示时不管（弹出时会写）。
            combine(WordStore.words, WordStore.phrases) { _, _ -> }.drop(1).collect {
                if (!isInputViewActive) return@collect
                withContext(RimeRuntime.dispatcher) {
                    if (controller.engine.isComposing) return@withContext
                    if (writePhrases()) { session?.destroy(); session = null }
                }
            }
        }
        lifecycleScope.launch {
            // 先把引擎准备好，用户的第一个键不用等启动。
            withContext(RimeRuntime.dispatcher) { ensureSession() }
            for ((action, pressedAt, target, origin) in keys) {
                try {
                    if (field == origin) process(action, pressedAt, target, origin)
                } finally {
                    queuedKeys.removeFirstOrNull()
                    if (queuedKeys.isEmpty()) model.pendingKeys(false)
                }
            }
        }
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@EnclaveImeService)
            setViewTreeSavedStateRegistryOwner(this@EnclaveImeService)
            platform.view = this
            setContent {
                // 07-8 ⑥：:ai 的 L() 读 Loc.lang，它不是 Compose 状态。App 里改了界面语言（或测试先画了一帧才设语言）时
                // 键盘不会重画，AI 栏会留着上一种语言（ai-01 的「Ask」）。这里跟着设置变：先刷新 Loc。
                val prefs by Prefs.data.collectAsState()
                val lang = remember(prefs[PrefKeys.appLanguage]) {
                    AiServices.refreshLanguage(this@EnclaveImeService)
                    cn.enclavekb.enclave.ai.Loc.lang
                }
                // 换了语言（07-4 的界面语言或 :ai 的 Loc）：整块重组，字都重新取。
                val dark = isSystemInDarkTheme()
                SideEffect { composedDark = dark }
                key(uiLocale, lang) {
                EnclaveKeyboard(
                    model,
                    voice.notice?.text,
                    dark,
                    voicePanel = voice.panel,
                    voiceStatusOpensApp = voice.notice?.opensApp == true,
                    ai = ai,
                )
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        model.landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    // 横屏时系统默认全屏编辑（输入框被盖住），照 iOS 不用全屏。
    override fun onEvaluateFullscreenMode(): Boolean = false

    // 接了实体键盘时系统默认不显示软键盘；P0 一律显示（模拟器默认带实体键盘）。
    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        val privateInput = isPrivateField(info)
        val resume = restarting && isInputViewActive && privateInput == model.quick.privateField &&
            info?.packageName == editorInfo?.packageName && info?.fieldId == editorInfo?.fieldId &&
            info?.inputType == editorInfo?.inputType
        if (!resume) {
            field++
            wholeWordLearning.clear()
            lastHostCommit = ""
            commitCaret = null
            lastSpaceAt = 0
            voice.abort()
            ai.onNewField(privateInput)
        }
        editorInfo = info
        uiLocale = resources.configuration.locales[0].toLanguageTag()
        model.landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        refreshDeployed()
        model.startInput(hostField(info), hostReturn(info), resume)
        // 07-4：App 的双拼练习页（自己的包名 + 练习框的标记）；练习里老按错的韵母在提示里排前、写深。
        model.partsTraditional = logic.settings.traditionalOutput
        model.practiceField = info != null && info.packageName == packageName && info.privateImeOptions == DoublePinyinPracticeLink.MARKER
        model.practiceTyped = ""
        model.doublePinyinWeakUnits = if (model.doublePinyin != null) {
            cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeStore(cn.enclavekb.enclave.settings.DataStoreKeyValueStore).weakUnits
        } else emptySet()
        // 07-9：无痕输入框、密码框里不记剪贴板；键盘弹出时，开了自动保存就看一眼有没有新复制的。
        model.quick.privateField = privateInput
        model.quick.autoSave()
        if (!resume) send(KeyAction.Reset)
        model.syncSchema()
        AiServices.refreshLanguage(this)
        ai.onShown(resume)
        // 07-8：键盘没显示时在别的 App 里复制的，弹出时补看一次剪贴板描述（不读内容）。
        noteCopyForHelp(onStart = true)
        refreshHost()
        refreshCaps()
        isInputViewActive = true
        inputViewStartedAt = SystemClock.uptimeMillis()
        Log.i(TAG, "start input view (restarting=$restarting)")
        // 动态热区和纠错用的触点（07-5）接到键盘界面的触摸上。
        if (model.touch.listener == null) model.touch.listener = LogicTouchListener(logic, model, ::expectedRawInput)
        logic.calibration.reload()
        englishSuggestions.clear()
        if (!model.chinese) model.predictions = emptyList()
        // 联想表、英文词表在后台读；纠错、emoji 的设置在引擎线程上换。
        lifecycleScope.launch(Dispatchers.IO) { logic.prepare(deployer.paths.shared.takeIf { deployer.isUsable }) }
        lifecycleScope.launch(RimeRuntime.dispatcher) {
            // 07-6：常用词、常用语写成短语表（键盘刚弹出、还没开始打字时）；变了就重建会话，引擎重新读。
            if (writePhrases()) { session?.destroy(); session = null }
            controller.reloadConfig()
        }
        refreshCommonTexts()
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        refreshHost()
        // T131：对方输入框变了，核对 AI 的撤销、重做还能不能点（iOS textDidChange → refreshUndoState）。
        ai.refreshUndoState()
        // 07-8：用户点了对方输入框（不是键盘自己改的）：识意框里打字换回对方输入框。
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            val byKeyboard = SystemClock.uptimeMillis() - lastOwnEdit < 500
            ai.hostSelectionChanged(byKeyboard)
            if (!byKeyboard && !model.trackpadActive) caretMoved()
        }
    }

    /**
     * 用户点了对方的输入框：光标没挪也会来（输入框空着、光标本来就在末尾时，上面的 onUpdateSelection 不来），
     * 抽屉展开、正打进识意框时把打字换回对方输入框（0.1_5 真机，用户 12-08 反馈）。
     * 系统标成过时，是因为网页、自绘的编辑框不一定发；普通输入框（EditText，微信、短信这些）点一下都会发，那些靠光标变化兜底。
     * 键盘收着时点输入框（这一下是把键盘叫出来）、点到别的输入框（换了输入框，弹出时按 restingTarget 走）不算，和 iOS 一样。
     */
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        if (focusChanged || !isInputViewActive) return
        ai.hostTapped()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        field++
        wholeWordLearning.clear()
        commitCaret = null
        lastHostCommit = ""
        isInputViewActive = false
        // 收起键盘算离开「常用 / 剪贴板」面板（之后存的下次标「新」）。
        if (model.panel == KeysPanel.QUICK) model.closePanel()
        model.touch.cancelAll()
        model.leaveParts()
        // 键盘收起或换了输入框：语音作废，不往别的输入框里上屏（07-7）。
        voice.abort()
        ai.onHidden()
        send(KeyAction.Reset)
        logic.flush()
        writeMetrics()
        // 服务销毁时 super.onDestroy() 还会回调这里；那时生命周期已是 DESTROYED，不能再发 ON_PAUSE。
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 键盘收起后（UI_HIDDEN 及以上）系统要内存时，把语音模型放掉，下次用时再加载。
        if (level >= TRIM_MEMORY_UI_HIDDEN) voice.trim()
    }

    override fun onDestroy() {
        getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipListener)
        voice.destroy()
        ai.stop()
        if (active === this) active = null
        keys.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    /** 界面上的操作。只在主线程调用。仪器测试也从这里按键。 */
    fun onAction(action: UiAction) {
        when (action) {
            is UiAction.Key -> route(action.action)
            UiAction.Shift -> model.perform(KeyKind.Shift)
            UiAction.ToggleLanguage -> model.perform(KeyKind.ToggleChinese)
            UiAction.MicDown -> if (isInputViewActive && !model.quick.privateField) voice.press()
            UiAction.MicUp -> voice.release()
            is UiAction.MicSlide -> voice.slide(action.cancel)
            UiAction.OpenApp -> startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * 用户挪了光标、点了输入框别处（07-4，iOS selectionDidChange → refreshHostState）：光标前已经不是刚上屏的那段，
     * 联想、撤回纠错、点错候选都不带过去；英文按新位置重算补全。拖空格挪光标时等松手再算（[caretMovedByTrackpad]）。
     */
    private fun caretMoved() {
        if (ai.target != AiController.Target.HOST) return
        val ic = currentInputConnection ?: return
        if (!model.chinese) {
            model.predictions = englishWords(ic)
            return
        }
        val last = lastHostCommit
        if (last.isEmpty()) return
        if (commitCaret?.let { matchesCommit(it) } ?: (ic.getTextBeforeCursor(last.length, 0)?.toString() == last)) return
        commitCaret = null
        lastHostCommit = ""
        enqueue(KeyAction.CaretMoved)
    }

    /** 拖空格挪光标松手了：拖的途中不算，松手补一次（iOS setTrackpad(false)）。 */
    fun caretMovedByTrackpad() = caretMoved()

    /** 键盘自己最后上屏到对方输入框的那段（iOS lastHostCommit）：光标前不再是它，说明光标被挪走了。 */
    private var lastHostCommit = ""
    private var commitCaret: CommitCaret? = null

    private fun matchesCommit(expected: CommitCaret): Boolean {
        val ic = currentInputConnection ?: return false
        return expected.matches(
            ic.getTextBeforeCursor(expected.before.length + 1, 0)?.toString(),
            ic.getTextAfterCursor(CommitCaret.CONTEXT, 0)?.toString(),
            ic.getSelectedText(0)?.toString(),
        )
    }

    /** 上一下空格的时刻（uptime 毫秒），连按两下空格出句号用。 */
    private var lastSpaceAt = 0L

    /**
     * 空格要上屏的字（iOS spaceKey）：0.45 秒内连按两下、光标前是「字 + 空格」（前一个不是空白和标点），
     * 把第一个空格换成句号：中文「。」，英文「. 」，和系统的「句号快捷键」一样。
     */
    private fun spaceOrPeriod(ic: android.view.inputmethod.InputConnection, chinese: Boolean): String {
        val now = SystemClock.uptimeMillis()
        val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
        if (now - lastSpaceAt < DOUBLE_SPACE_MS && before.length == 2 && before[1] == ' ' &&
            !before[0].isWhitespace() && !isPunctuation(before[0])
        ) {
            ic.deleteSurroundingText(1, 0)
            ai.noteHostTyped(-1)
            lastSpaceAt = 0
            return if (chinese) "。" else ". "
        }
        lastSpaceAt = now
        return " "
    }

    private fun isPunctuation(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true
        else -> false
    }

    /** 只在字母页补全。受限的宿主框不为补全读取前文。 */
    private fun englishWords(ic: android.view.inputmethod.InputConnection): List<String> {
        if (model.layer != KeyLayer.LETTERS || englishAccess == EnglishWordAccess.NONE) return englishSuggestions.clear()
        return englishSuggestions.update(ic.getTextBeforeCursor(48, 0))
    }

    /** 中文的键排进引擎队列；英文直接上屏。换方案、复位不管中英都交给引擎。 */
    private fun route(key: KeyAction) {
        if (key is KeyAction.CommitPart && (!model.acceptsPart(key) || queuedKeys.any { it != KeyAction.LoadMoreCandidates })) return
        if (key is KeyAction.Paste && ai.target == AiController.Target.HOST) ai.leaveReply()
        // 07-4：在 App 的双拼练习框里，字母不进拼音引擎，小写原样上屏（练习页自己判对错，iOS typeLetter 里的 practiceActive）。
        if (key is KeyAction.Letter && model.practiceActive && ai.target == AiController.Target.HOST) {
            currentInputConnection?.commitText(key.char.lowercaseChar().toString(), 1)
            ai.noteHostTyped(1)
            return
        }
        if (key is KeyAction.Candidate && key.batch != null) {
            if (!model.chinese || key.batch != model.candidateBatch || key.prediction == model.isComposing ||
                queuedKeys.any { it != KeyAction.LoadMoreCandidates }) return
        }
        if (model.chinese || key is KeyAction.Schema || key is KeyAction.Reset) send(key) else english(key)
    }

    /** 键盘界面发出来的事（07-4）。 */
    private val output: KeyboardOutput = object : KeyboardOutput {
        override fun send(action: KeyAction) = route(action)

        override fun paste(text: String) = route(KeyAction.Paste(text))

        override fun commitText(text: String) {
            if (model.chinese) {
                send(KeyAction.Punct(text, text))
            } else if (!ai.insert(text)) {
                currentInputConnection?.commitText(text, 1)
                noteTyped(text)
            }
            if (!model.chinese) refreshCaps()
        }

        override fun moveCursor(steps: Int) {
            if (model.isComposing) return
            if (ai.moveCaret(steps)) return
            val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(code) }
        }

        override fun switchInputMethod() {
            if (Build.VERSION.SDK_INT >= 28) {
                if (!switchToNextInputMethod(false)) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            } else {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            }
        }

        override fun hideKeyboard() = requestHideSelf(0)

        override fun trackpadEnded() = caretMovedByTrackpad()

        override fun pinCommonWord(word: String) = changeCommonWords { words, _ -> PhraseSync.pinned(word, words) }

        override fun removeCommonWord(word: String) = changeCommonWords { words, shown -> words.filterNot { shown(it.text) == word } }

        override fun languageToggled() = refreshCaps()

        override fun mic(down: Boolean) = onAction(if (down) UiAction.MicDown else UiAction.MicUp)

        override fun micSlide(cancel: Boolean) = onAction(UiAction.MicSlide(cancel))

        override fun voiceCancel() = voice.cancelRecognition()

        override fun openApp() = onAction(UiAction.OpenApp)
    }

    private fun send(action: KeyAction) {
        ai.clearVoiceText()
        enqueue(action)
    }

    /** 排进引擎队列，不动 AI 栏（光标挪了、算式结果这类不是用户按的键）。 */
    private fun enqueue(action: KeyAction) {
        queuedKeys.addLast(action)
        if (action is KeyAction.Letter || action is KeyAction.Raw || action is KeyAction.ReplaceInput) model.pendingKeys(true)
        keys.trySend(PendingKey(action, SystemClock.elapsedRealtimeNanos(), ai.target, field))
    }

    /**
     * 引擎处理完排着的键以后大概会是什么拼音（iOS QueuedEngine.expectedRawInput）：手快时 [KeyboardModel.rawInput] 还差一两个字母，
     * 动态热区按它判键会偏错。字母、九宫格数字接上去，删除去掉一个，换整段的换掉，上屏、选词这类结果说不准的当清空。
     */
    private fun expectedRawInput(): String {
        var raw = model.rawInput
        for (action in queuedKeys) {
            raw = when (action) {
                is KeyAction.Letter -> raw + action.char.lowercaseChar()
                is KeyAction.Raw -> raw + action.char
                KeyAction.Backspace -> raw.dropLast(1)
                is KeyAction.ReplaceInput -> action.raw
                KeyAction.LoadMoreCandidates, KeyAction.DismissPredictions, KeyAction.CaretMoved, is KeyAction.ShowPredictions,
                is KeyAction.DeleteCandidate, is KeyAction.RestoreCandidate, is KeyAction.Rebuild -> raw
                else -> ""
            }
        }
        return raw
    }

    /** 引擎线程上处理一个键，回主线程上屏。按键顺序靠 [keys] 保证。 */
    private suspend fun process(action: KeyAction, pressedAt: Long, target: AiController.Target, origin: Long) {
        if (action is KeyAction.CommitPart && (!model.acceptsPart(action) || target != ai.target)) return
        val privateInput = model.quick.privateField
        val learn = canLearnWholeWord && target == AiController.Target.HOST
        if (!learn || action == KeyAction.Reset) wholeWordLearning.clear()
        else if (action != KeyAction.Backspace) wholeWordLearning.interrupt()
        val hostDelete = target == AiController.Target.HOST && action == KeyAction.Backspace
        val atCommit = hostDelete && commitCaret?.let(::matchesCommit) == true
        val (out, engineNs) = withContext(RimeRuntime.dispatcher) {
            if (enginePrivate != privateInput) {
                // 引擎还会保留用于联想的上文。跨越无痕边界时丢掉主会话和纠错试打会话。
                controller.engine.close()
                session?.destroy()
                session = null
                enginePrivate = privateInput
                controller.reloadConfig()
            }
            if (hostDelete && !atCommit && controller.hasReversibleCommit) controller.handle(KeyAction.CaretMoved)
            val t0 = SystemClock.elapsedRealtimeNanos()
            val out = controller.handle(action, toHost = target == AiController.Target.HOST, learn = learn)
            out to (SystemClock.elapsedRealtimeNanos() - t0)
        }
        if (field != origin) return
        if (action is KeyAction.CommitPart) {
            if (target != ai.target || !model.acceptsPart(action)) {
                enqueue(KeyAction.Reset)
                return
            }
            model.leaveParts()
        }
        if (target != ai.target && (target != AiController.Target.HOST || action is KeyAction.Candidate || action is KeyAction.ConfirmSpelling)) {
            enqueue(KeyAction.Reset)
            return
        }
        if (action is KeyAction.Candidate && !action.prediction && !privateInput && model.chinese &&
            model.isComposing && action.batch == model.candidateBatch && !model.isWholeWord(action.index) &&
            (out.commit != null || out.raw != model.rawInput)) logic.calibration.confirm()
        apply(out, target, action)
        // 换方案、复位、多取候选、光标挪了、算式结果不是按键，不算进按键耗时。
        if (action is KeyAction.Reset || action is KeyAction.Schema || action is KeyAction.LoadMoreCandidates ||
            action is KeyAction.CaretMoved || action is KeyAction.ShowPredictions || action is KeyAction.Rebuild
        ) return
        val now = SystemClock.elapsedRealtimeNanos()
        metrics.record(engineNs, now - pressedAt)
        if (metrics.count % 50 == 0) writeMetrics()
        if (metrics.firstCandidatesNs == null && out.candidates.isNotEmpty()) {
            metrics.firstCandidatesNs = now - createdAt
            Log.i(TAG, "first candidates ${(now - createdAt) / 1_000_000} ms after service create")
        }
    }

    private fun apply(out: InputOutput, target: AiController.Target = AiController.Target.HOST, action: KeyAction? = null) {
        // 07-8：按下时打进识意框 / 回答卡的，结果也进那里（AI 那边已经换回对方输入框的除外）。
        if (target != AiController.Target.HOST && ai.target != AiController.Target.HOST) {
            if (out.deleteBefore > 0) ai.delete(out.deleteBefore)
            out.commit?.let { ai.insert(it) }
            when (out.passthrough) {
                Passthrough.NONE -> {}
                Passthrough.DELETE -> ai.delete()
                Passthrough.ENTER -> ai.enter()
            }
            model.apply(out)
            return
        }
        if (out.commit != null || out.deleteBefore > 0 || out.passthrough != Passthrough.NONE) lastOwnEdit = SystemClock.uptimeMillis()
        val ic = currentInputConnection
        if (out.deleteBefore > 0) {
            // 引擎处理退格期间宿主也可能换了选区，删除前再核一次。
            if (commitCaret?.let(::matchesCommit) != true || ic?.deleteSurroundingText(out.deleteBefore, 0) != true) {
                commitCaret = null
                enqueue(KeyAction.Reset)
                return
            }
            ai.noteHostTyped(-out.deleteBefore)
        }
        // 连按两下空格出句号（iOS spaceKey）。
        val commit = if (action == KeyAction.Space && out.commit == " " && ic != null) spaceOrPeriod(ic, chinese = true) else out.commit
        commit?.let {
            commitCaret = if (controller.hasReversibleCommit && !model.quick.privateField && ic != null) {
                CommitCaret.capture(
                    it, ic.getTextBeforeCursor(CommitCaret.CONTEXT, 0)?.toString(),
                    ic.getTextAfterCursor(CommitCaret.CONTEXT, 0)?.toString(),
                )
            } else null
            val choice = out.choice?.takeIf { choice -> it == choice.text && canLearnWholeWord }
            val before = choice?.let { wordField() }
            val accepted = ic?.commitText(it, 1) == true
            if (accepted) noteTyped(it) else commitCaret = null
            if (choice != null && ic === currentInputConnection) {
                wholeWordLearning.record(choice, before, wordField(), accepted, SystemClock.uptimeMillis())
            }
        }
        if (commit == null) {
            commitCaret = when {
                !controller.hasReversibleCommit -> null
                out.passthrough == Passthrough.DELETE -> commitCaret?.afterDelete()
                else -> commitCaret // 第一次退格有时只收起联想。
            }
        }
        when {
            model.quick.privateField -> lastHostCommit = ""
            commit != null -> lastHostCommit = commit
            out.deleteBefore > 0 || out.passthrough == Passthrough.ENTER -> lastHostCommit = ""
            out.passthrough == Passthrough.DELETE -> lastHostCommit = lastHostCommit.dropLast(lastCharacter(lastHostCommit).length)
        }
        when (out.passthrough) {
            Passthrough.NONE -> {}
            Passthrough.DELETE -> {
                val track = wholeWordLearning.pending
                val before = if (track) wordField() else null
                deleteHostCharacter()
                if (track) wholeWordLearning.deleted(before, wordField(), SystemClock.uptimeMillis())
            }
            Passthrough.ENTER -> {
                if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                ai.noteHostTyped(1)
            }
        }
        model.apply(out)
        if (out.commit != null || out.passthrough != Passthrough.NONE) refreshHost()
        // 打完「1+2=」这样的算式：候选栏给出结果（iOS typeSymbol 的 QuickInput.calculate）。
        if (action is KeyAction.Punct && (action.chinese == "=" || action.chinese == "＝") && ic != null) {
            cn.enclavekb.enclave.logic.quick.QuickInput.calculate(ic.getTextBeforeCursor(64, 0)?.toString().orEmpty())
                ?.let { enqueue(KeyAction.ShowPredictions(listOf(it))) }
        }
    }

    /**
     * T131：窗口有焦点、编辑框没有焦点时，DEL 可能没人接，但当前输入连接仍可编辑。
     * 普通文字直接经输入连接删除。选区、密码框、原始按键宿主或读不到完整字符时交给宿主处理。
     * 接受了删除就不再补发按键，免得异步更新的输入框多删一个字。
     */
    private fun deleteHostCharacter() {
        val ic = currentInputConnection ?: return
        if (!model.quick.privateField && editorInfo?.inputType != InputType.TYPE_NULL &&
            ic.getSelectedText(0).isNullOrEmpty()
        ) {
            val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
            val removed = lastCharacter(before)
            if (removed.isNotEmpty() && removed.length < 64 && ic.deleteSurroundingText(removed.length, 0)) {
                ai.noteHostTyped(-removed.codePointCount(0, removed.length))
                return
            }
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        ai.noteHostTyped(-1)
    }

    private fun english(key: KeyAction) {
        // 旧候选显示后开关或输入框可能已变。不要用旧的替换长度删掉当前输入框里的字。
        if (key is KeyAction.Candidate && englishAccess == EnglishWordAccess.NONE) {
            model.predictions = englishSuggestions.clear()
            return
        }
        if (ai.target != AiController.Target.HOST) {
            englishToAi(key)
            return
        }
        lastOwnEdit = SystemClock.uptimeMillis()
        val ic = currentInputConnection ?: return
        // 点了补全或联想：换掉正在打的半个词，补上空格。
        if (key is KeyAction.Candidate) {
            val word = englishSuggestions.words.getOrNull(key.index) ?: return
            if (englishSuggestions.replaces > 0) {
                ic.deleteSurroundingText(englishSuggestions.replaces, 0)
                ai.noteHostTyped(-englishSuggestions.replaces)
            }
            commitEnglish(ic, "$word ")
        }
        englishAccess.learnEnglish(englishSuggestions, logic.english, key) { ic.getTextBeforeCursor(48, 0) }
        when (key) {
            is KeyAction.Letter -> commitEnglish(ic, key.char.toString())
            KeyAction.Backspace -> deleteHostCharacter()
            KeyAction.Space -> commitEnglish(ic, spaceOrPeriod(ic, chinese = false))
            KeyAction.Enter -> {
                if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                ai.noteHostTyped(1)
            }
            is KeyAction.Punct -> commitEnglish(ic, key.english)
            is KeyAction.Paste -> commitEnglish(ic, key.text)
            is KeyAction.Raw -> commitEnglish(ic, key.char.toString())
            is KeyAction.Number -> commitEnglish(ic, key.key)
            KeyAction.DismissPredictions -> englishSuggestions.clear()
            else -> {}
        }
        model.predictions = if (key == KeyAction.DismissPredictions) emptyList() else englishWords(ic)
        refreshCaps()
        refreshHost()
    }

    private fun commitEnglish(ic: android.view.inputmethod.InputConnection, text: String) {
        ic.commitText(text, 1)
        noteTyped(text)
    }

    /**
     * 经键盘往对方输入框上屏了 text（T131，iOS noteHostTyped）：AI 撤销、重做、替换前核对「记下以后又打过字没有」。按码位记，
     * 删字记负数（退格 -1）。AI 自己替换、插入、撤销、重做写的字不经过这里。
     */
    private fun noteTyped(text: String) = ai.noteHostTyped(text.codePointCount(0, text.length), text)

    /** 07-8：英文打进识意框、回答卡。补全按框里光标前的字算。 */
    private fun englishToAi(key: KeyAction) {
        if (key is KeyAction.Candidate) {
            val word = englishSuggestions.words.getOrNull(key.index) ?: return
            if (englishSuggestions.replaces > 0) ai.delete(englishSuggestions.replaces)
            ai.insert("$word ")
        }
        when (key) {
            is KeyAction.Letter -> ai.insert(key.char.toString())
            KeyAction.Backspace -> ai.delete()
            KeyAction.Space -> ai.insert(" ")
            KeyAction.Enter -> ai.enter()
            is KeyAction.Punct -> ai.insert(key.english)
            // 07-9：英文状态下打字落在识意框、回答卡时，点常用语、剪贴板也粘到那里（之前漏了，点了没反应）。
            is KeyAction.Paste -> ai.insert(key.text)
            is KeyAction.Raw -> ai.insert(key.char.toString())
            is KeyAction.Number -> ai.insert(key.key)
            KeyAction.DismissPredictions -> englishSuggestions.clear()
            else -> {}
        }
        model.predictions = if (key == KeyAction.DismissPredictions) emptyList() else englishSuggestions.update(ai.textBeforeCaret(48))
    }

    /** 07-8：AI 要服务做的事。 */
    private val aiHost = object : AiHost {
        override fun textBefore(n: Int): String = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString().orEmpty()
        override fun textAfter(n: Int): String = currentInputConnection?.getTextAfterCursor(n, 0)?.toString().orEmpty()
        override fun selectedText(): String? = currentInputConnection?.getSelectedText(0)?.toString()

        override fun commit(text: String): Boolean {
            if (!isInputViewActive || model.quick.privateField) return false
            lastOwnEdit = SystemClock.uptimeMillis()
            val accepted = currentInputConnection?.commitText(text, 1) == true
            refreshHost()
            return accepted
        }

        override fun replaceAround(before: Int, after: Int, text: String): Boolean {
            if (!isInputViewActive || model.quick.privateField) return false
            val ic = currentInputConnection ?: return false
            if (before == 0 && after == 0) return commit(text)
            // 不确定绝对位置或不能设置组字区时保留结果卡。分两步先删后写可能只成功第一步。
            val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return false
            if (extracted.selectionStart < 0 || extracted.selectionStart != extracted.selectionEnd) return false
            val caret = extracted.startOffset + extracted.selectionStart
            if (caret < before || extracted.startOffset < 0) return false
            lastOwnEdit = SystemClock.uptimeMillis()
            ic.beginBatchEdit()
            try {
                if (!ic.setComposingRegion(caret - before, caret + after)) return false
                if (!ic.commitText(text, 1)) {
                    ic.finishComposingText()
                    return false
                }
            } finally {
                ic.endBatchEdit()
            }
            refreshHost()
            return true
        }

        /**
         * 拼音按原样上屏要当场生效（iOS finishComposition 是同步的）：AI 紧接着就读对方输入框、识意框、卡片里的字，
         * 原来排进按键队列，读的时候拼音还没上屏，润色、问答少读一段，替换时输入框又多出这段、报「对不上」，快速模式不替换；
         * 改卡片时拼音还会落到换过去的识意框、对方输入框里。没有排着的键时在这里跑完；还有键在路上（刚按下就点了 AI）照旧排队，按顺序上屏。
         */
        override fun finishComposition() {
            if (!model.chinese || !model.isComposing) return
            if (queuedKeys.isNotEmpty()) {
                send(KeyAction.CommitRaw)
                return
            }
            val target = ai.target
            val out = runBlocking(RimeRuntime.dispatcher) {
                controller.handle(KeyAction.CommitRaw, toHost = target == AiController.Target.HOST)
            }
            apply(out, target, KeyAction.CommitRaw)
        }

        override val isComposing: Boolean get() = model.isComposing
        override fun feedback() = platform.feedback(cn.enclavekb.enclave.ime.keyboard.FeedbackKind.FUNCTION)
        override fun toast(text: String, detail: String?) = model.showToast(text, detail)

        override fun openApp(route: String?, tab: String?) {
            // App 已经开着时：只带 NEW_TASK 会把 App 原样拉到前台、收不到要去哪一页。加 CLEAR_TOP | SINGLE_TOP，
            // 请求送到开着的那个界面（MainActivity.onNewIntent）换页（07-8）。
            startActivity(
                Intent(this@EnclaveImeService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .apply {
                        route?.let { putExtra("enclave.route", it) }
                        tab?.let { putExtra("enclave.tab", it) }
                    },
            )
        }

        override fun selection(): Pair<Int, Int>? {
            if (!isInputViewActive || model.quick.privateField) return null
            val value = currentInputConnection?.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return null
            if (value.startOffset < 0 || minOf(value.selectionStart, value.selectionEnd) < 0) return null
            return (value.startOffset + minOf(value.selectionStart, value.selectionEnd)) to
                (value.startOffset + maxOf(value.selectionStart, value.selectionEnd))
        }

        override fun canPaste(): Boolean = runCatching {
            if (!isInputViewActive || model.quick.privateField) return false
            val d = clipboard.primaryClipDescription ?: return false
            !model.quick.isPrivateCopy(d.timestamp) && !AndroidQuickSource.isSensitive(d.extras) && d.hasMimeType("text/*")
        }.getOrDefault(false)

        override fun copy(text: String): Boolean {
            if (!isInputViewActive || model.quick.privateField) return false
            if (runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("Enclave", text)) }.isFailure) return false
            // 07-9：键盘自己写的（复制 AI 的结果）不算新复制的内容，自动保存、打开剪贴板一栏都不存它（iOS noteOwnCopy）。
            model.quick.noteOwnCopy()
            return true
        }

        override fun openUrl(url: String) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }

        override fun readClipboard(): String? = runCatching {
            if (model.quick.privateField || !isInputViewActive) return null
            val description = clipboard.primaryClipDescription ?: return null
            if (model.quick.isPrivateCopy(description.timestamp)) return null
            if (!description.hasMimeType("text/*") || AndroidQuickSource.isSensitive(description.extras)) return null
            val clip = clipboard.primaryClip?.takeIf { it.itemCount > 0 } ?: return null
            val actual = clip.description ?: return null
            if (actual.timestamp != description.timestamp || AndroidQuickSource.isSensitive(actual.extras)) return null
            clip.getItemAt(0)?.text?.toString()?.takeUnless(ClipboardHistory::looksLikeDigits)
        }.getOrNull()

        override fun keepHelpRead(text: String) = model.quick.keepHelpRead(text)

        override fun selectBefore(n: Int): Boolean {
            val ic = currentInputConnection ?: return false
            val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return false
            val end = extracted.startOffset + maxOf(extracted.selectionStart, extracted.selectionEnd)
            if (end < n) return false
            return ic.setSelection(end - n, end)
        }
    }

    /** 英文字母页：输入框要求句首大写（inputType 带 CAP 标志）时，光标在句首就把 Shift 打开一次。 */
    private fun refreshCaps() {
        val info = editorInfo ?: return
        // 「自动大写」关了就不自动按 Shift（iOS updateAutoShift 的 settings.autoCapitalize）。
        if (!Prefs.settings.value.autoCapitalize) return
        if (model.chinese || model.layer != KeyLayer.LETTERS || model.shift == ShiftState.LOCKED) return
        val caps = currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0
        model.shift = if (caps != 0) ShiftState.ONCE else ShiftState.OFF
    }

    /** 输入框里有没有字：发送、搜索这类回车键有字时是实心紫。 */
    private fun refreshHost() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)
        val after = ic.getTextAfterCursor(1, 0)
        model.hostHasText = !before.isNullOrEmpty() || !after.isNullOrEmpty()
        ai.hostHasText = model.hostHasText
        // 练习框里放的是这个字已经按对的键：「跟着按键变」跟着它换（iOS practiceContextPhase）。
        if (model.practiceField) model.practiceTyped = ic.getTextBeforeCursor(3, 0)?.toString().orEmpty()
    }

    /**
     * 键盘按已部署的词库显示（主线程）：没部署过才提示「拼音未就绪」，正在部署时不提示（07-6：重新部署期间照旧用旧词库，
     * 第一次部署编完下一个键就有拼音）。双拼按已部署的词库算（引擎实际用的），不按设置：设置刚改、还没部署完时两者不一样。
     */
    private fun refreshDeployed() {
        model.needsDeploy = !deployer.isUsable && !RimeDeployer.isRunning
        deployer.deployedVersion.let { version ->
            model.doublePinyin = version?.let(DoublePinyin::fromVersion)
            model.doublePinyinMixFull = version?.let(DoublePinyin::mixesFull) ?: false
        }
    }

    /**
     * 引擎线程上调用：词库部署好了就启动引擎、建会话。没部署返回 null，键盘只上屏字母。
     * 主 App 重新部署过（版本变了）会重启引擎，旧会话失效，这里重建。
     */
    private fun ensureSession(): RimeSession? {
        session?.takeIf { it.isAlive }?.let { return it }
        val version = deployer.deployedVersion ?: return null
        val t0 = SystemClock.elapsedRealtimeNanos()
        if (!RimeRuntime.ensureStarted(deployer.paths, version)) return null
        writePhrases()
        val s = RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID) ?: return null
        s.setOption("ascii_mode", false)
        s.setOption("incognito", enginePrivate)
        // 预热：拼一下再清掉，词典读进内存，用户的第一个键不用等（和 iOS 一样）。
        s.processKey('n'.code)
        s.processKey('i'.code)
        s.candidates(0, controller.candidateLimit)
        s.clear()
        session = s
        controller.reloadConfig()
        if (metrics.engineReadyNs == null) {
            val now = SystemClock.elapsedRealtimeNanos()
            metrics.engineReadyNs = now - createdAt
            Log.i(TAG, "engine ready ${(now - createdAt) / 1_000_000} ms after service create (start+session ${(now - t0) / 1_000_000} ms)")
        }
        return s
    }

    /**
     * 常用词、常用语写成短语表（07-6），返回有没有变。只在引擎线程上调用。
     * 双拼编码按已部署的方案（引擎实际用的），不按设置：设置刚改、还没重新部署时两者不一样。
     */
    /**
     * 在键盘里刚改过的常用词和改的时刻（引擎线程上用）：存进 DataStore 是异步的，[WordStore.words] 跟上之前
     * （最多 10 秒），写短语表、建会话都用它，不然新建会话时会按旧的常用词把短语表写回去。
     */
    private var pendingWords: Pair<List<cn.enclavekb.enclave.words.CommonWord>, Long>? = null

    private fun currentWords(): List<cn.enclavekb.enclave.words.CommonWord> {
        val stored = cn.enclavekb.enclave.words.WordStore.words.value
        val (words, at) = pendingWords ?: return stored
        if (stored == words || SystemClock.uptimeMillis() - at > 10_000) {
            pendingWords = null
            return stored
        }
        return words
    }

    private fun writePhrases(words: List<cn.enclavekb.enclave.words.CommonWord> = currentWords()): Boolean = runCatching {
        val scheme = deployer.deployedVersion?.let(cn.enclavekb.enclave.logic.pinyin.DoublePinyin::fromVersion)
        PhraseSync.write(deployer.paths.user, scheme, words)
    }.getOrDefault(false)

    /** 繁体输出时候选栏上是繁体（引擎线程上用：繁体转换带缓存，不能两个线程一起用）。 */
    private fun shownText(): (String) -> String {
        val t = if (logic.settings.traditionalOutput) logic.traditional else null
        return { text -> t?.convert(text) ?: text }
    }

    /**
     * 候选栏上的常用词标记和长按能不能「从常用词移除」（iOS commonWordTexts）：键盘弹出、在键盘里改了常用词时刷新，
     * 换成候选栏上显示的样子（繁体输出时是繁体）。
     */
    private fun refreshCommonTexts(changed: List<cn.enclavekb.enclave.words.CommonWord>? = null) {
        lifecycleScope.launch(RimeRuntime.dispatcher) {
            val words = changed ?: currentWords()
            val shown = shownText()
            val texts = PhraseSync.commonTexts(words).mapTo(HashSet(), shown)
            val removable = words.filterNot { it.isReadOnly }.mapTo(HashSet()) { shown(it.text) }
            withContext(Dispatchers.Main) {
                model.commonWordTexts = texts
                model.removableWords = removable
            }
        }
    }

    /**
     * 候选长按「置顶」「从常用词移除」（07-4，iOS performCandidateMenu）：改常用词、存起来，重写短语表，
     * 正在拼的原样再输一遍，候选马上按新的常用词排（iOS refreshCandidatesAfterPhraseChange）。change 返回 null 是不改。
     */
    private fun changeCommonWords(change: (List<cn.enclavekb.enclave.words.CommonWord>, (String) -> String) -> List<cn.enclavekb.enclave.words.CommonWord>?) {
        lifecycleScope.launch(RimeRuntime.dispatcher) {
            val before = currentWords()
            val words = change(before, shownText()) ?: return@launch
            if (words != before) {
                cn.enclavekb.enclave.words.WordStore.saveWords(words)
                pendingWords = words to SystemClock.uptimeMillis()
            }
            withContext(Dispatchers.Main) {
                refreshCommonTexts(words)
                enqueue(KeyAction.Rebuild { if (writePhrases(words)) { session?.destroy(); session = null } })
            }
        }
    }

    /** 纠错试打用的第二个会话（引擎线程上调用），不动用户正在打的那个。 */
    private fun createProbeSession(): RimeSession? {
        if (RimeRuntime.loadedVersion == null) return null
        return RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID)?.also {
            // 九宫格时试打的会话也换成九宫格方案（07-4）。
            if (controller.nineKey) it.selectSchema(InputController.NINE_KEY_SCHEMA)
            it.setOption("ascii_mode", false)
            it.setOption("incognito", true)
        }
    }

    fun writeMetrics() {
        val summary = metrics.summary()
        if (summary.count == 0) return
        Log.i(METRICS_TAG, summary.format())
        try {
            summary.write(metricsFile(this))
        } catch (e: Exception) {
            Log.w(TAG, "write metrics failed", e)
        }
    }

    /**
     * 剪贴板变了（07-9）：只在键盘显示时管。只有开了「自动保存复制的内容」才读、才存。
     * 面板开着时只看描述（竖条圆点、提示行），不读：照 iOS 方案 A，剪贴板一栏露出来那一下（打开面板、点竖条恢复）才读，
     * 收成竖条时不读（design/clipboard-autosave CA1 ④；原来面板开着就读、竖条收着也读，12-09 对齐 iOS 改掉）。
     */
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!isInputViewActive) return@OnPrimaryClipChangedListener
        val quick = model.quick
        quick.notePrivateCopy()
        if (model.panel == KeysPanel.QUICK) quick.checkClipboard()
        quick.autoSave()
        // 07-8 帮回：只看剪贴板描述（时间、类型），不读内容（点帮回时才读）；弹键关闭时用于空框润色键。
        noteCopyForHelp(onStart = false)
    }

    /** 上次看过的剪贴板描述时间（ClipDescription.timestamp）。 */
    private var lastClipStamp = 0L

    /**
     * 帮回键要不要亮（07-8，05 定的条件）：只在帮回可用时，读剪贴板的描述（不读内容、不触发系统提示）；
     * 标了敏感、或不是文字的不亮；1 分钟从描述里的复制时间算。键盘弹出时（onStart）也补看一次：
     * 在别的 App 里复制时键盘没显示，收不到复制事件，像 iOS 比 changeCount 一样比时间。
     */
    private fun noteCopyForHelp(onStart: Boolean) {
        if (!ai.wantsCopyEvents) {
            // 不看描述；只把「键盘自己刚复制过」的标记消掉（clipboardChanged 这时什么都不记）。
            if (!onStart) ai.clipboardChanged()
            return
        }
        val d = runCatching { clipboard?.primaryClipDescription }.getOrNull() ?: return ai.invalidateCopy()
        val stamp = d.timestamp
        // 安卓 12 起同一次复制会来两次事件（系统给文字分好类以后再通知一次，时间戳不变）：第二次不算新复制。
        // 不挡的话，键盘自己复制（复制一条记录、复制 AI 的结果）时第一次把 ownCopyPending 消掉、第二次又把帮回键弹出来。
        if (if (onStart) stamp <= lastClipStamp else stamp == lastClipStamp) return
        lastClipStamp = stamp
        if (model.quick.isPrivateCopy(stamp) || AndroidQuickSource.isSensitive(d.extras) || !d.hasMimeType("text/*")) return ai.invalidateCopy()
        ai.clipboardChanged(ClipboardHistory.copiedAt(stamp, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
    }

    /** 无痕输入框（IME_FLAG_NO_PERSONALIZED_LEARNING，比如浏览器的无痕窗口）和密码框：不记剪贴板（07-9）。 */
    private fun isPrivateField(info: EditorInfo?): Boolean {
        info ?: return false
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return true
        return (info.inputType and InputType.TYPE_MASK_CLASS) in setOf(InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_NUMBER) && isPassword(info.inputType)
    }

    private fun isPassword(inputType: Int): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** 输入框类型：数字、电话出九宫格数字键盘；邮箱、网址、密码用英文（和 iOS 一样）。 */
    private fun hostField(info: EditorInfo?): HostField {
        val type = info?.inputType ?: return HostField.TEXT
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER -> HostField.NUMBER
            InputType.TYPE_CLASS_PHONE -> HostField.PHONE
            InputType.TYPE_CLASS_DATETIME -> HostField.NUMBER
            InputType.TYPE_CLASS_TEXT -> when {
                isPassword(type) -> HostField.PASSWORD
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> HostField.EMAIL
                variation == InputType.TYPE_TEXT_VARIATION_URI -> HostField.URL
                else -> HostField.TEXT
            }
            else -> HostField.TEXT
        }
    }

    /** 回车键跟着输入框的 imeOptions 变；多行输入框、不要回车动作的是换行。 */
    private fun hostReturn(info: EditorInfo?): HostReturn {
        val options = info?.imeOptions ?: return HostReturn.DEFAULT
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return HostReturn.DEFAULT
        return when (options and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_GO -> HostReturn.GO
            EditorInfo.IME_ACTION_SEARCH -> HostReturn.SEARCH
            EditorInfo.IME_ACTION_SEND -> HostReturn.SEND
            EditorInfo.IME_ACTION_NEXT -> HostReturn.NEXT
            EditorInfo.IME_ACTION_DONE -> HostReturn.DONE
            EditorInfo.IME_ACTION_PREVIOUS -> HostReturn.PREVIOUS
            else -> HostReturn.DEFAULT
        }
    }

    @VisibleForTesting
    val uiState: KeyboardUiState
        get() = KeyboardUiState(
            chinese = model.chinese,
            shift = model.shift,
            preedit = model.composition,
            candidates = model.candidates.ifEmpty { model.predictions },
            enterLabel = model.returnLook.title ?: "换行",
            needsDeploy = model.needsDeploy,
        )

    @VisibleForTesting
    var isInputViewActive = false
        private set

    /** 键盘界面最近一次画的是不是深色（仪器测试看切深浅色后键盘跟没跟上，第 63 条）。 */
    @VisibleForTesting
    @Volatile
    var composedDark: Boolean? = null
        private set

    /** 最近一次 onStartInputView 的时刻（uptime 毫秒）。键盘刚弹出时系统可能紧接着再调一次，仪器测试等它稳下来再操作。 */
    @VisibleForTesting
    var inputViewStartedAt = 0L
        private set

    companion object {
        private const val TAG = "EnclaveIme"
        /** 连按两下空格出句号：两下之间最多隔多久（iOS 0.45 秒）。 */
        private const val DOUBLE_SPACE_MS = 450L
        const val METRICS_TAG = "EnclaveMetrics"

        fun metricsFile(context: android.content.Context) = File(context.filesDir, "metrics/keyboard.txt")

        /** 测试工具「清空记录」：App 和键盘在同一个进程，键盘开着时内存里的记录也清掉，不然收起键盘又写回去。 */
        fun clearMetrics(context: android.content.Context) {
            active?.metrics?.clear()
            metricsFile(context).delete()
        }

        /** 现在的输入法服务实例（同一进程里只有一个），仪器测试用。 */
        @VisibleForTesting
        @Volatile
        var active: EnclaveImeService? = null
            private set
    }
}

/** F06：补全与学词共用开关和输入框限制。无痕及键盘自己的编辑框只补全，不写入个人词库。 */
internal enum class EnglishWordAccess { NONE, SUGGEST_ONLY, LEARN }

internal fun englishWordAccess(
    enabled: Boolean, field: HostField, privateField: Boolean, target: AiController.Target,
): EnglishWordAccess = when {
    !enabled || field == HostField.EMAIL || field == HostField.URL || field == HostField.PASSWORD ||
        (field == HostField.NUMBER && privateField) -> EnglishWordAccess.NONE
    privateField || target != AiController.Target.HOST -> EnglishWordAccess.SUGGEST_ONLY
    else -> EnglishWordAccess.LEARN
}

internal inline fun EnglishWordAccess.learnEnglish(
    suggestions: EnglishSuggestions, predictor: EnglishPredictor, key: KeyAction, before: () -> CharSequence?,
) {
    if (this != EnglishWordAccess.LEARN) return
    when (key) {
        KeyAction.Space, KeyAction.Enter, is KeyAction.Punct -> suggestions.learnCurrentWord(before())
        is KeyAction.Candidate -> suggestions.words.getOrNull(key.index)?.let(predictor::learn)
        else -> Unit
    }
}

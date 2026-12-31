package cn.enclavekb.enclave.ime.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.AiRun
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.AskMode
import cn.enclavekb.enclave.ai.AskRequest
import cn.enclavekb.enclave.ai.CardTextEditing
import cn.enclavekb.enclave.ai.ChatMessage
import cn.enclavekb.enclave.ai.CommandParser
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.EditSession
import cn.enclavekb.enclave.ai.FieldSpan
import cn.enclavekb.enclave.ai.ForcedSearchFailed
import cn.enclavekb.enclave.ai.HelpCopy
import cn.enclavekb.enclave.ai.HelpReply
import cn.enclavekb.enclave.ai.HelpWait
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.LLMFailure
import cn.enclavekb.enclave.ai.ModelOutput
import cn.enclavekb.enclave.ai.Prompts
import cn.enclavekb.enclave.ai.RequestRoute
import cn.enclavekb.enclave.ai.ReplyFollowUp
import cn.enclavekb.enclave.ai.ReplyTyping
import cn.enclavekb.enclave.ai.ReplyRequest
import cn.enclavekb.enclave.ai.RunFailed
import cn.enclavekb.enclave.ai.SearchDeclined
import cn.enclavekb.enclave.ai.SearchProvider
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.ai.DailyStats
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.ai.WebSearch
import cn.enclavekb.enclave.ai.WebSearchMode
import cn.enclavekb.enclave.ai.WordToken
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.settings.SendAccess
import cn.enclavekb.enclave.ai.Withdrawal
import cn.enclavekb.enclave.aiapp.WithdrawalCopy as W
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** AI 要输入法服务做的事（读写对方的输入框、提示、震动）。都在主线程调用。 */
interface AiHost {
    /** 光标前、后最多 n 个字（UTF-16），选中的文字。 */
    fun textBefore(n: Int): String
    fun textAfter(n: Int): String
    fun selectedText(): String?
    /** 写进对方输入框（有选中时替换选中）。 */
    fun commit(text: String): Boolean
    /**
     * 把光标前 before 个、后 after 个字（UTF-16）一下换成 text（替换、撤销、重做用；text 空就是删掉）。
     * 要一步换掉，不能先删光再写：有的 App 输入框一变空就重新连键盘（发送键跟着有没有字变的聊天框），
     * 写的那一下落在已经断开的连接上被丢掉，输入框就空了，结果只留在回答卡里（0.1_9 真机，用户 12-09 反馈快速模式不替换）。
     */
    fun replaceAround(before: Int, after: Int, text: String): Boolean
    /** 正在拼的拼音按原样上屏到原来的地方。 */
    fun finishComposition()
    val isComposing: Boolean
    fun feedback()
    fun toast(text: String, detail: String? = null)
    /** 打开主 App 的某一页（route 为 MainActivity 的 enclave.route）。 */
    fun openApp(route: String? = null, tab: String? = null)
    fun copy(text: String): Boolean
    fun canPaste(): Boolean
    /** 原输入框内的绝对位置。宿主不给位置时不可盲插。 */
    fun selection(): Pair<Int, Int>?
    fun openUrl(url: String)
    /** 读剪贴板里的文字（只在用户点帮回或粘贴时调）；敏感内容（密码等）返回 null。 */
    fun readClipboard(): String? = null
    /** 帮回用了从剪贴板读到的这段（去掉了首尾空白）：存进剪贴板记录、记成看过（07-9，iOS startHelpReply 里的 ClipboardHistory.add）。 */
    fun keepHelpRead(text: String) {}
    /** 选中光标前刚上屏的 n 个字（UTF-16）；做不到返回 false。语音结果一键润色用。 */
    fun selectBefore(n: Int): Boolean = false
}

/**
 * 键盘里的 AI（iOS KeyboardModel 里 AI 栏、回答卡、识意、帮回那部分，07-8）：
 * AI 栏 [抽屉][润色 ⌄][问答 ⌄][帮回][固定的风格键…][撤销|重做]；展开时上面是回答卡 + 识意框，左边替换 / 插入键。
 * 只在主线程上用。状态都是 Compose 的 State，界面直接读。
 */
class AiController(private val host: AiHost, private val scope: CoroutineScope) {
    enum class Target { HOST, INSTRUCTION, CARD }
    enum class AIRow { PROMPTS, ANSWER_STYLES }
    enum class RunOrigin { POLISH, ASK }
    enum class QuickStatus { RUNNING, DONE, FAILED }
    enum class ResultUse { REPLACED, INSERTED }
    enum class ReplaceNote {
        PARTIAL, MISMATCH, REFUSED, NOT_INSERTED, UNKNOWN;

        fun message(): String = when (this) {
            PARTIAL -> L("只替换了读到的一段，整段请先全选", "Only the part read was replaced. Select all for the whole text", "読んだ部分だけ置き換えました。全体は全選択から")
            MISMATCH -> L("输入框改过了，没有替换，可以改用插入", "The text changed, so nothing was replaced. Try Insert instead", "入力欄が変わったため置き換えていません。挿入をお使いください")
            REFUSED -> L("没能替换，原文没动，可能超过了字数上限", "Not replaced. The result may be over the limit", "置き換えていません。文字数超過の可能性があります")
            NOT_INSERTED -> L("没能插入，输入框没变，可能超过了字数上限", "Not inserted. The result may be over the limit", "挿入していません。文字数超過の可能性があります")
            UNKNOWN -> L("请检查输入框，确认文字是否已写入", "Check the text field to see if the text was entered.", "入力欄に文字が反映されたかご確認ください。")
        }
    }
    enum class Purpose { POLISH, ANSWER }
    enum class CardTint { POLISH, ANSWER, HELP }

    sealed interface Gate {
        /** 还没同意隐私政策（iOS AIGate.privacy）：不发任何请求，提示去 App 的「设置 › 隐私」同意。点卡片收起。 */
        data object Privacy : Gate
        data class NoKey(val purpose: Purpose) : Gate
        enum class Stopped : Gate { CHECK, PAUSED, CLOSED, REMOVED }
        class Consent(
            val endpoint: String, val previous: String?, val purpose: Purpose,
            val transfer: Boolean = false, val classify: Boolean = false, val selected: Boolean = false,
        ) : Gate
    }

    class SearchPrompt(val provider: SearchProvider, val disabled: Boolean, val forced: Boolean = false)

    /** 回答卡展开、焦点在识意框时回车的样子（iOS EnterAI）。 */
    /** moving：执行中回车键上停止图标的高光绕圈（关了「执行时的动画」或系统关了动画时停在上边）。 */
    data class EnterAI(val polish: Boolean, val ask: Boolean, val empty: Boolean, val running: Boolean, val moving: Boolean = false)

    /** 键上的成功动效：哪颗键（polish / ask / 风格 id / help），什么时候。 */
    data class KeySuccess(val key: String, val at: Long)

    /**
     * 一次替换、插入（iOS FieldEdit，T131）。around：改的那段前后的字（改之前读的），撤销、重做前核对光标没挪（iOS bug #59）；
     * null 不核对。spanAfter：撤销、重做写回去的那段后面是什么，下一次替换照它核对光标后（替换选中的字时不知道，iOS 0.99 复审 Q7）。
     * typedAt：记下（或撤销、重做挪过去）那一刻的 [hostTyped]：之后又打过字，核对从严（iOS 0.99 复审 S2）。
     */
    private data class FieldEdit(
        val inserted: String,
        val original: String,
        val use: ResultUse,
        val around: FieldSpan.Around?,
        val spanAfter: FieldSpan.Around.Edge = FieldSpan.Around.Edge.Unknown,
        val typedAt: Int = 0,
    )

    /** 撤销、重做前读一次的光标前后和选中的字。 */
    private data class Caret(val before: String, val after: String, val selected: String)

    private class LastRun(
        val route: RequestRoute, val messages: List<ChatMessage>, val pending: EditSession, val ask: AskRequest?, val reply: ReplyRequest?,
        val origin: RunOrigin, val polish: Boolean, val style: StylePreset?, val answerStyle: StylePreset?,
        val revision: Long, val selection: SendingField?, val sameKeys: () -> Boolean,
        val permit: SendAccess.Ticket = SendAccess.Ticket(),
        var needAnswer: Boolean = ask?.forced == AskMode.ANSWER,
    ) {
        fun endpoints() = listOfNotNull(route.polish, route.answer.takeIf { needAnswer })
            .mapNotNull { ConsentStore.endpoint(it.baseURL) }.distinct()
        fun current() = endpoints().all { permit.approved(it) }
    }

    private data class LastAsk(val question: String, val kind: AskMode, val index: Int, var used: Boolean = false)

    // MARK: 设置

    var settings by mutableStateOf(AiServices.settings)
        private set

    /** 键盘弹出、回到键盘时重新读（App 里可能改过接口、风格）。 */
    fun reload() {
        settings = AiServices.settings
        refreshSearchPrompt()
    }

    private fun updateSetting(key: String, value: JsonElement?) {
        val map = settings.json.toMutableMap()
        if (value == null) map.remove(key) else map[key] = value
        settings = AiSettings(JsonObject(map))
        AiServices.set(key, value)
    }

    val store get() = AiServices.store

    /**
     * 执行中、成功时放完整动效（iOS `settings.polishAnimation && !reduceMotion`）：App 里「执行时的动画」开着，系统也没关动画
     * （开发者选项「动画时长缩放」关掉、或无障碍「移除动画」时 [android.animation.ValueAnimator.areAnimatorsEnabled] 是 false）。
     * 关着时：键上星星只轻微闪、停止图标高光不绕圈、成功只淡入淡出绿勾，回答卡不转流光边框、不扫光。
     */
    val fullMotion: Boolean get() = settings.polishAnimation && systemAnimationsOn()

    private var privateField by mutableStateOf(false)
    val showsPolishKey: Boolean get() = !privateField && settings.showsPolishKey(store)
    val showsAnswerKey: Boolean get() = !privateField && settings.showsAnswerKey(store)
    /** 两个都没有：AI 栏只剩抽屉和撤销重做，展开的卡上写怎么配置（iOS 的 checklist）。 */
    val aiBlocked: Boolean get() = privateField || (!settings.polish.isConfigured && !settings.usesAnswerEndpoint)

    // MARK: 状态

    var expanded by mutableStateOf(false)
        private set
    var target by mutableStateOf(Target.HOST)
        private set
    private var instructionText by mutableStateOf("")
    var instruction: String
        get() = instructionText
        private set(value) {
            if (instructionText != value) askAutoFill = null
            instructionText = value
        }
    /** 识意框光标（UTF-16 下标）。 */
    var instructionCaret by mutableStateOf(0)
        private set
    /** 识意框里的字全选着：直接打字就覆盖。 */
    var askSelected by mutableStateOf(false)
        private set
    var session by mutableStateOf<EditSession?>(AiServices.sessions.load())
        private set
    var streamingText by mutableStateOf("")
        private set
    var isRunning by mutableStateOf(false)
        private set
    var runOrigin by mutableStateOf<RunOrigin?>(null)
        private set
    var askRunning by mutableStateOf(false)
        private set
    var replyRunning by mutableStateOf(false)
        private set
    var askKind by mutableStateOf<AskMode?>(null)
        private set
    var askAuto by mutableStateOf(false)
        private set
    var askSearching by mutableStateOf(false)
        private set
    var searchPrompt by mutableStateOf<SearchPrompt?>(null)
        private set
    private var searchReply: CompletableDeferred<Boolean>? = null
    var gate by mutableStateOf<Gate?>(null)
        private set
    private var afterConsent: (() -> Unit)? = null
    private var gateValid: (() -> Boolean)? = null
    private var gateInputCurrent: (() -> Boolean)? = null
    private var gateInput: SendingField? = null
    private var confirmedInput: SendingField? = null
    private var gatePermit: SendAccess.Ticket? = null
    private var granting: Gate.Consent? = null
    private var transferReply: CompletableDeferred<Boolean>? = null
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf<LLMFailure?>(null)
        private set
    var failureDetail by mutableStateOf<String?>(null)
        private set
    var failureProvider by mutableStateOf("")
        private set
    var failureDetailShown by mutableStateOf(false)
    var partialResult by mutableStateOf<Pair<String, Boolean?>?>(null)
        private set
    var responseSlow by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var stoppedAnswer by mutableStateOf<String?>(null)
        private set
    var resultUse by mutableStateOf<ResultUse?>(null)
        private set
    /** 这一版替换过、插入过哪几样（iOS resultUses）：替换后又插入，两颗键都打「用过」的小勾；撤销哪一样就去掉哪一样。 */
    var resultUses by mutableStateOf<Set<ResultUse>>(emptySet())
        private set
    var resultStale by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    /** 打开着的风格下拉框。 */
    var aiRow by mutableStateOf<AIRow?>(null)
    var quickStatus by mutableStateOf<QuickStatus?>(null)
        private set
    var unseenResult by mutableStateOf(false)
        private set
    var copied by mutableStateOf(false)
        private set
    /** 卡片展开到 4 行。 */
    var cardTall by mutableStateOf(false)
    var cardDraft by mutableStateOf("")
        private set
    var cardCaret by mutableStateOf(0)
        private set
    var cardStart by mutableStateOf(0)
        private set
    val cardSelected get() = cardStart < cardCaret
    var editMenu by mutableStateOf(false)
        private set
    var canPaste by mutableStateOf(false)
        private set
    var menuX by mutableStateOf(0f)
    var menuY by mutableStateOf(0f)

    var helpCopy by mutableStateOf<HelpCopy?>(null)
        private set
    var helpWait by mutableStateOf<HelpWait?>(null)
    /** 等待条走满的那一刻（B3，iOS helpWaitLanded）：笔刷提亮后淡掉、整张卡闪一下。 */
    var helpWaitLanded by mutableStateOf<Long?>(null)
    /** 走满后 0.45 秒内：画整卡闪光和绿边。 */
    var helpWaitFlashing by mutableStateOf(false)
    /** 笔刷还要画（走满、打断后还要淡出一会儿）。 */
    var helpWaitBrushOn by mutableStateOf(false)
        private set
    var replaceNote by mutableStateOf<ReplaceNote?>(null)
        private set
    /** 这次是点哪颗固定键（风格 id，帮回键是 [HELP_KEY]）发起的；点润色键、问答键时为 null。 */
    var lastRunPin by mutableStateOf<String?>(null)
        private set
    /** 长按固定键弹的「取消固定」。 */
    var pinMenu by mutableStateOf<String?>(null)
    var keySuccess by mutableStateOf<KeySuccess?>(null)
        private set
    /** 每颗键晃了几次（空输入框点了、出错）。 */
    var keyShakes by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    /** 满 5 个还点了空心图钉的那一条（SD1 ⑤，iOS pinLimitHit）：下拉框里那一行变红 1.5 秒。 */
    var pinLimitHit by mutableStateOf<String?>(null)
        private set
    /** 每条风格因为满 5 个晃了几次（图钉跟着晃，iOS pinLimitShakes）。 */
    var pinLimitShakes by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    private var job: Job? = null
    @Volatile private var runToken = 0
    private var lastRun: LastRun? = null
    private var lastAsk: LastAsk? = null
    private var quickSource: String? = null
    private var quickCaret: Caret? = null
    /** 发给 AI 的那段输入框文字在哪（选中时是选中的字）。替换照它换，不在按替换时重算。 */
    private var readSpan: FieldSpan? = null
        set(value) {
            field = value
            readSpanTyped = hostTyped
        }
    /** 记下 [readSpan] 那一刻的 [hostTyped]：之后又打过字，替换前核对从严（iOS 0.99 复审 S2，见 FieldSpan.precedes）。 */
    private var readSpanTyped = 0
    /**
     * 经键盘打进对方输入框的净字数（上屏加、退格减，回车也算），只用来比「记下以后又打过字没有」（iOS hostTyped，0.99 复审 S2）。
     * AI 替换、插入、撤销、重做自己写的字不算。
     */
    private var hostTyped = 0
    private val undoStack = ArrayList<FieldEdit>()
    private val redoStack = ArrayList<FieldEdit>()
    /** 对方输入框变了以后排着的一次撤销、重做核对（[refreshUndoState]）。 */
    private var undoCheck: Job? = null
    private var runStyleOverride: StylePreset? = null
    private var runAnswerStyleOverride: StylePreset? = null
    /** 点「问答」时自动填进识意框的那句（问题本身），不算要求。 */
    private var askAutoFill: String? = null
    private var askChoice: AskMode? = null
    private var cardEditFrom = 0
    private var helpTimer: Job? = null
    private var waitConfig: AiConfig? = null
    private var waitAllowed: (() -> Boolean)? = null
    private var replyCopy by mutableStateOf<Int?>(null)
    private var replyIndex = -1
    private var replySession: String? = null
    private var replyTyping: ReplyTyping? = null

    fun leaveReply() {
        replyCopy = null
        replyTyping = null
    }

    private val replyEligible: Boolean
        get() = expanded && !privateField && helpReplyAvailable && !isRunning && stoppedAnswer == null &&
            errorMessage == null && resultUse == null && !cardEditWillAppend && replyCopy == copyCount &&
            session?.let { it.historyID == replySession && it.currentIndex == replyIndex && it.currentIsReply && !it.currentUsed } == true

    private fun replyField() = readCaret().let { it.before + it.selected + it.after }

    private fun liveReply(): EditSession.ReplySource? {
        if (!replyEligible) return null
        if (replyTyping?.matches(replyField()) != true) {
            leaveReply()
            return null
        }
        return session?.currentReplySource
    }

    private var copyCount by mutableStateOf(0)
    /** 键盘自己刚复制过（复制回答）：下一次剪贴板变化不算对方的话。 */
    private var ownCopyPending = false

    // MARK: 派生

    val hasResult: Boolean get() = session?.current != null
    val showsNewResult: Boolean get() = unseenResult && !expanded && hasResult
    val canAsk: Boolean get() = instruction.isNotBlank()
    val helpWaiting: Boolean get() = helpWait?.interrupted == false
    val shownResultText: String? get() = stoppedAnswer ?: session?.current
    /**
     * 替换、插入能不能用：只看有没有要写的那一版（iOS resultReady 只看 session?.current）。
     * 不看 isRunning：收起时点润色（快速模式）是在生成收尾、isRunning 还没清的时候就替换的。原来这里带着 !isRunning，
     * replace() 悄悄返回，键上照样放成功动效，结果却只在回答卡里（真机，用户 12-09 反馈；iOS 0.96_4 引入、0.96_8 修的同一个坑）。
     * 回答卡上替换 / 插入键能不能点另外管（ResultKey：生成中、出错时不能点）。
     */
    private val resultReady: Boolean get() = hasResult || stoppedAnswer != null

    val cardTint: CardTint
        get() {
            if (isRunning) return if (replyRunning) CardTint.HELP else if (askKind == AskMode.ANSWER) CardTint.ANSWER else CardTint.POLISH
            if (stoppedAnswer != null) return CardTint.ANSWER
            val s = session ?: return CardTint.POLISH
            if (s.current == null) return CardTint.POLISH
            if (s.currentIsReply) return CardTint.HELP
            return if (s.currentIsAnswer) CardTint.ANSWER else CardTint.POLISH
        }

    val helpReplyAvailable: Boolean get() = !privateField && settings.helpReplyUsable(store)
    val helpShowsPending: Boolean get() = helpReplyAvailable && helpCopy?.pending() == true
    val helpFieldHasText: Boolean get() = hostHasText || (target == Target.HOST && host.isComposing)
    /** 「复制后弹出帮回键」关着、有待回的复制：润色键换成帮回图标；输入框空时点润色就是帮回。 */
    val polishKeyHelpLogo: Boolean get() = helpShowsPending && !settings.helpAuto && !helpFieldHasText
    val polishKeyHelps: Boolean get() = polishKeyHelpLogo

    /** 弹出了帮回键、输入框空（iOS helpReplyHint，T96 图 ③）：识意框灰字写「想怎么回？可以留空」。 */
    val helpReplyHint: Boolean
        get() = expanded && helpReplyAvailable && settings.helpAuto && helpShowsPending && !helpFieldHasText && !isRunning && target != Target.CARD

    /** 卡上是帮回写的一版、不在生成中（iOS helpAgainHint，HR1 第 1 条）：灰字写「补充要求，再点「帮回」重写」。 */
    val helpAgainHint: Boolean
        get() = replyEligible

    /** 问答键右边弹出的帮回键：有待回的复制时弹出；这颗键发起的帮回还没完时先不收。 */
    val helpKeyShown: Boolean
        get() {
            if (!helpReplyAvailable || !settings.helpAuto) return false
            if (helpShowsPending || helpWait != null) return true
            if (lastRunPin != HELP_KEY) return false
            if (isRunning || quickStatus == QuickStatus.FAILED) return true
            return replyEligible
        }

    /** 识意框里有还没用过的要求：帮回键外面亮一圈绿。 */
    val helpKeyRing: Boolean
        get() {
            if (!expanded || isRunning) return false
            val request = helpRequest
            if (request.isEmpty()) return false
            if (helpWait?.interrupted == true) return true
            if (!replyEligible) return false
            val source = session?.currentReplySource ?: return false
            return source.request?.trim() != request
        }

    var hostHasText by mutableStateOf(false)

    /** 回答卡展开、焦点在识意框：回车是识意（第 70 条）。正在拼音时还是「确认」。 */
    val enterAI: EnterAI?
        get() {
            if (!expanded || target != Target.INSTRUCTION || host.isComposing) return null
            val polish = showsPolishKey
            val ask = showsAnswerKey
            if (!polish && !ask) return null
            return EnterAI(polish, ask, empty = !canAsk && !isRunning && helpWait == null, running = isRunning, moving = fullMotion)
        }

    // MARK: 键盘弹出、收起

    /** [restarting]：同一个输入框重新开始输入（有的 App 点一下输入框就这样），不算键盘重新弹出。 */
    fun onShown(restarting: Boolean = false) {
        reload()
        if (privateField) return
        // 上次出了结果却没写进历史的，趁会话还在先补上（iOS dropStaleSessionOnAppear 同样先补再丢）。
        AiServices.sessions.recoverLater()
        // 照 iOS 每次弹出（KeyboardViewController viewWillAppear）：上一个输入框停下的回答不带过来；
        // 输入框里已经是别的文字，就丢掉上一次的会话、清空识意框（iOS dropStaleSessionOnAppear）。
        // 原来不比：换到别的 App 打开键盘，回答卡还是上一个 App 的结果和要求。
        if (!restarting) {
            stoppedAnswer = null
            if (target != Target.CARD && !isRunning && dropSession(CommandParser.parse(readField().first).content)) updateInstruction("")
        }
        // 用户点过对方输入框（hostFocused）就留在那里：有的 App 点输入框时会重新开始输入，键盘跟着走一遍弹出，不能又抢回识意框。
        if (target == Target.HOST) target = restingTarget
    }

    /** 刚说完的一段语音（还在光标前），AI 栏上出「润色这段」；打字、换输入框、收键盘后消失。 */
    var voiceText by mutableStateOf<String?>(null)
        private set

    /** 语音结果上屏到对方输入框后调用（07-8：一键送去 AI 润色）。 */
    fun voiceCommitted(text: String) {
        voiceText = text.takeIf { it.isNotBlank() && target == Target.HOST && showsPolishKey && !isRunning }
    }

    /** 点「润色这段」：选中刚说的那段，按现在的风格润色（只发这段，不发整个输入框）。 */
    fun polishVoice() {
        val text = voiceText ?: return
        voiceText = null
        if (!host.textBefore(text.length).endsWith(text) || !host.selectBefore(text.length)) {
            host.toast(L("这段话已经改过了，选中后再点润色", "The text changed. Select it and tap Polish.", "文章が変わりました。選択してから「整える」を押してください"))
            return
        }
        polishKeyTapped()
    }

    fun clearVoiceText() {
        voiceText = null
    }

    fun onHidden() {
        closeWords()
        dismissEditMenu()
        leaveReply()
        stop()
        dismissGate()
        lastRun = null
        voiceText = null
        cancelHelpWait()
        if (target == Target.CARD) finishCardEdit()
        aiRow = null
        pinMenu = null
        gate = null
    }

    /** 换了输入框：撤销记录是那个输入框的，不能拿到别的框里用。 */
    fun onNewField(privateInput: Boolean = false) {
        // 自动填入的问题只属于原宿主。手动改写会解除标记，同框 restart 不经过此处。
        if (askAutoFill != null && instruction.trim() == askAutoFill) updateInstruction("")
        askAutoFill = null
        closeWords()
        dismissEditMenu()
        if (target == Target.CARD) {
            cardDraft = ""
            updateCardCaret(0)
            target = Target.HOST
        }
        privateField = privateInput
        stop()
        dismissGate()
        cancelHelpWait()
        dismissError()
        voiceText = null
        lastRun = null
        lastAsk = null
        streamingText = ""
        stoppedAnswer = null
        helpCopy = null
        ownCopyPending = false
        leaveReply()
        if (privateInput || session?.replySources?.isNotEmpty() == true) forgetCard()
        undoStack.clear()
        redoStack.clear()
        updateUndoState(verify = false)
        readSpan = null
        resultUse = null
        resultUses = emptySet()
        resultStale = false
    }

    private fun forgetCard() {
        session = null
        target = Target.HOST
        cardDraft = ""
        updateCardCaret(0)
        instruction = ""
        instructionCaret = 0
        askAutoFill = null
        askSelected = false
        expanded = false
        aiRow = null
        pinMenu = null
        unseenResult = false
    }

    fun clearHistory() {
        onNewField(privateField)
        forgetCard()
    }

    // MARK: 打字去哪

    /** 识意框或卡片里收字：返回 true 说明收下了，不用送到对方输入框。 */
    fun insert(text: String): Boolean {
        dismissEditMenu()
        when (target) {
            Target.HOST -> return false
            Target.INSTRUCTION -> {
                if (helpWait?.interrupted == false) interruptHelpWait()
                if (askSelected) {
                    askSelected = false
                    updateInstruction(text)
                } else {
                    val caret = instructionCaret.coerceIn(0, instruction.length)
                    instruction = instruction.substring(0, caret) + text + instruction.substring(caret)
                    instructionCaret = caret + text.length
                }
                return true
            }
            Target.CARD -> {
                val start = cardStart
                cardDraft = cardDraft.replaceRange(start, cardCaret, text)
                updateCardCaret(start + text.length)
                return true
            }
        }
    }

    /** 有选区先删选区，否则按完整字符退格。 */
    fun delete(count: Int = 1): Boolean {
        dismissEditMenu()
        when (target) {
            Target.HOST -> return false
            Target.INSTRUCTION -> {
                if (askSelected) {
                    askSelected = false
                    updateInstruction("")
                    return true
                }
                val (text, caret) = deleteBefore(instruction, instructionCaret, count)
                instruction = text
                instructionCaret = caret
                return true
            }
            Target.CARD -> {
                if (cardSelected) return insert("")
                val (text, caret) = deleteBefore(cardDraft, cardCaret, count)
                cardDraft = text
                updateCardCaret(caret)
                return true
            }
        }
    }

    private fun deleteBefore(text: String, caret: Int, count: Int): Pair<String, Int> {
        val start = CardTextEditing.move(text, caret, -count)
        return text.substring(0, start) + text.substring(caret.coerceIn(0, text.length)) to start
    }

    /** 回车：识意框里是识意，卡片里换行。 */
    fun enter(): Boolean = when (target) {
        Target.HOST -> false
        Target.INSTRUCTION -> {
            enterAskTapped()
            true
        }
        Target.CARD -> insert("\n")
    }

    /** 空格滑动移光标。 */
    fun moveCaret(steps: Int): Boolean {
        dismissEditMenu()
        return when (target) {
            Target.HOST -> false
            Target.INSTRUCTION -> {
                askSelected = false
                instructionCaret = CardTextEditing.move(instruction, instructionCaret, steps)
                true
            }
            Target.CARD -> {
                updateCardCaret(CardTextEditing.move(cardDraft, if (steps < 0) cardStart else cardCaret, steps))
                true
            }
        }
    }

    /** 光标前的字（英文补全、句首大写用）。 */
    fun textBeforeCaret(n: Int): String? = when (target) {
        Target.HOST -> null
        Target.INSTRUCTION -> instruction.substring(0, instructionCaret.coerceIn(0, instruction.length)).takeLast(n)
        Target.CARD -> cardDraft.take(cardStart).takeLast(n)
    }

    fun updateInstruction(text: String) {
        dismissEditMenu()
        askSelected = false
        instruction = text
        instructionCaret = text.length
    }

    fun updateInstructionCaret(index: Int) {
        askSelected = false
        dismissEditMenu()
        instructionCaret = CardTextEditing.move(instruction, index)
    }

    /** 点识意框：打字回到框里；帮回等着时先停下，等写要求。 */
    fun tapInInstruction(caret: Int, long: Boolean) {
        val show = long || (target == Target.INSTRUCTION && !askSelected && caret == instructionCaret)
        focusAsk(caret)
        if (show) showEditMenu()
    }

    fun focusAsk(caret: Int? = null) {
        dismissEditMenu()
        closeWords()
        if (helpWait?.interrupted == false) interruptHelpWait()
        if (target == Target.CARD) finishCardEdit()
        aiRow = null
        hostFocused = false
        focusedAt = System.currentTimeMillis()
        if (target != Target.INSTRUCTION) {
            host.finishComposition()
            target = Target.INSTRUCTION
        }
        if (caret != null) updateInstructionCaret(caret) else askSelected = false
    }

    /**
     * 用户点过对方的输入框（iOS hostFocused）：抽屉展开着也打进对方输入框。展开、收起抽屉，点识意框时清掉。
     * 不在卡片里改字时，打字去哪看 [restingTarget]。
     */
    private var hostFocused = false

    /** 不在卡片里改字时打字去哪（iOS restingTarget）：识意展开着、没点过对方输入框就进识意框，否则进对方输入框。 */
    private val restingTarget: Target get() = if (expanded && !hostFocused) Target.INSTRUCTION else Target.HOST

    /**
     * 用户点了对方的输入框（系统的 onViewClicked）：展开着、正打进识意框时，打字换回对方输入框。
     * 不看光标挪没挪（iOS hostSelectionChanged 一样）：输入框空着、或光标本来就在末尾时点一下光标不动，
     * 原来只靠 onUpdateSelection 收不到，字一直打进识意框（0.1_5 真机，用户 12-08 反馈）。是手指点的，不用防抖。
     */
    fun hostTapped() {
        dismissEditMenu()
        if (!expanded || target != Target.INSTRUCTION) return
        switchToHost()
    }

    /** 对方输入框的光标变了（不是键盘自己改的）：同上。自己不发 onViewClicked 的输入框（网页、自绘的编辑框）靠这个。 */
    fun hostSelectionChanged(byKeyboard: Boolean) {
        if (gateInputCurrent?.invoke() == false) dismissGate()
        if (byKeyboard || !expanded || target != Target.INSTRUCTION) return
        // 刚展开抽屉、刚点识意框 0.8 秒内：键盘变高、换焦点带出来的光标通知，不算用户点的。
        if (System.currentTimeMillis() - focusedAt < 800) return
        switchToHost()
    }

    private fun switchToHost() {
        dismissEditMenu()
        // 同一输入框的文字或光标变动也会切回宿主。保留词块和原位置，让 useWords 拒绝错位写入。
        // 真正切换输入框或收键盘由 onNewField / onHidden 清空面板。
        host.finishComposition()
        aiRow = null
        askSelected = false
        hostFocused = true
        target = Target.HOST
    }

    private var focusedAt = 0L

    /** 点了「替换」「插入」、横屏识意框模式列的「切换」：打字回到对方输入框，回车直接发送。 */
    fun focusHostAfterResult() {
        if (target != Target.INSTRUCTION) return
        switchToHost()
    }

    // MARK: 展开、收起

    fun updateExpanded(value: Boolean) {
        if (value && privateField) return
        if (value == expanded) return
        dismissEditMenu()
        closeWords()
        if (target == Target.CARD) finishCardEdit()
        host.finishComposition()
        if (value) clearQuickStatus()
        expanded = value
        focusedAt = System.currentTimeMillis()
        hostFocused = false
        aiRow = null
        if (value) {
            unseenResult = false
            askSelected = instruction.isNotEmpty()
            instructionCaret = instruction.length
            target = Target.INSTRUCTION
        } else {
            askSelected = false
            target = Target.HOST
            cancelHelpWait()
        }
    }

    fun togglePanel() = updateExpanded(!expanded)

    fun toggleRow(row: AIRow) {
        dismissEditMenu()
        closeWords()
        if (target == Target.CARD) finishCardEdit()
        // 正在拼的拼音先上屏再开下拉框（iOS toggleRow 的 finishComposition）：原来拼音留着，选完风格回来接着拼，容易打错框。
        host.finishComposition()
        pinMenu = null
        aiRow = if (aiRow == row) null else row
    }

    // MARK: 设置风格

    fun selectStyle(style: StylePreset) {
        updateSetting("selectedStyleID", JsonPrimitive(style.id))
        aiRow = null
    }

    fun selectAnswerStyle(style: StylePreset) {
        updateSetting("selectedAnswerStyleID", JsonPrimitive(style.id))
        aiRow = null
    }

    fun togglePin(style: StylePreset) {
        val next = settings.togglePin(style.id)
        if (next == null) {
            if (aiRow != null) {
                // 下拉框开着（SD1 ⑤）：被点的那一行变红、图钉抖一下，1.5 秒后变回；框不收。连着点就从最后一次起算。
                val id = style.id
                val shakes = (pinLimitShakes[id] ?: 0) + 1
                pinLimitHit = id
                pinLimitShakes = pinLimitShakes + (id to shakes)
                scope.launch {
                    delay(PIN_LIMIT_MS)
                    if (pinLimitHit == id && pinLimitShakes[id] == shakes) pinLimitHit = null
                }
            } else {
                host.toast(pinLimitText)
            }
        } else {
            updateSetting("pinnedStyleIDs", AiSettings.idsJson(next))
        }
        pinMenu = null
    }

    fun toggleHelpPopup() {
        updateSetting("helpAuto", JsonPrimitive(!settings.helpAuto))
        updateSetting("helpPinned", null)
        pinMenu = null
    }

    // MARK: 读输入框

    private fun fieldSpan(): FieldSpan = FieldSpan.of(host.textBefore(FIELD_READ), host.textAfter(FIELD_READ), settings.longText)

    /** 光标（选中的字）前后系统给的那两截，记下来撤销、重做时核对。 */
    private fun currentAround() = FieldSpan.Around(host.textBefore(FIELD_READ), host.textAfter(FIELD_READ))

    /** AI 读输入框：有选中读选中的；没选中按 [FieldSpan] 读光标附近的一段。remember：这次读到的就是要发的，替换时照它删。 */
    fun readField(remember: Boolean = false): Pair<String, Boolean> {
        val selected = host.selectedText()
        if (!selected.isNullOrEmpty()) {
            // 记下读的是选中的那段和它前面的字（iOS 0.99 复审 Q1、S1）：之后取消了选中再点「替换」，光标要还停在那段后面才替换，
            // 对不上报「对不上」。原来记成没读过，替换时在光标处现算一段，选中改写的结果把整段换掉。
            // 光标后不核对：有的 App 选中时把选中的字也算进光标后（iOS 0.99 复审 Q7）。
            if (remember) readSpan = FieldSpan.written(selected, before = currentAround().before)
            return selected to true
        }
        val span = fieldSpan()
        if (remember) readSpan = span
        return span.text to false
    }

    /** 仅本次操作持有，绝不写日志或持久化。选区与正文分开读取时必须相符。 */
    private class SendingField(
        val range: Pair<Int, Int>?, val text: String, val selected: Boolean, val edits: Int,
    ) {
        fun matches(other: SendingField?) = other != null && range == other.range && text == other.text &&
            selected == other.selected && edits == other.edits
    }

    /** 本次点击触发的组字先落定，再绑定范围。授权途中产生的新组字不借旧点击提交。 */
    private fun finishForCapture(): Boolean {
        if (privateField) return false
        if (host.isComposing) {
            if (confirmedInput != null) return false
            host.finishComposition()
        }
        return !host.isComposing
    }

    private fun sendingField(remember: Boolean = false): SendingField? {
        if (privateField) return null
        val range = host.selection()
        val selected = host.selectedText()?.takeIf { it.isNotEmpty() }
        if (range != null && kotlin.math.abs(range.first - range.second) != (selected?.length ?: 0)) return null
        val span = if (selected == null) fieldSpan() else null
        val input = SendingField(range, selected ?: span!!.text, selected != null, hostTyped)
        if (range != host.selection() || selected != host.selectedText()?.takeIf { it.isNotEmpty() }) return null
        if (confirmedInput?.matches(input) == false) return null
        if (remember) readSpan = span ?: FieldSpan.written(input.text, before = currentAround().before)
        return input
    }

    /** 只在键盘主线程读取宿主，许可事务里不跨线程查询输入连接。 */
    private fun bindInput(input: SendingField?) {
        val original = instruction
        val card = session
        val draft = cardDraft
        val revision = AiServices.sessions.revision()
        gateInput = input
        gateInputCurrent = {
            !privateField && instruction == original && session === card && cardDraft == draft &&
                AiServices.sessions.revision() == revision && (input == null || input.matches(sendingField()))
        }
    }

    private val fieldIsBlank: Boolean
        get() {
            if (!host.selectedText().isNullOrEmpty()) return false
            return (host.textBefore(FIELD_READ) + host.textAfter(FIELD_READ)).isBlank()
        }

    /**
     * 输入框里的文字和当前会话对不上时丢掉会话（iOS dropSession），返回是否丢掉了。
     * 刚把结果替换或插入进输入框的（resultUse 不是 null），手改过也还算这次会话，再润的结果接着往后翻；
     * 原来不看这一条，改多了就丢掉会话，历史断成两条。丢掉时存着的那份也清掉（iOS SessionStore.save(nil)），
     * 原来只清内存，键盘进程重启后又读回上一次的会话。
     */
    private fun dropSession(unlessBelongsTo: String): Boolean {
        val s = session ?: return false
        if (resultUse != null || s.continues(unlessBelongsTo)) return false
        applySession(null)
        lastAsk = null
        return true
    }

    // MARK: 提示卡

    private fun keyFor(purpose: Purpose): String? =
        if (purpose == Purpose.ANSWER) AiServices.answerKey(settings) else AiServices.polishKey

    /** 能不能现在发给模型；不能时弹出对应的提示卡。 */
    private fun blockedGate(old: Boolean): Gate? {
        val policy = SendAccess.policy.state.value
        val ai = SendAccess.ai.state.value
        return when {
            policy.signal == Withdrawal.Signal.CHECK -> Gate.Stopped.CHECK
            policy.step != Withdrawal.Step.IDLE -> Gate.Stopped.PAUSED
            !PrivacyConsent.isAgreed() -> if (SendAccess.policyWithdrawn()) Gate.Stopped.CLOSED else Gate.Privacy
            ai.signal == Withdrawal.Signal.CHECK -> Gate.Stopped.CHECK
            ai.step != Withdrawal.Step.IDLE -> Gate.Stopped.PAUSED
            old && SendAccess.aiWithdrawn() -> Gate.Stopped.REMOVED
            else -> null
        }
    }

    private fun passGate(
        purpose: Purpose = Purpose.POLISH, classify: Boolean = false, input: SendingField? = null,
        selectedContext: Boolean = false, then: () -> Unit,
    ): Boolean {
        if (privateField) return false
        reload()
        // 没同意隐私政策前润色、问答、帮回、联网搜索都不发（照 iOS passGate，排在没配接口前面）。
        blockedGate(old = false)?.let {
            dismissGate()
            gate = it
            return false
        }
        val config = if (purpose == Purpose.ANSWER) settings.answer else settings.polish
        if (!config.isConfigured || keyFor(purpose) == null && !isLocal(config.baseURL)) {
            gate = Gate.NoKey(purpose)
            return false
        }
        val endpoint = ConsentStore.endpoint(config.baseURL) ?: run {
            gate = Gate.NoKey(purpose)
            return false
        }
        val permit = SendAccess.Ticket()
        if (!permit.current(endpoint)) return false
        if (ConsentStore.isConsented(store, endpoint)) return true
        val key = keyFor(purpose)
        val a = settings.polish
        val b = settings.answer
        dismissGate()
        gatePermit = permit
        // 帮回也可能附带宿主当前文字。这里不读取剪贴板。
        val bound = input ?: if (purpose == Purpose.POLISH) {
            if (!finishForCapture()) return false
            sendingField() ?: return false
        } else null
        bindInput(bound)
        gateValid = {
            val current = AiServices.settings
            !privateField && permit.current(endpoint) && current.polish == a && current.answer == b &&
                key == (if (purpose == Purpose.ANSWER) AiServices.answerKey(current) else AiServices.polishKey)
        }
        gate = Gate.Consent(endpoint, ConsentStore.previous(store, ConsentStore.paired(settings, endpoint)), purpose,
            classify = classify, selected = selectedContext)
        afterConsent = then
        return false
    }

    // 自动识意由主接口开始。真正转交时再问第二地址。
    private fun passAskGate(mode: AskMode?, field: SendingField, selected: Boolean, then: () -> Unit): Boolean =
        passGate(if (mode == AskMode.ANSWER) Purpose.ANSWER else Purpose.POLISH,
            classify = mode == null, input = field, selectedContext = selected, then = then)

    private fun isLocal(url: String) = "localhost" in url || "127.0.0.1" in url || ":11434" in url || "192.168." in url

    fun acceptConsent(expected: Gate.Consent? = gate as? Gate.Consent) {
        val g = expected ?: return
        if (gate !== g || granting != null) return
        if (gateInputCurrent?.invoke() != true || (gateInput != null && host.isComposing)) {
            dismissGate()
            return
        }
        val valid = gateValid ?: return
        val permit = gatePermit ?: return
        granting = g
        scope.launch {
            val allowed = permit.grant(g.endpoint) { gate === g && valid() }
            if (gate !== g) return@launch
            val maySend = allowed && valid() && gateInputCurrent?.invoke() == true &&
                (gateInput == null || !host.isComposing)
            val original = gateInput
            val action = afterConsent
            val reply = transferReply
            transferReply = null
            dismissGate()
            reply?.complete(maySend)
            if (maySend && action != null) {
                confirmedInput = original
                try { action() } finally { confirmedInput = null }
            }
        }
    }

    fun rejectConsent(expected: Gate.Consent) {
        if (gate !== expected) return
        dismissGate()
        if (expected.transfer) host.toast(W.refused)
    }

    fun dismissGate() {
        gate = null
        gateValid = null
        gateInputCurrent = null
        gateInput = null
        gatePermit = null
        granting = null
        afterConsent = null
        transferReply?.complete(false)
        transferReply = null
    }

    private fun recheckAccess() {
        val affected = (gateValid?.invoke() == false || helpWait != null && waitAllowed?.invoke() == false ||
            (isRunning || errorMessage != null || stoppedAnswer != null) && lastRun?.current() == false)
        if (gateValid?.invoke() == false) dismissGate()
        if (helpWait != null && waitAllowed?.invoke() == false) cancelHelpWait()
        if (lastRun?.current() == false) {
            streamingText = ""
            stoppedAnswer = null
            if (isRunning) stop()
            dismissError()
            lastRun = null
        }
        if (affected || gate is Gate.Stopped) {
            val status = blockedGate(old = true)
            if (status != null || gate is Gate.Stopped) gate = status
        }
    }

    init {
        scope.launch { SendAccess.ai.state.collect { recheckAccess() } }
        scope.launch { SendAccess.policy.state.collect { recheckAccess() } }
        scope.launch { Prefs.data.collect { recheckAccess() } }
    }

    fun openPrivacy() {
        host.openUrl(PRIVACY_URL)
    }

    /** 「去配置」「打开 App」：到 App 的「接口和提示词」，进润色的接口页（iOS enclave://api：AI › 接口，进润色接口详情）。 */
    fun openApiSettings() {
        dismissGate()
        host.openApp(route = "AiApi", tab = "AI")
    }

    /** 风格下拉最后一行「＋ 添加润色风格 / 问答风格」：收起下拉，打开 App 的「提示词」。 */
    fun openPrompts() {
        aiRow = null
        host.openApp(tab = "AI_PROMPTS")
    }

    // MARK: 联网

    private suspend fun searchAllowed(provider: SearchProvider, forced: Boolean): Boolean {
        val mode = settings.webSearchMode ?: WebSearchMode.OFF
        if (mode == WebSearchMode.ON && WebSearch.isConsented(store, provider)) return true
        if (forced && mode != WebSearchMode.OFF && WebSearch.isConsented(store, provider)) return true
        resolveSearchPrompt(false)
        val reply = CompletableDeferred<Boolean>()
        searchReply = reply
        searchPrompt = SearchPrompt(provider, disabled = mode == WebSearchMode.OFF, forced = forced)
        return reply.await()
    }

    fun resolveSearchPrompt(allow: Boolean, expected: SearchPrompt? = searchPrompt) {
        if (expected !== searchPrompt) return
        val prompt = searchPrompt
        val reply = searchReply
        searchPrompt = null
        searchReply = null
        val allowed = allow && prompt?.disabled == false
        reply?.complete(allowed)
    }

    private fun refreshSearchPrompt() {
        val prompt = searchPrompt ?: return
        if (prompt.disabled && (settings.webSearchMode ?: WebSearchMode.OFF) != WebSearchMode.OFF) {
            searchPrompt = SearchPrompt(prompt.provider, disabled = false, forced = prompt.forced)
        }
    }

    /** 识意框右边「使用联网查询」：正在显示没联网的问答，问答接口能联网，三档不是禁止。 */
    val canForceSearch: Boolean
        get() {
            val s = session ?: return false
            if (isRunning || !s.currentIsAnswer || s.currentSearchedBy != null || s.currentAskSource == null) return false
            if (settings.availableAnswerSearch(store) == null) return false
            return (settings.webSearchMode ?: WebSearchMode.OFF) != WebSearchMode.OFF
        }

    fun forceWebSearch() {
        if (!canForceSearch) return
        val s = session ?: return
        val source = s.currentAskSource ?: return
        if (!passGate(Purpose.ANSWER) { forceWebSearch() }) return
        val provider = settings.availableAnswerSearch(store) ?: return
        val request = AskRequest(source.question, AskMode.ANSWER, fallbackAnswer = true, context = source.context, search = provider, forceSearch = true)
        askAuto = false
        start(RunOrigin.ASK) { run(emptyList(), s, ask = request) }
    }

    // MARK: 润色

    /** 润色键的名字。收着时就是快速润色；展开时按当前风格改输入框里的话，识意框里的要求一起带上。生成中点了是停止。 */
    fun polishKeyTapped() {
        endCelebration()
        if (isRunning) {
            stop()
            return
        }
        lastRunPin = null
        if (polishKeyHelps && sendingField()?.selected == false) {
            startHelpReply()
            return
        }
        runPolish()
    }

    private fun runPolish() {
        if (!expanded) {
            sparkleTapped()
            return
        }
        if (target == Target.CARD) finishCardEdit()
        if (!finishForCapture()) return
        aiRow = null
        var extra = instruction.trim()
        askAutoFill?.let { if (extra == it) extra = "" }
        val input = sendingField() ?: return
        if (!input.selected && extra.isNotEmpty() && (helpWait != null || liveReply() != null)) {
            startHelpReply(keepPin = true, style = runStyleOverride)
            return
        }
        val parsed = CommandParser.parse(input.text)
        if (input.selected && parsed.content.isBlank()) return
        if (parsed.content.isEmpty() && parsed.instruction.isEmpty() && session?.currentIsEdited != true && session?.currentIsReply != true) {
            host.toast(L("输入框里没有要改的话，想问问题请点「问答」", "Nothing to edit in the text field. To ask a question, tap Ask.", "入力欄に直す文章がありません。質問するときは「質問」をタップ"))
            return
        }
        val style = runStyleOverride
        if (!passGate(input = input) { runStyleOverride = style; runPolish(); runStyleOverride = null }) return
        askSelected = false
        start(RunOrigin.POLISH) { execute(extra, input) }
    }

    /** 收着时的 ✨：快速模式，润完直接替换输入框，撤销能退回原文。 */
    private fun sparkleTapped() {
        if (!expanded && target == Target.HOST && !host.isComposing && !isRunning && fieldIsBlank) {
            host.feedback()
            shake(tappedKey())
            return
        }
        val style = runStyleOverride
        if (!finishForCapture()) return
        val input = sendingField() ?: return
        if (input.selected && CommandParser.parse(input.text).content.isBlank()) return
        if (!passGate(input = input) { runStyleOverride = style; sparkleTapped(); runStyleOverride = null }) return
        if (target == Target.CARD) finishCardEdit()
        if (expanded) {
            start(RunOrigin.POLISH) { execute(null, input) }
            return
        }
        beginQuickMode(input.text)
        start(RunOrigin.POLISH) { execute(null, input) }
        if (!isRunning) {
            quickSource = null
            clearQuickStatus()
            updateExpanded(true)
        }
    }

    /** 读取输入框，按「内容 // 要求」决定润色、按要求改或帮我写。 */
    private fun execute(extraInstruction: String?, input: SendingField) {
        if (isRunning || !input.matches(sendingField(remember = true))) return
        var parsed = CommandParser.parse(input.text)
        // 明确选区独立成稿。不使用相似度续接、旧编辑稿、帮回或历史对话。
        // 未成功交付前保留原卡；历史文件不受选区操作影响。
        if (!input.selected) {
            val s = session
            if (s != null && s.currentIsEdited && s.current != null) {
                parsed = parsed.copy(content = s.current!!)
            } else if (parsed.content.isEmpty() && s?.current != null && liveReply() != null) {
                parsed = parsed.copy(content = s.current!!)
            } else {
                dropSession(parsed.content)
            }
        }
        val style = runStyleOverride ?: settings.selectedStyle
        var command = parsed
        if (!extraInstruction.isNullOrEmpty()) {
            command = command.copy(instruction = if (command.instruction.isEmpty()) extraInstruction else command.instruction + "\n" + extraInstruction)
        }
        val current = session.takeUnless { input.selected }
        when {
            command.content.isEmpty() && command.instruction.isEmpty() -> {
                notice = L("先在输入框里写点什么；想让它帮你写，就在下面的框里写下要求，再点「问答」。", "Type something first. To have it write for you, describe what you want in the box below, then tap Ask.", "先に何か入力してください。下書きしてほしいときは、下の欄に内容を書いて「質問」をタップします。")
                if (quickStatus == QuickStatus.RUNNING) quickSource = null
            }
            command.instruction.isEmpty() -> {
                val pending = current ?: EditSession(EditSession.Mode.POLISH, command.content)
                run(Prompts.polish(command.content, style), pending, polish = true, sourceField = input)
            }
            command.content.isEmpty() -> {
                var pending = if (current != null && current.mode == EditSession.Mode.WRITE && current.current != null) current
                else EditSession(EditSession.Mode.WRITE, command.instruction)
                pending = pending.copy(conversation = pending.conversation + ChatMessage.user(command.instruction))
                run(Prompts.write(pending.conversation, style), pending, sourceField = input)
            }
            else -> {
                var pending = current ?: EditSession(EditSession.Mode.POLISH, command.content)
                if (pending.mode == EditSession.Mode.WRITE) {
                    pending = pending.copy(conversation = pending.conversation + ChatMessage.user("我把正文改成了：\n${command.content}\n\n修改要求：${command.instruction}"))
                }
                run(Prompts.revise(pending.original, command.content, command.instruction, style), pending, sourceField = input)
            }
        }
    }

    // MARK: 问答、识意

    fun askKeyTapped() {
        endCelebration()
        if (isRunning) {
            stop()
            return
        }
        lastRunPin = null
        runAsk()
    }

    /**
     * 点问答键、固定的问答风格键（iOS runAsk）。展开着、识意框里写了问题：回答它。
     * 收着，或者展开着但识意框空着：把输入框里的话当问题回答，这句同时填进识意框（输入框不动）；输入框也空才把光标放进识意框、提示先写问题。
     * 原来展开着、识意框空着只提示先写问题，回答卡开着时点问答不认输入框里的话，收着时点却认（iOS bug #72，PR #301 同步）。
     */
    private fun runAsk() {
        aiRow = null
        val wasExpanded = expanded
        if (wasExpanded) {
            if (canAsk) {
                askTapped(AskMode.ANSWER)
                return
            }
            // 正在识意框里拼问题、还没上屏：不拿输入框里的话，等写完。
            if (target == Target.INSTRUCTION && host.isComposing) {
                focusAsk()
                host.toast(askFirstHint)
                return
            }
        }
        if (target == Target.CARD) finishCardEdit()
        if (!finishForCapture()) return
        val questionField = sendingField() ?: return
        val text = CommandParser.parse(questionField.text).content
        if (!wasExpanded) updateExpanded(true)
        if (text.isEmpty()) {
            focusAsk()
            host.toast(if (wasExpanded) askFirstHint else L("写下想问的问题，再点「问答」", "Type your question, then tap Ask.", "質問を書いてから「質問」をタップ"))
            return
        }
        updateInstruction(text)
        askSelected = false
        askAutoFill = text.trim()
        val prior = confirmedInput
        confirmedInput = questionField
        try { askTapped(AskMode.ANSWER, contextOverride = "") } finally { confirmedInput = prior }
    }

    private val askFirstHint: String
        get() = L("先在下面的框里写问题，再点「问答」", "Type your question in the box below, then tap Ask.", "下の欄に質問を書いてから「質問」をタップ")

    /** 识意：chosen 为 null 让模型自己判断改写还是问答。contextOverride：收着时点「问答」，问的就是输入框里的话，不再当上下文。 */
    fun askTapped(chosen: AskMode?, contextOverride: String? = null) {
        if (isRunning || !canAsk) return
        val answerStyle = runAnswerStyleOverride
        val retry = {
            runAnswerStyleOverride = answerStyle
            askTapped(chosen, contextOverride)
            runAnswerStyleOverride = null
        }
        reload()
        // 独立问答不依赖润色接口。授权卡返回时按原选择和最新配置重新判断，明确改写不改道。
        val mode = when {
            chosen != null -> chosen
            !settings.polish.isConfigured && settings.usesAnswerEndpoint -> AskMode.ANSWER
            // 保留安卓只开问答键时的行为，不把问题改发给已关闭或测试失败的润色接口。
            !showsPolishKey && showsAnswerKey -> AskMode.ANSWER
            else -> null
        }
        if (!finishForCapture()) return
        val input = sendingField() ?: return
        val onReply = if (!input.selected && mode == null && contextOverride == null) liveReply() else null
        val selected = input.selected && contextOverride == null
        if (input.selected) {
            val text = CommandParser.parse(input.text).content
            if (text.isBlank() || askAutoFill != null && askAutoFill != text) return
        }
        if (!passAskGate(mode, input, selected, retry)) return
        if (target == Target.CARD) finishCardEdit()
        askSelected = false
        askChoice = chosen
        val question = instruction.trim()
        val edited = if (!input.selected && session?.currentIsEdited == true) session?.current else null
        val captured = sendingField(remember = true) ?: return
        if (!input.matches(captured)) return
        val field = CommandParser.parse(captured.text)
        val followUp = onReply?.let { replyPlan(it.message, field, null) }
        val card = session
        val context = when {
            contextOverride != null -> contextOverride
            captured.selected -> field.content
            followUp != null -> card?.current.orEmpty()
            // 点问答时，帮回的原话、生成稿和要求都不作为问题背景。
            card?.currentIsReply == true && mode == AskMode.ANSWER -> ""
            edited != null -> edited
            field.content.isNotEmpty() -> field.content
            card != null && !card.currentIsReply && !card.currentUsed && resultUse == null &&
                stoppedAnswer == null && errorMessage == null -> card.current.orEmpty()
            else -> ""
        }
        if (!captured.selected && edited == null && followUp == null) dropSession(context)
        val pending = session.takeUnless { captured.selected } ?: if (context.isEmpty()) EditSession(EditSession.Mode.WRITE, question) else EditSession(EditSession.Mode.POLISH, context)
        val search = if (mode != AskMode.REWRITE) settings.availableAnswerSearch(store) else null
        val request = AskRequest(
            question, mode, fallbackAnswer = mode?.let { it == AskMode.ANSWER } ?: context.isEmpty(),
            context = context, search = search, followUp = followUp,
        )
        val messages = Prompts.ask(
            question, context, forceAnswer = mode?.let { it == AskMode.ANSWER }, search = search != null,
            answerStyle = answerStyle ?: settings.selectedAnswerStyle, tendency = settings.tendency,
        )
        if (!expanded) beginQuickMode(captured.text)
        askAuto = mode == null
        start(RunOrigin.ASK) {
            run(messages, pending, ask = request, sourceField = captured,
                usesSelection = selected)
        }
        if (!isRunning) {
            quickSource = null
            clearQuickStatus()
            updateExpanded(true)
        }
    }

    private fun askDecided(kind: AskMode) {
        if (askKind == kind) return
        askKind = kind
        if (kind != AskMode.ANSWER) return
        if (quickSource != null) {
            quickSource = null
            clearQuickStatus()
        }
        if (!expanded) updateExpanded(true)
    }

    /** 回车键里的识意：点 = 让 AI 判断；执行中点了是停止。 */
    fun enterAskTapped() {
        endCelebration()
        if (isRunning) {
            stop()
            return
        }
        if (helpWait != null) {
            lastRunPin = null
            runHelpWait()
            return
        }
        if (!canAsk) {
            host.toast(L("先在框里写下要求或问题", "Type a request or question in the box first.", "先に欄に依頼か質問を書いてください"))
            return
        }
        lastRunPin = null
        aiRow = null
        askTapped(null)
    }

    // MARK: 固定的风格键

    fun pinTapped(style: StylePreset, answer: Boolean) {
        pinMenu = null
        endCelebration()
        if (isRunning) {
            stop()
            return
        }
        lastRunPin = style.id
        if (answer) {
            runAnswerStyleOverride = style
            runAsk()
            runAnswerStyleOverride = null
        } else {
            runStyleOverride = style
            runPolish()
            runStyleOverride = null
        }
    }

    // MARK: 帮回

    /**
     * 剪贴板变了（键盘只收到「变了」这件事，不读内容，05 合规要求）：只记时间和次数，让帮回键弹出 1 分钟；
     * 点帮回时才读剪贴板。关闭弹键仍可提示空框润色键，帮回不可用时只作废旧消息。
     */
    fun clipboardChanged(copiedAt: Long = System.currentTimeMillis()) {
        if (ownCopyPending) {
            ownCopyPending = false
            return
        }
        // 提示是否显示和原来的消息能否复用分开。
        cancelHelpWait()
        // 复制次数立即作废旧回复。只有用户把这次复制粘进识意框当要求时才可接回。
        if (!wantsCopyEvents) {
            copyCount++
            helpCopy = null
            return
        }
        noteCopy(null, copiedAt)
    }

    /** 独立弹键、空框润色键共用复制时间，不预读文字。 */
    val wantsCopyEvents: Boolean get() = helpReplyAvailable

    private fun noteCopy(text: String?, copiedAt: Long = System.currentTimeMillis()) {
        copyCount += 1
        val count = copyCount
        helpCopy = HelpCopy(count, copiedAt, text)
        scope.launch {
            delay((copiedAt + HelpCopy.WINDOW_MS + 100 - System.currentTimeMillis()).coerceAtLeast(0))
            // 满 1 分钟：读一次状态让帮回键收起（helpCopy.pending 按时间算，这里只是触发重画）。
            if (helpCopy?.count == count) helpCopy = null
        }
    }

    /**
     * 键盘自己写了剪贴板（复制结果、复制一条剪贴板记录）：接下来的复制事件不算新复制的；剪贴板里已经不是对方那句话，
     * 待回的复制也算用过，帮回键收起（iOS noteOwnCopy；07-9 对齐时补上，原来复制一条剪贴板记录会弹出帮回键）。
     */
    fun invalidateCopy() {
        copyCount++
        leaveReply()
        ownCopyPending = false
        helpCopy = null
        cancelHelpWait()
    }

    fun noteOwnCopy() {
        cancelHelpWait()
        ownCopyPending = true
        markHelpCopyUsed()
    }

    private fun markHelpCopyUsed() {
        helpCopy = helpCopy?.copy(used = true)
    }

    fun helpKeyTapped() {
        pinMenu = null
        startHelpReply(fromPin = true)
    }

    fun helpRowTapped() {
        aiRow = null
        startHelpReply()
    }

    private val helpRequest: String
        get() {
            if (!expanded) return ""
            val text = instruction.trim()
            if (askAutoFill != null && text == askAutoFill) return ""
            return text
        }

    /**
     * 07-9：剪贴板记录长按「帮回这条」（iOS helpFromClip）：用给的这段（本机存好的那条，不读剪贴板）。
     * 先过接口和同意（没过就出卡片，同意后再走一遍），过了先做 [before]（挪到最前、收起面板），再帮回。
     */
    fun helpFromText(text: String, before: () -> Unit) {
        if (!passGate { helpFromText(text, before) }) return
        before()
        startHelpReply(given = text)
    }

    /**
     * 帮回一次：回剪贴板里对方的那句话，用当前润色风格，识意框里的字是要求，输入框里自己打的字当「我想说的意思」。
     * given：从剪贴板记录发起时给的那段（07-9），不读剪贴板，也不接着回卡上那一版。
     */
    fun startHelpReply(fromPin: Boolean = false, keepPin: Boolean = false, style: StylePreset? = null, given: String? = null) {
        endCelebration()
        if (isRunning) {
            stop()
            return
        }
        if (!keepPin) lastRunPin = if (fromPin) HELP_KEY else null
        aiRow = null
        if (helpWait != null) {
            runHelpWait(style)
            return
        }
        if (!passGate { startHelpReply(fromPin, keepPin, style, given) }) return
        var message: String
        var again = false
        // 改卡片时点帮回：结束改卡会记成新的一版（改过了）的话，那一版不是帮回写的，不接着回卡上那条，照读剪贴板走
        // （iOS startHelpReply 的 cardEditWillAppend，PR #153 三审小问题 1）。
        val source = if (given == null) liveReply() else null
        if (source != null) {
            message = source.message
            again = true
        } else {
            // 这时才读剪贴板（用户点了帮回），读到的照 iOS 存进剪贴板记录（07-9）。从剪贴板记录发起的用那一条，不读剪贴板。
            val read = if (given == null && helpCopy?.text == null) host.readClipboard() else null
            message = (given ?: helpCopy?.text ?: read)?.trim().orEmpty()
            if (message.isEmpty() || (given == null && !HelpReply.suits(message))) {
                markHelpCopyUsed()
                host.toast(L("先复制对方的一句话", "Copy their message first", "まず相手のメッセージをコピーしてください"))
                return
            }
            if (read != null) host.keepHelpRead(message)
        }
        if (target == Target.CARD) finishCardEdit()
        host.finishComposition()
        if (HelpWait.waitsBeforeReply(again, helpRequest)) {
            beginHelpWait(message)
            return
        }
        runHelpReply(message, style, again)
    }

    private fun beginHelpWait(message: String) {
        if (!expanded) updateExpanded(true)
        if (instruction.isNotEmpty()) updateInstruction("")
        askSelected = false
        askAutoFill = null
        errorMessage = null
        clearFailure()
        helpTimer?.cancel()
        helpWaitLanded = null
        helpWaitFlashing = false
        waitConfig = settings.polish
        val permit = SendAccess.Ticket()
        val endpoint = ConsentStore.endpoint(settings.polish.baseURL)
        val key = AiServices.polishKey
        val expected = sendingField() ?: return
        waitAllowed = { endpoint != null && permit.approved(endpoint) && key == AiServices.polishKey &&
            expected.matches(sendingField()) }
        val wait = HelpWait(message, System.currentTimeMillis())
        helpWait = wait
        helpWaitBrushOn = true
        helpTimer = scope.launch {
            delay(HelpWait.DURATION_MS)
            if (helpWait?.startedAt == wait.startedAt && helpWait?.interrupted == false) landHelpWait(wait)
        }
    }

    /**
     * 1.5 秒走满（iOS landHelpWait，二之三）：整张卡闪一下、笔刷提亮后淡掉，卡边绿色淡成生成中的流光，同一刻开始帮回。
     * 先让闪光那一帧画出来，下一帧再发请求。
     */
    private fun landHelpWait(wait: HelpWait) {
        val now = System.currentTimeMillis()
        helpWaitLanded = now
        helpWaitFlashing = true
        scope.launch {
            delay(450)
            if (helpWaitLanded == now) helpWaitFlashing = false
        }
        scope.launch {
            delay(500)
            if (helpWaitLanded == now && helpWait == null) {
                helpWaitBrushOn = false
                helpWaitLanded = null
            }
        }
        scope.launch {
            delay(16)
            if (helpWait?.startedAt == wait.startedAt) runHelpWait(landed = true)
        }
    }

    fun runHelpWait(style: StylePreset? = null, landed: Boolean = false) {
        val wait = helpWait ?: return
        if (waitConfig != AiServices.settings.polish || waitAllowed?.invoke() != true) {
            cancelHelpWait()
            configurationChanged()
            return
        }
        if (!passGate { if (helpWait?.startedAt == wait.startedAt) runHelpWait(style) }) {
            interruptHelpWait()
            return
        }
        helpTimer?.cancel()
        helpTimer = null
        helpWait = null
        if (!landed) {
            helpWaitBrushOn = false
            helpWaitLanded = null
            helpWaitFlashing = false
        }
        if (target == Target.CARD) finishCardEdit()
        host.finishComposition()
        runHelpReply(wait.message, style)
    }

    fun interruptHelpWait() {
        val wait = helpWait ?: return
        if (wait.interrupted) return
        helpTimer?.cancel()
        helpTimer = null
        val now = System.currentTimeMillis()
        helpWait = wait.copy(interruptedAt = now)
        // 笔刷顿住、变灰往回收、淡掉（约 0.8 秒），之后不再画。
        scope.launch {
            delay(900)
            if (helpWait?.interruptedAt == now) helpWaitBrushOn = false
        }
    }

    fun cancelHelpWait() {
        if (helpWait == null) return
        helpTimer?.cancel()
        helpTimer = null
        helpWait = null
        helpWaitBrushOn = false
        helpWaitLanded = null
        helpWaitFlashing = false
    }

    private fun replyPlan(message: String, parsed: CommandParser.Command, override: StylePreset?): ReplyFollowUp {
        var meaning = parsed.content
        val s = session
        if (s != null && (resultUse != null || s.versions.any { it.trim() == meaning })) meaning = ""
        var request = helpRequest
        if (parsed.instruction.isNotEmpty()) request = if (request.isEmpty()) parsed.instruction else parsed.instruction + "\n" + request
        val style = override ?: settings.selectedStyle
        val messages = HelpReply.messages(message, style, meaning, request)
        val reply = ReplyRequest(EditSession.ReplySource(message, request.ifEmpty { null }, meaning.ifEmpty { null }))
        return ReplyFollowUp(messages, reply)
    }

    private fun runHelpReply(message: String, override: StylePreset?, again: Boolean = false) {
        val input = sendingField(remember = true) ?: return
        val parsed = CommandParser.parse(input.text)
        if (!again) dropSession(parsed.content)
        val (messages, reply) = replyPlan(message, parsed, override)
        // 成功前只替换待写的会话，失败时卡片和历史仍是原来那条。
        val pending = EditSession.forReply(message, parsed.content, session, again)
        askSelected = false
        if (!expanded) updateExpanded(true)
        val previous = runStyleOverride
        runStyleOverride = override
        start(RunOrigin.POLISH) { run(messages, pending, reply = reply, sourceField = input) }
        runStyleOverride = previous
    }

    // MARK: 执行

    private fun start(origin: RunOrigin, action: () -> Unit) {
        dismissEditMenu()
        closeWords()
        endCelebration()
        cancelHelpWait()
        runOrigin = origin
        action()
        if (!isRunning) runOrigin = null
    }

    private fun run(
        messages: List<ChatMessage>,
        pending: EditSession,
        ask: AskRequest? = null,
        reply: ReplyRequest? = null,
        polish: Boolean = false,
        retry: Boolean = false,
        sourceField: SendingField? = null,
        usesSelection: Boolean = false,
    ) {
        val runSettings = settings
        val route = RequestRoute.of(runSettings, ask)
        val agreedAt = PrivacyConsent.agreedAt()
        val polishKey = AiServices.polishKey
        val answerKey = AiServices.answerKey(runSettings)
        val style = runStyleOverride ?: runSettings.selectedStyle
        val answerStyle = runAnswerStyleOverride ?: runSettings.selectedAnswerStyle
        isRunning = true
        clearFailure()
        errorMessage = null
        notice = null
        val revision = AiServices.sessions.revision()
        val operation = LastRun(route, messages, pending, ask, reply, runOrigin ?: RunOrigin.POLISH,
            polish, runStyleOverride, runAnswerStyleOverride, revision, sourceField?.takeIf { it.selected }, sameKeys = {
                (route.polish == null || polishKey == AiServices.polishKey) &&
                    (route.answer == null || answerKey == AiServices.answerKey())
            })
        lastRun = operation
        streamingText = ""
        stoppedAnswer = null
        askRunning = ask != null
        replyRunning = reply != null
        askKind = null
        val started = System.currentTimeMillis()
        runToken += 1
        val token = runToken
        val sourceCopy = copyCount
        val initialField = if (reply != null || ask?.followUp != null) replyField() else null
        val sourceInstruction = instruction
        var effectiveReply = reply
        val listener = object : AiRun.Listener {
            override fun canSend(): Boolean {
                if (token != runToken || privateField || agreedAt == null) return false
                if (ask?.followUp != null && (sourceCopy != copyCount || replyCopy != sourceCopy)) return false
                // App 和键盘共用进程。核对中若 DataStore 发了新快照就重读，不能拼接前后两份授权和地址。
                // 清空和换输入框会作废 runToken，单删还要核对这次待写的会话。
                repeat(3) {
                    val snapshot = Prefs.snapshot
                    if (!PrivacyConsent.isAgreed(snapshot) || PrivacyConsent.agreedAt(snapshot) != agreedAt) return false
                    val current = AiServices.settings
                    val valid = operation.current() && route.authorized(current, ask, store, operation.needAnswer) &&
                        AiServices.sessions.revision() == revision &&
                        operation.sameKeys() &&
                        !AiServices.history.isRevoked(pending.historyID)
                    if (snapshot === Prefs.snapshot) return valid
                }
                return false
            }

            override suspend fun allowAnswer(): Boolean {
                val endpoint = ConsentStore.endpoint(runSettings.answer.baseURL) ?: return false
                val permit = operation.permit
                if (!canSend() || !permit.current(endpoint) || sourceInstruction != instruction ||
                    sourceField?.matches(sendingField()) == false) return false
                if (!runSettings.answer.isConfigured || answerKey == null && !isLocal(runSettings.answer.baseURL)) {
                    gate = Gate.NoKey(Purpose.ANSWER)
                    return false
                }
                if (!permit.approved(endpoint)) {
                    if (retry) return false
                    val reply = CompletableDeferred<Boolean>()
                    dismissGate()
                    transferReply = reply
                    gatePermit = permit
                    gateValid = { canSend() && permit.current(endpoint) }
                    bindInput(sourceField)
                    gate = Gate.Consent(endpoint, null, Purpose.ANSWER, transfer = true, selected = usesSelection)
                    if (!reply.await()) return false
                }
                operation.needAnswer = true
                return canSend()
            }

            override fun onReply(followUp: ReplyFollowUp) {
                if (runToken != token || initialField != replyField() || !canSend()) {
                    throw CancellationException("Reply context changed")
                }
                effectiveReply = followUp.reply
                askRunning = false
                replyRunning = true
                runOrigin = RunOrigin.POLISH
                streamingText = ""
            }

            override fun onText(text: String) {
                if (canSend()) streamingText = text
            }

            override fun onDecided(kind: AskMode) {
                if (canSend()) askDecided(kind)
            }

            override fun onSearching(searching: Boolean) {
                if (canSend()) askSearching = searching
            }

            override fun onSlow(slow: Boolean) {
                if (canSend()) responseSlow = slow
            }

            override suspend fun allowSearch(provider: SearchProvider, forced: Boolean): Boolean {
                if (!searchAllowed(provider, forced)) return false
                // 确认期间可能撤权、换模型或重新测试，旧提示不能给新配置写入同意。
                if (!canSend()) throw CancellationException("Search no longer authorized")
                if (runSettings.webSearchMode == WebSearchMode.ON || forced) WebSearch.grantConsent(store, provider)
                return true
            }
        }
        val runner = clientFactoryForTest?.let { AiRun(runSettings, polishKey, answerKey, store, listener, clientFactory = it) }
            ?: AiRun(runSettings, polishKey, answerKey, store, listener)
        job = scope.launch {
            try {
                val result = runner.execute(messages, ask, reply, answerStyle)
                if (!listener.canSend()) throw CancellationException("Result expired")
                val reply = effectiveReply
                val ask = ask.takeIf { reply == null }
                val ms = (System.currentTimeMillis() - started).toInt()
                result.kind?.let { askDecided(it) }
                if (result.text.isEmpty()) {
                    errorMessage = L("模型没有返回内容。", "The model returned nothing.", "モデルから応答がありませんでした。")
                    endQuickMode(QuickOutcome.FAILED)
                    record(result.config.model, false, ms, UsageStats.Failure.EMPTY, !result.answeredByAnswerApi, null, null)
                } else {
                    val styleName = if (ask == null) style?.displayName else if (result.answeredByAnswerApi) answerStyle?.displayName else null
                    var updated = pending
                    val redo = ask != null && !ask.forceSearch && pending.askSources?.values?.any { it.question == ask.question } == true
                    val source = when {
                        reply != null -> EditSession.Source.REPLY
                        ask == null -> if (pending.mode == EditSession.Mode.WRITE && !polish) EditSession.Source.WRITE else EditSession.Source.POLISH
                        redo -> EditSession.Source.REDO
                        else -> EditSession.Source.ASK
                    }
                    val kind = askKind ?: result.kind
                    if (ask != null && ask.forceSearch && result.searchedBy != null) {
                        updated = updated.replaceCurrentAnswer(result.text, result.searchedBy!!)
                    } else if (ask != null && kind != null) {
                        updated = appendAsk(updated, result.text, kind, ask.question, ask.context)
                        if (result.searchedBy != null && kind == AskMode.ANSWER) updated = updated.markSearched(result.searchedBy!!)
                    } else {
                        updated = updated.append(result.text)
                        if (reply != null) updated = updated.markReply(reply.source)
                    }
                    val versionStyle = if (ask == null) style?.displayName else if (updated.currentIsAnswer) answerStyle?.displayName else null
                    updated = updated.noteCurrent(
                        versionStyle, result.config.providerName(AiServices.savedApis.name(result.config.baseURL, result.config.model)), source, ms,
                        result.searchAt, result.searchAuto,
                    )
                    if (updated.mode == EditSession.Mode.WRITE && ask == null && reply == null && !polish) {
                        updated = updated.copy(conversation = updated.conversation + ChatMessage.assistant(result.text))
                    }
                    val stamp = SendAccess.historyStamp(operation.endpoints())
                    if (!listener.canSend() || !AiServices.sessions.accept(updated, revision, stamp, listener::canSend) {
                            session = updated
                        }) throw CancellationException("Session expired")
                    // 成功计次和下一次识意依据只属于已交付版本。
                    if (ask != null && kind != null && !(ask.forceSearch && result.searchedBy != null)) {
                        lastAsk = LastAsk(ask.question, kind, updated.currentIndex)
                    }
                    record(result.config.model, true, ms, null, !result.answeredByAnswerApi, styleName, result.webSearchMs, style?.id)
                    if (askKind == AskMode.ANSWER) answerStyle?.id?.let { DailyStats.add(store, DailyStats.answerStyle(it)) }
                    resultUse = null
                    resultUses = emptySet()
                    resultStale = false
                    if (reply != null) {
                        lastAsk = null
                        if (sourceCopy == copyCount) {
                            markHelpCopyUsed()
                            if (initialField != null && initialField == replyField()) {
                                replySession = updated.historyID
                                replyIndex = updated.currentIndex
                                replyCopy = sourceCopy
                                replyTyping = ReplyTyping(initialField)
                            } else leaveReply()
                        }
                    }
                    val src = quickSource
                    if (src == null) {
                        celebrate(false)
                    } else {
                        val automatic = AutomaticUse(stamp, revision + 1) {
                            token == runToken && operation.current() && operation.sameKeys() &&
                                route.matches(AiServices.settings, ask, store)
                        }
                        val replaced = quickCaret == readCaret() && readField().first == src && tryReplace(automatic)
                        if (token != runToken) return@launch
                        endQuickMode(if (replaced) QuickOutcome.REPLACED else QuickOutcome.CHANGED)
                        if (replaced) celebrate(true)
                    }
                }
            } catch (e: CancellationException) {
                // 停止或授权已变，旧响应不展示也不写入历史。
                if (runToken == token) {
                    streamingText = ""
                    lastRun = null
                    endQuickMode(QuickOutcome.FAILED)
                }
            } catch (e: SearchDeclined) {
                // 「使用联网查询」后又拒绝了联网：原来的回答留着。
            } catch (e: ForcedSearchFailed) {
                if (listener.canSend()) {
                    record(runSettings.answer.model, false, (System.currentTimeMillis() - started).toInt(), UsageStats.Failure.SEARCH, false, null, null)
                    errorMessage = L("联网搜索失败", "Web search failed", "ウェブ検索に失敗しました")
                }
            } catch (e: RunFailed) {
                if (listener.canSend()) {
                    val provider = e.config.providerName(AiServices.savedApis.name(e.config.baseURL, e.config.model))
                    record(e.config.model, false, (System.currentTimeMillis() - started).toInt(), UsageStats.Failure.of(e.error), !e.answerApi, null, null)
                    val kind = LLMFailure.of(e.error)
                    failure = kind
                    failureProvider = provider
                    failureDetail = LLMFailure.detail(e.error, provider)
                    e.partial?.let { partialResult = it to e.partialAnswer }
                    errorMessage = kind.title(provider)
                    endQuickMode(QuickOutcome.FAILED)
                }
            } catch (e: Exception) {
                if (listener.canSend()) {
                    errorMessage = e.message ?: L("出错了", "Something went wrong", "エラーが発生しました")
                    endQuickMode(QuickOutcome.FAILED)
                }
            } finally {
                if (runToken == token) {
                    isRunning = false
                    responseSlow = false
                    runOrigin = null
                    askRunning = false
                    replyRunning = false
                    askSearching = false
                    askKind = null
                }
            }
        }
    }

    /** 一次执行结束：进最近 20 次，按天计数给 App 首页的 AI 卡（iOS recordPolish）。styleId：这次用的润色风格。 */
    private fun record(model: String, ok: Boolean, ms: Int, error: String?, mainApi: Boolean, styleName: String?, webSearchMs: Int?, styleId: String? = null) {
        UsageStats.recordRun(
            store,
            UsageStats.Request(ms = ms, ok = ok, error = if (ok) null else error ?: UsageStats.Failure.OTHER, styleName = styleName, model = model, webSearchMs = webSearchMs),
            mainApi = mainApi,
            styleId = styleId,
        )
    }

    private fun appendAsk(session: EditSession, result: String, kind: AskMode, question: String, context: String): EditSession {
        val last = lastAsk
        val replacing = last != null && last.question == question && last.kind != kind && !last.used && last.index == session.versions.size - 1
        val updated = session.appendAsk(result, kind == AskMode.ANSWER, replacing, EditSession.AskSource(question, context))
        return updated
    }

    private fun applySession(updated: EditSession?) {
        session = updated
        AiServices.sessions.save(updated)
    }

    fun stop() {
        invalidateWrite()
        if (isRunning) {
            val shown = ModelOutput.clean(streamingText)
            if (runOrigin == RunOrigin.ASK && askKind != AskMode.REWRITE && shown.isNotEmpty()) {
                stoppedAnswer = Prompts.splitAsk(shown, final = true, fallback = true)?.body ?: shown
            }
        }
        runToken += 1
        job?.cancel()
        job = null
        if (transferReply != null) dismissGate()
        resolveSearchPrompt(false)
        isRunning = false
        runOrigin = null
        askRunning = false
        replyRunning = false
        askSearching = false
        responseSlow = false
        askKind = null
        quickSource = null
        quickCaret = null
        quickStatus = null
    }

    fun clearFailure() {
        failure = null
        failureDetail = null
        failureDetailShown = false
        partialResult = null
    }

    private fun configurationChanged() {
        dismissError()
        lastRun = null
        host.toast(L("接口已变更，请重新发起", "The API changed. Start a new request.", "接続先が変更されました。もう一度実行してください"))
    }

    fun retryLastRun() {
        val last = lastRun ?: return
        if (isRunning) return
        reload()
        if (last.selection?.matches(sendingField()) == false) {
            dismissError()
            lastRun = null
            return
        }
        if (!last.route.matches(settings, last.ask, store) || !last.sameKeys() ||
            last.revision != AiServices.sessions.revision()) {
            configurationChanged()
            return
        }
        if (last.ask?.followUp != null && (replyCopy != copyCount || replySession != session?.historyID || replyIndex != session?.currentIndex ||
                replyTyping?.matches(replyField()) != true)) return
        if (!last.current() || !last.route.authorized(settings, last.ask, store, last.needAnswer)) return
        errorMessage = null
        clearFailure()
        runStyleOverride = last.style
        runAnswerStyleOverride = last.answerStyle
        start(last.origin) { run(last.messages, last.pending, last.ask, last.reply, last.polish, retry = true, sourceField = last.selection) }
        runStyleOverride = null
        runAnswerStyleOverride = null
    }

    fun dismissError() {
        errorMessage = null
        clearFailure()
    }

    // MARK: 快速模式

    private enum class QuickOutcome { REPLACED, CHANGED, FAILED }

    private fun beginQuickMode(source: String) {
        quickCaret = readCaret()
        quickSource = source
        quickStatus = QuickStatus.RUNNING
        unseenResult = false
    }

    private fun endQuickMode(outcome: QuickOutcome) {
        if (quickSource == null && quickStatus != QuickStatus.RUNNING) return
        quickSource = null
        quickCaret = null
        when (outcome) {
            QuickOutcome.REPLACED -> {
                quickStatus = QuickStatus.DONE
                if (!expanded) unseenResult = true
                scope.launch {
                    delay(3000)
                    if (quickStatus == QuickStatus.DONE) quickStatus = null
                }
            }
            QuickOutcome.FAILED -> {
                quickStatus = QuickStatus.FAILED
                shake(tappedKey())
            }
            QuickOutcome.CHANGED -> {
                quickStatus = null
                updateExpanded(true)
            }
        }
    }

    private fun clearQuickStatus() {
        if (quickStatus != null) quickStatus = null
    }

    private fun tappedKey(): String = lastRunPin ?: if (runOrigin == RunOrigin.ASK) KEY_ASK else KEY_POLISH

    private fun shake(key: String) {
        keyShakes = keyShakes + (key to (keyShakes[key] ?: 0) + 1)
    }

    private fun celebrate(replaced: Boolean) {
        val at = System.currentTimeMillis()
        keySuccess = KeySuccess(tappedKey(), at)
        // 完整版 18.2 秒（扫光 5 次、logo 一直动），关了动画 1.6 秒（iOS KeySuccessFrame）。
        val duration = cn.enclavekb.enclave.ai.AiMotion.SuccessFrame.duration(reduced = !fullMotion)
        scope.launch {
            delay(duration + 50)
            if (keySuccess?.at == at) keySuccess = null
        }
        if (replaced) host.feedback()
    }

    private fun endCelebration() {
        if (keySuccess != null) keySuccess = null
    }

    // MARK: 替换、插入、复制、撤销

    private var writeEpoch = 0L
    private var writing = false
    private var noteJob: Job? = null

    private fun invalidateWrite() {
        writeEpoch++
        writing = false
        noteJob?.cancel()
        replaceNote = null
    }

    private fun snapshot(caret: Caret = readCaret()) =
        HostSnapshot(caret.before, caret.after, caret.selected, host.selection())

    private suspend fun checkedWrite(
        initial: HostSnapshot, text: String, head: Int = 0, tail: Int = 0,
        immediate: Boolean = false, valid: () -> Boolean = { true }, send: () -> Boolean,
    ): HostWrite {
        if (privateField || writing) return HostWrite.CANCELLED
        val epoch = ++writeEpoch
        val token = runToken
        val card = session
        writing = true
        replaceNote = null
        return try {
            verifyHostWrite(initial, head, tail, text,
                current = { writeEpoch == epoch && runToken == token && !privateField && session === card && valid() },
                read = { snapshot() }, send = send, immediate = immediate)
        } finally {
            if (writeEpoch == epoch) writing = false
        }
    }

    private fun accepted(result: HostWrite, use: ResultUse): Boolean {
        when (result) {
            HostWrite.CONFIRMED -> return true
            HostWrite.REFUSED -> showReplaceNote(if (use == ResultUse.INSERTED) ReplaceNote.NOT_INSERTED else ReplaceNote.REFUSED)
            HostWrite.UNKNOWN -> showReplaceNote(ReplaceNote.UNKNOWN)
            HostWrite.CANCELLED -> Unit
        }
        return false
    }

    fun replace() {
        if (writing || isRunning) return
        closeWords()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { tryReplace() }
    }

    private class AutomaticUse(val stamp: String, val revision: Long, private val valid: () -> Boolean) {
        fun current() = valid() && AiServices.sessions.revision() == revision && SendAccess.permitsHistory(stamp)
    }

    private suspend fun tryReplace(automatic: AutomaticUse? = null): Boolean {
        val valid = { automatic?.current() != false }
        if (!valid()) return false
        val text = shownResultText ?: return false
        if (privateField || !resultReady || writing) return false
        val initial = snapshot()
        val before = initial.before
        val after = initial.after
        if (initial.selected.isNotEmpty()) {
            val around = FieldSpan.Around(before, after)
            if (!accepted(checkedWrite(initial, text, valid = valid) { host.commit(text) }, ResultUse.REPLACED)) return false
            readSpan = FieldSpan.written(text, before = around.before)
            recordEdit(text, initial.selected, ResultUse.REPLACED, around, automatic = automatic)
            return true
        }
        // 保留原先的 T131 写前核对，不用新输入重算需要替换的范围。
        val span = readSpan?.takeIf { it.matches(before, after, typed = hostTyped != readSpanTyped) }
            ?: (if (readSpan == null) FieldSpan.of(before, after, settings.longText) else null)
        if (span == null) {
            showReplaceNote(ReplaceNote.MISMATCH)
            return false
        }
        val around = span.around(before, after)
        val head = span.beforeChars
        val tail = span.afterChars
        val result = checkedWrite(initial, text, head, tail, valid = valid) { host.replaceAround(head, tail, text) }
        if (!accepted(result, ResultUse.REPLACED)) return false
        readSpan = FieldSpan.written(text, before = around.before, after = around.after)
        if (before.length > head || after.length > tail) showReplaceNote(ReplaceNote.PARTIAL)
        recordEdit(text, span.text, ResultUse.REPLACED, around, spanAfter = around.after, automatic = automatic)
        return true
    }

    fun insert() {
        if (privateField || writing || isRunning || !resultReady) return
        closeWords()
        val text = shownResultText ?: return
        val initial = snapshot()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!accepted(checkedWrite(initial, text) { host.commit(text) }, ResultUse.INSERTED)) return@launch
            recordEdit(text, initial.selected, ResultUse.INSERTED, FieldSpan.Around(initial.before, initial.after))
        }
    }

    /** 键盘按键的轻震（iOS keyFeedback(for: .space)）：替换键滚过去、点了用过的功能。 */
    fun keyFeedback() = host.feedback()

    fun copyResult() {
        dismissEditMenu()
        val text = shownResultText ?: return
        if (!copyText(text)) return
        markAskUsed()
        if (stoppedAnswer == null) session?.let { applySession(it.markCopied()) }
        showCopied()
    }

    private fun copyText(text: String): Boolean {
        if (privateField || text.isEmpty() || !host.copy(text)) return false
        noteOwnCopy()
        return true
    }

    private fun showCopied() {
        copied = true
        scope.launch {
            delay(1500)
            copied = false
        }
    }

    /**
     * 撤销：点的时候再核对一次光标还在 AI 写的那段后面（按钮还没来得及灰掉就点了也不会删错，iOS bug #59）。
     * 原来不核对：替换完又打了字、点了别处，按字数删会删掉新打的字和结果的一部分（T131）。
     */
    fun undo() = swapEdit(undo = true)

    fun redo() = swapEdit(undo = false)

    private fun swapEdit(undo: Boolean) {
        if (privateField || writing || isRunning) return
        val from = if (undo) undoStack else redoStack
        val edit = from.lastOrNull() ?: return
        val old = if (undo) edit.inserted else edit.original
        val new = if (undo) edit.original else edit.inserted
        val caret = readCaret()
        if (!caretFollows(old, edit, caret)) {
            updateUndoState()
            return
        }
        val initial = snapshot(caret)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = checkedWrite(initial, new, old.length, immediate = true, valid = { from.lastOrNull() === edit }) {
                host.replaceAround(old.length, 0, new)
            }
            if (result == HostWrite.CANCELLED) return@launch
            if (result != HostWrite.CONFIRMED) {
                if (result == HostWrite.UNKNOWN) host.toast(ReplaceNote.UNKNOWN.message())
                else if (undo) host.toast(
                    L("没能撤销，输入框没变", "Couldn't undo. Nothing changed", "取り消せませんでした。入力欄はそのままです"),
                    L("原文可能超过了这里的字数上限", "The original may be over the limit here", "元の文章が文字数の上限を超えている可能性があります"),
                ) else host.toast(
                    L("没能重做，输入框没变", "Couldn't redo. Nothing changed", "やり直せませんでした。入力欄はそのままです"),
                    L("结果可能超过了这里的字数上限", "The result may be over the limit here", "結果が文字数の上限を超えている可能性があります"),
                )
                updateUndoState()
                return@launch
            }
            from.removeAt(from.lastIndex)
            if (edit.use == ResultUse.REPLACED) readSpan = writtenBack(new, edit)
            (if (undo) redoStack else undoStack).add(edit.copy(typedAt = hostTyped))
            resultUse = if (undo) null else edit.use
            markSessionUsed(resultUse)
            resultUses = if (undo) resultUses - edit.use else resultUses + edit.use
            updateUndoState(verify = false)
        }
    }

    /** 撤销、重做写回去的一段：下一次替换照它前后核对（iOS undo、redo 里的 FieldSpan(written:before:after:)）。 */
    private fun writtenBack(text: String, edit: FieldEdit) =
        FieldSpan.written(text, edit.around?.before ?: FieldSpan.Around.Edge.Unknown, edit.spanAfter)

    /**
     * around：改的那段前后的字，改之前读的（iOS 0.99 审查 B3：改完马上读，有的输入框给的还是改之前的样子）。
     * spanAfter：撤销、重做写回去之后，下一次替换核对这段后面用的（见 [FieldEdit]）。
     */
    private fun recordEdit(
        inserted: String,
        original: String,
        use: ResultUse,
        around: FieldSpan.Around,
        spanAfter: FieldSpan.Around.Edge = FieldSpan.Around.Edge.Unknown,
        automatic: AutomaticUse? = null,
    ) {
        markAskUsed()
        markSessionUsed(use, automatic)
        resultUse = use
        resultUses = resultUses + use
        resultStale = false
        undoStack.add(FieldEdit(inserted, original, use, around, spanAfter, typedAt = hostTyped))
        redoStack.clear()
        updateUndoState(verify = false)
        focusHostAfterResult()
    }

    private fun markAskUsed() {
        val last = lastAsk ?: return
        if (last.index == session?.currentIndex) last.used = true
    }

    private fun markSessionUsed(use: ResultUse?, automatic: AutomaticUse? = null) {
        val s = session ?: return
        if (s.current == null) return
        val updated = s.markCurrentUsed(use?.let { if (it == ResultUse.REPLACED) "replaced" else "inserted" })
        if (automatic == null) applySession(updated)
        else if (automatic.current() && AiServices.sessions.markAutomatic(updated, automatic.revision, automatic.stamp)) {
            session = updated
        }
    }

    /**
     * 撤销、重做只在光标还停在 AI 改的那段后面时能点（iOS bug #59，T131）：改完以后又打了字、点了别处、选了字，按记下的字数删会删错地方，
     * 这时按钮变灰；光标挪回原处又能点。刚改完时信自己（verify = false：有的输入框改完马上读到的还是改之前的样子），
     * 之后对方输入框一变就核对一次（[refreshUndoState]），点的时候再核对一次。
     */
    private fun updateUndoState(verify: Boolean = true) {
        if (!verify) undoCheck?.cancel()
        val caret = if (verify && (undoStack.isNotEmpty() || redoStack.isNotEmpty())) readCaret() else null
        val undo = undoStack.lastOrNull()?.let { caret == null || caretFollows(it.inserted, it, caret) } ?: false
        val redo = redoStack.lastOrNull()?.let { caret == null || caretFollows(it.original, it, caret) } ?: false
        if (undo != canUndo) canUndo = undo
        if (redo != canRedo) canRedo = redo
    }

    /**
     * 对方输入框变了（光标挪了、打了字）：核对撤销、重做还能不能点（iOS refreshUndoState）。没撤销记录时不读输入框；
     * 连着打字时等停下 0.15 秒再读一次，读输入框是跨进程调用，不压在每个按键上。点的时候照样当场核对。
     */
    fun refreshUndoState() {
        if (undoStack.isEmpty() && redoStack.isEmpty()) return
        undoCheck?.cancel()
        undoCheck = scope.launch {
            delay(UNDO_CHECK_DELAY_MS)
            updateUndoState()
        }
    }

    /** 经键盘往对方输入框打了字（上屏 count 个字）、删了字（负数）：撤销、重做、替换前核对用（iOS noteHostTyped，0.99 复审 S2）。 */
    fun noteHostTyped(count: Int, text: String? = null) {
        invalidateWrite()
        hostTyped += count
        when {
            count < 0 -> replyTyping?.delete(-count)
            text != null -> replyTyping?.note(text)
            else -> leaveReply()
        }
    }

    private fun readCaret() = Caret(host.textBefore(FIELD_READ), host.textAfter(FIELD_READ), host.selectedText().orEmpty())

    /** 光标前是「那段前面的字 + text」、光标后还是那段后面的字、没选中文字。改完以后又打过字的从严（iOS 0.99 复审 S2）。 */
    private fun caretFollows(text: String, edit: FieldEdit, caret: Caret = readCaret()): Boolean {
        val around = edit.around ?: return true
        return FieldSpan.caretFollows(text, around, caret.before, caret.after, caret.selected, typed = hostTyped != edit.typedAt)
    }

    private fun showReplaceNote(note: ReplaceNote) {
        if (!expanded) updateExpanded(true)
        noteJob?.cancel()
        replaceNote = note
        noteJob = scope.launch {
            delay(4000)
            if (replaceNote == note) replaceNote = null
        }
    }

    /**
     * 卡片上的翻页：上一版、下一版。照 iOS（KeyboardView turn、KeyboardModel showVersion）：翻页有按键反馈；
     * 正在改卡片时先结束修改（改过的记成新的一版），再从那一版翻。原来改着卡片翻页，改的字留在修改框里、结束时接到翻到的那一版后面。
     */
    fun showVersion(offset: Int) {
        dismissEditMenu()
        closeWords()
        host.feedback()
        if (target == Target.CARD) finishCardEdit()
        val s = session ?: return
        val index = s.currentIndex + offset
        if (index !in s.versions.indices || isRunning) return
        stoppedAnswer = null
        applySession(s.select(index))
        resultUse = null
        resultUses = emptySet()
    }

    // MARK: 在卡片里改

    fun beginCardEdit(caret: Int? = null) {
        if (privateField || target == Target.CARD) return
        dismissEditMenu()
        closeWords()
        val text = shownResultText ?: return
        if (isRunning) return
        host.finishComposition()
        cardEditFrom = session?.currentIndex ?: 0
        cardDraft = text
        updateCardCaret(caret ?: text.length)
        aiRow = null
        target = Target.CARD
    }

    fun updateCardCaret(index: Int) {
        dismissEditMenu()
        cardCaret = CardTextEditing.move(cardDraft, index)
        cardStart = cardCaret
    }

    fun tapInCard(index: Int, select: Boolean) {
        if (host.isComposing) {
            host.finishComposition()
            return
        }
        if (select) return selectWordInCard(index)
        val same = !cardSelected && cardCaret == index
        updateCardCaret(index)
        if (same) showEditMenu()
    }

    fun selectWordInCard(index: Int) {
        if (target != Target.CARD || host.isComposing) return
        val range = CardTextEditing.wordAt(cardDraft, index) ?: return showEditMenu()
        cardStart = range.first
        cardCaret = range.last + 1
        showEditMenu()
    }

    fun dragCardHandle(start: Boolean, index: Int) {
        if (!cardSelected || target != Target.CARD) return
        dismissEditMenu()
        val pos = CardTextEditing.move(cardDraft, index)
        if (start) cardStart = minOf(pos, CardTextEditing.move(cardDraft, cardCaret, -1))
        else cardCaret = maxOf(pos, CardTextEditing.move(cardDraft, cardStart, 1))
    }

    fun dismissEditMenu() {
        editMenu = false
    }

    fun showEditMenu() {
        if (privateField || target == Target.HOST || host.isComposing || isRunning) return
        canPaste = host.canPaste()
        editMenu = canPaste || (if (target == Target.CARD) cardDraft else instruction).isNotEmpty()
    }

    fun selectAllText() {
        when (target) {
            Target.HOST -> return
            Target.INSTRUCTION -> askSelected = instruction.isNotEmpty()
            Target.CARD -> {
                cardStart = 0
                cardCaret = cardDraft.length
            }
        }
        showEditMenu()
    }

    fun copySelection(cut: Boolean) {
        val selected = when (target) {
            Target.HOST -> null
            Target.INSTRUCTION -> instruction.takeIf { askSelected }
            Target.CARD -> if (cardSelected) cardDraft.substring(cardStart, cardCaret) else null
        } ?: return
        if (host.isComposing || !copyText(selected)) return
        if (cut) insert("")
        dismissEditMenu()
    }

    fun pasteSelection() {
        if (privateField || target == Target.HOST || host.isComposing) return
        val text = host.readClipboard()?.takeIf { it.isNotEmpty() } ?: return dismissEditMenu()
        if (target == Target.INSTRUCTION) {
            val copy = helpCopy
            if (replyCopy == copyCount - 1 && copy?.count == copyCount && !copy.used && !ownCopyPending) {
                replyCopy = copyCount
            }
            markHelpCopyUsed()
        }
        insert(text)
    }

    /** 现在结束改卡会不会记成新的一版（iOS cardEditWillAppend）：正在拼音，或改过的字不空、和卡上那一版不一样。 */
    private val cardEditWillAppend: Boolean
        get() {
            if (target != Target.CARD) return false
            val s = session ?: return false
            if (host.isComposing) return true
            return cardDraft.isNotBlank() && cardDraft != s.current
        }

    /** 改完：有改动就记成新的一版（标「改过」），历史里能看到从哪一版改来。 */
    fun finishCardEdit() {
        if (target != Target.CARD) return
        host.finishComposition()
        val draft = cardDraft.trim()
        val original = shownResultText
        dismissEditMenu()
        cardDraft = ""
        updateCardCaret(0)
        target = restingTarget
        if (draft.isEmpty() || draft == original?.trim()) return
        val base = session ?: EditSession(EditSession.Mode.POLISH, original.orEmpty())
        stoppedAnswer = null
        val updated = base.append(draft, edited = true).noteEdit(cardEditFrom)
        applySession(updated)
        resultUse = null
        resultUses = emptySet()
    }

    fun cancelCardEdit() {
        if (target != Target.CARD) return
        host.finishComposition()
        cardDraft = ""
        updateCardCaret(0)
        target = restingTarget
    }

    // MARK: 分词。选中的是当前版本的词，插入只发到面板打开时的宿主位置。
    var words by mutableStateOf<List<WordToken>?>(null)
        private set
    var picked by mutableStateOf(emptySet<Int>())
        private set
    var pickingBusy by mutableStateOf(false)
        private set
    private var wordCaret: Caret? = null
    private var wordPosition: Pair<Int, Int>? = null
    private var wordSource: String? = null
    private var wasTall = false

    fun openWords() {
        val text = shownResultText ?: return
        if (privateField || isRunning || target == Target.CARD || words != null || host.isComposing) return
        val tokens = WordToken.split(text)
        if (tokens.isEmpty()) return
        dismissEditMenu()
        host.feedback()
        wordSource = text
        wordPosition = host.selection()
        wordCaret = readCaret()
        wasTall = cardTall
        cardTall = false
        aiRow = null
        words = tokens
    }

    fun closeWords() {
        if (words == null) return
        words = null
        picked = emptySet()
        pickingBusy = false
        wordSource = null
        wordPosition = null
        wordCaret = null
        cardTall = wasTall
    }

    fun updatePicked(indices: Set<Int>) {
        if (!pickingBusy && words != null) picked = indices
    }

    fun toggleCloseAfterPicking() {
        updateSetting("pick.autoClose", JsonPrimitive(!settings.closeAfterPicking))
    }

    fun useWords(insert: Boolean) {
        val tokens = words ?: return
        if (pickingBusy || writing || privateField || isRunning || wordSource != shownResultText || picked.isEmpty()) return
        val text = WordToken.join(tokens, picked)
        if (text.isEmpty()) return
        fun success() {
            markAskUsed()
            host.feedback()
            if (settings.closeAfterPicking) closeWords()
            else {
                val count = picked.size
                host.toast(if (insert) L("已插入 $count 个", "Inserted $count", "$count 個挿入しました")
                    else L("已复制 $count 个", "Copied $count", "$count 個コピーしました"))
                picked = emptySet()
            }
        }
        if (!insert) {
            if (copyText(text)) {
                showCopied()
                success()
            }
            return
        }
        val position = wordPosition
        val caret = wordCaret
        if (position == null || caret == null) {
            showReplaceNote(ReplaceNote.UNKNOWN)
            return
        }
        if (position != host.selection() || caret != readCaret()) {
            host.toast(L("输入框有变动，可以再点一次试试", "The text field changed. Try again", "入力欄が変わりました。もう一度お試しください"))
            return
        }
        val initial = HostSnapshot(caret.before, caret.after, caret.selected, position)
        pickingBusy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = checkedWrite(initial, text, valid = { words === tokens }) { host.commit(text) }
            if (words !== tokens) return@launch
            pickingBusy = false
            if (!accepted(result, ResultUse.INSERTED)) return@launch
            leaveReply()
            hostTyped += CardTextEditing.length(text)
            wordCaret = readCaret()
            val end = position.first + text.length
            wordPosition = end to end
            success()
        }
    }

    // MARK: 截图、仪器测试用

    /** 仪器测试用：换掉连模型的客户端（假模型，不发真请求）。平时是 null，照常连。 */
    var clientFactoryForTest: ((cn.enclavekb.enclave.ai.AiConfig, String?, Boolean) -> cn.enclavekb.enclave.ai.LLMClient)? = null

    /** 仪器测试截图：放一个示例会话、展开、风格下拉框这类样子。不发请求。 */
    fun debugScene(scene: String) {
        stop()
        gate = null
        errorMessage = null
        clearFailure()
        aiRow = null
        pinLimitHit = null
        keySuccess = null
        when (scene) {
            "bar" -> updateExpanded(false)
            // 下拉框几张：先把前面截图留下的待回复制清掉，帮回键收起、AI 栏滑回最左，被点的润色 / 问答键看得见（02 核对 dc02547 第 3 条）。
            "dropdown" -> {
                updateExpanded(false)
                helpCopy = null
                aiRow = AIRow.PROMPTS
            }
            // SD1：问答键的下拉框；满 5 个再点空心图钉时那一行（只摆样子，不真的固定）。
            "dropdownAnswer" -> {
                updateExpanded(false)
                helpCopy = null
                aiRow = AIRow.ANSWER_STYLES
            }
            "dropdownLimit" -> {
                updateExpanded(false)
                helpCopy = null
                aiRow = AIRow.PROMPTS
                (settings.styles.firstOrNull { !settings.isPinned(it.id) && it.id != settings.selectedStyle?.id } ?: settings.styles.lastOrNull())
                    ?.let { pinLimitHit = it.id }
            }
            "ask" -> {
                updateExpanded(true)
                updateInstruction("“看看”和“看一下”有区别吗")
                askSelected = false
                applySession(null)
            }
            "answer" -> {
                updateExpanded(true)
                updateInstruction("“看看”和“看一下”有区别吗")
                askSelected = false
                applySession(
                    EditSession(EditSession.Mode.POLISH, "那个文件我看了一下大概没啥问题就是第三页有个数好像不太对你再看看")
                        .appendAsk("意思差不多。「看看」更随意；「看一下」稍客气，像请对方花点时间。回领导用「看一下」更稳妥。", true, false)
                        .noteCurrent(settings.selectedAnswerStyle?.displayName, "DeepSeek", EditSession.Source.ASK),
                )
            }
            "polish" -> {
                updateExpanded(true)
                updateInstruction("")
                applySession(
                    EditSession(EditSession.Mode.POLISH, "那个文件我看了一下大概没啥问题就是第三页有个数好像不太对你再看看")
                        .append("文件我看过了，整体没问题，就是第三页有个数字好像不太对，麻烦你再核对一下。")
                        .noteCurrent(settings.selectedStyle?.displayName, "DeepSeek", EditSession.Source.POLISH),
                )
            }
            // 两版润色结果，停在第二版（录屏 B5 翻版本，T128）。
            "versions" -> {
                updateExpanded(true)
                updateInstruction("")
                applySession(
                    EditSession(EditSession.Mode.POLISH, "那个文件我看了一下大概没啥问题就是第三页有个数好像不太对你再看看")
                        .append("文件我看过了，整体没问题，就是第三页有个数字好像不太对，麻烦你再核对一下。")
                        .noteCurrent(settings.selectedStyle?.displayName, "DeepSeek", EditSession.Source.POLISH)
                        .append("文件看过了，大体没问题。第三页有个数字可能不对，辛苦再核一下。")
                        .noteCurrent(settings.selectedStyle?.displayName, "DeepSeek", EditSession.Source.POLISH),
                )
            }
            "running" -> {
                updateExpanded(true)
                isRunning = true
                runOrigin = RunOrigin.POLISH
                streamingText = "文件我看过了，整体没问题，"
            }
            "error" -> {
                updateExpanded(true)
                failure = LLMFailure.Unauthorized
                failureProvider = "DeepSeek"
                errorMessage = LLMFailure.Unauthorized.title("DeepSeek")
            }
            "consent" -> {
                updateExpanded(false)
                gate = Gate.Consent("api.deepseek.com", null, Purpose.POLISH)
            }
            "noKey" -> {
                updateExpanded(false)
                gate = Gate.NoKey(Purpose.POLISH)
            }
            "privacy" -> {
                updateExpanded(false)
                gate = Gate.Privacy
            }
            "help" -> {
                updateExpanded(false)
                noteCopy("周末有空一起吃饭吗？")
            }
            "card" -> {
                debugScene("polish")
                beginCardEdit()
            }
            // 润色刚成功：润色键上绿勾、扫光（执行时的动画，07-8）。
            "success" -> {
                debugScene("polish")
                keySuccess = KeySuccess(KEY_POLISH, System.currentTimeMillis())
            }
        }
    }

    companion object {
        const val KEY_POLISH = "polish"
        const val KEY_ASK = "ask"
        const val PRIVACY_URL = "https://enclavekb.cn/privacy"
        const val HELP_KEY = "00000000-0000-0000-0000-0000000000B1"
        /** 对方输入框变了以后等多久核对撤销、重做（连着打字时只读一次）。 */
        private const val UNDO_CHECK_DELAY_MS = 150L
        /** 满 5 个那一行红多久（SD1 ⑤）。 */
        private const val PIN_LIMIT_MS = 1500L

        /** 满 5 个还要固定时的提示：下拉框里那一行的红字、键盘上的提示、读屏都用这一句（iOS KeyboardModel.pinLimitText）。 */
        val pinLimitText: String
            get() = AiSettings.MAX_PINNED.let { L("最多固定 $it 个", "You can pin up to $it", "固定できるのは $it つまで") }
    }
}

/** 系统动画开着（开发者选项三项动画缩放不是 0、没开「移除动画」）。JVM 单测里没有 Android 实现，算开着。 */
internal fun systemAnimationsOn(): Boolean = runCatching { android.animation.ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)

/** T152：一次写回只发一次请求。选区和长度都是 UTF-16，下游不保留本次核对的文字。 */
private const val FIELD_READ = 2000

internal data class HostSnapshot(
    val before: String, val after: String, val selected: String, val position: Pair<Int, Int>?,
)

internal enum class HostWrite { CONFIRMED, REFUSED, UNKNOWN, CANCELLED }

internal suspend fun verifyHostWrite(
    initial: HostSnapshot, removeBefore: Int, removeAfter: Int, text: String,
    current: () -> Boolean, read: () -> HostSnapshot, send: () -> Boolean,
    immediate: Boolean = false, wait: suspend (Long) -> Unit = { delay(it) },
): HostWrite {
    val (start, end) = initial.position ?: return HostWrite.UNKNOWN
    if (start < removeBefore || end - start != initial.selected.length ||
        initial.before.length < removeBefore || initial.after.length < removeAfter) return HostWrite.UNKNOWN
    val left = initial.before.dropLast(removeBefore)
    val right = initial.after.drop(removeAfter)
    val cursor = start - removeBefore + text.length
    if (!current()) return HostWrite.CANCELLED
    val accepted = send()
    var unchanged = true
    var confirmedOnce = false
    val expected = (left + text).takeLast(FIELD_READ)
    // 跨进程提交可能先返回旧值。只重读，不再发送。撤销和重做在同步回读已确认时即可继续。
    for (ms in listOf(if (immediate) 0L else 120L, 120L, 260L)) {
        if (ms > 0) wait(ms)
        if (!current()) return HostWrite.CANCELLED
        val now = read()
        if (!current()) return HostWrite.CANCELLED
        if (now != initial) unchanged = false
        // 长输入框回读窗口会移动，必须能读到整个结果和原来可见的两侧上下文。
        val matchesLeft = if (start == initial.before.length) now.before == expected else now.before.endsWith(expected)
        val matchesRight = if (initial.after.length < FIELD_READ) now.after == right else now.after.startsWith(right)
        val matches = accepted && now != initial && now.position == (cursor to cursor) && now.selected.isEmpty() &&
            text.length <= FIELD_READ && matchesLeft && matchesRight
        if (matches && (immediate || confirmedOnce)) return HostWrite.CONFIRMED
        confirmedOnce = matches
    }
    // 完全相同的结果、截断或缺少回读时不能判断是否写入。
    val sameResult = initial.before.takeLast(removeBefore) + initial.selected + initial.after.take(removeAfter) == text
    return if (unchanged && !sameResult && start == initial.before.length && initial.after.length < FIELD_READ)
        HostWrite.REFUSED else HostWrite.UNKNOWN
}

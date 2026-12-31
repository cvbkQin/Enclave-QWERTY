import SwiftUI
import UIKit

@MainActor
final class KeyboardModel: ObservableObject {
    @Published private(set) var settings = EnclaveSettings()
    @Published private(set) var session: EditSession? {
        didSet {
            aiLabelMayChange()
            // 翻到别的版本或出了新的一版：问答「已停止」那张卡让位，不再盖住每一页。
            if stoppedAnswer != nil, session?.currentIndex != oldValue?.currentIndex || session?.versions.count != oldValue?.versions.count {
                stoppedAnswer = nil
            }
            // 会话没了、换成别的一轮：丢弃内存副本。存盘记号由 SessionStore 换会话时一起删。
            if let typing = Self.replyTyping, !(session.map { typing.belongs(to: $0) } ?? false) {
                Self.replyTyping = nil
            }
        }
    }
    @Published private(set) var streamingText = ""
    @Published private(set) var isRunning = false { didSet { aiLabelMayChange(); markScreen() } }
    /// 问答中途点了停止（PS6）：回答卡保留已经出来的字，标题行加「· 已停止」。不进历史，下一次生成时清掉。
    @Published var stoppedAnswer: String?
    /// 每开始一次生成加一：上一次的收尾只在它还是最新一次时才清「生成中」。
    var runToken = 0
    @Published private(set) var canUndo = false
    @Published private(set) var canRedo = false
    /// 复制后卡片上的复制图标变紫，短暂显示「已复制」。
    @Published private(set) var copied = false
    /// 输入框太长、键盘只读到光标附近一段：替换只换了这一段，卡片上提示 4 秒。
    /// 替换后卡片底部的一行提示：只替换了读到的一段 / 输入框改过了没替换 / 对方没让写进去（见 WriteCheck）。4 秒后消失。
    @Published private(set) var replaceNote: ReplaceNote?
    enum ReplaceNote { case partial, mismatch, refused, notInserted, lost }
    private var replaceNoteTimer: DispatchWorkItem?
    /// 发给 AI 的那段输入框文字在哪（选中时是选中的字）。替换照它删，不在按替换时重算。
    private var readSpan: FieldSpan? { didSet { readSpanTyped = hostTyped } }
    /// 记下 readSpan 那一刻的 hostTyped：之后又打过字，替换前核对从严（0.99 复审 S2，见 FieldSpan.precedes）。
    private var readSpanTyped = 0
    /// 经键盘打进对方输入框的净字数（上屏加、退格减，回车也算），只用来比较「记下以后又打过字没有」（0.99 复审 S2）。
    /// AI 替换、插入、撤销、重做自己写的字不算。
    private(set) var hostTyped = 0
    /// 帮回这一版出来以后输入框里的字（U3，见 ReplyTyping）。字只在键盘显示着时放在内存里；收起时存一份（只有摘要），
    /// 弹出时读回来（0.99 复审 #278 X1、#279 Y1）。
    static var replyTyping: ReplyTyping?
    /// 键盘收起了（viewWillDisappear 以后、下一次弹出以前）：系统这时再发的文字变动不比（Y4）。
    private var replyTypingParked = false
    /// 上一次实际比出来的结论：这一下比不了（收起那一下、正在打拼音）时照它，不当成一直在帮回里（0.99 复审 #280 Z4）。
    private var replyTypingVerdict = true
    /// 弹出时摘要要用的密钥还没从钥匙串读进来，正在后台读（AA11）：这期间不比，读好了再接着弹出时的那一步。
    private var replyTypingAwaitingKey = false
    /// 每弹出一次加一：后台读完密钥回来时，键盘已经收起又弹出过就不接着做了。
    private var appearToken = 0
    /// 经键盘改了输入框以后，排着稍后重算卡的灰亮（0.15 秒内只排一次，X11）。
    private var cardLookQueued = false
    /// 键盘里要去 App 某一页时（出错卡「去设置」、隐私政策、添加风格、联网「去开启」）：顶上提示 5 秒，写明去 App 的哪一页。
    /// 键盘扩展不能打开别的 App（审核指南 4.4.1），也不能调私有接口去拉起（2.5.1），见 05 上架风险报告高 1。
    @Published private(set) var appHint: AppPlace?
    private var appHintTimer: DispatchWorkItem?
    /// 结果卡片展开到五行。
    @Published var cardExpanded = false {
        didSet {
            if cardExpanded != oldValue, askMenu != nil { askMenu = nil }
            heightMayChange?()
        }
    }
    /// AI 栏上方展开的一行：「润色 ▴」的提示词标签，或「识意 ▾」的输入框（QA2、QA14）。两者互斥。
    /// AI 栏两颗风格键点开的一排：改写风格、问答风格（MG5）。展开时换掉识意框，收起时浮在 AI 栏上面。
    enum AIRow { case prompts, answerStyles }
    @Published var aiRow: AIRow? { didSet { if aiRow != oldValue { heightMayChange?() } } }
    /// 「识意」框重新展开时整段全选：直接打字就覆盖，删除键清空。
    @Published var askSelected = false { didSet { if !askSelected, askMenu == .selection { askMenu = nil } } }
    /// 识意框的长按菜单（bug #73，design/ask-field-edit AF1）：光标处「全选 / 粘贴」，全选着「剪切 / 拷贝 / 粘贴」。
    /// 改字、挪光标、打拼音、按键、点框外、换打字的地方、收起或展开卡片都收起。见 KeyboardModel+AskEdit。
    @Published var askMenu: AskMenu?
    /// 「识意」的两种方式：改写（产出能直接发的文字）、问答（回答问题）。
    enum AskMode { case rewrite, answer }
    /// 按住 ✨ 手动选的方式，只跟着当时那一句：识意框的字一改就回到自动。
    @Published var askChoice: AskMode?
    var askChoiceText = ""
    /// 这次生成是「识意」发起的；askKind 是模型给出的判断，还没判断时为 nil。
    @Published var askRunning = false
    /// 正在帮回（生成中的小字写「AI 正在帮回…」）。
    @Published var replyRunning = false
    /// 帮回开始前的 1.5 秒等待（对齐清单第 94、98 条，HW1–HW4）：开新的一句、识意框空着时先等，中途点识意框就停下等要求。
    @Published var helpWait: HelpWait?
    /// 等待条走满、开始帮回的那一刻：笔刷提亮淡掉、整卡闪光、卡边绿色、生成中扫光晚一点进来都按它算。
    @Published var helpWaitLanded: Date?
    /// 走满后 0.45 秒内：整张卡闪一下、卡边绿色淡成底下已经在转的生成中流光（二之三，HW4）。
    @Published var helpWaitFlashing = false
    /// 笔刷要不要画（等着、打断后回收淡掉的 0.9 秒、走满后提亮淡掉的 0.5 秒）；画完就关，TimelineView 不再一直走。
    @Published var helpWaitBrushOn = false
    var helpWaitTimer: DispatchWorkItem?
    @Published var askKind: AskMode?
    /// 这次识意是回车发起、让 AI 自己判断的（第 70 条）：生成中那一行写「识意 · 判断中 / 判断为改写」。
    @Published var askAuto = false
    /// 识意问答正在联网搜索（Kimi）。卡片上的流光小字写「正在联网搜索…」。
    @Published var askSearching = false
    /// 模型说要联网、还没允许时，回答框换成这张选择框（见 searchAllowed）。
    @Published var searchPrompt: SearchPrompt?
    private var searchReply: CheckedContinuation<SearchApproval?, Never>?

    struct SearchPrompt: Equatable {
        var provider: SearchProvider
        /// 三档选了禁止：提示去 App 里开启，或者不联网直接回答。
        var disabled: Bool
        /// 点「使用联网查询」时这一家第一次联网：只是同意卡，同意后记下来。
        var forced = false
    }
    /// 上一次「识意」的结果：同一句换了方式重做时顶掉它（没替换、插入、复制过的话）。
    struct LastAsk {
        var question: String
        var kind: AskMode
        var index: Int
        var used = false
    }
    var lastAsk: LastAsk?
    /// 当前结果已经替换或插入过：卡片变灰，按钮显示「✓ 已替换」。
    @Published private(set) var resultUse: ResultUse?
    /// 当前这一版替换、插入过哪几种（结果卡左边的键：两个都用过就都显示「✓ 已…」）。翻版本、出新结果时清空。
    @Published private(set) var resultUses: Set<ResultUse> = []
    /// 输入框又改过，当前结果和输入对不上：卡片同样变灰。
    @Published private(set) var resultStale = false
    /// 点「润色」「再润」时先要过的一关：没开完全访问出提示卡，还没同意过当前接口地址出确认卡。
    @Published private(set) var gate: AIGate? {
        didSet {
            #if ENCLAVE_AI_TRACE
            if gate != nil { AITrace.gated.emit() }
            #endif
            heightMayChange?()
        }
    }
    /// 第一次发送前确认卡是替谁问的（11-08，RG9）：润色（帮回也是润色的一种，用这张）、问答（单独的接口）。
    enum GatePurpose: Equatable { case polish, answer }

    enum AIGate: Equatable {
        case fullAccess
        /// 选了「仅使用基础功能」或撤回了隐私政策同意（CP7）：AI 不发请求。
        case privacy
        /// 还没填自己的 API Key（OB9）：引导去 App 首页跟着教程设置。
        case noKey
        /// 开着 Key 的 iCloud 同步、要用的 Key 还在从 iCloud 钥匙串同步过来（别的设备刚换了 Key，02 复审第二轮）：
        /// 不发没有 Key 的请求，卡片和 noKey 一样，换一句话。
        case keyPending
        /// previous：上次同意的是另一个地址，确认卡上划掉显示。purpose：谁要发（卡上的标题、说明、按钮跟着换，RG9）。
        case consent(endpoint: String, previous: String?, purpose: GatePurpose)
        /// 按每天次数走时（没开始试用、试用已结束），今天的免费次数用完了。
        case quotaUsed
    }
    /// 同意后接着做的那一步（润色或再润）。
    private var afterConsent: (() -> Void)?
    @Published var errorMessage: String? {
        didSet {
            aiLabelMayChange()
            // 出错卡没了（新的一次请求、关掉抽屉等），失败的附带信息也一起清掉。
            if errorMessage == nil, oldValue != nil, failure != nil || partialResult != nil { clearFailure() }
        }
    }
    /// 最近一次 AI 请求失败的分类（ER0–ER5）：出错卡按它写标题、说明，决定有没有「去设置」。
    @Published var failure: LLMFailure?
    /// 出错卡「· 详情」里的原文：第一行「{服务商} · HTTP {码}」，下面是服务端返回。
    @Published var failureDetail: String?
    /// 出错的那个接口的服务商名字（说明里的 {服务商}），以及它是不是问答页的接口（「去设置」打开哪一页）。
    @Published var failureProvider = ""
    var failureOnAnswerAPI = false
    /// 点了「· 详情」：卡片展开到 4 行高。
    @Published var failureDetailShown = false
    /// 出了一半断了（ER3）：保留已出的字，下面一行橙字「没写完，连接断了」+ 重试。answer 是当时识意判断的方式。
    @Published var partialResult: (text: String, answer: Bool?)?
    /// 重试用：上一次发出去的请求，原样再发一次（结果作为新的一版进翻页）。
    private var lastRun: (messages: [ChatMessage], pending: EditSession, ask: AskRequest?, reply: ReplyRequest?, origin: RunOrigin,
                          polish: Bool)?
    private var lastPermission: AIWithdrawal.Permit?
    var helpPermission: AIWithdrawal.Permit?
    private var consentStamp: AIWithdrawal.Stamp?
    private var handoffReply: CheckedContinuation<Bool, Never>?
    private(set) var smartConsent = false
    private(set) var directQuestionConsent = false
    var handoffConsent: Bool { handoffReply != nil }
    private(set) var withdrawalBlock: AIWithdrawal.Block?
    /// 8 秒还没出字：卡片第一行后面加「模型响应较慢」和「取消」（界面等稿）。出字或结束时清掉。
    @Published var responseSlow = false
    @Published var notice: String?
    @Published var hasFullAccess = true
    /// 全键盘用的词库是双拼（开了完全访问、App 里选了双拼部署的）。键盘弹出时定（见 selectEngine）。
    /// 是双拼时只认全拼的几层不用：按拼音规律挪热区、拼音换切法。
    var doublePinyin: DoublePinyin?
    /// 部署的双拼词库也认全拼（「也认全拼」开着）：这时按键不一定两两成对，拼写栏不标红、热区不按双拼挪。
    var doublePinyinMixFull = false
    /// 双拼练习里老按错的韵母，「跟着按键变」的提示里写深一点（SP10）；换引擎时读一次。
    var doublePinyinWeakUnits: Set<String> = []
    /// 第一次在双拼下组字时，拼写栏右边说一句「点拼音，直接上屏字母」（SP6 ①），只说一次。
    @Published var showsFullPinyinTip = false
    @Published var needsGlobeKey = true
    /// 「识意」框里的话（问题或修改要求），和正文分开存放。
    @Published private(set) var instruction = ""
    /// 要求框里的光标在第几个字后面。
    @Published private(set) var instructionCaret = 0
    /// 在结果卡片里直接改（target == .card）：改到一半的文字和光标位置（按字符数）。
    @Published private(set) var cardDraft = ""
    @Published private(set) var cardCaret = 0
    /// 修改时选中的一段（按字符数，不为空）；nil 是没选、只有光标。选中时打字、删除都替换这一段。
    @Published private(set) var cardSelection: Range<Int>?
    /// 修改时弹的编辑菜单（T105，design/edit-select ES1）：没选中时「选择 / 全选 / 粘贴」，选中时「剪切 / 拷贝 / 粘贴 / 全选」。
    @Published private(set) var cardMenu: CardMenu?
    /// 菜单箭头对着的点（编辑框里的坐标：选中范围中间、最后一行的下沿；没选中时是光标下沿）。CardEditTextView 排版后写。
    @Published var cardMenuAnchor: CGPoint?
    /// 常用词，候选栏里给它们加个小紫点。
    @Published private(set) var commonWordTexts: Set<String> = []

    // 打字状态，逻辑在 KeyboardModel+Typing.swift
    @Published var parts: CharacterParts?
    var partsEpoch: UInt = 0
    var partsHost: UUID?

    @Published var target: InputTarget = .host {
        didSet {
            if target != oldValue { invalidateParts(abandonInput: true) }
            if target != .instruction, askMenu != nil { askMenu = nil }
            if (target == .card) != (oldValue == .card) { heightMayChange?() }
        }
    }
    @Published var layer: KeyLayer = .letters {
        didSet { if layer != oldValue { invalidateParts() } }
    }
    /// 九宫格数字键盘点了「更多」，左列是运算符。
    @Published var digitsMore = false
    @Published var shift: ShiftState = .off
    @Published var chineseMode = true {
        didSet { if chineseMode != oldValue { invalidateParts() } }
    }
    /// 工具栏旧点按的失效标记，以及用户从九宫格按「中/英」切到英文的次数。
    var quickEntryGeneration: UInt = 0
    var nineToEnglishSwitches: UInt = 0
    /// 英文补全：点补全词时先删掉光标前这么多个字母（正在打的半个词）；联想下一个词时为 0。
    var predictionReplaces = 0
    /// 上次弹出时用的「主要语言」，用来判断设置是不是刚改过。
    var appliedLanguage: InputLanguage?
    /// 抽屉：回答卡和识意框一整块（MG2），一次开收。展开时打字进识意框。
    @Published var aiExpanded = false {
        didSet {
            if aiExpanded != oldValue { markScreen() }
            if aiExpanded { unseenResult = false }
            // 收着时经键盘打的字只认帮回后打的字、不重算卡的灰亮（queueCardLook），展开时补算一次（0.99 复审 #279 Y10、#280 Z1）。
            if aiExpanded, !oldValue { refreshCardLook() }
            if aiExpanded != oldValue {
                if askMenu != nil { askMenu = nil }
                hostFocused = false
                askFocusedAt = Date()
                if aiExpanded { recordHostCaret() } else { hostCaret = nil }
                if aiRow != nil { aiRow = nil }
                // 换打字的地方之前，正在拼的先上屏到原来的地方。
                if target != .card, isComposing { finishComposition() }
                if aiExpanded, target == .host {
                    moveInstructionCaret(by: instruction.count)
                    // 识意框里本来有字：展开时全选，直接打字就覆盖。
                    if askSelected == instruction.isEmpty { askSelected = !instruction.isEmpty }
                    target = .instruction
                } else if !aiExpanded, target == .instruction {
                    if askSelected { askSelected = false }
                    target = .host
                }
                // 帮回等着的时候收起回答卡：取消，不回，也不算次数。
                if !aiExpanded { cancelHelpWait() }
            }
            heightMayChange?()
        }
    }
    /// 收起时生成了结果（快速模式替换成功）还没展开看过：展开键变紫、右上角加紫点。
    @Published private(set) var unseenResult = false
    var showsNewResult: Bool { unseenResult && !aiExpanded && hasResult }
    @Published var composition = "" {
        didSet {
            // 帮回等着的时候在识意框里打拼音：算是开始写要求，停下来不自动回（HW2）。
            if helpWait?.interrupted == false, target == .instruction, !composition.isEmpty { interruptHelpWait() }
            // 打拼音：识意框的菜单收起（AF1）。
            if !composition.isEmpty, askMenu != nil { askMenu = nil }
        }
    }
    /// 上次 syncEngine 时引擎的原始输入（不发布）。拼音栏的选项按它算：选了一个拼音而拼写栏、候选正好没变时，
    /// 靠它变了来重画，不然拼音栏还停在上一个音节（选拼音「没反应」，再点就点到了后面那个音节上）。
    var syncedRawInput = ""
    /// 打拼音时候选栏上面的拼音行有内容（PY7）。这一行一直占位，键盘高度不变。
    @Published var pinyinRowShown = false
    /// 拼音显示在侧边（F12）：九宫格打字时左列上三格是拼音列，全键盘候选栏最左边一颗拼音键；不留拼音行。
    /// 横屏固定用侧边（LN1、LN2）：不加拼音行，键盘不变高。
    var pinyinSide: Bool { settings.pinyinDisplay == .side || landscape }
    /// 侧边模式全键盘点了候选栏左边的拼音键：弹出切法和纠正读法，点一个就收。
    @Published var pinyinPopoverOpen = false
    @Published var candidates: [String] = []
    /// 联想：上屏后候选栏接着显示的下一个词，按别的键就收起。
    @Published var predictions: [String] = [] {
        didSet {
            // 补全或联想可能在同一次按下与抬手间出现又收起，不能等视图刷新才作废旧触点。
            if oldValue.isEmpty, !predictions.isEmpty, UIDevice.current.userInterfaceIdiom == .phone {
                quickEntryGeneration &+= 1
            }
        }
    }
    var engine: InputEngine = DirectEngine()
    /// 拼音引擎最近一次准备好的时刻（CACurrentMediaTime），给开发版的弹出记录用。
    var engineReadyAt: CFTimeInterval?
    /// 拼音词库是否可用（主 App 部署过，并且打开了完全访问）。
    @Published var pinyinReady = false
    var lastShiftTap = Date.distantPast
    /// ⇧ 是自己按的（不是英文句首自动大写）：iPad 标点键这时才打键帽上的灰色小字（PK2），句首打逗号不会变成「<」。
    var shiftFromKey = false
    /// 正被按住的键，用来画按下状态和气泡。单独放在 keyPresses 里：按下、松开只重画按键和气泡，不牵动整个键盘。
    let keyPresses = KeyPresses()
    var pressedKeys: Set<String> {
        get { keyPresses.pressed }
        set { if keyPresses.pressed != newValue { keyPresses.pressed = newValue } }
    }
    /// 长按空格进入的光标移动模式，按键上的字会隐藏。
    @Published var trackpadActive = false
    /// 触控板还没交给对方输入框的移动（同一帧里并成一次）。
    var pendingCursorMove = 0
    var cursorFlushScheduled = false
    /// 候选词展开成整页。
    @Published var candidatesExpanded = false
    /// 长按候选弹出的小气泡（CL1–CL3）；按的那个词在候选栏里浅色底。
    @Published var candidateMenu: CandidateMenu?
    /// 删了候选后候选栏换成「✓ 已删除「xx」 撤销」（CL4），3 秒后或继续打字时真的删。
    @Published var candidateUndo: CandidateUndo?
    var candidateUndoTimer: DispatchWorkItem?
    /// 九宫格选过的拼音、分段选过的词，按先后排；退格先撤回最后一步（见 undoLastChoice）。
    var choiceSteps: [ChoiceStep] = []
    /// 刚选了纠正的词上屏；紧接着按删除就撤回成原样的拼音（见 undoCorrection）。
    var recentCorrection: RecentCorrection?
    /// 刚从候选里点了不是首选的词上屏；接着被退格整个删掉，就当是点错了（见 notePickDeleted）。
    var recentPick: RecentPick?
    var recentEnglishPick: (caret: CommitCaret, document: UUID?, time: Date, undo: WholeWord.Memory.Undo)?
    @Published var candidateMenuID: UUID?
    /// 点错又删掉的词：引擎已经学到了它，再打同样的拼音时会排第一，那时把这次学的忘掉。
    var rejectedPick: RejectedPick?
    /// 盖在按键区上的面板：表情、颜文字、常用词。
    @Published var keysPanel: KeysPanel? {
        didSet {
            if (keysPanel == .words) != (oldValue == .words) { heightMayChange?() }
            // 分词面板不管怎么关的（也有不走 closeWordPanel 的），按键都要回来。
            if oldValue == .words, keysPanel != .words, wordKeysParked { wordKeysParked = false }
            if keysPanel != oldValue { invalidateParts(); markScreen() }
            // 离开「常用 / 剪贴板」：之后再存进来的记录，下次打开标「新」（T97）。
            if oldValue == .quickWords && keysPanel != .quickWords { noteClipboardPanelLeft() }
        }
    }
    /// iPad 全宽 9 键中间那块现在放什么（PK17、PK18）：#@¥ 的符号、常用语和剪贴板；nil 是平时的联想 / 候选。
    /// 123 照旧是数字页（layer == .digits），见 padMiddleShown。
    @Published var padMiddle: PadMiddle? {
        didSet {
            if padMiddle != oldValue { markScreen() }
            if oldValue == .quick && padMiddle != .quick { noteClipboardPanelLeft() }
        }
    }
    /// 分词面板拆的那段字：打开时取当前版本，之后版本变了也不跟。
    @Published var wordPanelText = ""
    // 大爆炸（分词面板）开收过渡（02 定稿，design/bigbang-anim/说明.md），见 openWordPanel、closeWordPanel。
    /// 长按成立时结果卡正文后面闪一下功能色底（ResultCard）：true 升、false 落。
    @Published var wordFlash = false
    /// 面板完全打开后按键不再画（打开那 0.12 秒按键还在，淡出、缩小）；开始收起时先放回来，透明着等面板卷回去。
    @Published var wordKeysParked = false
    /// 正在收：插入飞走、复制放大这一步（WordGridView 照它播）；之后面板不接触摸。打开时清掉。
    @Published var wordPanelLeaving: WordPanelExit?
    /// 开始收起：提示行、底栏、词块淡掉，下一轮面板往上卷回去、按键回来。打开时清掉。
    @Published var wordPanelCollapsing = false
    /// 这次打开要不要播蹦出来的动画（减弱动态效果时不播）；面板建好时读一次。
    var wordPanelPopIn = false
    /// 第几次打开分词面板：开收途中又关又开时，排着的旧步骤不再动新面板；也是面板的身份（KeysView 里 .id），
    /// 收起过渡没走完又打开时是一块新面板（bug #68）。
    private(set) var wordPanelGeneration = 0
    /// 剪贴板（B1）：有没有新复制的内容（只看 changeCount、hasStrings，不读内容）、记录列表。
    @Published var clipboardHasNew = false
    @Published var clipItems: [ClipItem] = []
    /// 新复制的像密码或验证码（条目带隐藏标记，或系统判断是纯数字）：不读不存，最上面留一行虚线「点一下粘贴」（T97）。
    @Published var clipboardSensitive = false
    /// 上面那一判断是对哪一次复制（changeCount）做的。
    var clipboardSensitiveCount: Int?
    /// 这次打开面板时，上次离开面板的时间：比它晚存进来的记录标「新」。
    var clipNewAfter = Date.distantFuture
    /// 正在检查的复制计数和这次打开的剪贴板栏（T97、PK17）。
    var clipboardCapture = ClipboardCapture()
    /// 「常用 / 剪贴板」面板（对齐清单第 62 条）：左栏的常用语（打开面板时读一次）、显示方式、左栏占的比例。
    @Published var quickPhrases: [KeyboardPhrase] = []
    @Published var phraseDisplay: PhraseDisplay = .both
    @Published var quickSplit: CGFloat = 0.5
    /// 长按剪贴板一条弹出的菜单。
    @Published var clipMenu: UUID?
    /// 「清空」点了一次，再点一次才清（3 秒内）。
    @Published var clipClearArmed = false
    /// 按键区顶上的深色小提示（「★ 已加到常用语…」「只能粘贴文字」），默认 1.8 秒后淡掉；粘贴权限提示是两行、停 4.5 秒（showKeysToast）。
    @Published var keysToast: KeysToastMessage?
    var keysToastTimer: DispatchWorkItem?
    /// 刚进自由编辑时的小胶囊。
    @Published var freeEditToast = false
    var freeEditToastTimer: DispatchWorkItem?
    /// 长按按键弹出的备选条。
    @Published var alternates: AlternatesPopup?
    /// 九宫格长按的十字弹层。
    @Published var cross: CrossPopup?
    /// 回答卡里按住回车弹出的「上润色、左问答」十字（第 70 条）。
    @Published var enterCross: EnterCrossPopup?
    /// 帮回正在判断这份剪贴板能否安全读取。取消或再次点击后丢弃旧回调。
    var helpClipboardCheck: UUID?
    /// AI 帮回（帮回并入润色）：有「待回的复制」（剪贴板换了新内容、不是链接或纯数字、复制后 1 分钟内、还没帮回过）。
    /// 弹出的帮回键、润色键换帮回图标、下拉框里帮回那一行的浅绿底都看它（T96）。
    @Published var helpPending = false
    /// 弹出的帮回键刚放完成功动效的前两秒（绿勾画完、文字回来）：这时复制已经算用过，键先不收（T96）。
    @Published var helpKeyCelebrating = false
    /// 复制后 1 分钟到了把 helpPending 收掉。
    var helpExpiry: DispatchWorkItem?
    /// 长按「中/英」弹出的拼音布局菜单（P11）。
    @Published var layoutMenu: LayoutMenuPopup?
    /// 对方输入框有没有字、回车键是什么类型，决定发送键的颜色和文字。
    @Published var hostHasText = false
    @Published var hostReturnKey: UIReturnKeyType = .default
    /// 上次按输入框类型切过页的 keyboardType；换了输入框、类型变了才再切一次，不打断用户自己切的页。
    var hostKeyboardType: UIKeyboardType?
    /// 进邮箱、网址框时自动切成了英文：离开到别的框时切回中文。
    var autoEnglishField = false
    /// 最近一次上屏到对方输入框的字：判断联想是不是还接着它（换框、挪光标后不带过去）。
    var lastHostCommit = ""
    /// 输入框里是否有带下划线的拼音（marked text）。
    var hasMarkedText = false
    /// 上一次放进输入框的标记文字（拼音），用来看输入框有没有把它换掉。
    var lastMarkedText = ""
    /// 这个输入框不认标记文字（亚朵 App 的姓名框：每次更新拼音都当正文插进去，越打越长）：
    /// 发现后删掉多出来的字母，之后拼音只在键盘上显示，选好字再上屏。键盘每次弹出时重置。
    @Published var inlinePinyinOff = false
    /// 现在是对方哪个输入框（documentIdentifier）：换了框就把「这个框不认标记文字」的记号清掉。
    var hostDocumentID: UUID?
    /// 系统这一次通知时给的 documentIdentifier（可能是 nil）：键盘收起那一下系统会再通知一次，这时它是 nil、前后文是空的，
    /// 帮回后打的字不按它比（0.99 复审 #279 Y4）。
    var hostDocumentLive: UUID?
    var lastSpaceTime = Date.distantPast
    var lastPunctuationTap = Date.distantPast
    lazy var haptic = UIImpactFeedbackGenerator(style: .light)
    /// 触发这次按键的触摸事件发生的时刻（UITouch.timestamp），打字耗时从这里算起：主线程忙、触摸排队也算进去。
    var keyEventTime: TimeInterval?

    weak var controller: UIInputViewController?
    private var task: Task<Void, Never>?
    /// 快速模式：收起时点 ✨，记下当时输入框的内容，润完直接替换；输入框中途被改过就不替换，展开给人看。
    var quickSource: String?
    /// 快速模式在 AI 栏上的状态：润色中、已替换（3 秒后清掉）、失败（被点的键红底「↻ 重试」，对齐清单第 61 条）。
    @Published private(set) var quickStatus: QuickStatus?
    enum QuickStatus { case running, done, failed }
    /// 快速模式写完了，还在看写没写进去（约 0.2 秒）：键上接着放执行中的样子，再放成功动效。
    var quickLanding: Bool { quickStatus == .running && !isRunning }
    /// 按住放大镜弹出了「改写 / 问答」：这时 AI 栏整行要盖在回答卡上面，不然上面那颗「改写」被回答卡挡住。
    @Published var askHoldShowing = false
    /// 点 AI 栏上固定的风格键（AK5）：这一次按它的风格，不改当前选的风格。只在发起那一下有值。
    var runStyleOverride: StylePreset?
    var runAnswerStyleOverride: StylePreset?
    /// 当前结果来自哪颗固定键（亮边画在它上面）；点两颗主键时为 nil。
    @Published var lastRunPin: UUID?
    /// 长按固定键弹出的「取消固定」。
    @Published var pinMenu: UUID?
    /// 收着时点「问答」自动填进识意框的那句话（v308）：识意框还是这句时点润色键，不把它当修改要求。
    var askAutoFill: String?
    /// 下拉框里满 5 个还点空心图钉（SD1 ⑤）：被点的那一条（风格 id）变红 1.5 秒。
    @Published var pinLimitHit: UUID?
    /// 每条风格的图钉因为满 5 个抖了几次：那一行的图钉看自己那一格（EmptyTapShake）。
    @Published var pinLimitShakes: [UUID: Int] = [:]
    /// AI 栏上的一颗键：执行中、成功、失败、没字时的抖动都作用在被点的那颗上（对齐清单第 61 条）。
    enum AIKey: Hashable { case polish, ask, pin(UUID) }
    /// 被点的那颗：固定键发起的是那颗，否则看是润色还是问答。
    var tappedKey: AIKey { lastRunPin.map(AIKey.pin) ?? (runOrigin == .ask ? .ask : .polish) }
    /// 成功动效（替换完成 / 回答写完）：哪颗键、什么时候。18.2 秒（减弱动态效果 1.6 秒）后清掉；再点键立即结束。
    struct KeySuccess: Equatable {
        var key: AIKey
        var at: Date
    }
    @Published private(set) var keySuccess: KeySuccess?
    /// 每颗键抖了几次（没字时点 ✨、快速模式失败）：左右 3pt 晃两下（NC2），键上的 EmptyTapShake 看自己那一格。
    @Published private(set) var keyShakes: [AIKey: Int] = [:]
    /// 这次生成是怎么开始的：✨ 按提示词润色，或识意展开时的 ✨。特效都在 ✨ 上。
    enum RunOrigin { case polish, ask }
    @Published private(set) var runOrigin: RunOrigin?
    enum QuickOutcome { case replaced, changed, failed }
    /// 每次替换或插入记一笔：写进去的文字和被它换掉的原文。撤销和重做在两个栈之间来回挪。
    private var undoStack: [FieldEdit] = []
    /// 刚写进输入框、还在看对方收没收下的那一次（见 WriteCheck）。
    @Published private var writeCheck: WriteCheck?
    private var redoStack: [FieldEdit] = []

    init(controller: UIInputViewController) {
        self.controller = controller
        bindEngine()
    }

    /// 让共用拼音引擎算完的结果交给这个键盘页面。
    /// 系统有时同时建两个键盘页面（刚装好、刚切到键盘时常见），后建的那个在 init 里把回调抢走：
    /// 拼音照样进了输入框（另一个页面的 proxy 也能写），但看得见的这个页面候选栏不出来、还显示 AI 栏，
    /// 点 ⌄ 被藏着的候选条接走直接上屏首选。所以每次弹出（selectEngine）都重新绑一次。
    func bindEngine() {
        QueuedEngine.shared.resultsReady = { [weak self] in self?.applyEngineResults() }
        QueuedEngine.shared.willSync = { [weak self] in self?.applyEngineResults(wait: true) }
    }

    var proxy: UITextDocumentProxy? { controller?.textDocumentProxy }
    /// 要改对方输入框（插字、删字、挪光标）时用它：记下时间，之后不久的光标变化是我们自己带出来的。
    /// 只读不算：用户点输入框时系统也会通知文字变了，我们跟着读一下，不能因此把那次点击当成自己改的。
    var editProxy: UITextDocumentProxy? {
        lastProxyUse = Date()
        return controller?.textDocumentProxy
    }
    /// 键盘自己最后一次改对方输入框的时间：之后不久的光标变化是我们插字、替换带出来的，不算用户点了输入框。
    var lastProxyUse = Date.distantPast
    /// 抽屉开着时用户点了对方的输入框：打字回到对方输入框，点识意框再回来。
    var hostFocused = false
    /// 刚展开抽屉或刚点识意框的时间：之后不久对方输入框的通知是键盘变高、换焦点带出来的，不算用户点了输入框。
    var askFocusedAt = Date.distantPast
    /// 上次看到的对方输入框光标前后的文字和选中的文字（nil 没记过）。
    var hostCaret: HostCaret?

    struct HostCaret: Equatable {
        var before: String
        var after: String
        var selected: String
    }

    enum ResultUse { case replaced, inserted }

    /// 预览区显示的文字。
    var displayText: String {
        isRunning ? streamingText : (stoppedAnswer ?? session?.current ?? "")
    }

    /// 没开完全访问或没配置 API：✨ 置灰，卡片位置显示检查清单。
    var aiBlocked: Bool { !debugUnblocked && (!hasFullAccess || !(settings.isConfigured || settings.usesAnswerEndpoint)) }
    /// 按每天次数走时今天的免费次数用完：润色按钮置灰带锁，点了出提示卡。
    var aiQuotaUsed: Bool { !debugUnblocked && aiUsesLeft == 0 }
    /// 按每天次数走时（没开始试用、试用结束）今天还剩几次（试用中、已解锁时为 nil）。润色按钮每次重画都要看，
    /// 每次现算要读好几次共享存储、算日历，打字时每个键都会重画几遍，所以弹出时和用掉一次后各算一次存着。
    private(set) var aiUsesLeft: Int?

    func refreshAIAccess() {
        aiUsesLeft = AIAccess.current.usesDailyQuota ? AIAccess.usesLeftToday : nil
    }
    /// 模拟器截图用：没配 API 也显示结果卡片。
    var debugUnblocked = false
    #if DEBUG
    /// 截图用（-keyboardDebug coach:…）：点 ✨ /「执行」不真的请求，2 秒后出三个假版本，看小手飞到下一步。
    var debugFakeRun = false
    /// 截图用（-keyboardDebug askHold）：✨ 上停着按住时弹出的「改写 / 问答」（QA11）。
    /// 截图用（-keyboardDebug key:…）：结果卡左边的键停在滑过 16pt 换过去（rolled）或弹出另一个（popped）的样子。
    var debugResultKeyPose: String?
    /// 截图用（-keyboardDebug enter:noAsk / enter:noPolish）：回车里当作问答 / 润色关掉了。
    var debugEnterHides: Set<AskMode> = []
    /// 截图用（-keyboardDebug help:…）：假装有待回的复制，弹出后不再按真的剪贴板改回去。
    var debugHelpClipboard = false

    /// 截图用：直接显示某张提示卡（quotaUsed：次数用完）。
    func debugShowGate(_ gate: AIGate) { self.gate = gate }

    /// 截图用：结果卡底部的提示、顶上的去 App 设置提示，一直显示。
    func debugShowNote(_ note: ReplaceNote) { replaceNote = note }
    func debugShowAppHint() { appHint = .api }

    /// 截图用：不经过 App 改结果卡左边那颗键的设置。
    func debugResultKey(primary: ResultKeyAction? = nil, swipe: ResultKeySwipe? = nil, wheelUp: Bool? = nil) {
        if let primary { settings.resultKeyPrimary = primary }
        if let swipe { settings.resultKeySwipe = swipe }
        if let wheelUp { settings.resultKeyWheelUp = wheelUp }
    }
    #endif

    /// 卡片用五行高度：用户点了展开，或者要显示检查清单。
    /// 在卡片里改结果时也用五行高度，改长了也看得全。
    /// 自由编辑框按进入前是 2 行还是 4 行算高度（108 或 148）。
    var freeEditTall: Bool { !landscape && cardExpanded }

    /// 分词面板开着时结果卡固定 2 行，关掉后回到原来的 2 行或 4 行（cardExpanded 不动）。
    var cardTall: Bool { keysPanel != .words && cardTallBeforeWords }

    /// 不算分词面板时结果卡是不是 4 行。
    private var cardTallBeforeWords: Bool { !landscape && (cardExpanded || aiBlocked || target == .card || failureDetailShown) }

    /// 分词面板开着时面板（按键区）多出来的高：结果卡从 4 行缩成 2 行让出来的那块，键盘总高不变；卡本来就是 2 行的不加
    /// （bug #66：原来一律加 40、又没给面板，键盘往上长，回答卡上面空出一截，对方 App 的输入栏跟着往上跳）。
    var wordPanelExtra: CGFloat {
        guard keysPanel == .words, aiExpanded, gate == nil, target != .card, !landscapeSplit else { return 0 }
        let aiLabel = showsAILabel
        return KeyboardMetrics.panelCardHeight(tall: cardTallBeforeWords, freeEdit: false, aiLabel: aiLabel)
            - KeyboardMetrics.panelCardHeight(tall: false, freeEdit: false, aiLabel: aiLabel)
    }

    /// 横屏（LN1、LN2）：控制器按屏幕方向设，尺寸见 KeyboardMetrics.landscape。
    @Published private(set) var landscape = false

    /// 横屏九宫格分左中右（LN1）：AI 栏、候选、结果卡、提示卡都放进按键中间那块，上面不再有 AI 栏、候选栏和回答卡那一块。
    /// 九宫格的符号页（#@¥）也按这个高度，不显示 AI 栏，切过去键盘不跳。
    var landscapeSplit: Bool { landscape && showsNineKey }

    /// iPad 全宽键盘的尺寸（PK1、PK2）：控制器按键盘宽和屏幕设；iPhone 和 iPad 浮动键盘为 nil。和 KeyboardMetrics.pad 一样。
    @Published private(set) var pad: PadMetrics?

    /// pad：iPad 全宽键盘的尺寸。有值时 landscape 一律当 false（iPhone 横屏的扁按键、九宫格分左中右不用在 iPad 上）。
    /// floating：iPad 浮动键盘（宽约 320，PK13），照 iPhone 竖屏排、矮一点（KeyboardMetrics.floating）。
    func setLandscape(_ value: Bool, pad newPad: PadMetrics? = nil, floating: Bool = false) {
        let value = newPad == nil && value
        let floating = newPad == nil && floating
        // KeyboardMetrics.landscape 是整个键盘进程共用的，model.landscape 是每个页面自己的（新页面从 false 开始）。
        // 以前只比 model.landscape：横屏弹过一次以后，竖屏新页面 setLandscape(false) 直接返回，进程里的尺寸一直是横屏的，
        // 之后每次竖屏弹出都是扁按键、AI 栏上面空一大块，恢复不了（T82，11-18 真机）。两个都要对上。pad 同理。
        let metricsChanged = KeyboardMetrics.landscape != value || KeyboardMetrics.padBase != newPad
            || KeyboardMetrics.floating != floating
        KeyboardMetrics.landscape = value
        KeyboardMetrics.padBase = newPad
        KeyboardMetrics.floating = floating
        guard metricsChanged || value != landscape || newPad != pad else { return }
        partsEpoch &+= 1
        if padNine, newPad == nil, padMiddle == .quick {
            clipboardCapture.hideColumn()
        }
        if candidatesExpanded, PadKeyboardPolicy.collapseCandidates(wasFullWidth: pad != nil,
                                                                    fullWidth: newPad != nil, nineGrid: nineGrid) {
            // 切回中区即可，保留正在选的音、词和组字。
            candidatesExpanded = false
        }
        landscape = value
        pad = newPad
        heightMayChange?()
    }

    /// 结果卡片左上角的「AI 生成」标签（CP8）：有结果或正在生成时显示，卡片跟着高 22。和 ResultCard 的 look 对应。
    var showsAILabel: Bool {
        (isRunning || session?.current != nil) && errorMessage == nil && !aiBlocked && target != .card
    }
    private var lastAILabel = false

    private func aiLabelMayChange() {
        let now = showsAILabel
        guard now != lastAILabel else { return }
        lastAILabel = now
        heightMayChange?()
    }

    /// 控制器在这里同步改高度，和 SwiftUI 的新布局落在同一帧。
    var heightMayChange: (() -> Void)?

    var keyboardHeight: CGFloat {
        syncPadMetrics()
        return KeyboardMetrics.height(expanded: aiExpanded, cardExpanded: target == .card ? freeEditTall : cardTall, rowOpen: false, gate: gate,
                               reminder: showsTrialReminder, aiLabel: showsAILabel,
                               freeEdit: target == .card, keysExtra: wordPanelExtra, pinyinRow: !pinyinSide && !padNineEnglish,
                               split: landscapeSplit, padNine: padNine)
    }

    /// iPad 全宽 9 键（PK3、PK4）：字母页和 9 键数字页（123）。#@¥、常用剪贴板只换中间那块（PK17），不换页。
    var padNine: Bool { pad != nil && nineGrid }

    /// iPad 全宽、中文布局选九宫格、切到了英文（PK19）：照旧全宽 26 键（123、#+=、表情这些全宽的页也一样），
    /// 压矮到和 9 键一样高，不留拼音行。只用英文的人没有 9 键，照 26 键。
    var padNineEnglish: Bool {
        pad != nil && settings.keyboardLayout == .nineKey && !chineseMode && settings.inputLanguage != .englishOnly
    }

    /// 把 9 键、9 键模式下的英文这两样同步到 KeyboardMetrics（尺寸都从那里读）。算高度、排按键、画键盘之前各调一次。
    func syncPadMetrics() {
        KeyboardMetrics.padNine = padNine
        KeyboardMetrics.padNineEnglish = padNineEnglish
    }

    /// 试用最后 3 天 AI 栏上方的轻提示（K3）：每天第一次弹出键盘时出现，✕ 关掉。
    @Published private(set) var trialReminder = false { didSet { heightMayChange?() } }
    var showsTrialReminder: Bool { trialReminder && gate == nil && !aiExpanded && aiRow == nil }

    /// 使用指引「一键应用」后的小手指引导（见 KeyboardModel+Coach）。
    @Published var coach: Coach?
    var coachTask: Task<Void, Never>?
    /// 引导往下走了一步：10 秒没动的计时重新开始。
    var coachTouched = false

    func dismissTrialReminder() {
        trialReminder = false
    }

    func reload() {
        let display = settings.pinyinDisplay
        settings = SettingsStore.load()
        // App 里换了拼音显示（F12）：高度跟着变。
        if settings.pinyinDisplay != display { heightMayChange?() }
        RimeEngine.correctsQwerty = CorrectionMemory.isEnabled(nineKey: false)
        RimeEngine.correctsNineKey = CorrectionMemory.isEnabled(nineKey: true)
        EmojiTable.enabled = EmojiSuggestions.isEnabled
        refreshSearchPrompt()
        session = SessionStore.load()
        instruction = SharedStorage.defaults.string(forKey: Self.instructionKey) ?? ""
        instructionCaret = instruction.count
        hasFullAccess = controller?.hasFullAccess ?? false
        // 没开完全访问时读不到 App 里选的语言，跟随 iPhone。
        Loc.followSystemOnly = !hasFullAccess
        refreshAIAccess()
        if KeyboardStatus.fullAccess != hasFullAccess { KeyboardStatus.fullAccess = hasFullAccess }
        KeyboardStatus.keyboardSeen = true
        if hasFullAccess && settings.isConfigured && AIAccess.reminderDueToday {
            trialReminder = true
            AIAccess.markReminderShown()
        }
        refreshHostState()
        selectEngine()
        if let mark = LabCoachMark.take() { startCoach(mark) }
    }

    /// 常用词交给拼音引擎：App 里加的和导入的，加上系统「文本替换」和通讯录人名（开了完全访问才读得到）。
    /// 读到的系统词存一份快照给 App 的常用词页显示。
    func refreshCommonWords() {
        guard hasFullAccess, let controller else {
            applyCommonWords(CommonWordStore.active(lexicon: CommonWordStore.lexicon))
            return
        }
        let requested = CommonWordStore.lexiconSources
        guard !requested.isEmpty else {
            // 升级前可能还留有已停用来源的快照。读取时会一并清除。
            applyCommonWords(CommonWordStore.active(lexicon: CommonWordStore.lexicon))
            return
        }
        controller.requestSupplementaryLexicon { [weak self] lexicon in
            let raw = lexicon.entries.map { (input: $0.userInput, text: $0.documentText) }
            // 转拼音和比对快照继续放在后台。开始处理和实际写入时分别检查来源，关过再开的按新授权处理。
            DispatchQueue.global(qos: .utility).async { [weak self] in
                let allowed = requested.intersection(CommonWordStore.lexiconSources)
                var seen = Set<String>()
                var words: [CommonWord] = []
                for entry in raw {
                    let source: CommonWord.Source = entry.input == entry.text ? .contact : .textReplacement
                    guard allowed.includes(source) else { continue }
                    let hanzi = CommonWordStore.containsHanzi(entry.input)
                    guard source != .contact || hanzi, seen.insert(entry.input + "\t" + entry.text).inserted else { continue }
                    words.append(CommonWord(text: entry.text,
                                            pinyin: hanzi ? ContactPinyin.of(entry.input) : "",
                                            shortcut: hanzi ? "" : entry.input, source: source))
                }
                let snapshot = CommonWordStore.commitLexicon(words, requested: allowed)
                // 快照可能同时保留另一进程新获准的来源，当前请求不能把它带进稍后的旧回调。
                let active = CommonWordStore.load() + snapshot.filter { allowed.includes($0.source) }
                DispatchQueue.main.async { [weak self] in
                    // 主队列等待期间来源又变了，改用现在的快照。
                    guard let self else { return }
                    if allowed == CommonWordStore.lexiconSources {
                        self.applyCommonWords(active)
                    } else {
                        self.applyCommonWords(CommonWordStore.active(lexicon: CommonWordStore.lexicon))
                    }
                }
            }
        }
    }

    /// 上次交给引擎的短语表（按内容比）。
    private var lastPhraseSignature: [String]?
    /// 候选里的常用语（换行写成空格）→ 原文。
    private var phraseOriginals: [String: String] = [:]

    /// 候选长按改了常用词：马上交给引擎，不等下次弹出键盘。
    func reloadCommonWords() {
        applyCommonWords(CommonWordStore.active(lexicon: CommonWordStore.lexicon))
    }

    /// 常用词，加上填了简码的键盘常用语（对齐清单第 62 条：打简码时常用语的内容排候选第一，和常用词同一个简码时常用语在前）。
    private func applyCommonWords(_ words: [CommonWord]) {
        let phrases = CommonWordStore.keyboardPhrases.filter { !CommonWordStore.normalizeCode($0.shortcut).isEmpty }
        let priority = CommonWordStore.phraseShortcutEntries(phrases)
        // 候选里换行写成了空格：选中后换回原文。
        phraseOriginals = Dictionary(phrases.filter { $0.flattened != $0.text }.map { ($0.flattened, $0.text) },
                                     uniquingKeysWith: { a, _ in a })
        let texts = Set(words.map(\.text)).union(priority.map(\.text))
        if texts != commonWordTexts { commonWordTexts = texts }
        let entries = CommonWordStore.phraseEntries(words)
        // 没变就不交给引擎：重写短语表要排在 Rime 队列上读文件比对，弹出后的第一个键得等它。
        // 带上词库版本和用哪份词库：App 重新部署、开关完全访问后短语表要写到新的用户目录里。
        var signature: [String] = ["\(hasFullAccess)", RimeStore.deployedVersion ?? ""]
        signature += priority.map { (entry: (text: String, code: String)) -> String in "!\(entry.text)\t\(entry.code)" }
        signature += entries.map { (entry: (text: String, code: String)) -> String in "\(entry.text)\t\(entry.code)" }
        guard signature != lastPhraseSignature else { return }
        lastPhraseSignature = signature
        // 队列等待中来源可能撤回，甚至关过又开。只沿用用户自己的词，系统词从当前快照重取。
        let queuedSignature = signature
        let local = words.filter { !$0.isReadOnly }
        let invalidate: (Bool) -> Void = { [weak self] reload in
            DispatchQueue.main.async { [weak self] in
                guard let self, self.lastPhraseSignature == queuedSignature else { return }
                self.lastPhraseSignature = nil
                if reload {
                    self.reloadCommonWords()
                } else {
                    // 无法核验共享授权时只保留自有词，避免反复排队，下一次正常刷新再试。
                    self.commonWordTexts = Set(local.map(\.text)).union(priority.map(\.text))
                }
            }
        }
        QueuedEngine.shared.updatePhrases {
            guard let snapshot = CommonWordStore.PhraseLexicon.current() else {
                invalidate(false)
                return nil
            }
            let current = CommonWordStore.phraseEntries(local + snapshot.words)
            return RimeEngine.PhraseUpdate(entries: current, priority: priority) { write in
                let committed = snapshot.writeIfCurrent(write)
                // 生成期间又改了来源时丢弃旧表，重新排队。排队前后内容不同时也同步候选和去重签名。
                if committed != .written || !current.elementsEqual(entries, by: ==) {
                    invalidate(committed != .unavailable)
                }
            }
        }
    }

    /// 选中的候选是填了简码的常用语：换回带换行的原文。
    func expandPhrase(_ text: String) -> String {
        phraseOriginals[text] ?? text
    }

    // MARK: - 执行

    /// 读取输入框，按「内容 // 要求」决定润色、按要求改或帮我写。
    /// extraInstruction：回答卡展开时点润色键，识意框里写的要求（AK2），和输入框里的「// 要求」一起用。
    func execute(extraInstruction: String? = nil) {
        guard !isRunning else { return }
        reload()

        guard checkCanCallModel() else { return }

        var parsed = CommandParser.parse(readField(remember: true).text)
        // 卡片上显示的是手改过的一版：拿它当原文；否则读输入框此刻的内容。
        if let session, session.currentIsEdited, let edited = session.current {
            parsed.content = edited
        } else if parsed.content.isEmpty, let session, session.currentIsReply, !currentResultUsed, let reply = session.current {
            // 帮回写的一版还没放进输入框：✨ 润色就润这条回复（新一版接在后面）。替换、插入、复制过的（多半已经发出去了）不算：
            // 之后写「帮我写一条请假消息」点润色是帮我写，不是改那条旧回复（0.99 复审 #276 U7）。
            parsed.content = reply
        } else {
            dropSession(unlessItBelongsTo: parsed.content)
        }
        // 输入框里的「// 要求」，再加上识意框里的要求（展开时点润色键）。
        var command = parsed
        let style = runStyleOverride ?? settings.selectedStyle
        if let extra = extraInstruction, !extra.isEmpty {
            command.instruction = command.instruction.isEmpty ? extra : command.instruction + "\n" + extra
        }

        switch (command.content.isEmpty, command.instruction.isEmpty) {
        case (true, true):
            notice = L("先在输入框里写点什么；想让它帮你写，就在下面的框里写下要求，再点「问答」。", "Type something first. To have it write for you, describe what you want in the box below, then tap Ask.", "先に何か入力してください。下書きしてほしいときは、下の欄に内容を書いて「質問」をタップします。")

        case (false, true):
            // 润色：总是润输入框里现在的文字（可能是替换后又手改过的），结果接在这次会话后面，翻页还能找回之前的版本。
            // 问答、帮我写出来的一段拿去润色也接着（11-30 cvbk：问答写的好评再润色成英文，历史串成一条）。
            let pending = session ?? EditSession(mode: .polish, original: command.content)
            run(Prompts.polish(command.content, style: style), pending: pending, polish: true)

        case (true, false):
            // 帮我写：有进行中的帮我写会话就接着追问，否则新开一个。
            var pending: EditSession
            if let session, session.mode == .write, session.current != nil {
                pending = session
            } else {
                pending = EditSession(mode: .write, original: command.instruction)
            }
            pending.conversation.append(.user(command.instruction))
            run(Prompts.write(pending.conversation, style: style), pending: pending)

        case (false, false):
            // 按要求改：输入框里的内容（可能被手改过）就是当前版本。
            var pending = session ?? EditSession(mode: .polish, original: command.content)
            if pending.mode == .write {
                pending.conversation.append(.user("我把正文改成了：\n\(command.content)\n\n修改要求：\(command.instruction)"))
            }
            let messages = Prompts.revise(original: pending.original, current: command.content,
                                          instruction: command.instruction, style: style)
            run(messages, pending: pending)
        }
    }

    /// 这一步要用哪一路的 Key（只用来看是不是还在等 iCloud 钥匙串，04 四审可选 1）。
    /// either：识意让模型自己判断改写还是问答，两路都可能用到。
    enum KeyUse { case polish, answer, either }

    private func dependencyHosts(_ keys: KeyUse) -> Set<String> {
        var hosts = Set<String>()
        if Self.needsMainAPI(settings, uses: keys), let host = ConsentStore.endpoint(of: settings.baseURL) { hosts.insert(host) }
        if keys == .answer, let host = ConsentStore.endpoint(of: settings.forAnswers.baseURL) { hosts.insert(host) }
        return hosts
    }

    func rejectOldAction(_ endpoints: Set<String>) {
        dismissGate()
        let state = AIWithdrawal.read()
        withdrawalBlock = state?.block ?? (state?.interfaces?.phase == .withdrawn ? .permissionsWithdrawn : .unknown)
        gate = .privacy
    }

    func beginHelpPermission() -> Bool {
        helpPermission = AIWithdrawal.capture(dependencyHosts(.polish))
        return checkHelpPermission()
    }

    func checkHelpPermission() -> Bool {
        guard let permit = helpPermission, permit.valid,
              permit.endpoints == dependencyHosts(.polish) else {
            rejectOldAction(helpPermission?.endpoints ?? dependencyHosts(.polish))
            return false
        }
        return true
    }

    /// 这一次要用的 Key 是不是还在等 iCloud 钥匙串（只在点 AI 时查；没开 Key 同步时只读一个开关）。
    /// 问答没单独设接口时用的是润色的 Key。
    private static func keyPending(_ settings: EnclaveSettings, uses: KeyUse) -> Bool {
        guard Keychain.syncsToICloud else { return false }
        let polish = { Keychain.isPending("apiKey") }
        let answer = { settings.usesAnswerEndpoint ? Keychain.isPending("apiKey.answer") : polish() }
        switch uses {
        case .polish: return polish()
        case .answer: return answer()
        case .either: return polish() || (settings.usesAnswerEndpoint && Keychain.isPending("apiKey.answer"))
        }
    }

    /// 这一次要不要润色接口和它的同意。问答单独设了接口、又明确是问答时，文字只发到问答地址，不要（F05、F14）；别的都要。
    static func needsMainAPI(_ settings: EnclaveSettings, uses: KeyUse) -> Bool {
        !settings.usesAnswerEndpoint || uses != .answer
    }

    /// 重试和异步操作回到主线程时，只刷新发送条件，保留失败卡及原来的输入状态。
    func refreshRequestSettings() {
        hasFullAccess = controller?.hasFullAccess ?? false
        settings = SettingsStore.load()
    }

    /// 本次请求的决定。自动放行不能在模式切为「每次询问」后当作用户已点允许。
    struct SearchApproval {
        let provider: SearchProvider
        let forced: Bool
        let automatic: Bool
        let remember: Bool

        func allows(_ latest: EnclaveSettings) -> Bool {
            let mode = latest.webSearchMode ?? .off
            guard latest.answerSearch == provider, mode != .off else { return false }
            return !automatic || ((forced || mode == .on) && WebSearch.isConsented(provider))
        }
    }

    /// 分类、联网确认和搜索都可能等很久。后续请求仍须满足原地址和本轮授权，不在半途改投其他接口。
    /// 授权、地址、同意是分几次读的，读的途中主 App 可能刚好撤权、换址（#344 审查 P2-1）：先记下代号，
    /// 最后在同一把锁里确认代号没变，再核对本轮授权和会话。中间改过就从头读一遍，无关的改动不耽误这次请求。
    private func mayContinueRequest(_ snapshot: EnclaveSettings, pending: EditSession, authorization: String?, keys: KeyUse,
                                    search: SearchApproval? = nil) -> Bool {
        guard let authorization else { return false }
        let lock = SharedPrivacyLock.history
        for _ in 0..<3 {
            guard let mark = lock.mark(), allowsRequest(snapshot, keys: keys, search: search) else { return false }
            if let valid = lock.ifUnchanged(since: mark, {
                PrivacyConsent.authorizationIDLocked == authorization && SessionStore.isValidLocked(pending)
                    && lastPermission?.validLocked() != false
            }) { return valid }
        }
        return false
    }

    private func allowsRequest(_ snapshot: EnclaveSettings, keys: KeyUse, search: SearchApproval?) -> Bool {
        let latest = SettingsStore.load()
        guard controller?.hasFullAccess == true, PrivacyConsent.isAgreed, AIAccess.current.allowsAI,
              snapshot.sameEndpoint(as: latest), !Self.keyPending(latest, uses: keys) else { return false }
        if Self.needsMainAPI(latest, uses: keys) {
            guard let main = ConsentStore.endpoint(of: latest.baseURL), ConsentStore.isConsented(main) else { return false }
        }
        if keys != .polish {
            guard let answer = ConsentStore.endpoint(of: latest.forAnswers.baseURL),
                  ConsentStore.isConsented(answer) else { return false }
        }
        return search?.allows(latest) ?? true
    }

    private var consentRunToken: Int?

    /// 在实际要发出第一条请求时才计次，排队期间撤权、取消或拒绝强制联网不消耗额度。
    private func takeInitialQuota(_ kind: BuiltinAPI.Kind, key: String?) throws {
        guard BuiltinAPI.take(kind, key: key) else {
            errorMessage = BuiltinAPI.limitMessage(kind)
            if quickStatus == .running { endQuickMode(.failed) }
            throw CancellationError()
        }
    }

    /// 能不能现在发给模型；不能时弹出对应的提示卡，返回 false。
    func passGate(purpose: GatePurpose = .polish, keys: KeyUse = .polish, then action: @escaping () -> Void) -> Bool {
        #if ENCLAVE_AI_TRACE
        AITrace.checking.emit()
        #endif
        if !hasFullAccess && !debugUnblocked {
            gate = .fullAccess
            return false
        }
        withdrawalBlock = nil
        guard let authority = AIWithdrawal.read() else {
            #if ENCLAVE_AI_TRACE
            AITrace.unavailable.emit()
            #endif
            withdrawalBlock = .unknown
            gate = .privacy
            return false
        }
        smartConsent = keys == .either
        directQuestionConsent = keys == .answer
        consentStamp = authority.stamp
        if let blocked = authority.block {
            withdrawalBlock = blocked
            gate = .privacy
            return false
        }
        if !PrivacyConsent.isAgreed {
            gate = .privacy
            return false
        }
        if !settings.isConfigured && Self.needsMainAPI(settings, uses: keys) && !debugUnblocked {
            gate = .noKey
            return false
        }
        if !debugUnblocked && Self.keyPending(settings, uses: keys) {
            gate = .keyPending
            return false
        }
        if !debugUnblocked && !AIAccess.current.allowsAI {
            gate = .quotaUsed
            return false
        }
        guard settings.isConfigured, Self.needsMainAPI(settings, uses: keys),
              let endpoint = ConsentStore.endpoint(of: settings.baseURL), !ConsentStore.isConsented(endpoint) else { return true }
        let answer = settings.usesAnswerEndpoint ? ConsentStore.endpoint(of: settings.forAnswers.baseURL) : nil
        gate = .consent(endpoint: endpoint, previous: ConsentStore.replaced(besides: answer), purpose: purpose)
        consentRunToken = runToken
        afterConsent = action
        return false
    }

    /// 单独设了问答接口、那个地址还没同意过。
    var answerConsentNeeded: Bool {
        guard settings.usesAnswerEndpoint, let endpoint = ConsentStore.endpoint(of: settings.forAnswers.baseURL) else { return false }
        return !ConsentStore.isConsented(endpoint)
    }

    /// 识意可能问答时：问答单独用另一个接口的，那个地址也要先同意。都同意过返回 true。
    /// 联网不在这里问：模型说要联网时才在回答框里问（searchPrompt）。
    func passAnswerConsent(then action: @escaping () -> Void) -> Bool {
        guard answerConsentNeeded, let endpoint = ConsentStore.endpoint(of: settings.forAnswers.baseURL) else { return true }
        guard let authority = AIWithdrawal.read(), authority.block == nil, consentStamp == authority.stamp else {
            rejectOldAction([endpoint])
            return false
        }
        gate = .consent(endpoint: endpoint, previous: nil, purpose: .answer)
        consentRunToken = runToken
        afterConsent = action
        return false
    }

    /// 确认卡上的「同意并润色」：记下这个地址，接着做刚才那一步。卡上写了联网那一行时，联网问答也算同意了。
    func acceptConsent() {
        guard case .consent(let endpoint, _, let purpose) = gate else { return }
        guard consentRunToken == runToken else { return dismissGate() }
        refreshRequestSettings()
        let address = purpose == .answer ? settings.forAnswers.baseURL : settings.baseURL
        // 确认卡可能跨过撤权或配置变更。只给卡上仍在使用的地址授权，后续操作会重走检查。
        if purpose == .answer && !settings.usesAnswerEndpoint {
            dismissGate()
            gate = .noKey
            return
        }
        guard hasFullAccess, PrivacyConsent.isAgreed,
              let stamp = consentStamp, AIWithdrawal.read()?.stamp == stamp else {
            rejectOldAction([endpoint])
            return
        }
        guard ConsentStore.endpoint(of: address) == endpoint else {
            // 旧选择不能主动打开另一地址的授权卡。
            dismissGate()
            return
        }
        let paired = purpose == .answer ? settings.baseURL : settings.forAnswers.baseURL
        ConsentStore.grant(endpoint, retaining: ConsentStore.endpoint(of: paired), expecting: stamp)
        guard AIWithdrawal.capture([endpoint], expecting: stamp) != nil else {
            rejectOldAction([endpoint])
            return
        }
        let action = afterConsent
        let reply = handoffReply
        handoffReply = nil
        dismissGate()
        reply?.resume(returning: true)
        action?()
    }

    /// 只挂起当前分类结果。拒绝、切键盘或授权变化时结束，不重放分类，也不改投其他地址。
    private func authorizeHandoff(_ first: AIWithdrawal.Permit, settings snapshot: EnclaveSettings,
                                  token: Int) async throws -> AIWithdrawal.Permit {
        guard token == runToken, !Task.isCancelled, first.valid, snapshot.sameEndpoint(as: SettingsStore.load()),
              let next = ConsentStore.endpoint(of: snapshot.forAnswers.baseURL) else { throw CancellationError() }
        if !ConsentStore.isConsented(next) {
            let watch = Task { @MainActor [weak self] in
                while !Task.isCancelled {
                    try await Task.sleep(nanoseconds: 350_000_000)
                    guard let self, self.runToken == token, self.handoffReply != nil else { return }
                    if !first.valid || !snapshot.sameEndpoint(as: SettingsStore.load()) {
                        self.rejectOldAction(first.endpoints)
                        return
                    }
                }
            }
            defer { watch.cancel() }
            let accepted = await withCheckedContinuation { continuation in
                handoffReply = continuation
                consentStamp = first.stamp
                consentRunToken = token
                afterConsent = nil
                smartConsent = false
                gate = .consent(endpoint: next, previous: nil, purpose: .answer)
            }
            guard accepted else {
                if token == runToken { lastRun = nil }
                throw CancellationError()
            }
        }
        guard token == runToken, !Task.isCancelled, first.valid, snapshot.sameEndpoint(as: SettingsStore.load()),
              let expanded = AIWithdrawal.capture(first.endpoints.union([next]), expecting: first.stamp) else {
            throw CancellationError()
        }
        lastPermission = expanded
        return expanded
    }

    /// 模型说要联网：开着、这一家同意过就直接联；否则回答框换成选择框，等用户点。
    /// 开着但第一次用这一家时点允许，记下同意，以后不再问；每次询问只算这一次。
    /// forced：点了「使用联网查询」，按钮本身就算这一次允许；这一家第一次联网时仍要先过同意卡。
    func searchAllowed(_ provider: SearchProvider, forced: Bool = false) async -> SearchApproval? {
        // 分类期间 App 可能只改了联网模式，接口地址和键盘持有的旧设置都没变。
        let mode = SettingsStore.load().webSearchMode ?? .off
        if settings.webSearchMode != mode { settings.webSearchMode = mode }
        if mode != .off, forced || mode == .on, WebSearch.isConsented(provider) {
            return SearchApproval(provider: provider, forced: forced, automatic: true, remember: false)
        }
        resolveSearchPrompt(allow: false)
        return await withCheckedContinuation { reply in
            searchReply = reply
            searchPrompt = SearchPrompt(provider: provider, disabled: mode == .off, forced: forced)
        }
    }

    /// 选择框上的「允许 / 拒绝」（禁止时的「直接回答」算拒绝）；点停止也走这里。
    func resolveSearchPrompt(allow: Bool) {
        let prompt = searchPrompt
        let reply = searchReply
        searchPrompt = nil
        searchReply = nil
        guard allow, let prompt, !prompt.disabled else {
            reply?.resume(returning: nil)
            return
        }
        // 从「禁止」回到键盘后卡片可能已刷新。是否记住取决于用户点允许时看到的模式。
        let remember = settings.webSearchMode == .on || prompt.forced
        reply?.resume(returning: SearchApproval(provider: prompt.provider, forced: prompt.forced,
                                                automatic: false, remember: remember))
    }

    /// 回到键盘时重新读了设置：在 App 里把禁止改成了开或每次询问，选择框跟着变成「允许 / 拒绝」。
    private func refreshSearchPrompt() {
        guard let prompt = searchPrompt, prompt.disabled, (settings.webSearchMode ?? .off) != .off else { return }
        searchPrompt = SearchPrompt(provider: prompt.provider, disabled: false)
    }

    /// 风格按钮在没开完全访问时也只出提示卡。
    func showFullAccessTip() {
        gate = .fullAccess
    }

    /// 请人自己打开飞地输入法 App，去 place 那一页。不再从键盘里拉起 App：以前沿响应链找 UIApplication、
    /// 再绕过扩展的限制去调 App 的打开链接接口，属于私有用法（05 上架风险报告高 1，已去掉）。
    func showAppHint(_ place: AppPlace) {
        appHintTimer?.cancel()
        withAnimation(.easeOut(duration: 0.15)) { appHint = place }
        let timer = DispatchWorkItem { [weak self] in
            withAnimation(.easeIn(duration: 0.2)) { self?.appHint = nil }
        }
        appHintTimer = timer
        DispatchQueue.main.asyncAfter(deadline: .now() + 5, execute: timer)
    }

    // MARK: - 在卡片里改结果

    /// 连点 3 下结果卡正文进自由编辑（FE1、FE2）：光标放在第三下点的位置，上方浮出「已开启自由编辑」1.5 秒。
    func beginFreeEdit(caret: Int) {
        guard target != .card else { return }
        beginCardEdit(caret: caret)
        guard target == .card else { return }
        keyFeedback(for: .space)
        withAnimation(.easeOut(duration: 0.15)) { freeEditToast = true }
        freeEditToastTimer?.cancel()
        let timer = DispatchWorkItem { [weak self] in
            withAnimation(.easeIn(duration: 0.25)) { self?.freeEditToast = false }
        }
        freeEditToastTimer = timer
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5, execute: timer)
    }

    /// 进入修改：光标放在给的位置，没给就放到末尾。只在面板展开、有结果时能改。
    func beginCardEdit(caret: Int? = nil) {
        guard aiExpanded, hasResult, let text = session?.current else { return }
        if target != .card {
            finishComposition()
            cardDraft = text
        } else {
            finishComposition()
        }
        cardCaret = min(max(caret ?? cardDraft.count, 0), cardDraft.count)
        cardSelection = nil
        cardMenu = nil
        target = .card
    }

    /// 完成修改：改过就存成新的一版（标「已改」），没改就只退出。
    /// 现在结束改卡的话，会不会记成新的一版：改过了，或者还有没上屏的拼音（上屏就算改过）。
    /// 记成新的一版以后，那一版不是帮回写的，再点帮回要读剪贴板（startHelpReply）。
    var cardEditWillAppend: Bool {
        guard target == .card, let session else { return false }
        if isComposing { return true }
        return !cardDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && cardDraft != session.current
    }

    func finishCardEdit() {
        guard target == .card else { return }
        settleWrite()
        finishComposition()
        target = restingTarget
        cardSelection = nil
        cardMenu = nil
        let text = cardDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard var session, !text.isEmpty, cardDraft != session.current else { return }
        let from = session.currentIndex
        session.append(cardDraft, edited: true)
        session.noteEdit(from: from)
        guard SessionStore.save(session) else { self.session = SessionStore.load(); return }
        self.session = session
        resultUse = nil
        resultUses = []
        resultStale = false
    }

    /// 取消修改：丢掉这次改的，回到进入前那一版。
    func cancelCardEdit() {
        guard target == .card else { return }
        engine.reset()
        syncEngine()
        target = restingTarget
        cardDraft = ""
        cardSelection = nil
        cardMenu = nil
    }

    func insertInCard(_ text: String) {
        cardMenu = nil
        if let selection = cardSelection {
            replaceInCard(selection, with: text)
            return
        }
        let index = cardDraft.index(cardDraft.startIndex, offsetBy: cardCaret)
        cardDraft.insert(contentsOf: text, at: index)
        cardCaret += text.count
    }

    func deleteInCard() {
        cardMenu = nil
        if let selection = cardSelection {
            replaceInCard(selection, with: "")
            return
        }
        guard cardCaret > 0 else { return }
        let index = cardDraft.index(cardDraft.startIndex, offsetBy: cardCaret - 1)
        cardDraft.remove(at: index)
        cardCaret -= 1
    }

    /// 选中时左右挪光标：和系统一样先收到选区这一头（往左收到开头、往右收到末尾），不再多挪。
    func moveCardCaret(by offset: Int) {
        cardMenu = nil
        if let selection = cardSelection {
            cardSelection = nil
            cardCaret = offset < 0 ? selection.lowerBound : selection.upperBound
            return
        }
        cardCaret = min(max(cardCaret + offset, 0), cardDraft.count)
    }

    /// 选中时打拼音（第一个字母）：先删掉选中的字，和系统一样（ES1 打字）。syncEngine 出了拼音时调。
    func dropCardSelectionForComposing() {
        guard target == .card, let selection = cardSelection else { return }
        cardMenu = nil
        replaceInCard(selection, with: "")
    }

    // MARK: 选中、拷贝、剪切、粘贴（修改模式，T105）

    enum CardMenu: Equatable {
        /// 点了一下光标：「选择 / 全选 / 粘贴」。
        case caret
        /// 有选中：「剪切 / 拷贝 / 粘贴 / 全选」。
        case selection
    }

    enum CardMenuItem: CaseIterable {
        case select, selectAll, cut, copy, paste

        var title: String {
            switch self {
            case .select: return L("选择", "Select", "選択")
            case .selectAll: return L("全选", "Select All", "すべてを選択")
            case .cut: return L("剪切", "Cut", "カット")
            case .copy: return L("拷贝", "Copy", "コピー")
            case .paste: return L("粘贴", "Paste", "ペースト")
            }
        }
    }

    /// 菜单里有哪几项，顺序照系统。剪贴板里没有字时没有「粘贴」；已经全选时没有「全选」（ES1 ④）。
    /// 只看 hasStrings，不读剪贴板内容，系统不弹「粘贴自…」。
    var cardMenuItems: [CardMenuItem] {
        guard let cardMenu else { return [] }
        let paste = UIPasteboard.general.hasStrings
        switch cardMenu {
        case .caret:
            return (cardDraft.isEmpty ? [] : [.select, .selectAll]) + (paste ? [.paste] : [])
        case .selection:
            let all = cardSelection == 0..<cardDraft.count
            return [.cut, .copy] + (paste ? [.paste] : []) + (all ? [] : [.selectAll])
        }
    }

    func performCardMenu(_ item: CardMenuItem) {
        switch item {
        case .select: selectWordBeforeCaret()
        case .selectAll: selectAllInCard()
        case .cut: cutCardSelection()
        case .copy: copyCardSelection()
        case .paste: pasteInCard()
        }
    }

    /// 弹出、收起菜单：拖拖柄时收起，松手再弹；点光标、点选区切换。
    func showCardMenu(_ menu: CardMenu?) {
        guard target == .card else { return }
        let menu = menu == .selection && cardSelection == nil ? nil : menu
        if cardMenu != menu { cardMenu = menu }
        if menu == nil, cardMenuAnchor != nil { cardMenuAnchor = nil }
    }

    /// 选中一段（长按选词、按住拖、拖两头的拖柄）。空的一段就只放光标。正在打拼音的先上屏。
    func selectInCard(_ range: Range<Int>) {
        guard target == .card else { return }
        finishComposition()
        let lower = min(max(range.lowerBound, 0), cardDraft.count)
        let upper = min(max(range.upperBound, lower), cardDraft.count)
        let selection = lower < upper ? lower..<upper : nil
        if selection != cardSelection { cardSelection = selection }
        if cardCaret != upper { cardCaret = upper }
    }

    /// 全选：整段选中，菜单换成「剪切 / 拷贝 / 粘贴」（ES1 ④）。
    func selectAllInCard() {
        selectInCard(0..<cardDraft.count)
        showCardMenu(.selection)
    }

    /// 「选择」：选中光标前面的那个词（光标在最前面时选后面的），进选中菜单（ES1 ③ → ①）。
    func selectWordBeforeCaret() {
        guard let word = CardTextEditing.wordRange(at: max(cardCaret - 1, 0), in: cardDraft) else { return }
        selectInCard(word)
        showCardMenu(.selection)
    }

    var cardSelectedText: String? {
        cardSelection.map { CardTextEditing.substring($0, of: cardDraft) }
    }

    /// 拷贝选中的字：写进系统剪贴板，记成自己复制的（不弹帮回键、剪贴板不亮小紫点）。菜单收起、选中留着，和系统一样。
    func copyCardSelection() {
        guard let text = cardSelectedText, !text.isEmpty else { return }
        UIPasteboard.general.string = text
        noteOwnCopy()
        keyFeedback(for: .space)
        showCardMenu(nil)
    }

    /// 剪切：拷贝后删掉选中的字，光标停在原处。
    func cutCardSelection() {
        guard let selection = cardSelection else { return }
        copyCardSelection()
        replaceInCard(selection, with: "")
    }

    /// 粘贴系统剪贴板里的字：有选中就换掉，没有就插在光标处，光标停在粘进来的字后面。剪贴板里没有字就不动。
    /// 读剪贴板被拒：和点提示行、帮回键一样提示没有粘贴权限、去哪里改（PR #153 复审小问题 2）。
    func pasteInCard() {
        showCardMenu(nil)
        guard target == .card else { return }
        let board = UIPasteboard.general
        let count = board.changeCount
        let read = ClipboardHistory.readResult(hasStrings: board.hasStrings, string: board.string)
        if read == .refused { return noteClipboardRefused(count, from: .tap) }
        guard let text = read.text else { return }
        finishComposition()
        keyFeedback(for: .space)
        insertInCard(text)
    }

    private func replaceInCard(_ range: Range<Int>, with text: String) {
        let result = CardTextEditing.replacing(range, in: cardDraft, with: text)
        cardSelection = nil
        cardDraft = result.text
        cardCaret = result.caret
    }

    func dismissGate() {
        consentRunToken = nil
        consentStamp = nil
        smartConsent = false
        directQuestionConsent = false
        let reply = handoffReply
        handoffReply = nil
        reply?.resume(returning: false)
        withdrawalBlock = nil
        afterConsent = nil
        // 看完提示卡回来，小手指引导的 10 秒重新算。
        if coach != nil { coachTouched = true }
        if gate != nil { gate = nil }
    }

    private func checkCanCallModel() -> Bool {
        errorMessage = nil
        notice = nil
        guard hasFullAccess else {
            errorMessage = L("需要在 设置 › 通用 › 键盘 › 键盘 › \(Loc.nameInSettings) 里打开「允许完全访问」才能联网。", "Turn on Allow Full Access in Settings › General › Keyboard › Keyboards › \(Loc.nameInSettings) to connect.", "通信するには、設定 › 一般 › キーボード › キーボード › \(Loc.nameInSettings) で「フルアクセスを許可」をオンにしてください。")
            return false
        }
        guard settings.isConfigured else {
            errorMessage = LLMError.notConfigured.errorDescription
            return false
        }
        return true
    }

    /// 预览区已经有一个结果（不在生成中）。
    var hasResult: Bool {
        return !isRunning && session?.current != nil
    }

    /// 替换、插入能不能用：只看有没有当前这版。
    /// 不能用 hasResult：快速模式在生成收尾、isRunning 还没清的时候就要替换（0.96_4 起收起时润色不再直接替换，0.96_8 修）。
    private var resultReady: Bool { session?.current != nil }

    /// 回答卡上现在显示的那一版。
    var shownResultText: String? { session?.current }

    /// 帮回（帮回并入润色）：回哪句话，和这次读的剪贴板（changeCount，写好后这份复制算用过；从剪贴板记录发起的没有）。
    struct ReplyRequest {
        var source: EditSession.ReplySource
        var changeCount: Int?
        /// 接着卡上这一版重写、回同一句（HR1、T6），不是回新复制的一句（0.99 复审 #277 W1）。
        var again = false
    }

    /// 「识意」的这一次：问的话、手动选的方式（nil 自动），模型没写类型时按 fallback 算回答还是改写。
    struct AskRequest {
        var question: String
        var forced: AskMode?
        var fallbackAnswer: Bool
        /// 输入框原文（联网后再问一次要用）。
        var context: String = ""
        /// 问答接口能联网时是哪一家（不是指定改写）。联不联网看三档，模型说要联网时再定。
        var search: SearchProvider?
        /// 「使用联网查询」：第一轮直接联网，结果替换正在显示的回答；搜索失败时保留原来的回答。
        var forceSearch = false
        /// 帮回卡上的识意（0.99 复审 #275 T6）：判成改写就不用识意写的这一版，停下来转帮回，照要求重写这条回复、回同一句。
        var replyFollowUp: ReplyFollowUp?
        /// 单独设的问答接口还没同意过（0.99 复审 #277 W10）：不先弹确认卡，判成问答就用润色模型答，不换问答模型、不联网。
        var answerOnPolish = false
    }

    /// 识意判成改写后转帮回要发的请求（建好在点识意那一刻，和直接帮回重写一样）。
    struct ReplyFollowUp {
        var messages: [ChatMessage]
        var reply: ReplyRequest
    }

    /// 出错的那一次是在卡上这一版的时候做的（0.99 复审 #278 X3）：同一个会话、卡上还是那一版，哪种请求都算。
    /// 识意拿卡上这一版当上下文时用（用户 12-14 定 U8：卡上的内容没用过，新写的一句都是基于它的要求）：
    /// 回新复制的一句出错后在识意框写「短一点」回车，原来不带任何上下文发出去（bug #65 的样子）。
    var failedOnCurrentVersion: Bool {
        guard errorMessage != nil, let last = lastRun, let session, session.current != nil,
              last.pending.startedAt == session.startedAt, last.pending.original == session.original,
              last.pending.currentIndex == session.currentIndex, last.pending.versions.count == session.versions.count
        else { return false }
        return true
    }

    /// 出错的那一次是接着卡上这一版做的（0.99 复审 #276 U4、#277 W1、W2）：出错卡让位后识意框写的接着对这一版、帮回卡上接着帮回。
    /// 帮回要是回同一句（接着卡上这一版重写）；回新复制的一句出错不算（W1：不然回车转帮回回的是卡上的旧消息，新复制的那句没回）。
    var failedOnCard: Bool {
        guard failedOnCurrentVersion, let last = lastRun, let session else { return false }
        guard let reply = last.reply else { return true }
        return reply.again && reply.source.message == session.currentReplySource?.message
    }

    /// polish：这是一次 ✨ 润色（不是帮我写、按要求改）。接在帮我写的会话后面时，历史里这一版标「润」，不进帮我写的多轮对话。
    func run(_ messages: [ChatMessage], pending: EditSession, ask: AskRequest? = nil, reply: ReplyRequest? = nil,
             polish: Bool = false) {
        // 首次和两个重试入口共用最后一次检查。在拿 Key、扣次前锁定同一份设置，
        // 不再在同意后另行换用 iCloud 刚同步的地址。
        #if ENCLAVE_AI_TRACE
        AITrace.entered.emit()
        #endif
        guard !isRunning, SessionStore.isValid(pending) else {
            #if ENCLAVE_AI_TRACE
            AITrace.unavailable.emit()
            #endif
            return
        }
        refreshRequestSettings()
        let origin = runOrigin ?? .polish
        let previousRun = runToken
        let resume = { [weak self] in
            guard let self, self.runToken == previousRun, !self.isRunning else { return }
            self.start(from: origin) {
                self.run(messages, pending: pending, ask: ask, reply: reply, polish: polish)
            }
        }
        // 手动改写和指定在润色接口作答的帮回不转交问答。自动识意可能用到两路。
        let canAnswer = ask != nil && ask?.forced != .rewrite && ask?.answerOnPolish != true
        // 单独设置的问答被删除后，forAnswers 会回落主接口。此时不能把旧问答改投润色。
        if canAnswer && settings.separateAnswer && !settings.usesAnswerEndpoint {
            gate = .noKey
            return
        }
        let keys: KeyUse = canAnswer ? (ask?.forced == .answer ? .answer : .either) : .polish
        guard passGate(keys: keys, then: resume),
              keys != .answer || passAnswerConsent(then: resume) else { return }
        guard !Self.needsMainAPI(settings, uses: keys) || ConsentStore.endpoint(of: settings.baseURL) != nil,
              !canAnswer || ConsentStore.endpoint(of: settings.forAnswers.baseURL) != nil else {
            gate = .noKey
            return
        }
        // 这一次从头到尾用这一份地址和 Key（04 复审 A 可选 4）：后面联网再问时不再重新读，免得 App 在后台换了接口和配对，
        // 拿新 Key 请求这一份的旧地址。
        #if ENCLAVE_AI_TRACE
        AITrace.authorized.emit()
        #endif
        let runSettings = settings
        let hosts = dependencyHosts(keys)
        guard var permission = AIWithdrawal.capture(hosts),
              permission.stamp == consentStamp else {
            rejectOldAction(hosts)
            return
        }
        lastPermission = permission
        let polishKey = SettingsStore.apiKey
        let answerKey = SettingsStore.answerKey(for: runSettings)
        // 手动选了问答就直接找问答模型；自动时先用润色的快模型判断，判断是问答再换问答模型重问（answerClient）。
        let answerClient = canAnswer && runSettings.usesAnswerEndpoint
            ? LLMClient(settings: runSettings.forAnswers, apiKey: answerKey) : nil
        var client = ask?.forced == .answer ? (answerClient ?? LLMClient(settings: runSettings, apiKey: polishKey))
            : LLMClient(settings: runSettings, apiKey: polishKey)
        var mayHandOff = canAnswer && answerClient != nil && ask?.forced != .answer
        // 内测版用自带的 Key：润色每天 100 次、问答 50 次，到了就不调。
        let firstKind: BuiltinAPI.Kind = ask?.forced == .answer ? .answer : .polish
        let firstKey = firstKind == .answer ? answerKey : polishKey
        let handOffKey = answerKey
        isRunning = true
        clearFailure()
        // 上一次的出错卡让位（出错卡排在生成中前面）：帮回不经过 checkCanAsk / checkCanCallModel，出错后再帮回（点帮回键、
        // 写了要求点润色或回车），出错卡一直盖着，生成完也不消失（0.99 复审 #276 U4 一起查出）。
        if errorMessage != nil { errorMessage = nil }
        lastRun = (messages, pending, ask, reply, runOrigin ?? .polish, polish)
        streamingText = ""
        stoppedAnswer = nil
        askRunning = ask != nil
        if replyRunning != (reply != nil) { replyRunning = reply != nil }
        if askKind != nil { askKind = nil }
        let started = Date()
        // 帮回时对方是哪个输入框：取这一次系统真给的编号（AC2：原来取结果出来时「粘着的」编号，帮回那个框不给编号、
        // 之前去过给编号的框时，记号带上的是那个框的，回来以后打的字都不认）。结果在键盘收起后才回来时也还是这个框（AA7）。
        let requestDocument = hostDocumentLive
        var requestContext = SessionStore.requestContext(permit: permission)
        let requestAuthorization = requestContext?.authorizationID
        #if ENCLAVE_AI_TRACE
        (requestContext == nil ? AITrace.noContext : .context).emit()
        #endif
        let styleID = (runStyleOverride ?? settings.selectedStyle)?.id
        let styleName = (runStyleOverride ?? settings.selectedStyle)?.displayName
        let answerStyle = runAnswerStyleOverride ?? settings.selectedAnswerStyle
        let tendency = settings.tendency
        // 仪表盘的统计：耗时按毫秒记。
        // 最后是问答接口回答的（单独设了问答接口）：不进接口页的小曲线，那里只看主接口。
        let separateAnswer = settings.usesAnswerEndpoint
        var answeredByAnswerAPI = ask?.forced == .answer && separateAnswer
        // 帮回卡上的识意判成改写、转了帮回（T6）：历史和「最近 20 次」按帮回记风格。
        var handedToReply = false
        // 「最近 20 次」页每一行：提示词（问答写问答风格）、模型、失败原因、联网搜索用时。
        var webSearchMs: Int?
        func record(ok: Bool, error: String? = nil) {
            UsageStats.recordPolish(ms: Int(Date().timeIntervalSince(started) * 1000), ok: ok, styleID: styleID,
                                    mainAPI: !answeredByAnswerAPI,
                                    styleName: ask == nil || handedToReply ? styleName : (answeredByAnswerAPI ? answerStyle?.displayName : nil),
                                    model: client.settings.model, error: error, webSearchMs: webSearchMs)
        }
        runToken &+= 1
        let token = runToken
        task = Task { [weak self] in
            var raw = ""
            #if ENCLAVE_AI_TRACE
            AITrace.task.emit()
            #endif
            var shownAt = Date.distantPast
            var messages = messages
            // 帮回卡上的识意判成改写（T6）：这一次接着当帮回跑，ask 换成 nil、reply 换成转过去的那条。
            var ask = ask
            var reply = reply
            // 模型第一行写「联网」时停下这一轮，按三档决定联不联网，再问一次（只联网一次）。
            var maySearch = ask?.search != nil
            var builtinApproval: SearchApproval?
            var acceptsResult: (@MainActor @Sendable () -> Bool)?
            // 点了「使用联网查询」：第一轮不问模型，直接去搜。
            var forceNow = ask?.forceSearch == true && ask?.search != nil
            var initialChargePending = true
            var searchedBy: String?
            // 历史时间线：联网搜索开始的时间、是不是自动联网（没在键盘上问）。
            var searchAt: Date?
            var searchAuto: Bool?
            // 换问答模型重问、联网、不联网改问：这几轮一定是问答。模型（尤其服务商自带联网）常常不写第一行「问答」，
            // 这时不能按原来的 fallback（输入框有字就当改写）判成改写，标签和风格键都会错（#20）。
            var answerLocked = ask?.forced == .answer
            func decide(_ split: (answer: Bool, body: String)) -> AskMode { answerLocked || split.answer ? .answer : .rewrite }
            do {
                while true {
                    try Task.checkCancellation()
                    // 同一循环也负责改用问答、转帮回、联网后再问和拒绝联网后的直接回答。
                    let requiredKeys: KeyUse = initialChargePending ? (keys == .either ? .polish : keys) : (answerLocked ? .answer : .polish)
                    guard self?.runToken == token,
                          self?.mayContinueRequest(runSettings, pending: pending, authorization: requestAuthorization,
                                                   keys: requiredKeys, search: builtinApproval) == true else {
                        #if ENCLAVE_AI_TRACE
                        AITrace.recheckDenied.emit()
                        #endif
                        throw CancellationError()
                    }
                    if initialChargePending && !forceNow {
                        try self?.takeInitialQuota(firstKind, key: firstKey)
                        initialChargePending = false
                    }
                    raw = ""
                    var wantsSearch = false
                    var handOff = false
                    var toReply = false
                    // 每一轮请求都重新等：8 秒还没出字就标「响应较慢」。
                    let slowWatch = Task {
                        try await Task.sleep(nanoseconds: 8_000_000_000)
                        self?.responseSlow = true
                    }
                    defer { slowWatch.cancel() }
                    if forceNow {
                        forceNow = false
                        wantsSearch = true
                        slowWatch.cancel()
                    } else {
                    #if ENCLAVE_AI_TRACE
                    AITrace.stream.emit()
                    #endif
                    // 转交或联网会改变本轮使用的接口。固定这一轮的授权条件，退避后和收结果时各核一次。
                    let authorized: @MainActor @Sendable () -> Bool = { [weak self, builtinApproval] in
                        self?.runToken == token &&
                            self?.mayContinueRequest(runSettings, pending: pending, authorization: requestAuthorization,
                                                     keys: requiredKeys, search: builtinApproval) == true
                    }
                    acceptsResult = authorized
                    // 依赖原请求授权代次和本条会话。无关条目的单删只改变存储版本。
                    client.permit = permission
                    client.permit?.sessionCurrent = { [requestContext] in requestContext?.permitsStartLocked(pending) == true }
                    for try await piece in client.stream(messages, allowRetry: authorized) {
                        guard authorized() else { throw CancellationError() }
                        raw += piece
                        slowWatch.cancel()
                        guard let self else { continue }
                        if self.responseSlow { self.responseSlow = false }
                        if self.askSearching, !ModelOutput.clean(raw).isEmpty { self.askSearching = false }
                        if maySearch {
                            let probe = Prompts.searchProbe(ModelOutput.clean(raw), final: false)
                            if probe == .pending { continue }
                            if probe == .search { wantsSearch = true; break }
                        }
                        // 每设一次 streamingText 整个键盘就重画一遍，模型一秒能吐几十段：
                        // 面板收着（快速模式，看不到正文）就不设，展开时最多每 50 毫秒设一次。识意还没判断出方式时照常往下看。
                        let now = Date()
                        let show = self.aiExpanded && now.timeIntervalSince(shownAt) >= 0.05
                        guard show || (ask != nil && self.askKind == nil) else { continue }
                        let text = ModelOutput.clean(raw)
                        if let ask {
                            // 等第一行写出「改写 / 问答」再显示正文。
                            guard let split = Prompts.splitAsk(text, final: false, fallback: ask.fallbackAnswer || answerLocked) else { continue }
                            let kind = decide(split)
                            // 帮回卡上的识意判成改写（T6）：识意写的这一版不要，停下转帮回。
                            if kind == .rewrite, ask.replyFollowUp != nil { toReply = true; break }
                            self.askDecided(kind)
                            // 快模型判断是问答：停下，交给问答模型重新回答。内置 Key 的问答次数用完了就不换，
                            // 让润色模型接着答完（0.99 复审 #277 W7：原来先停下再看次数，用完了留下截断的一两个字）。
                            if mayHandOff && kind == .answer {
                                permission = try await self.authorizeHandoff(permission, settings: runSettings, token: token)
                                requestContext?.permit = permission
                            }
                            if kind == .answer && mayHandOff {
                                if self.runToken == token,
                                   self.mayContinueRequest(runSettings, pending: pending, authorization: requestAuthorization, keys: .answer),
                                   BuiltinAPI.take(.answer, key: handOffKey) {
                                    handOff = true
                                    break
                                }
                                mayHandOff = false
                            }
                            guard show || self.aiExpanded else { continue }
                            shownAt = now
                            self.streamingText = split.body
                        } else {
                            shownAt = now
                            // 帮回：去掉模型偶尔加的编号、引号。
                            self.streamingText = reply == nil ? text : HelpReply.single(text)
                        }
                    }
                    }
                    // 中途点了停止：不再补判、转帮回、换模型、联网，免得再发一次马上被取消的请求（0.99 复审 #277 W8）。
                    try Task.checkCancellation()
                    if maySearch, !wantsSearch, Prompts.searchProbe(ModelOutput.clean(raw), final: true) == .search {
                        wantsSearch = true
                    }
                    // 一下子写完了、流里没判断出来：按写完的再判断一次。
                    if !toReply, !wantsSearch, !handOff, let ask, ask.replyFollowUp != nil, !ModelOutput.clean(raw).isEmpty,
                       let split = Prompts.splitAsk(ModelOutput.clean(raw), final: true, fallback: ask.fallbackAnswer || answerLocked),
                       decide(split) == .rewrite {
                        toReply = true
                    }
                    // 转帮回（T6）：同一个润色接口接着发帮回的请求，不另算一次；不联网、不换问答模型。
                    if toReply, let followUp = ask?.replyFollowUp {
                        guard self?.mayContinueRequest(runSettings, pending: pending, authorization: requestAuthorization,
                                                       keys: .polish) == true else {
                            throw CancellationError()
                        }
                        ask = nil
                        reply = followUp.reply
                        messages = followUp.messages
                        maySearch = false
                        mayHandOff = false
                        handedToReply = true
                        self?.handOverToReply(followUp, pending: pending)
                        continue
                    }
                    // 换问答模型重问也算一次问答（次数在判断出来那一刻扣过了）。
                    if handOff, let ask, let answerClient {
                        mayHandOff = false
                        answerLocked = true
                        client = answerClient
                        answeredByAnswerAPI = separateAnswer
                        messages = Prompts.ask(ask.question, context: ask.context, forceAnswer: true, search: maySearch,
                                               answerStyle: answerStyle, tendency: tendency)
                        continue
                    }
                    if wantsSearch && mayHandOff, let self {
                        permission = try await self.authorizeHandoff(permission, settings: runSettings, token: token)
                        requestContext?.permit = permission
                    }
                    guard wantsSearch, let ask, let provider = ask.search, let self else { break }
                    guard canAnswer, self.runToken == token,
                          self.mayContinueRequest(runSettings, pending: pending, authorization: requestAuthorization, keys: .answer) else {
                        throw CancellationError()
                    }
                    maySearch = false
                    answerLocked = true
                    // 联网之后的回答也交给问答模型。
                    if let answerClient { client = answerClient; mayHandOff = false; answeredByAnswerAPI = separateAnswer }
                    // 联网的一定是问答：展开抽屉。三档：开且这一家同意过就直接联网，否则回答框里先问（禁止时提示去开启）。
                    self.askDecided(.answer)
                    guard let approval = await self.searchAllowed(provider, forced: ask.forceSearch) else {
                        try Task.checkCancellation()
                        // 点按钮联网又没同意：原来的回答不动。
                        if ask.forceSearch { throw CancellationError() }
                        messages = Prompts.ask(ask.question, context: ask.context, forceAnswer: true, offline: true,
                                               answerStyle: answerStyle)
                        continue
                    }
                    // 允许走外部搜索和服务商自带搜索。拒绝走上面 continue，下一轮发出前同样复核。
                    guard self.runToken == token,
                          self.mayContinueRequest(runSettings, pending: pending, authorization: requestAuthorization,
                                                  keys: .answer, search: approval) else {
                        throw CancellationError()
                    }
                    try Task.checkCancellation()
                    // 同意卡只回复这一次。等地址、授权、会话和模式都重新核对后，才可记住服务商。
                    if approval.remember, approval.forced || SettingsStore.load().webSearchMode == .on {
                        WebSearch.grantConsent(provider)
                    }
                    if initialChargePending && !provider.builtin {
                        try self.takeInitialQuota(firstKind, key: firstKey)
                        initialChargePending = false
                    }
                    searchedBy = provider.name
                    searchAt = Date()
                    searchAuto = approval.automatic
                    try Task.checkCancellation()
                    if provider.builtin {
                        // 服务商自带搜索在下一轮 stream 才真正发出，届时复核并扣首次额度。
                        builtinApproval = approval
                        // 千问、智谱：打开服务商自带的联网，只带问题原文再问一次。搜索在服务商那边，出字前流光小字写「正在用 … 联网搜索…」。
                        self.askSearching = true
                        client = LLMClient(settings: runSettings.forAnswers, apiKey: answerKey, webSearch: true)
                        messages = Prompts.ask(ask.question, context: "", forceAnswer: true, builtinSearch: true,
                                               answerStyle: answerStyle)
                        continue
                    }
                    // Kimi：流光小字写「正在联网搜索…」，键盘拿问题原文去搜。
                    self.askSearching = true
                    var search = WebSearch(settings: runSettings.forAnswers, apiKey: answerKey)
                    search.permit = permission
                    search.permit?.sessionCurrent = { [requestContext] in requestContext?.permitsStartLocked(pending) == true }
                    let results: String
                    let searchStarted = Date()
                    do {
                        results = WebSearch.digest(try await search.search(WebSearch.query(for: ask.question)))
                    } catch {
                        if Task.isCancelled { throw error }
                        results = ""
                    }
                    guard permission.valid else { throw CancellationError() }
                    webSearchMs = Int(Date().timeIntervalSince(searchStarted) * 1000)
                    self.askSearching = false
                    if results.isEmpty && ask.forceSearch { throw ForcedSearchFailed() }
                    if results.isEmpty { searchedBy = nil }
                    messages = Prompts.ask(ask.question, context: ask.context, forceAnswer: true,
                                           results: results.isEmpty ? L("（联网搜索失败或没有搜到，按已有知识回答，并说明可能不是最新信息。）", "(The web search failed or found nothing. Answer from what you know and say it may be out of date.)", "（検索に失敗したか結果がありません。手持ちの知識で答え、最新でない可能性を伝えてください。）") : results,
                                           answerStyle: answerStyle)
                }
                // 中途点了停止：流在取消时可能正常结束、不抛错，已出的半截不能当结果存进历史或替换输入框。
                try Task.checkCancellation()
                guard let self else { return }
                #if ENCLAVE_AI_TRACE
                AITrace.result.emit()
                #endif
                let cleaned = ModelOutput.clean(raw)
                let split = ask.map { Prompts.splitAsk(cleaned, final: true, fallback: $0.fallbackAnswer || answerLocked) } ?? nil
                let result = reply == nil ? split?.body ?? cleaned : HelpReply.single(cleaned)
                if let split { self.askDecided(decide(split)) }
                if result.isEmpty {
                    self.errorMessage = L("模型没有返回内容。", "The model returned nothing.", "モデルから応答がありませんでした。")
                    self.endQuickMode(.failed)
                    record(ok: false, error: UsageStats.Request.Failure.empty)
                    #if ENCLAVE_AI_TRACE
                    AITrace.empty.emit()
                    #endif
                } else {
                    var updated = pending
                    // 历史时间线：这一版怎么来的。同一句识意已经出过一版、这次又问：结果卡「⇄ 切换」重做。
                    let redo = ask.map { ask in !ask.forceSearch && (pending.askSources?.values.contains { $0.question == ask.question } ?? false) } ?? false
                    let source = reply != nil ? EditSession.VersionSource.reply
                        : ask == nil ? (pending.mode == .write && !polish ? EditSession.VersionSource.write : EditSession.VersionSource.polish)
                        : (redo ? EditSession.VersionSource.redo : EditSession.VersionSource.ask)
                    if let ask, ask.forceSearch, let searchedBy {
                        updated.replaceCurrentAnswer(result, searchedBy: searchedBy)
                    } else if let ask, let kind = self.askKind {
                        self.appendAsk(result, kind: kind, question: ask.question, context: ask.context, to: &updated)
                        if let searchedBy, kind == .answer { updated.markSearched(by: searchedBy) }
                    } else {
                        updated.append(result)
                        // 帮回写的一版：接在同一条时间线后面，卡头带「回」和对方的话。
                        if let reply { updated.markReply(reply.source) }
                    }
                    // 历史页每一版写风格和服务商：问答写问答风格，识意改写不写风格。
                    let versionStyle = ask == nil ? styleName : (updated.currentIsAnswer ? answerStyle?.displayName : nil)
                    updated.noteCurrent(style: versionStyle, provider: client.settings.providerName, source: source,
                                        ms: Int(Date().timeIntervalSince(started) * 1000),
                                        searchAt: searchedBy == nil ? nil : searchAt, searchAuto: searchedBy == nil ? nil : searchAuto)
                    if updated.mode == .write, ask == nil, reply == nil, !polish {
                        updated.conversation.append(.assistant(result))
                    }
                    // 清空或单删可能发生在生成期间。在写入被接受前不展示结果，也不自动替换宿主文字。
                    #if ENCLAVE_AI_TRACE
                    AITrace.saving.emit()
                    #endif
                    guard acceptsResult?() == true else {
                        #if ENCLAVE_AI_TRACE
                        AITrace.rejected.emit()
                        #endif
                        throw CancellationError()
                    }
                    // 先核验本轮许可。直到最终交付才替换可重载会话，拒绝时保留上一次成功结果。
                    guard permission.valid else { throw CancellationError() }
                    guard SessionStore.save(updated, request: requestContext, publish: {
                        #if ENCLAVE_AI_TRACE
                        AITrace.saved.emit()
                        #endif
                        record(ok: true)
                        if self.askKind == .answer, let id = answerStyle?.id {
                            DailyStats.add("answer.style.\(id.uuidString)")
                            DailyStats.flush()
                        }
                        AIAccess.recordUse()
                        self.refreshAIAccess()
                        self.session = updated
                    }) else {
                        #if ENCLAVE_AI_TRACE
                        AITrace.rejected.emit()
                        #endif
                        throw CancellationError()
                    }
                    #if ENCLAVE_AI_TRACE
                    AITrace.assigned.emit()
                    #endif
                    self.resultUse = nil
                    self.resultUses = []
                    self.resultStale = false
                    // 帮回这一版出来了：从这一刻起在这个键盘上打的字算「我想说的意思」（U3）。
                    self.markReplyTyping(updated, reply: reply != nil, copyCount: reply?.changeCount, document: requestDocument,
                                         authorizationID: requestAuthorization)
                    // 帮回过一次，这份复制就算用过：识意框的按钮收起，润色键变回紫色、logo 变回 ✨。
                    if let count = reply?.changeCount { self.markHelpCopyUsed(count: count) }
                    var replaced = false
                    var mismatched = false
                    if let source = self.quickSource {
                        guard permission.valid else { throw CancellationError() }
                        // 读到的没变也可能替换不了（光标前后和发出去时对不上）：按没替换算，展开面板给人看「对不上」，
                        // 不再同时放「已替换」的动效（0.99 复审 N14）。
                        let unchanged = self.readField().text == source
                        replaced = unchanged && self.replace()
                        mismatched = unchanged && !replaced
                        if replaced {
                            // 写进去没有要等一小会儿才知道（见 WriteCheck）：没写进去就展开面板给人看结果，不放成功动效。
                            self.whenWriteSettles { [weak self] written in
                                self?.endQuickMode(written ? .replaced : .changed)
                                if written { self?.celebrate(replaced: true) }
                            }
                        } else {
                            self.endQuickMode(.changed)
                        }
                    }
                    // 替换不了时 ✨ 键上也不放成功动效，只留面板上的「对不上」（0.99 复审 Q10）。
                    if !replaced, !mismatched { self.celebrate(replaced: false) }
                }
            } catch is CancellationError {
                #if ENCLAVE_AI_TRACE
                AITrace.cancelled.emit()
                #endif
                // 不清掉随后开始的新请求。授权失效时不保留中间文字或等待中的快速替换。
                if let self, self.runToken == token, !Task.isCancelled {
                    self.quickSource = nil
                    if self.quickStatus == .running { self.clearQuickStatus() }
                    self.streamingText = ""
                    if !permission.valid {
                        self.lastRun = nil
                        self.clearFailure()
                        self.rejectOldAction(permission.endpoints)
                    }
                    if !SessionStore.isValid(pending) {
                        self.lastRun = nil
                        self.session = SessionStore.load()
                    }
                }
            } catch is ForcedSearchFailed {
                if !Task.isCancelled, let self, self.runToken == token, permission.valid {
                    #if ENCLAVE_AI_TRACE
                    AITrace.failed.emit()
                    #endif
                    record(ok: false, error: UsageStats.Request.Failure.search)
                    self.errorMessage = L("联网搜索失败", "Web search failed", "ウェブ検索に失敗しました")
                }
            } catch {
                if !Task.isCancelled, let self, self.runToken == token, permission.valid {
                    #if ENCLAVE_AI_TRACE
                    AITrace.failed.emit()
                    #endif
                    record(ok: false, error: UsageStats.Request.Failure.of(error))
                    let kind = LLMFailure.of(error)
                    let provider = client.settings.providerName
                    self.failure = kind
                    self.failureProvider = provider
                    self.failureOnAnswerAPI = answeredByAnswerAPI
                    self.failureDetail = LLMFailure.detail(error, provider: provider)
                    // 已经出了字：保留已出的部分，不当整张出错卡（ER3）。
                    let shown = ModelOutput.clean(raw)
                    let split = ask.flatMap { Prompts.splitAsk(shown, final: true, fallback: $0.fallbackAnswer || answerLocked) }
                    let partial = split?.body ?? shown
                    if !partial.isEmpty, !partial.hasPrefix("联网") {
                        self.partialResult = (partial, split.map { decide($0) == .answer })
                    }
                    self.errorMessage = kind.title(provider: provider)
                    self.endQuickMode(.failed)
                }
            }
            // 点了停止又马上开始了新的一次：这里是上一次的收尾，不能把新一次的「生成中」清掉
            //（清掉的话再点键不是停止而是又生成一次，出两份结果）。
            guard let self, self.runToken == token else { return }
            self.isRunning = false
            self.responseSlow = false
            self.runOrigin = nil
            self.askRunning = false
            if self.replyRunning { self.replyRunning = false }
            if self.askSearching { self.askSearching = false }
            if self.askKind != nil { self.askKind = nil }
        }
    }

    /// 「使用联网查询」搜不到东西：原来的回答保留，卡片提示「联网搜索失败」。
    struct ForcedSearchFailed: Error {}

    /// 帮回卡上的识意判成改写、转帮回（T6）：生成中的小字从「识意 · 判断中」换成「AI 正在帮回…」，卡变绿。
    /// 出错后的「重试」重发帮回这一次，不再重新判断（0.99 复审 #277 W9）。
    private func handOverToReply(_ followUp: ReplyFollowUp, pending: EditSession) {
        lastRun = (followUp.messages, pending, nil, followUp.reply, runOrigin ?? .polish, false)
        askRunning = false
        if !replyRunning { replyRunning = true }
        if askKind != nil { askKind = nil }
        streamingText = ""
    }

    func clearFailure() {
        failure = nil
        failureDetail = nil
        failureDetailShown = false
        partialResult = nil
    }

    /// 出错卡、没写完那一行的「重试」：把上一次的请求原样再发一次，结果作为新的一版进翻页。
    func retryLastRun() {
        // 只有 run 真正通过检查、开始请求后才收起原失败卡。
        guard let last = lastRun, !isRunning else { return }
        if let permit = lastPermission, !permit.valid {
            lastRun = nil
            clearFailure()
            errorMessage = nil
            rejectOldAction(permit.endpoints)
            return
        }
        start(from: last.origin) { run(last.messages, pending: last.pending, ask: last.ask, reply: last.reply, polish: last.polish) }
    }

    /// 出错卡的「去设置」：提示去 App 的接口页。
    func openAPISettings() {
        showAppHint(.api)
    }

    /// 点了「润色」或「再润」：记下是哪个按钮，没开始生成（提示、出错）就清掉。
    func start(from origin: RunOrigin, _ action: () -> Void) {
        settleWrite()
        endCelebration()
        // 帮回还在等，又点了别的（问答、润色）：不等了，照新点的做。
        cancelHelpWait()
        runOrigin = origin
        action()
        if !isRunning { runOrigin = nil }
    }

    func stop() {
        if isRunning {
            // 问答键发起的：已经出来的字留在回答卡上（PS6）。
            let shown = ModelOutput.clean(streamingText)
            // 帮回卡上的识意从润色键那边算（T9、T6）：判成问答了也留；转了帮回的不留。
            if !replyRunning, askKind == .answer || (runOrigin == .ask && askKind != .rewrite), !shown.isEmpty {
                stoppedAnswer = shown
            }
            UIAccessibility.post(notification: .announcement, argument: L("已停止", "Stopped", "停止しました"))
        }
        task?.cancel()
        task = nil
        resolveSearchPrompt(allow: false)
        if handoffReply != nil { dismissGate() }
        isRunning = false
        runOrigin = nil
        askRunning = false
        if replyRunning { replyRunning = false }
        if askKind != nil { askKind = nil }
        quickSource = nil
        quickStatus = nil
    }

    /// 输入框里光标前后去掉空白、换行都没字，也没选中文字（NC1 的「没检测到内容」）。
    var fieldIsBlank: Bool {
        guard let proxy else { return true }
        if let selected = proxy.selectedText, !selected.isEmpty { return false }
        let before = proxy.documentContextBeforeInput ?? "", after = proxy.documentContextAfterInput ?? ""
        return (before + after).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// 没字时点 ✨（NC2）：轻触感 + 被点的键晃一下，读屏读「未检测到内容」。右边不再出字（对齐清单第 61 条）。
    func emptyTapped() {
        if hasFullAccess { haptic.impactOccurred() }
        shake(tappedKey)
        UIAccessibility.post(notification: .announcement, argument: L("未检测到内容", "No text detected", "テキストがありません"))
    }

    func shake(_ key: AIKey) {
        keyShakes[key, default: 0] += 1
    }

    /// 成功（替换完成 / 回答写完）：被点的那颗键上放成功动效，读屏读一次「已替换」/「已回答」。
    func celebrate(replaced: Bool) {
        let at = Date()
        keySuccess = KeySuccess(key: tappedKey, at: at)
        if tappedKey == .pin(Self.helpPinID) {
            // 弹出的帮回键：等绿勾画完、文字回来（约 2.3 秒）再收。
            helpKeyCelebrating = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 2.3) { [weak self] in
                if self?.keySuccess?.at == at || self?.keySuccess == nil { self?.helpKeyCelebrating = false }
            }
        }
        let text = session?.currentIsAnswer == true ? L("已回答", "Answered", "回答しました")
            : replaced ? L("已替换", "Replaced", "置き換えました") : L("已改写", "Rewritten", "書き換えました")
        UIAccessibility.post(notification: .announcement, argument: text)
        let reduced = UIAccessibility.isReduceMotionEnabled || !settings.polishAnimation
        let duration = reduced ? KeySuccessFrame.reducedDuration : KeySuccessFrame.duration
        DispatchQueue.main.asyncAfter(deadline: .now() + duration + 0.05) { [weak self] in
            if self?.keySuccess?.at == at { self?.keySuccess = nil }
        }
    }

    /// 成功动效期间再点键：立即结束，恢复文字，照常执行。
    func endCelebration() {
        if keySuccess != nil { keySuccess = nil }
    }

    /// 快速模式开始：AI 栏进入「润色中」。
    func beginQuickMode(source: String) {
        // 上一次的结果还在核对：先了结，别拿它的结论收这一次的尾。
        settleWrite()
        quickSource = source
        quickStatus = .running
        unseenResult = false
    }

    /// 快速模式结束：替换成功后键上放成功动效（celebrate，对齐清单第 61 条，「AI 改写 · 已替换」胶囊不要了）；
    /// 出错时被点的键晃一下、变红底「↻ 重试」，点它重试；输入框中途被改过就不替换，展开面板给人看结果。
    func endQuickMode(_ outcome: QuickOutcome) {
        guard quickSource != nil else { return }
        quickSource = nil
        switch outcome {
        case .replaced:
            // 快速模式的小手：替换成功或失败后淡出。
            endCoach()
            quickStatus = .done
            if !aiExpanded { unseenResult = true }
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: 3_000_000_000)
                guard let self, self.quickStatus == .done else { return }
                withAnimation(.easeOut(duration: 0.25)) { self.quickStatus = nil }
            }
        case .failed:
            endCoach()
            quickStatus = .failed
            shake(tappedKey)
        case .changed:
            endCoach()
            quickStatus = nil
            aiExpanded = true
        }
    }

    /// 展开面板或开始新的生成时，AI 栏上的快速模式提示就不用留着了。
    func clearQuickStatus() {
        if quickStatus != nil { quickStatus = nil }
    }

    // MARK: - 版本

    #if DEBUG
    /// 模拟器截图用：放三个假版本，看翻页卡片。
    func loadDebugVersions() {
        var debug = EditSession(mode: .polish, original: "那个明天的会我可能去不了")
        debug.append("不好意思，明天的会我可能参加不了，家里临时有点事。麻烦你帮我跟老板说一声，谢谢！")
        debug.append("明天的会议我恐怕无法出席，家中临时有事，烦请代我向领导说明，非常抱歉。")
        debug.append("明天开会我去不了啦，家里有点事～帮我跟老板说下哈，不好意思！")
        debug.currentIndex = 1
        session = debug
    }

    /// 截图用：小手指引导时点 ✨ /「执行」不真的请求，2 秒后出三个假版本；收起时当作快速模式替换成功。
    func fakeCoachRun() {
        session = nil
        isRunning = true
        let quick = !aiExpanded
        if quick { beginQuickMode(source: "") }
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            guard let self else { return }
            self.loadDebugVersions()
            // 和真的一样走完：小手淡出，键上放成功动效。
            if quick { self.endQuickMode(.replaced) }
            self.celebrate(replaced: quick)
            self.isRunning = false
        }
    }

    func debugCoach(_ steps: [LabCoachMark.Step], expanded: Bool, menuOpen: Bool) {
        debugUnblocked = true
        debugFakeRun = true
        startCoach(LabCoachMark(scene: 0, steps: steps, expanded: expanded, menuOpen: menuOpen))
    }

    /// 模拟器截图用：停在生成中，看流光动画。
    func loadDebugRunning() {
        isRunning = true
        streamingText = "不好意思，明天的会我可能参加不了，家里临时有点事"
    }

    /// 截图用：收起状态下 AI 栏上的快速模式（-keyboardDebug quick:running|done|failed）。
    func loadDebugQuick(_ status: QuickStatus) {
        quickStatus = status
        // 完成时带一份结果，看展开键的「有新结果」紫点和润色键上的成功动效。
        if status == .done {
            if session == nil { loadDebugVersions() }
            unseenResult = true
            lastRunPin = nil
            celebrate(replaced: true)
        }
        if status == .failed { shake(.polish) }
        if status == .running {
            isRunning = true
            runOrigin = .polish
        }
    }

    func loadDebugSession(_ debug: EditSession) {
        session = debug
    }

    /// 截图用：识意生成中，已经判断出类型，还没出字（QA10）。
    func loadDebugAskRunning(_ kind: AskMode?, auto: Bool = false) {
        isRunning = true
        runOrigin = .ask
        askRunning = true
        askAuto = auto
        askKind = kind
        streamingText = ""
    }

    /// 截图用：润色中 3 秒后成功，看完整的成功动效（-keyboardDebug quick:cycle），23 秒重来一次。
    /// ask:cycle 同样走问答键（收着，不真的展开回答卡）。
    func loadDebugQuickCycle(answer: Bool = false) {
        Task { [weak self] in
            while let self {
                self.lastRunPin = nil
                self.isRunning = true
                self.runOrigin = answer ? .ask : .polish
                try? await Task.sleep(nanoseconds: 3_000_000_000)
                self.celebrate(replaced: !answer)
                self.isRunning = false
                self.runOrigin = nil
                try? await Task.sleep(nanoseconds: 20_000_000_000)
            }
        }
    }
    #endif

    func showVersion(offset: Int) {
        settleWrite()
        coachTapped(.versions)
        if target == .card { finishCardEdit() }
        guard var session else { return }
        let index = session.currentIndex + offset
        guard session.versions.indices.contains(index) else { return }
        session.currentIndex = index
        guard SessionStore.save(session) else { self.session = SessionStore.load(); return }
        self.session = session
        resultUse = nil
        resultUses = []
    }

    /// 输入框的文字变了（系统通知）：和当前结果对不上就把卡片变灰。
    func fieldDidChange() {
        refreshHostState()
        // 对方 App 清空或改了输入框（比如发送后）：重新判断句首大写。
        if !isComposing { updateAutoShift() }
        refreshCardLook()
    }

    /// 卡变不变灰按现在的输入框重算。系统发文字变动时、经键盘打字删字以后（X11）都算一次。
    func refreshCardLook() {
        guard let session, session.current != nil, !isRunning else { return }
        // 帮回后正在输入框里打拼音：拼音还在标记区，等上屏了再看，卡不跟着一灰一亮（U3）。
        if hasMarkedText, replyTypingActive { return }
        _ = cardMatchesField(session)
    }

    /// 输入框和卡上这一版对得上（卡不变灰）：输入框里是这次会话的字，或者是帮回这一版出来以后在这个键盘上打的（U3）。
    /// 现读输入框；卡的灰亮跟着这一次的结果走，和回车、润色实际走的路一致（0.99 复审 #278 X11）。
    @discardableResult
    func cardMatchesField(_ session: EditSession) -> Bool {
        let match = fieldContinuesReply || session.belongs(to: CommandParser.parse(readField().text).content)
        if resultStale == match { resultStale = !match }
        return match
    }

    // MARK: 帮回后在输入框里打的字（0.99 复审 #276 U3，用户 12-14 定）

    /// 帮回这一版出来以后在这个键盘上打进输入框的字，算「我想说的意思」：卡不变灰，识意框写的要求接着对这条回复
    /// （用户：只要还是基于帮回的这句话，就还维持在帮回这里，除非有新的复制，或者识别到别的内容）。
    /// 粘贴进来的、换了聊天、AI 替换插入进去的都不算（「别的内容」）。原来（T2）一律当别的话，卡变灰，要求改的是这几个字。
    /// 怎么认见 ReplyTyping（比内容，不数按键）。session：刚出的这一版所在的会话；reply：这一版是不是帮回写的。
    /// copyCount：回新复制的一句时那份复制的编号。剪贴板的起点按请求发出时算（0.99 复审 #279 Y7）：回新复制的一句是那份复制；
    /// 回同一句（中间没有新复制才会回同一句）接着上一版帮回的起点。原来按结果出来那一刻记，等待、生成期间复制的话被当成旧的，
    /// 之后回车、润色还改回旧消息的那条（回错人）。
    /// document：请求发出时对方输入框的编号（这一次系统真给的，AC2）。
    func markReplyTyping(_ session: EditSession, reply: Bool, copyCount: Int? = nil, document: UUID? = nil,
                         authorizationID: String?) {
        guard reply else {
            // 出的不是帮回（识意改写、问答）：不再记字，记号留着、记成离开（0.99 复审 #280 Z9：原来整条删掉，
            // ▲ 翻回帮回那一版时剪贴板的起点没了，又复制了别的话也认不出，⌄「帮回」仍回旧消息）。
            guard var typing = Self.replyTyping, typing.belongs(to: session), !typing.left else { return }
            typing.leave()
            if ReplyTyping.update(typing, after: session, authorizationID: authorizationID) {
                Self.replyTyping = typing
            } else {
                reloadReplyTypingIfCleared()
            }
            return
        }
        let previous = Self.replyTyping.flatMap { $0.belongs(to: session) ? $0.changeCount : nil }
        // 键盘已经收起了才出结果（AA7）：这时读到的是收起后的空前后文，不拿它当起点，弹出时第一次看到的算；
        // 键盘开着、却已经不在请求时那个框里的也一样。
        let elsewhere = replyTypingParked || hostDocumentLive != document
        var typing = ReplyTyping(startedAt: session.startedAt, historyID: session.historyID, index: session.currentIndex,
                                 document: document, seen: elsewhere ? nil : hostField(),
                                 changeCount: copyCount ?? previous ?? UIPasteboard.general.changeCount)
        // 请求时那个框不给编号、结果出来时键盘开着在一个给编号的框里（AD3）：认不出哪个是原来的框，不拿现在这个当起点
        // （原来第一次比较就从这里接着认、还记下它的编号，在这个框里打的字被当成回原来那条的意思）。回到原来的框也只会灰。
        if !replyTypingParked, document == nil, hostDocumentLive != nil { typing.fieldConfirmed = false }
        guard ReplyTyping.start(typing, for: session, authorizationID: authorizationID) else {
            reloadReplyTypingIfCleared()
            return
        }
        Self.replyTyping = typing
        // 不在请求时那个框里的，卡先灰着（AE2：原来先亮，第一次比较碰上正在打拼音、读不到框，就照这个亮着）。
        replyTypingVerdict = !elsewhere
        // 弹出时还在后台读密钥：那是上一条记号的事，读完回来不再接着做（AB5）。
        replyTypingAwaitingKey = false
        appearToken &+= 1
    }

    /// 键盘收起（park）、退后台时：先按现在的输入框认一次（这时和输入框还连着），存一份（只有摘要，见 ReplyTyping）。
    /// 收起时内存里的字也清掉，下次弹出从存的那份接着认（X1、Y1、Y4）。这一下没比成的记一笔（Z5）。
    /// 盘上那条已经被 App 删了（清除 AI 历史、撤回同意）就不写回去，内存里的也丢掉（Z7）。
    func storeReplyTyping(park: Bool) {
        guard var typing = Self.replyTyping else { return }
        guard typing.isCurrent else { Self.replyTyping = nil; return }
        var unchecked = false
        if !typing.left, !replyTypingParked, !replyTypingAwaitingKey, replyTypingApplies(typing), replyTypingUnused {
            if let field = hostField(), !replyTypingHidingNotice(typing, field: field) {
                replyTypingVerdict = compareReplyTyping(&typing, field: field)
            } else {
                unchecked = true
            }
        }
        if park {
            typing.park(unchecked: unchecked)
            replyTypingParked = true
        } else {
            // 退后台时也一样：可能已经发出去了，不存空串的摘要（AD1、AF1）。但只把盘上那份写成离开，内存里的不动（#289 AG1）：
            // 拉下控制中心、通知中心、来电、多任务切换也走这里，键盘还开着，回来接着打还要跟着帮回（原来内存里的也离开了）。
            // 键盘进程被回收的话，弹出时读的是盘上那份；没被回收，下次收起、退后台时照内存里的写回。
            var stored = typing
            stored.leaveIfMaybeSent()
            if stored.left, !typing.left {
                Self.replyTyping = typing
                if !ReplyTyping.update(stored) { Self.replyTyping = nil }
                return
            }
        }
        Self.replyTyping = typing
        persistReplyTyping(typing)
    }

    /// 写回存盘；盘上那条已经没了（App 里清除 AI 历史、撤回同意）就把内存里的也丢掉（Z7）。
    private func persistReplyTyping(_ typing: ReplyTyping) {
        Self.replyTyping = typing
        if !ReplyTyping.update(typing) { Self.replyTyping = nil }
    }

    /// 回前台时盘上那条没了或已换成另一条，内存里的旧副本也丢掉（Z7）。
    func reloadReplyTypingIfCleared() {
        if let typing = Self.replyTyping, !typing.isCurrent { Self.replyTyping = nil }
    }

    /// 对方输入框里光标前后两截；正在打拼音、选中了字时不算（nil：标记区、选中的字各家给法不一样）。
    private func hostField() -> ReplyTyping.Field? {
        guard let proxy, !hasMarkedText else { return nil }
        if let selected = proxy.selectedText, !selected.isEmpty { return nil }
        return ReplyTyping.Field(before: proxy.documentContextBeforeInput ?? "", after: proxy.documentContextAfterInput ?? "")
    }

    /// 系统说整个输入框都没有字（发送后被清空了），和「光标前后这一截是空的」分开（Z2）。
    private var hostCleared: Bool { proxy.map { !$0.hasText } ?? false }

    /// 系统这一次给的是不是键盘收起那一下：编号原来有、这一次是 nil，前后文是空的（Y4）。
    /// 编号是 nil、框里却有字的不是：键盘开着时换到了不给编号的框（搜索框之类），照常比（AA4：原来一律不比，
    /// 照上一次的结论一直算在帮回里）。
    private func replyTypingHidingNotice(_ typing: ReplyTyping, field: ReplyTyping.Field) -> Bool {
        typing.document != nil && hostDocumentLive == nil && field.isBlank
    }

    /// 拿现在的框比一次。系统这一次没给编号、框里有字，而帮回时那个框有编号（键盘开着时换到了不给编号的框，搜索框之类）：
    /// 只认和认过的一模一样的，这期间打的字不拿来配（AB2：原来拿帮回时那个框的起点去配，搜索框里打的字被当成意思）。
    /// 帮回那个框不给编号、这一次却给了编号（AE2）：多半是换到了给编号的框，不比（说不准），也不收这个编号，在那边打的、删的不算；
    /// 回到不给编号的框再接着比。同一个框后来才给编号的也不收，这一次弹出期间灰着（#289 AG2：按内容分不出是不是换了框，
    /// 没编号的聊天里留着「好的」、到给编号的聊天里也打「好的」，摘要就对上了；真机上也没见过后来才给编号的）。
    /// 可能已经发出去了（AD1）第一次认出来时，盘上那份马上写成离开：键盘进程被系统杀掉的话，弹出时不会拿开始那一刻的空串摘要
    /// 对上空框（AE1 复审顺手）。内存里的照常，系统慢一拍、配上了还接着认，那时再写回（#288 复审顺手）。
    private func compareReplyTyping(_ typing: inout ReplyTyping, field: ReplyTyping.Field) -> Bool {
        if replyTypingFieldUnknown(typing) {
            typing.dropAwayTyping(resume: false)
            return false
        }
        if typing.document != nil, hostDocumentLive == nil, !field.isBlank { return typing.recognizes(field) }
        let wasSent = typing.maybeSent
        let ok = typing.check(field, cleared: hostCleared)
        if typing.maybeSent, !wasSent {
            var gone = typing
            gone.leave()
            ReplyTyping.update(gone)
        } else if wasSent, !typing.maybeSent, !typing.left {
            ReplyTyping.update(typing)
        }
        return ok
    }

    /// 帮回那个框不给编号、这一次系统给了编号（AE2）。
    private func replyTypingFieldUnknown(_ typing: ReplyTyping) -> Bool {
        typing.document == nil && hostDocumentLive != nil
    }

    /// 记号还管着卡上这一版（同一个会话、同一版帮回）。打字路上也调：先比便宜的。
    private func replyTypingApplies(_ typing: ReplyTyping) -> Bool {
        guard let session, typing.index == session.currentIndex, typing.startedAt == session.startedAt,
              typing.historyID == session.historyID else { return false }
        return session.currentIsReply
    }

    /// 卡上这一版没替换、插入、复制过（AI 写进去的字不是「别的内容」，撤销以后还接着认，Y3；复制过算用过，W5、AA12）。
    private var replyTypingUnused: Bool {
        !currentResultUsed
    }

    /// 还在记帮回后打的字（记号管着卡上这一版、没离开）。打字路上先看它：离开以后不再读选中的字、发送键（AA13）。
    var replyTypingRecords: Bool {
        guard let typing = Self.replyTyping, !typing.left else { return false }
        return replyTypingApplies(typing)
    }

    /// 还在认帮回后打的字：记号管着卡上这一版、没离开、这一版没用过。打字路上也调。
    var replyTypingActive: Bool {
        guard let typing = Self.replyTyping, !typing.left, replyTypingApplies(typing) else { return false }
        return replyTypingUnused
    }

    /// 卡上是帮回写的一版，输入框里的字都是这一版出来以后在这个键盘上打的（还在帮回里）。
    var fieldContinuesReply: Bool {
        guard var typing = Self.replyTyping, !typing.left, replyTypingApplies(typing), replyTypingUnused else { return false }
        // 键盘收起了、弹出时还在读密钥：不比，照上一次比出来的（Y4、Z4、AA11）。
        if replyTypingParked || replyTypingAwaitingKey { return replyTypingVerdict }
        let field = hostField()
        // 系统给的是收起那一下的空前后文：不比（Y4）。
        if let field, replyTypingHidingNotice(typing, field: field) { return replyTypingVerdict }
        let ok: Bool
        // 键盘开着时换了对方的输入框（X8）。重新弹出时换没换框在 dropStaleSessionOnAppear 里认（ReplyTyping.reappear）。
        // 拿这一次系统真给的编号比（AD2：记号的编号也是这样取的，AC2；粘着的编号在组字时不跟着换框）。
        if let now = hostDocumentLive, typing.document != now, typing.document != nil {
            typing.leave()
            ok = false
        } else if let field {
            ok = compareReplyTyping(&typing, field: field)
        } else if replyTypingFieldUnknown(typing) {
            // 帮回那个框不给编号、这一次有编号（AE2）：正在打拼音时也不照上一次的（原来先亮着的话，第一次比较碰上打拼音就绕过去了）。
            typing.dropAwayTyping(resume: false)
            ok = false
        } else {
            // 正在打拼音、选中了字：等上屏、松开了再比，先照上一次的。
            ok = replyTypingVerdict
        }
        replyTypingVerdict = ok
        Self.replyTyping = typing
        // 离开帮回：存盘的那份也马上清掉摘要（Y1）。
        if typing.left { persistReplyTyping(typing) }
        return ok
    }

    /// 经本键盘打进对方输入框的字（上屏、回车）：帮回后打的算「意思」。只在记号还管着卡上这一版时记（Y1）。
    /// 卡上这一版替换、插入过时也记（撤销以后接着认，Y3）。
    func noteReplyTyped(_ text: String) {
        guard let typing = Self.replyTyping, !typing.left, replyTypingApplies(typing) else { return }
        // 弹出时还在后台读密钥（AA11）：这时打的字记不下（还没有起点），记一笔，读好后还是原来那个框就从那里接着认（AB5）。
        if replyTypingAwaitingKey {
            Self.replyTyping?.pending = true
            return
        }
        Self.replyTyping?.noteTyped(text)
        if let typing = Self.replyTyping, typing.left { persistReplyTyping(typing) }
    }

    /// 经本键盘删了 count 个字（只记个数；删选中的字、选中后打字按选中的字数算，Z3）。
    func noteReplyDeleted(_ count: Int) {
        guard let typing = Self.replyTyping, !typing.left, replyTypingApplies(typing) else { return }
        if replyTypingAwaitingKey {
            Self.replyTyping?.pending = true
            return
        }
        Self.replyTyping?.noteDeleted(count)
    }

    /// 经本键盘粘贴、分词插入进对方输入框，按发送键回车：是「别的内容」、发出去了，离开帮回（X4、Z2），存盘的那份也清掉摘要。
    func leaveReplyTyping() {
        guard var typing = Self.replyTyping, !typing.left else { return }
        typing.leave()
        persistReplyTyping(typing)
    }

    /// 帮回这一版出来以后又复制了别的话（剪贴板 changeCount 变了，不是自己复制、也不是贴进识意框的）：离开帮回（X2）。
    /// 原来只看帮回键的待回复制（60 秒内、开关开着才有），过了 60 秒、键盘关着时复制的都还接着回旧消息。
    /// 认法和帮回键对齐（0.99 复审 #279 Y11）：飞地自己复制的（App 里复制的也算，OwnCopy）、没有文字的（图片之类）、
    /// 系统看出是链接或纯数字的（验证码、单号）都不算；不看 60 秒，隔多久复制的都算。
    /// 卡上是这个会话里帮回写的哪一版都算（Z9：出过不是帮回的一版、▲ 翻回来以后也认），记号离开了也照样看剪贴板。
    var copiedSinceReply: Bool {
        guard let typing = Self.replyTyping, let session, typing.belongs(to: session), session.currentIsReply,
              let start = typing.changeCount else { return false }
        let count = UIPasteboard.general.changeCount
        return count != start && clipboardLooksNew(count)
    }

    /// 自己复制的、贴进识意框当要求的：不算又复制了别的话，记号跟上。
    func noteOwnClipboardChange() {
        guard Self.replyTyping != nil else { return }
        Self.replyTyping?.changeCount = UIPasteboard.general.changeCount
    }

    /// 输入框里的文字和当前会话对不上时丢掉会话，返回是否丢掉了。
    /// 会话存在共享存储里，不清掉的话润色、风格和按要求改都会把上一次的内容带进来。
    /// 刚把结果替换或插入进输入框的，手改过也还算这次会话，再润的结果接着往后翻。
    /// 没用替换、插入键（复制过去、改了几个字）但还是从这一段轻改出来的也算（EditSession.continues），历史接在同一条。
    /// 帮回后在这个键盘上打的字（U3）也算这次会话。
    /// keepingUnsureReply：弹出时还是帮回时那个框、只是说不准（Z5、AA3）：会话和记号留着、卡变灰，对上了接着认。
    /// 原来这里一律把会话和记号删掉，「说不准、不记死」走不到。
    @discardableResult
    func dropSession(unlessItBelongsTo fieldText: String, keepingUnsureReply: Bool = false) -> Bool {
        guard let session, resultUse == nil, !session.continues(in: fieldText), !fieldContinuesReply else { return false }
        if keepingUnsureReply, let typing = Self.replyTyping, !typing.left, typing.fieldConfirmed, replyTypingApplies(typing),
           replyTypingUnused {
            if !resultStale { resultStale = true }
            return false
        }
        self.session = nil
        SessionStore.removeIfCurrent(session)
        return true
    }

    /// 键盘出现时：输入框里已经是别的文字，就清掉上一次的结果和要求。document：这次弹出时对方输入框的 documentIdentifier。
    func dropStaleSessionOnAppear(document: UUID?) {
        hostDocumentID = document
        hostDocumentLive = document
        replyTypingParked = false
        // 上次出了结果却没写进历史的，趁会话还在先补上。
        AIHistory.recoverLater()
        session = SessionStore.load()
        // 帮回后打的字：从收起时存的那份接着认（只有摘要）。不是这个会话的整条删；收起前那个框里的字对得上才接着认，
        // 认不出是不是原来那个框、框里又对不上的，离开帮回或说不准（X1、X8、Y1、Y4、Z4、Z5）。
        // 这一次没有编号也照样比（Z4：原来当成「收起那一下」不比，这个框一直不给编号就一直算在帮回里）。
        Self.replyTyping = ReplyTyping.load()
        replyTypingVerdict = true
        replyTypingAwaitingKey = false
        appearToken &+= 1
        if let typing = Self.replyTyping {
            if !(session.map { typing.belongs(to: $0) } ?? false) {
                Self.replyTyping = nil
            } else if !typing.left, replyTypingApplies(typing), replyTypingUnused {
                // 要拿摘要比、这个键盘进程还没读过密钥：钥匙串放到后台读，不压在弹出路上（AA11），读好了再比、再决定丢不丢会话。
                if typing.digest != nil, !ReplyTypingKey.isLoaded {
                    replyTypingAwaitingKey = true
                    let token = appearToken
                    // 外层也不留 self（AB7）：读的时候键盘被释放了，KeyboardModel 不会在后台线程上析构。
                    DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                        _ = ReplyTypingKey.current()
                        DispatchQueue.main.async { self?.finishAppearAfterKey(token: token, document: document) }
                    }
                    return
                }
                reappearReplyTyping(document: document)
            }
        }
        dropStaleSessionAfterAppear()
    }

    /// 弹出时帮回后打的字接着认：拿现在的输入框和收起时存的比（ReplyTyping.reappear）。
    private func reappearReplyTyping(document: UUID?) {
        guard var typing = Self.replyTyping, !typing.left, replyTypingApplies(typing), replyTypingUnused else { return }
        replyTypingVerdict = typing.reappear(field: hostField(), document: document, cleared: hostCleared)
        Self.replyTyping = typing
        if typing.left { persistReplyTyping(typing) }
    }

    /// 后台读好密钥回来：还是这一次弹出、键盘没收起，就接着比、再决定丢不丢会话。
    private func finishAppearAfterKey(token: Int, document: UUID?) {
        guard token == appearToken, replyTypingAwaitingKey else { return }
        replyTypingAwaitingKey = false
        guard !replyTypingParked else { return }
        reappearReplyTyping(document: document)
        dropStaleSessionAfterAppear()
    }

    /// 输入框里已经是别的文字：丢掉会话、清掉要求。同一个框说不准的留着（AA3）。
    private func dropStaleSessionAfterAppear() {
        if dropSession(unlessItBelongsTo: CommandParser.parse(readField().text).content, keepingUnsureReply: true) {
            setInstruction("")
        }
    }

    /// 换风格只换下一次用的那条，不重新调用接口；选完下拉框收起（KB2）。
    func selectStyle(_ style: StylePreset) {
        updateSettings { $0.selectedStyleID = style.id }
        aiRow = nil
    }

    func selectAnswerStyle(_ style: StylePreset) {
        updateSettings { $0.selectedAnswerStyleID = style.id }
        aiRow = nil
    }

    /// 键盘里改一项设置（选风格、钉住、换布局）：从存着的最新一份改起，只改这一项再存回去（04 审查 #75 第 10 条）。
    /// 键盘开着时 App 或 iCloud 同步可能改了别的（风格、接口），用手上的旧副本整份存回会把它们冲掉，
    /// 冲掉的部分下次同步会被当成本机改的，盖到所有设备上。只在用户点选时跑，不在按键路径上。
    func updateSettings(_ change: (inout EnclaveSettings) -> Void) {
        var updated = SettingsStore.load()
        change(&updated)
        settings = updated
        SettingsStore.save(updated)
    }

    /// iPad 9 键最下面一排的 ⇆（PK17）：九键整块换到另一边，功能键一列和中间那块跟着镜像（0.25 秒）。
    /// 记住选择，和 App 设置 › 键盘 › 9 键（iPad）›「九键位置」是同一个设置。
    func swapNineSide() {
        withAnimation(.easeInOut(duration: 0.25)) {
            updateSettings { $0.nineKeySide = $0.nineKeySide == .left ? .right : .left }
        }
    }

    // MARK: - 要求栏

    private static let instructionKey = SettingsStore.instructionKey

    /// 整段换掉（清空、填入建议），光标放到最后。
    func setInstruction(_ text: String) {
        if askSelected { askSelected = false }
        storeInstruction(text, caret: text.count)
    }

    func insertInInstruction(_ text: String) {
        // 风格一排开着时一打字就换回识意框。
        if aiRow != nil { aiRow = nil }
        // 全选着：打的字直接盖掉原来的。
        if askSelected {
            setInstruction(text)
            return
        }
        let split = instruction.index(instruction.startIndex, offsetBy: instructionCaret)
        storeInstruction(String(instruction[..<split]) + text + String(instruction[split...]),
                         caret: instructionCaret + text.count)
    }

    func deleteInInstruction() {
        if askSelected {
            setInstruction("")
            return
        }
        guard instructionCaret > 0 else { return }
        let end = instruction.index(instruction.startIndex, offsetBy: instructionCaret)
        let start = instruction.index(before: end)
        storeInstruction(String(instruction[..<start]) + String(instruction[end...]), caret: instructionCaret - 1)
    }

    func moveInstructionCaret(by offset: Int) {
        if askMenu != nil { askMenu = nil }
        if askSelected { askSelected = false }
        instructionCaret = min(max(instructionCaret + offset, 0), instruction.count)
    }

    private func storeInstruction(_ text: String, caret: Int) {
        // 帮回等着的时候往识意框里写字：停下来，等写好要求再点帮回（HW2）。
        if helpWait?.interrupted == false, text != instruction { interruptHelpWait() }
        // 字改了，手动选的改写 / 问答就不再跟着。
        if askChoice != nil, text != askChoiceText { askChoice = nil }
        // 字改了、光标挪了：识意框的菜单收起（AF1）。
        if askMenu != nil, text != instruction || caret != instructionCaret { askMenu = nil }
        instruction = text
        instructionCaret = min(max(caret, 0), text.count)
        SharedStorage.defaults.set(text, forKey: Self.instructionKey)
    }

    // MARK: - 写入输入框

    /// AI 读输入框：有选中读选中的；没选中时读光标前后系统给的那段，
    /// 超过 100 字（打开「处理长文本」时 200 字）只读光标前按整句截出来的一段（见 FieldSpan）。
    /// remember：这次读到的就是要发给 AI 的那段，记下来，替换时照它删（见 readSpan）。
    func readField(remember: Bool = false) -> (text: String, isSelection: Bool) {
        guard let proxy else { return ("", false) }
        if let selected = proxy.selectedText, !selected.isEmpty {
            // 记下读的是选中的那段：之后取消了选中再点「替换」，光标要还停在那段后面才替换，对不上报「对不上」。
            // 原来记成没读过，替换时在光标处现算一段，选中改写的结果把整段换掉（0.99 复审 Q1）。
            // 光标后不核对：有的 App 选中时把选中的字也算进光标后（0.99 复审 Q7、N13）。
            // 选中的字前面是什么也记下（0.99 复审 S1）：光标停在同样几个字的另一处后面，对不上。
            if remember { readSpan = FieldSpan(written: selected, before: currentAround(proxy).before) }
            return (selected, true)
        }
        let span = fieldSpan(proxy)
        if remember { readSpan = span }
        return (span.text, false)
    }

    /// 这次处理输入框里的哪一段：光标前取 before 个字、光标后取 after 个字。替换时按这两个数删，读不到的字一个不动。
    private func fieldSpan(_ proxy: UITextDocumentProxy) -> FieldSpan {
        FieldSpan(before: proxy.documentContextBeforeInput ?? "", after: proxy.documentContextAfterInput ?? "",
                  longText: settings.longText)
    }

    /// 用当前版本替换输入框内容（有选中时只替换选中部分）。返回替换了没有。
    @discardableResult
    func replace() -> Bool {
        endCoach()
        if let session, !SessionStore.isValid(session) { self.session = SessionStore.load(); return false }
        guard resultReady, let text = shownResultText, let proxy = editProxy else { return false }
        // 上一下还没看出写没写进去，又点了一次：不再写，免得换两遍。
        guard !writeUnsettled else { return false }
        settleWrite()
        let start = writeStart(proxy)
        let field = readField()
        if field.isSelection {
            // 选中那段前后的字，写之前读（0.99 审查 B3）。
            let around = currentAround(proxy)
            proxy.insertText(text)
            // 光标后不核对：有的 App 选中时把选中的字也算进光标后，记下来换一版再替换一直对不上（0.99 复审 Q7，等 N13 真机确认）。
            readSpan = FieldSpan(written: text, before: around.before)
            recordEdit(inserted: text, original: field.text, use: .replaced, around: around)
            watchWrite(.replace, from: start, proxy)
            return true
        }
        guard let cleared = clearField(proxy) else {
            showReplaceNote(.mismatch)
            return false
        }
        proxy.insertText(text)
        readSpan = FieldSpan(written: text, before: cleared.around.before, after: cleared.around.after)
        if cleared.partial { showReplaceNote(.partial) }
        recordEdit(inserted: text, original: cleared.removed, use: .replaced, around: cleared.around, spanAfter: cleared.around.after)
        watchWrite(.replace, from: start, proxy)
        return true
    }

    /// 在光标处插入当前版本。
    func insert() {
        endCoach()
        if let session, !SessionStore.isValid(session) { self.session = SessionStore.load(); return }
        guard resultReady, let text = shownResultText, let proxy = editProxy, !writeUnsettled else { return }
        settleWrite()
        let start = writeStart(proxy)
        // 写之前读光标前后（0.99 审查 B3）；选中了字时 insertText 会把它盖掉，记成原来的字，撤销时放回去。
        let around = currentAround(proxy)
        let selected = proxy.selectedText ?? ""
        proxy.insertText(text)
        recordEdit(inserted: text, original: selected, use: .inserted, around: around)
        watchWrite(.insert, from: start, proxy)
    }

    /// 光标（选中的字）前后系统给的那两截，记下来撤销、重做时核对。
    private func currentAround(_ proxy: UITextDocumentProxy) -> FieldSpan.Around {
        FieldSpan.Around(before: proxy.documentContextBeforeInput ?? "", after: proxy.documentContextAfterInput ?? "")
    }

    func undo() {
        endCoach()
        guard !writeSuspected else { return }
        settleWrite()
        // 点的时候再核对一次光标还在 AI 写的那段后面：按钮还没来得及灰掉就点了，也不会删错（bug #59）。
        guard let edit = undoStack.last, caretFollows(edit.written, edit), let proxy = editProxy else {
            updateUndoState()
            return
        }
        let start = writeStart(proxy)
        undoStack.removeLast()
        swap(edit.written, for: edit.original, in: proxy)
        if edit.use == .replaced { readSpan = FieldSpan(written: edit.original, before: edit.around?.before ?? .unknown, after: edit.spanAfter) }
        var moved = edit
        moved.typedAt = hostTyped
        moved.gone = false
        redoStack.append(moved)
        markSessionUsed(nil)
        resultUse = nil
        resultUses.remove(edit.use)
        queueCardLook()
        watchWrite(.undo, from: start, proxy)
    }

    func redo() {
        endCoach()
        guard !writeSuspected else { return }
        settleWrite()
        guard let edit = redoStack.last, caretFollows(edit.unwritten, edit), let proxy = editProxy else {
            updateUndoState()
            return
        }
        let start = writeStart(proxy)
        redoStack.removeLast()
        swap(edit.unwritten, for: edit.inserted, in: proxy)
        if edit.use == .replaced { readSpan = FieldSpan(written: edit.inserted, before: edit.around?.before ?? .unknown, after: edit.spanAfter) }
        var moved = edit
        moved.typedAt = hostTyped
        moved.gone = false
        undoStack.append(moved)
        markSessionUsed(edit.use)
        resultUse = edit.use
        resultUses.insert(edit.use)
        queueCardLook()
        watchWrite(.redo, from: start, proxy)
    }

    /// 删掉光标前的 old，再写入 new。
    private func swap(_ old: String, for new: String, in proxy: UITextDocumentProxy) {
        for _ in 0..<old.count { proxy.deleteBackward() }
        if !new.isEmpty { proxy.insertText(new) }
    }

    /// 长按结果卡：打开分词面板，拆当前版本。
    /// 过渡（02 大爆炸，润色、问答、帮回、识意的结果卡都一样）：卡片正文闪一下功能色底，按键淡出缩小，
    /// 面板像展开整页候选那样从上往下拉开，词块一个接一个蹦到位（WordGridView）。
    /// 减弱动态效果时只交叉淡入淡出：布局（4 行卡缩成 2 行、按键区变高）直接到位，淡入淡出挂在面板的过渡和按键那层上（KeysView）。
    func openWordPanel() {
        guard hasResult, keysPanel != .words, let text = shownResultText, !text.isEmpty else { return }
        keyFeedback(for: .space)
        wordPanelGeneration += 1
        let generation = wordPanelGeneration
        let reduced = UIAccessibility.isReduceMotionEnabled
        wordPanelPopIn = !reduced
        // 一次改完：同一批改动里有的带动画、有的不带，可能被合成一次提交，面板拉开的动画就没了（0.99 复审 #291）。
        // 闪底有自己的动画（ResultCard 里 .animation），不跟着 reveal 走。
        let open = {
            self.endCoach()
            self.wordPanelText = text
            self.wordPanelLeaving = nil
            self.wordPanelCollapsing = false
            self.wordKeysParked = false
            if !reduced { self.wordFlash = true }
            self.openPanel(.words)
        }
        if reduced { open() } else { withAnimation(WordPanelMotion.reveal, open) }
        if !reduced {
            DispatchQueue.main.asyncAfter(deadline: .now() + WordPanelMotion.flashPeak) { [weak self] in
                self?.wordFlash = false
            }
        }
        // 按键淡完、面板盖满以后就不再画（原来面板开着时也不画按键）。比淡出（0.22 秒）多留一截：
        // 动画从面板画出来那一帧才开始走，建面板那一帧慢时，不在淡出途中把面板还没盖到的按键一下子拿掉。
        // 多等这一会儿没有代价，这时按键压在面板底下看不见。
        DispatchQueue.main.asyncAfter(deadline: .now() + WordPanelMotion.keysParkDelay) { [weak self] in
            guard let self, self.wordPanelGeneration == generation, self.keysPanel == .words,
                  self.wordPanelLeaving == nil, !self.wordPanelCollapsing else { return }
            self.wordKeysParked = true
            self.wordPanelPopIn = false
        }
    }

    /// 分词面板的「插入」：直接把字放进输入框，面板淡出。不动结果卡左边的键（不出用过的小绿勾动画）。
    /// close：「插入/复制后关闭」开着时插完关面板，关着时面板留着（BT2）。
    /// 收起中（飞走、卷回去）不再插：VoiceOver 很快连点两次「插入」时不插两遍。
    func insertWords(_ text: String, close: Bool = true) {
        guard !text.isEmpty, wordPanelLeaving == nil, !wordPanelCollapsing, let proxy = editProxy else { return }
        markAskUsed()
        proxy.insertText(text)
        noteHostTyped(text.count)
        leaveReplyTyping()
        keyFeedback(for: .space)
        if close { closeWordPanel(.insert) }
    }

    /// 分词面板的「复制」：复制选中的词，右边复制图标照旧提示一下，面板淡出。
    func copyWords(_ text: String, close: Bool = true) {
        guard !text.isEmpty, wordPanelLeaving == nil, !wordPanelCollapsing else { return }
        markAskUsed()
        UIPasteboard.general.string = text
        noteOwnCopy()
        keyFeedback(for: .space)
        withAnimation(.easeOut(duration: 0.15)) { copied = true }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
            withAnimation(.easeIn(duration: 0.2)) { self?.copied = false }
        }
        if close { closeWordPanel(.copy) }
    }

    /// 收起分词面板（02 大爆炸过渡）：插入时选中的词先往上飞走、复制时先放大一下（exit.lead 之后再收）；
    /// 收起时提示行、底栏、词块 0.12 秒淡掉，按键同时在面板底下从 0.94 倍、透明往回淡，0.04 秒后面板往上卷回去（两者叠着走，不露空）。
    /// 收起中面板不接触摸。减弱动态效果时只交叉淡入淡出 0.15 秒，布局直接到位。
    func closeWordPanel(_ exit: WordPanelExit = .close) {
        guard keysPanel == .words, wordPanelLeaving == nil, !wordPanelCollapsing else { return }
        let generation = wordPanelGeneration
        if UIAccessibility.isReduceMotionEnabled {
            // 按键那层照 wordPanelCollapsing 淡回来，面板的淡出挂在它的过渡上。
            wordKeysParked = false
            wordPanelCollapsing = true
            closePanel()
            return
        }
        wordPanelLeaving = exit
        // 按键先放回来（透明、0.94 倍，压在面板底下）：这一下不带动画，和下面开始往回淡分在两次提交里（exit.lead 至少 0.03 秒）。
        wordKeysParked = false
        DispatchQueue.main.asyncAfter(deadline: .now() + exit.lead) { [weak self] in
            guard let self, self.wordPanelGeneration == generation, self.keysPanel == .words else { return }
            // 内容开始淡，按键在面板底下往回淡（KeysView keysMotion）。
            self.wordPanelCollapsing = true
            // 内容先淡 0.04 秒面板再卷（02 原型也这样错开），也让这两批改动一定分在两次提交里：收起中的面板不再跟着状态变。
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.04) { [weak self] in
                guard let self, self.wordPanelGeneration == generation, self.keysPanel == .words else { return }
                withAnimation(WordPanelMotion.reveal) { self.closePanel() }
            }
        }
    }

    /// 卡片上的复制图标：复制当前版本。
    func copy() {
        if let session, !SessionStore.isValid(session) { self.session = SessionStore.load(); return }
        guard let text = stoppedAnswer ?? (hasResult ? session?.current : nil)
        else { return }
        markAskUsed()
        // 复制卡上这一版也算用过（多半是拿去别处粘贴发出去）：之后识意、润色不再接着改它（0.99 复审 #276 U6）。
        if stoppedAnswer == nil, var session, !session.currentCopied {
            session.markCurrentCopied()
            guard SessionStore.save(session) else { self.session = SessionStore.load(); return }
            self.session = session
        }
        UIPasteboard.general.string = text
        noteOwnCopy()
        keyFeedback(for: .space)
        withAnimation(.easeOut(duration: 0.15)) { copied = true }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
            withAnimation(.easeIn(duration: 0.2)) { self?.copied = false }
        }
    }

    /// around：改的那段前后的字，改之前读的。原来改完马上读光标后的字，系统有时慢一拍，读到的还带着刚删掉的后半句，
    /// 之后撤销、重做一直灰着（0.99 审查 B3）。
    /// spanAfter：撤销、重做写回去之后，下一次替换核对这段后面用的（见 FieldEdit.spanAfter）。
    private func recordEdit(inserted: String, original: String, use: ResultUse, around: FieldSpan.Around,
                            spanAfter: FieldSpan.Around.Edge = .unknown) {
        markAskUsed()
        markSessionUsed(use)
        resultUse = use
        resultUses.insert(use)
        resultStale = false
        undoStack.append(FieldEdit(inserted: inserted, original: original, use: use, around: around, spanAfter: spanAfter,
                                   typedAt: hostTyped))
        redoStack.removeAll()
        focusHostAfterResult()
        queueCardLook()
    }

    // MARK: - 写入后核对

    /// AI 替换、插入、撤销、重做以后，对方到底收没收下（限长输入框等，PR #350 实测，iOS 26.2 模拟器）：
    /// - 写完马上读，系统给的总是写成功的样子；写成功时也不另外通知。等一会儿再读分不出成败。
    /// - 对方拒绝时系统发一次文字变动，读到的又是写之前的样子，一般 5–25 毫秒，反应慢的 App 约 165 毫秒。
    /// - 忙的 App 写成功也会先报一次旧内容（约 170 毫秒后才变成新的）。
    /// 所以先照写成功记；读到旧内容、过 confirm 秒还是一模一样，才算没写进去，退回写之前的记录并提示。
    /// 看不出来的一律算写成功（网页 maxlength 截短、App 自己裁剪、非系统输入框不吭声地拒绝，系统都不告诉键盘）。
    /// 期间又打了字、换了输入框、收起键盘、开始新的一次，就不再核对（settleWrite）。任何时候都不自动改输入框。
    private struct WriteCheck {
        enum Kind { case replace, insert, undo, redo }
        enum Doubt { case refused, gone }
        /// 晚这么久再放成功动效、打勾，免得先说成功又收回。
        static let hold = 0.2
        /// 读到旧内容以后，还要一直是这样多久。旧内容可能是写之前就发出来的：键盘是一个字一个字删的，
        /// 忙的 App 处理完近百个字要 0.5–0.9 秒（模拟器实测），这期间一声不吭。所以要删的字越多，等得越久。
        static func confirm(deleting count: Int) -> Double { min(0.5 + 0.01 * Double(count), busy) }
        /// 这段时间里对方还在一次次通知、内容却没变：App 忙，新的字可能还没轮到。接着等，最多等到读到旧内容以后这么久。
        static let busy = 2.0
        /// 变空可能是发送后清空的，也可能是没写进去，读到的一样。人来不及这么快点发送：写完这么久以内变空的才当没写进去。
        static let instant = 0.3
        /// 一共看多久。
        static let watch = 3.0

        let id = UUID()
        let kind: Kind
        let started = Date()
        let old: FieldLook, new: FieldLook
        let before: WriteRecord, after: WriteRecord
        /// 对方删了那段、没写进新的时，那段后面、前面的字还对得上：照它认（nil：没有删掉过字，或前后的字不知道）。
        let around: FieldSpan.Around?
        let confirm: Double
        /// 还没看出结果：勾、动效、撤销键先照写之前的显示。
        var held = true
        var doubt: (what: Doubt, look: FieldLook, since: Date, notices: Int)?
        /// 已经按没写进去处理，接着看对方会不会晚一步又写进去。
        var failed = false
        /// 核对期间对方输入框变过。
        var changed = false
        var settled: [(Bool) -> Void] = []
    }

    /// 键盘读到的输入框。
    private struct FieldLook: Equatable {
        var before: String, selected: String, after: String
        var text: String { before + selected + after }
    }

    /// 写之前、写之后键盘记着的东西，没写进去时整个换回去。
    private struct WriteRecord {
        var use: ResultUse?, uses: Set<ResultUse>, stale: Bool, askUsed: Bool
        var undo: [FieldEdit], redo: [FieldEdit]
        var span: FieldSpan?, spanTyped: Int
        var session: String?, version: Int?, usedVersions: [String: String]?, usedTimes: [String: Date]?
        /// 卡上这一版是不是用过的样子。
        var used: Bool
    }

    private func fieldLook(_ proxy: UITextDocumentProxy) -> FieldLook {
        FieldLook(before: proxy.documentContextBeforeInput ?? "", selected: proxy.selectedText ?? "",
                  after: proxy.documentContextAfterInput ?? "")
    }

    private var writeRecord: WriteRecord {
        WriteRecord(use: resultUse, uses: resultUses, stale: resultStale, askUsed: lastAsk?.used ?? false, undo: undoStack, redo: redoStack,
                    span: readSpan, spanTyped: readSpanTyped, session: session?.historyID, version: session?.currentIndex,
                    usedVersions: session?.usedVersions, usedTimes: session?.usedTimes,
                    used: currentResultUsed)
    }

    private func restore(_ record: WriteRecord) {
        resultUse = record.use
        resultUses = record.uses
        resultStale = record.stale
        lastAsk?.used = record.askUsed
        undoStack = record.undo
        redoStack = record.redo
        readSpan = record.span
        readSpanTyped = record.spanTyped
        guard var session, session.historyID == record.session, session.currentIndex == record.version,
              session.usedVersions != record.usedVersions else { return }
        session.usedVersions = record.usedVersions
        session.usedTimes = record.usedTimes
        guard SessionStore.save(session) else { self.session = SessionStore.load(); return }
        self.session = session
    }

    /// 结果卡上打勾的、卡变不变灰：还没看出写没写进去时照写之前的。
    var shownUses: Set<ResultUse> {
        if let check = writeCheck, check.held { return check.before.uses }
        return resultUses
    }
    var shownResultUsed: Bool {
        if let check = writeCheck, check.held { return check.before.used }
        return currentResultUsed
    }

    /// 刚写完，还没看出写没写进去。
    private var writeUnsettled: Bool { writeCheck?.held == true }
    /// 读到的像是没写进去，正等着确认：这时撤销、重做不动。
    private var writeSuspected: Bool { writeCheck.map { $0.doubt != nil && !$0.failed } ?? false }

    /// 写之前记下输入框和键盘的记录。
    private func writeStart(_ proxy: UITextDocumentProxy) -> (look: FieldLook, record: WriteRecord) {
        (fieldLook(proxy), writeRecord)
    }

    /// 写完了，开始核对。写完读到的和写之前一样（对方不给键盘看文字、换进去的就是原来的字）时核对不了，算写成功。
    private func watchWrite(_ kind: WriteCheck.Kind, from start: (look: FieldLook, record: WriteRecord), _ proxy: UITextDocumentProxy) {
        let new = fieldLook(proxy)
        guard new.text != start.look.text else { return updateUndoState(verify: false) }
        let edit = kind == .undo ? redoStack.last : undoStack.last
        let (from, to) = kind == .undo ? (edit?.inserted, edit?.original) : (edit?.original, edit?.inserted)
        var around = kind == .insert || from?.isEmpty != false || to?.isEmpty != false ? nil : edit?.around
        if around?.before == .unknown || around?.after == .unknown { around = nil }
        let check = WriteCheck(kind: kind, old: start.look, new: new, before: start.record, after: writeRecord, around: around,
                               confirm: WriteCheck.confirm(deleting: from?.count ?? 0))
        writeCheck = check
        DispatchQueue.main.asyncAfter(deadline: .now() + WriteCheck.hold) { [weak self] in
            guard let self, self.writeCheck?.id == check.id, self.writeCheck?.doubt == nil else { return }
            self.showWritten()
        }
        endWriteCheck(check.id)
    }

    private func endWriteCheck(_ id: UUID) {
        DispatchQueue.main.asyncAfter(deadline: .now() + WriteCheck.watch) { [weak self] in
            guard let self, let check = self.writeCheck, check.id == id, check.failed || check.doubt == nil else { return }
            self.writeCheck = nil
        }
    }

    /// 看出写没写进去以后做；不在核对就马上做。
    private func whenWriteSettles(_ action: @escaping (Bool) -> Void) {
        guard writeUnsettled else { return action(true) }
        writeCheck?.settled.append(action)
    }

    /// 没看出不对：打勾、放成功动效。
    private func showWritten() {
        guard let check = writeCheck, check.held else { return }
        writeCheck?.held = false
        writeCheck?.settled = []
        updateUndoState(verify: check.changed)
        check.settled.forEach { $0(true) }
    }

    /// 不再核对，算写成功：又打了字、换了输入框、收起键盘、开始新的一次。不提示，不改输入框。
    func settleWrite() {
        guard let check = writeCheck else { return }
        writeCheck?.doubt = nil
        showWritten()
        writeCheck = nil
        if check.doubt != nil, !check.failed { updateUndoState() }
    }

    /// 对方输入框变了：是不是又成了写之前的样子。
    private func checkWrite() {
        guard let check = writeCheck, let proxy else { return }
        let look = fieldLook(proxy)
        if check.failed {
            // 对方晚一步又写进去了：刚才说错了，改回来。
            guard look == check.new else { return }
            writeCheck = nil
            restore(check.after)
            dismissReplaceNote()
            updateUndoState()
            refreshCardLook()
            return
        }
        writeCheck?.changed = true
        // 还是刚才那个样子：接着等，不重新计时。
        if let doubt = check.doubt, doubt.look == look {
            writeCheck?.doubt?.notices += 1
            return
        }
        guard let doubt = writeDoubt(check, look, hasText: proxy.hasText) else {
            guard check.doubt != nil else { return }
            writeCheck?.doubt = nil
            if Date().timeIntervalSince(check.started) >= WriteCheck.hold { showWritten() }
            if Date().timeIntervalSince(check.started) >= WriteCheck.watch { writeCheck = nil }
            return
        }
        let since = Date()
        writeCheck?.doubt = (doubt, look, since, 0)
        confirmDoubt(check, since: since)
    }

    /// 过 confirm 秒还是旧内容，才算没写进去。
    private func confirmDoubt(_ started: WriteCheck, since: Date) {
        DispatchQueue.main.asyncAfter(deadline: .now() + started.confirm) { [weak self] in
            guard let self, let check = self.writeCheck, check.id == started.id, !check.failed, let doubt = check.doubt,
                  doubt.since == since, let proxy = self.proxy else { return }
            // 对方没通知但已经变了，或者正在打拼音：不算。
            guard self.fieldLook(proxy) == doubt.look, !self.isComposing else { return self.settleWrite() }
            if doubt.notices >= 3, Date().timeIntervalSince(since) < WriteCheck.busy {
                self.writeCheck?.doubt?.notices = 0
                return self.confirmDoubt(started, since: since)
            }
            self.writeFailed(doubt.what)
        }
    }

    private func writeDoubt(_ check: WriteCheck, _ look: FieldLook, hasText: Bool) -> WriteCheck.Doubt? {
        let instant = Date().timeIntervalSince(check.started) <= WriteCheck.instant
        // 替换前要先把光标挪到末尾，没写进去时光标可能留在那里：前后连起来一样就算。
        if look.text == check.old.text {
            // 本来就是空的：插入以后马上发送，输入框也是空的。
            return check.old.text.isEmpty && !instant ? nil : .refused
        }
        guard instant, let around = check.around, !(look.text.isEmpty && hasText),
              FieldSpan.caretFollows("", around: around, before: look.before, after: look.after, selected: look.selected)
        else { return nil }
        return .gone
    }

    /// 没写进去：记录退回写之前，说一声。原文被删掉的只留着撤销（重做），由用户点了再写回去。
    private func writeFailed(_ doubt: WriteCheck.Doubt) {
        guard let check = writeCheck, let look = check.doubt?.look else { return }
        let edit = (check.kind == .undo ? check.after.redo : check.after.undo).last
        restore(check.before)
        writeCheck?.failed = true
        writeCheck?.held = false
        writeCheck?.settled = []
        if let edit, let around = edit.around, doubt == .gone {
            var gone = edit
            gone.gone = true
            switch check.kind {
            case .replace, .insert:
                undoStack.append(gone)
                redoStack = []
            case .undo:
                undoStack.removeLast()
                undoStack.append(gone)
            case .redo:
                redoStack.removeLast()
                redoStack.append(gone)
            }
            readSpan = FieldSpan(written: "", before: around.before, after: around.after)
        } else if let edit, edit.use == .replaced, look != check.old {
            // 光标挪到了那段末尾。
            let text = check.kind == .undo ? edit.inserted : edit.original
            readSpan = FieldSpan(written: text, before: edit.around?.before ?? .unknown, after: edit.spanAfter)
        }
        updateUndoState()
        refreshCardLook()
        // 晚到的拒绝：成功动效已经放了，停下。
        endCelebration()
        switch (check.kind, doubt) {
        case (.replace, .refused): showReplaceNote(.refused)
        case (.replace, .gone): showReplaceNote(.lost)
        case (.insert, _): showReplaceNote(.notInserted)
        case (.undo, .refused): showWriteToast(Self.undoRefused)
        case (.redo, .refused): showWriteToast(Self.redoRefused)
        case (.undo, .gone), (.redo, .gone): showWriteToast(Self.fieldChanged)
        }
        check.settled.forEach { $0(false) }
        endWriteCheck(check.id)
    }

    private func showWriteToast(_ toast: (text: String, detail: String?)) {
        let (text, detail) = toast
        showKeysToast(text, detail: detail, duration: 2.5)
        UIAccessibility.post(notification: .announcement, argument: [text, detail].compactMap { $0 }.joined(separator: L("，", ". ", "。")))
    }

    /// 撤销、重做没写回去时按键区顶上的提示。
    static var undoRefused: (text: String, detail: String?) {
        (L("没能撤销，输入框没变", "Couldn't undo. Nothing changed", "取り消せませんでした。入力欄はそのままです"),
         L("原文可能超过了这里的字数上限", "The original may be over the limit here", "元の文章が文字数の上限を超えている可能性があります"))
    }
    static var redoRefused: (text: String, detail: String?) {
        (L("没能重做，输入框没变", "Couldn't redo. Nothing changed", "やり直せませんでした。入力欄はそのままです"),
         L("结果可能超过了这里的字数上限", "The result may be over the limit here", "結果が文字数の上限を超えている可能性があります"))
    }
    static var fieldChanged: (text: String, detail: String?) {
        (L("输入框有变动，可以再点一次试试", "The text field changed. Try again", "入力欄が変わりました。もう一度お試しください"), nil)
    }

    // MARK: 写入后核对到此

    /// 历史页标「已替换」「已插入」：记在会话里正在显示的这一版上；撤销时去掉。
    private func markSessionUsed(_ use: ResultUse?) {
        guard var session, session.current != nil else { return }
        session.markCurrentUsed(use.map { $0 == .replaced ? "replaced" : "inserted" })
        guard SessionStore.save(session) else { self.session = SessionStore.load(); return }
        self.session = session
    }

    /// 撤销、重做只在光标还停在 AI 改的那段后面时能点（bug #59）：改完以后又打了字、点了别处、选了字，按记下的字数删会删错地方，
    /// 这时按钮变灰；光标挪回原处又能点。刚改完时信自己（verify: false，系统给的光标前后文字有时慢一拍），
    /// 之后对方输入框一变、松开按键就核对一次（refreshUndoState），点的时候再核对一次。
    /// 还没看出写没写进去时先不动（见 WriteCheck），免得亮一下又灰掉。
    private func updateUndoState(verify: Bool = true) {
        guard !writeUnsettled, !writeSuspected else { return }
        let undo = undoStack.last.map { !verify || caretFollows($0.written, $0) } ?? false
        let redo = redoStack.last.map { !verify || caretFollows($0.unwritten, $0) } ?? false
        if undo != canUndo { canUndo = undo }
        if redo != canRedo { canRedo = redo }
    }

    /// 对方输入框变了、松开了按键：核对撤销、重做还能不能点。没撤销记录时不读输入框。
    func refreshUndoState() {
        checkWrite()
        guard !undoStack.isEmpty || !redoStack.isEmpty else { return }
        updateUndoState()
    }

    /// 光标前是「那段前面的字 + text」、光标后还是那段后面的字、没选中文字。改完以后又打过字的从严（0.99 复审 S2）。
    private func caretFollows(_ text: String, _ edit: FieldEdit) -> Bool {
        guard let around = edit.around else { return true }
        return FieldSpan.caretFollows(text, around: around, before: proxy?.documentContextBeforeInput ?? "",
                                      after: proxy?.documentContextAfterInput ?? "", selected: proxy?.selectedText ?? "",
                                      typed: hostTyped != edit.typedAt)
    }

    /// 经键盘往对方输入框打了字（上屏 count 个字）、删了字（负数）：撤销、重做、替换前核对用（0.99 复审 S2）。
    func noteHostTyped(_ count: Int) {
        settleWrite()
        hostTyped &+= count
        if count < 0, Self.replyTyping != nil { noteReplyDeleted(-count) }
        queueCardLook()
    }

    /// 经键盘改了输入框（打字、删字、回车、分词插入，AI 的替换、插入、撤销、重做）：稍后按现在的输入框重算卡的灰亮。
    /// 系统不一定为键盘自己写的字发文字变动，原来卡的样子只在系统通知时更新，和回车、润色现读输入框走的路可能不一致
    /// （0.99 复审 #278 X11、#279 Y8：撤销以后卡看着亮，回车却不走帮回）。0.15 秒内只排一次（节流），不压在按键上。
    /// - 回答卡展开着：卡上这一版用过了（替换、插入、复制过）一直是灰的，不读；别的都重算，已经灰了的也算
    ///   （输入框改回去了要变亮，和回车、润色现读输入框走的路一致，#280 Z8）。
    /// - 收着：只为帮回后打的字比一次，跟上中间的打字删字（#280 Z1：原来收着时一次都不比，改过一次字、展开那刻就判离开）；
    ///   卡的样子展开时再算（aiExpanded）。记号离开了、不管卡上这一版就不读（Z15）。
    func queueCardLook() {
        guard !cardLookQueued, session?.current != nil, aiExpanded || replyTypingActive else { return }
        cardLookQueued = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { [weak self] in
            guard let self else { return }
            self.cardLookQueued = false
            guard self.session?.current != nil else { return }
            if self.aiExpanded {
                guard !self.currentResultUsed else { return }
                self.refreshCardLook()
            } else if self.replyTypingActive {
                _ = self.fieldContinuesReply
            }
        }
    }

    #if DEBUG
    /// 模拟器截图用：让撤销、重做都可点。
    func loadDebugUndo() {
        undoStack = [FieldEdit(inserted: "", original: "", use: .replaced, around: nil)]
        redoStack = [FieldEdit(inserted: "", original: "", use: .replaced, around: nil)]
        updateUndoState()
    }
    #endif

    /// iOS 没有「全选删除」接口：把光标移到末尾，再逐字删除。
    /// 删掉发给 AI 的那段（readSpan），先核对光标前后还是它；对不上返回 nil。返回删完后两边是否还有字：系统对长文本只给光标附近的一段，
    /// 默认又只读光标前 100 字左右；没读到的部分不能跟着删，不然润色只看了一段、却把整段换掉，前后的字就丢了。
    /// around：删之前这段前后的字（撤销、重做核对用，0.99 审查 B3）。
    private func clearField(_ proxy: UITextDocumentProxy) -> (removed: String, partial: Bool, around: FieldSpan.Around)? {
        let before = proxy.documentContextBeforeInput ?? ""
        let after = proxy.documentContextAfterInput ?? ""
        // 照发给 AI 时读到的那段删，不在这时重算：系统每次给的光标前文字长短不一，重算出来的起点会在句子间跳。
        let span = readSpan.flatMap { $0.matches(before: before, after: after, typed: hostTyped != readSpanTyped) ? $0 : nil }
            ?? (readSpan == nil ? FieldSpan(before: before, after: after, longText: settings.longText) : nil)
        guard let span else { return nil }
        let around = span.around(before: before, after: after)
        if span.afterCount > 0 {
            proxy.adjustTextPosition(byCharacterOffset: span.afterCount)
        }
        for _ in 0..<(span.beforeCount + span.afterCount) { proxy.deleteBackward() }
        let restBefore = proxy.documentContextBeforeInput ?? ""
        let restAfter = proxy.documentContextAfterInput ?? ""
        return (span.text, !restBefore.isEmpty || !restAfter.isEmpty, around)
    }

    /// partial：系统对长文本只给光标附近的一段，没读到的没动。mismatch：读完之后输入框被改过（光标挪了、又打了字），
    /// 对不上发给 AI 的那段，不替换，免得删错地方。快速模式抽屉是收着的：展开给人看到这句提示。
    private func showReplaceNote(_ note: ReplaceNote) {
        if !aiExpanded { setAIExpanded(true) }
        withAnimation(.easeOut(duration: 0.15)) { replaceNote = note }
        if let spoken = note.spoken { UIAccessibility.post(notification: .announcement, argument: spoken) }
        replaceNoteTimer?.cancel()
        let timer = DispatchWorkItem { [weak self] in self?.dismissReplaceNote() }
        replaceNoteTimer = timer
        DispatchQueue.main.asyncAfter(deadline: .now() + 4, execute: timer)
    }

    private func dismissReplaceNote() {
        guard replaceNote != nil else { return }
        withAnimation(.easeIn(duration: 0.2)) { replaceNote = nil }
    }

    // MARK: - 配置导入

    func importConfigFromPasteboard() {
        let board = UIPasteboard.general
        let read = ClipboardHistory.readResult(hasStrings: board.hasStrings, string: board.string)
        // 读剪贴板被拒：说没有粘贴权限、去哪里改，不说「剪贴板里没有配置」（PR #153 复核小问题 1）。
        if read == .refused {
            errorMessage = ClipboardHistory.pasteDenied.oneLine
            return
        }
        guard let string = read.text, SettingsStore.importString(string) else {
            errorMessage = L("剪贴板里没有飞地输入法配置。先在 App 里点「复制配置」。", "No Enclave settings on the clipboard. Tap Copy settings in the app first.", "クリップボードに Enclave の設定がありません。先にアプリで「設定をコピー」をタップしてください。")
            return
        }
        // 配置里有 API key，导入后马上清掉剪贴板。是自己写的：不算新复制的内容，帮回键也不弹（PR #151 复审第 1 条）。
        UIPasteboard.general.string = ""
        noteOwnCopy()
        reload()
        errorMessage = nil
        notice = L("配置已导入。", "Settings imported.", "設定を読み込みました。")
    }
}

private struct FieldEdit {
    var inserted: String
    var original: String
    var use: KeyboardModel.ResultUse
    /// 改的那段前后的字（改之前读的），撤销、重做前核对光标没挪（bug #59）；nil 不核对（截图用的假记录）。
    var around: FieldSpan.Around?
    /// 撤销、重做写回去的那段后面是什么，下一次替换照它核对光标后。替换选中的字时是不知道：有的 App 选中时把选中的字也算进光标后（0.99 复审 Q7）。
    var spanAfter: FieldSpan.Around.Edge = .unknown
    /// 这条记下（或撤销、重做挪过去）那一刻的 hostTyped：之后又打过字，核对从严（0.99 复审 S2）。
    var typedAt = 0
    /// 对方把这段删了、却没让写进新的（见 WriteCheck）：输入框里这个位置现在什么都没有，撤销、重做时不用删，直接写。
    var gone = false
    /// 撤销时输入框里要有的（AI 写的那段）、重做时输入框里要有的（原文）。
    var written: String { gone ? "" : inserted }
    var unwritten: String { gone ? "" : original }
}

extension KeyboardModel.ReplaceNote {
    var text: String {
        switch self {
        case .partial: return L("只替换了读到的一段，整段请先全选", "Only the part read was replaced. Select all for the whole text", "読んだ部分だけ置き換えました。全体は全選択から")
        case .mismatch: return L("输入框改过了，没有替换，可以改用插入", "The text changed, so nothing was replaced. Try Insert instead", "入力欄が変わったため置き換えていません。挿入をお使いください")
        case .refused: return L("没能替换，原文没动，可能超过了字数上限", "Not replaced. The result may be over the limit", "置き換えていません。文字数超過の可能性があります")
        case .notInserted: return L("没能插入，输入框没变，可能超过了字数上限", "Not inserted. The result may be over the limit", "挿入していません。文字数超過の可能性があります")
        case .lost: return L("没能替换，点撤销找回原文", "Not replaced. Tap Undo to restore your text", "置き換えていません。取り消すで元に戻せます")
        }
    }

    /// 出现时读屏读一次。
    var spoken: String? { self == .partial || self == .mismatch ? nil : text }
}

/// 通讯录人名转拼音（CFStringTransform 很慢）每次弹出都要做一遍，记下来。读通讯录的回调不一定在主线程，用锁保护。
private enum ContactPinyin {
    private static var cache: [String: String] = [:]
    private static let lock = NSLock()

    static func of(_ name: String) -> String {
        lock.lock()
        let cached = cache[name]
        lock.unlock()
        if let cached { return cached }
        let pinyin = CommonWordStore.pinyin(of: name)
        lock.lock()
        cache[name] = pinyin
        lock.unlock()
        return pinyin
    }
}

extension KeyboardModel {
    /// 内测版诊断记录用的「当时界面」：抽屉开没开、哪个面板、AI 在不在跑。只记界面名，不记文字。
    func markScreen() {
        guard CrashLog.isEnabled else { return }
        var parts = [aiExpanded ? "抽屉展开" : "抽屉收起"]
        switch keysPanel {
        case .words?: parts.append("分词面板")
        case .emoji?, .kaomoji?: parts.append("表情面板")
        case .quickWords?: parts.append("常用词面板")
        case nil: break
        }
        if isRunning { parts.append(aiExpanded ? "识意处理中" : "润色中") }
        CrashLog.mark(parts.joined(separator: " · "), source: "keyboard")
    }
}

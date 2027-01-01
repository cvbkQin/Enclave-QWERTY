package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.clipboard.ClipItem
import cn.enclavekb.enclave.clipboard.ClipboardHistory
import cn.enclavekb.enclave.logic.common.PhraseDisplay
import cn.enclavekb.enclave.words.KeyboardPhrase

/** 系统剪贴板现在这一次复制，只看描述（不读内容）：时间戳当作 iOS 的 changeCount；sensitive 是带了「敏感」标记（密码管理器复制的）。 */
data class ClipPeek(val stamp: Long, val sensitive: Boolean)

/**
 * 「常用 / 剪贴板」面板要的数据和系统剪贴板（07-9）。安卓上由输入法服务提供（[AndroidQuickSource]），测试里换成假的。
 */
interface QuickSource {
    /** 「剪贴板记录」开关。 */
    val historyEnabled: Boolean
    /** 「自动保存复制的内容」开着（记录也开着）。 */
    val autoSaveActive: Boolean
    val maxItems: Int
    fun clips(): List<ClipItem>
    /** 存一条（关着记录时不存），返回存完的列表。 */
    fun addClip(text: String): List<ClipItem>
    fun removeClip(id: String)
    fun clearClips()
    fun phrases(): List<KeyboardPhrase>
    /** 仅收藏常用语。保存完成后在主线程回传列表及是否新增，失败不回报成功。 */
    fun addToPhrases(text: String, saved: (List<KeyboardPhrase>, Boolean) -> Unit)
    var phraseDisplay: PhraseDisplay
    var quickSplit: Float
    /** 上次离开面板的时间（毫秒），没有记录时为 0。 */
    var panelLeftAt: Long
    /** 上次看过（存过、粘贴过、自己写进去）的那次复制，没有时为 null。 */
    var lastSeen: Long?
    /** 系统剪贴板里有文字时给出这次复制的描述；没有文字（空、图片）时为 null。 */
    fun peek(): ClipPeek?
    /** 读出剪贴板里的文字（这时才读内容）。读不到（系统拒绝、读的时候出错、刚被清掉）时为 null，空剪贴板是 ""。 */
    fun readText(): String?
    /** 写进系统剪贴板，返回写完后的那次复制。 */
    fun copy(text: String): ClipPeek?

    /** 没有剪贴板、也没有常用语（单元测试默认用它）。 */
    object None : QuickSource {
        override val historyEnabled = false
        override val autoSaveActive = false
        override val maxItems = ClipboardHistory.DEFAULT_LIMIT
        override fun clips() = emptyList<ClipItem>()
        override fun addClip(text: String) = emptyList<ClipItem>()
        override fun removeClip(id: String) {}
        override fun clearClips() {}
        override fun phrases() = emptyList<KeyboardPhrase>()
        override fun addToPhrases(text: String, saved: (List<KeyboardPhrase>, Boolean) -> Unit) {}
        override var phraseDisplay = PhraseDisplay.BOTH
        override var quickSplit = QuickSplit.STANDARD
        override var panelLeftAt = 0L
        override var lastSeen: Long? = null
        override fun peek(): ClipPeek? = null
        override fun readText(): String? = null
        override fun copy(text: String): ClipPeek? = null
    }
}

/**
 * 「常用 / 剪贴板」面板的状态和逻辑（iOS KeyboardModel+Clipboard.swift）。
 *
 * - 剪贴板一栏露出来那一下（打开面板、点竖条恢复）才读剪贴板：有新复制的文字就存成第一条，不粘贴。面板开着时又复制了、
 *   剪贴板一栏收成竖条时，只看描述（[checkClipboard]，竖条上亮圆点），不读（iOS 方案 A，design/clipboard-autosave CA1 ④）。
 * - 「自动保存复制的内容」开着时：键盘显示中、一发现新复制的文字就读出来存（服务在剪贴板变了、键盘弹出时调 [autoSave]）。
 * - 读不到（描述说有文字，读出来却是 null）不算看过，下次打开剪贴板一栏、点提示行还会读（iOS bug #51）。
 * - 键盘自己写进剪贴板的（复制一条记录、复制 AI 的结果）不算新复制的内容，不存（[noteOwnCopy]，iOS noteOwnCopy）。
 * - 点帮回时读到的剪贴板存进记录、记成看过，和自动保存开没开无关（[keepHelpRead]，iOS startHelpReply）。
 * - 带「敏感」标记的（密码管理器复制的）、纯数字（验证码、手机号）不存，最上面留一行「点一下粘贴」。
 * - 无痕输入框（IME_FLAG_NO_PERSONALIZED_LEARNING）和密码框里不存（[privateField]），一样留一行「点一下粘贴」。
 */
class QuickPanelState(private val source: QuickSource, private val scheduler: Scheduler, private val clock: () -> Long) {
    var clips by mutableStateOf<List<ClipItem>>(emptyList())
        private set
    var phrases by mutableStateOf<List<KeyboardPhrase>>(emptyList())
        private set
    var display by mutableStateOf(PhraseDisplay.BOTH)
        private set
    var split by mutableFloatStateOf(QuickSplit.STANDARD)
        private set
    /** 这个时间以后存进来的标「新」。 */
    var newAfter by mutableLongStateOf(0L)
        private set
    /** 长按弹出菜单的那一条。 */
    var menu by mutableStateOf<String?>(null)
    /** 「清空」点了一次，3 秒内再点才清。 */
    var clearArmed by mutableStateOf(false)
        private set
    /** 剪贴板里有还没看过的复制。 */
    var hasNew by mutableStateOf(false)
        private set
    /** 新复制的这次像密码或验证码：不存，留一行「点一下粘贴」。 */
    var sensitive by mutableStateOf(false)
        private set
    private var sensitiveStamp: Long? = null
    // 无痕框显示时发生的复制只记描述时间，不读正文。切回普通输入框也不自动收录。
    private var privateStamp: Long? = null

    fun notePrivateCopy() {
        if (privateField) privateStamp = source.peek()?.stamp
    }

    fun isPrivateCopy(stamp: Long) = privateStamp == stamp
    /** 现在的输入框是无痕输入框或密码框：不存记录。 */
    var privateField by mutableStateOf(false)
    /** 面板开着（剪贴板一栏读剪贴板要看它）。 */
    var showing = false
    var historyEnabled by mutableStateOf(true)
        private set
    /** 「自动保存复制的内容」开着（竖条圆点要看它）。 */
    var autoSaveOn by mutableStateOf(false)
        private set
    /**
     * 第几次打开面板（[load] 加一）。剪贴板一栏按它重新「露出来」：关了马上又开（同一帧里），一栏没离开过界面，
     * 只按进出界面算的话这次打开就不读了。
     */
    var opened by mutableIntStateOf(0)
        private set
    /**
     * 读剪贴板读不到的那次复制（iOS refusedChangeCount，bug #51）：描述说有文字，读出来却是 null（有的系统能单独拒绝读剪贴板）。
     * 这一次不算看过；自动保存不再自己去读它（不然每次弹出、每次复制事件都读一遍），打开剪贴板一栏、点提示行照读。记下一次看过时清掉。
     */
    private var refusedStamp: Long? = null

    /** 最上面那一行「点一下粘贴」：像密码或验证码、记录关着、无痕输入框。 */
    val showsPrompt: Boolean get() = hasNew && (sensitive || !historyEnabled || privateField)

    /** 剪贴板一栏收成竖条时，竖条右上角的圆点：有新复制的内容。开了自动保存就不亮（新复制的已经存下来了，iOS clipboardDotShown）。 */
    val dotShown: Boolean get() = hasNew && !autoSaveOn

    /** 打开面板时读一次：常用语、剪贴板记录、显示方式、两栏比例。 */
    fun load() {
        historyEnabled = source.historyEnabled
        autoSaveOn = source.autoSaveActive
        checkClipboard()
        clips = source.clips()
        phrases = source.phrases()
        display = source.phraseDisplay
        split = source.quickSplit
        // 上次离开面板以后存进来的标「新」；第一次打开没有记录，从现在算。
        newAfter = source.panelLeftAt.takeIf { it > 0 } ?: clock()
        menu = null
        clearArmed = false
        opened += 1
    }

    /** 只看描述，不读内容：有没有新复制的、是不是带敏感标记。 */
    fun checkClipboard() {
        val peek = source.peek()
        val new = peek != null && peek.stamp != source.lastSeen
        hasNew = new
        if (peek != null && (peek.sensitive || isPrivateCopy(peek.stamp))) markSensitive(peek.stamp)
        else if (sensitive && (!new || sensitiveStamp != peek?.stamp)) sensitive = false
    }

    /** 剪贴板一栏露出来了：记录开着、有新复制的文字就读出来存成第一条，不粘贴。 */
    fun columnShown() = capture(auto = false)

    /** 自动保存（服务在键盘弹出、剪贴板变了时调）。返回存了没有。 */
    fun autoSave(): Boolean {
        autoSaveOn = source.autoSaveActive
        return autoSaveOn && capture(auto = true)
    }

    private fun capture(auto: Boolean): Boolean {
        historyEnabled = source.historyEnabled
        val peek = source.peek()
        if (peek == null) {
            hasNew = false
            return false
        }
        if (peek.stamp == source.lastSeen) return false
        hasNew = true
        if (!historyEnabled || privateField) return false
        if (peek.sensitive || isPrivateCopy(peek.stamp)) { markSensitive(peek.stamp); return false }
        // 同一次复制已经认出是验证码：不再读。
        if (sensitiveStamp == peek.stamp) return false
        // 自动保存读过这一次、读不到：不再自己读（bug #51）。
        if (auto && refusedStamp == peek.stamp) return false
        val text = source.readText()
        if (text == null) {
            // 读不到：不记成看过，打开剪贴板一栏、点提示行还会再读（原来记成看过，这一次复制就漏存了）。
            refusedStamp = peek.stamp
            return false
        }
        if (source.peek() != peek) return false
        if (ClipboardHistory.looksLikeDigits(text)) { markSensitive(peek.stamp); return false }
        markSeen(peek.stamp)
        sensitive = false
        // 空字符串（别的 App 清空了剪贴板）算看过，没什么可存的。
        if (text.isEmpty()) return false
        clips = source.addClip(text)
        return true
    }

    /** 看过了这一次复制（存过、粘贴过、自己写进去的）。 */
    private fun markSeen(stamp: Long) {
        source.lastSeen = stamp
        refusedStamp = null
        hasNew = false
    }

    /** 键盘自己写了剪贴板（复制一条记录、复制 AI 的结果）：不算新复制的内容，自动保存、打开剪贴板一栏都不存它（iOS noteOwnCopy）。 */
    fun noteOwnCopy() {
        source.peek()?.let { markSeen(it.stamp) }
        hasNew = false
    }

    /**
     * 点帮回时读了剪贴板（iOS startHelpReply：读到的存进剪贴板记录、记成看过，自动保存开没开都一样）。
     * 记录关着、无痕输入框、纯数字照安卓的规则不存（带敏感标记的帮回本来就不读）；都算看过，打开剪贴板一栏不再读这一次。
     * 存的是去掉首尾空白的那段（和帮回用的一样）。
     */
    fun keepHelpRead(text: String) {
        historyEnabled = source.historyEnabled
        val current = source.peek() ?: return
        if (current.sensitive || isPrivateCopy(current.stamp)) {
            markSensitive(current.stamp)
            return
        }
        markSeen(current.stamp)
        hasNew = false
        sensitive = false
        if (!historyEnabled || privateField || text.isEmpty() || ClipboardHistory.looksLikeDigits(text)) return
        clips = source.addClip(text)
    }

    private fun markSensitive(stamp: Long) {
        sensitiveStamp = stamp
        sensitive = true
    }

    /** 点「点一下粘贴」那一行：这时才读剪贴板，上屏；像密码、记录关着、无痕输入框时不存。 */
    fun pasteNew(commit: (String) -> Unit) {
        val peek = source.peek()
        val text = source.readText()
        if (peek != null && text == null) {
            // 读不到（bug #51）：不粘贴，这一行留着、不算看过。
            refusedStamp = peek.stamp
            return
        }
        peek?.let { markSeen(it.stamp) }
        hasNew = false
        val save = peek != null && !peek.sensitive && !isPrivateCopy(peek.stamp) && !sensitive &&
            historyEnabled && source.historyEnabled && !privateField && source.peek() == peek
        sensitive = false
        if (text.isNullOrEmpty()) return
        commit(text)
        if (save && !ClipboardHistory.looksLikeDigits(text)) clips = source.addClip(text)
    }

    enum class ClipAction { PASTE, ADD_TO_PHRASES, COPY, DELETE }

    /** 返回即时提示。收藏常用语等保存结束后单独通知。 */
    fun perform(
        action: ClipAction, item: ClipItem, onPhraseSaved: (Boolean) -> Unit = {}, commit: (String) -> Unit,
    ): Int? {
        menu = null
        return when (action) {
            ClipAction.PASTE -> { commit(item.text); null }
            ClipAction.ADD_TO_PHRASES -> {
                val panel = opened
                source.addToPhrases(item.text) { saved, added ->
                    if (opened == panel) {
                        phrases = saved
                        if (showing) onPhraseSaved(added)
                    }
                }
                null
            }
            ClipAction.COPY -> {
                // 自己写进去的不算「新复制的内容」。
                source.copy(item.text)?.let { markSeen(it.stamp) }
                hasNew = false
                R.string.ime_copied
            }
            ClipAction.DELETE -> {
                source.removeClip(item.id)
                clips = source.clips()
                null
            }
        }
    }

    /** 「帮回这条」用了这一条：挪到最前（iOS helpFromClip 里的 ClipboardHistory.add）。 */
    fun bump(item: ClipItem) {
        menu = null
        clips = source.addClip(item.text)
    }

    private var clearTask: Cancellable? = null

    fun tapClear() {
        clearTask?.cancel()
        if (clearArmed) {
            clearArmed = false
            source.clearClips()
            clips = emptyList()
        } else {
            clearArmed = true
            clearTask = scheduler.schedule(3000) { clearArmed = false }
        }
    }

    fun cycleDisplay() {
        display = display.next
        source.phraseDisplay = display
    }

    fun changeSplit(value: Float) {
        split = value
        source.quickSplit = value
    }

    /** 离开面板（返回、点常用语上屏、收起键盘）：记下时间，之后再存的下次标「新」。 */
    fun left() {
        menu = null
        source.panelLeftAt = clock()
    }

    fun age(item: ClipItem): String = ClipboardHistory.age(item.time, clock())

    fun isFresh(item: ClipItem): Boolean = ClipboardHistory.isNew(item, newAfter)

    val maxItems: Int get() = source.maxItems
}

/**
 * 两栏的比例（iOS QuickSplit）。split 是左栏（常用语）占的比例：默认各 1/2；松手在 1/3、1/2、2/3 附近（±4%）吸附；
 * 任一栏小于 1/6 收成 34 dp 的竖条（split 记成 0 或 1），点竖条恢复 1/2。
 */
object QuickSplit {
    const val STANDARD = 0.5f
    val snaps = listOf(1f / 3, 0.5f, 2f / 3)
    const val SNAP_RANGE = 0.04f
    const val COLLAPSE_BELOW = 1f / 6
    const val STRIP_WIDTH = 34f

    fun stored(value: Double?): Float {
        if (value == null || !value.isFinite() || value < 0 || value > 1) return STANDARD
        return value.toFloat()
    }

    /** 松手后定下来的比例和有没有吸附。 */
    fun settle(raw: Float): Pair<Float, Boolean> {
        val value = raw.coerceIn(0f, 1f)
        if (value < COLLAPSE_BELOW) return 0f to true
        if (value > 1 - COLLAPSE_BELOW) return 1f to true
        snaps.firstOrNull { kotlin.math.abs(it - value) <= SNAP_RANGE }?.let { return it to true }
        return value to false
    }

    enum class Side { PHRASES, CLIPBOARD }

    fun collapsedSide(split: Float): Side? = when {
        split <= 0f -> Side.PHRASES
        split >= 1f -> Side.CLIPBOARD
        else -> null
    }

    /** 两栏的宽：available 是去掉中间分割线后剩下的宽。 */
    fun widths(split: Float, available: Float): Pair<Float, Float> {
        val width = maxOf(available, STRIP_WIDTH * 2)
        return when (collapsedSide(split)) {
            Side.PHRASES -> STRIP_WIDTH to width - STRIP_WIDTH
            Side.CLIPBOARD -> width - STRIP_WIDTH to STRIP_WIDTH
            null -> {
                val left = (width * split).coerceIn(STRIP_WIDTH, width - STRIP_WIDTH)
                left to width - left
            }
        }
    }

    /** 拖动时气泡里的比例：吸附点附近写分数，否则写百分比。 */
    fun fraction(value: Float): String {
        val names = listOf(1f / 3 to "1/3", 0.5f to "1/2", 2f / 3 to "2/3")
        names.firstOrNull { kotlin.math.abs(it.first - value) <= SNAP_RANGE }?.let { return it.second }
        return "${(value * 100).roundToIntSafe()}%"
    }

    private fun Float.roundToIntSafe(): Int = kotlin.math.round(this).toInt()
}

package cn.enclavekb.enclave.ime

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import cn.enclavekb.enclave.MainActivity
import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimeRuntime
import cn.enclavekb.enclave.words.PhraseSync
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 输入法服务。Compose 要从视图树上找 LifecycleOwner 和 SavedStateRegistryOwner，
 * InputMethodService 自己没有，所以这里自己实现，并挂到输入法窗口的 decorView 上。
 *
 * 按键在主线程排队（[keys]），一个一个送到引擎线程（[RimeRuntime.dispatcher]）处理，
 * 结果回到主线程上屏、更新候选栏，界面不等引擎。
 */
class EnclaveImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private var ui by mutableStateOf(KeyboardUiState())
    private lateinit var deployer: RimeDeployer
    private var session: RimeSession? = null
    // 输入逻辑（:logic，07-5）：纠错、联想、emoji、繁体、英文补全等。
    private val logic by lazy { InputLogic.get(this) }
    private val controller = InputController(
        session = { ensureSession() },
        probe = { createProbeSession() },
        hooks = LogicHooks(
            config = { logic.engineConfig(deployer.deployedVersion) },
            predictor = { logic.predictor },
            traditional = { if (logic.settings.traditionalOutput) logic.traditional else null },
            memory = { logic.memory },
        ),
    )
    private val englishSuggestions by lazy { EnglishSuggestions(logic.english) { logic.predictor.englishEnabled } }
    private val keys = Channel<Pair<KeyAction, Long>>(Channel.UNLIMITED)
    val metrics = KeyMetrics()
    private var createdAt = 0L
    private val voice by lazy { VoiceInput(this) { currentInputConnection?.commitText(it, 1) } }

    override fun onCreate() {
        super.onCreate()
        createdAt = SystemClock.elapsedRealtimeNanos()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        deployer = RimeDeployer(this)
        active = this
        lifecycleScope.launch {
            // 先把引擎准备好，用户的第一个键不用等启动。
            withContext(RimeRuntime.dispatcher) { ensureSession() }
            for ((action, pressedAt) in keys) process(action, pressedAt)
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
            setContent { KeyboardView(ui, ::onAction, voice.status) }
        }
    }

    // 接了实体键盘时系统默认不显示软键盘；P0 一律显示（模拟器默认带实体键盘）。
    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        val password = info?.inputType?.let { isPassword(it) } ?: false
        ui = ui.copy(
            enterLabel = enterLabel(info),
            needsDeploy = !deployer.isUsable,
            chinese = if (password) false else ui.chinese,
            shift = ShiftState.OFF,
        )
        if (!restarting) send(KeyAction.Reset)
        isInputViewActive = true
        logic.calibration.reload()
        englishSuggestions.clear()
        // 联想表、英文词表在后台读；纠错、emoji 的设置在引擎线程上换。
        lifecycleScope.launch(Dispatchers.IO) { logic.prepare(deployer.paths.shared.takeIf { deployer.isUsable }) }
        lifecycleScope.launch(RimeRuntime.dispatcher) {
            // 07-6：常用词、常用语写成短语表（键盘刚弹出、还没开始打字时）；变了就重建会话，引擎重新读。
            if (writePhrases()) { session?.destroy(); session = null }
            controller.reloadConfig()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        isInputViewActive = false
        voice.release()
        send(KeyAction.Reset)
        logic.flush()
        writeMetrics()
        // onDestroy 里系统还会再调一次 onFinishInputView，那时已经 DESTROYED，不能再往回走。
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
        voice.destroy()
        if (active === this) active = null
        keys.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    /** 界面上的操作。只在主线程调用。 */
    fun onAction(action: UiAction) {
        when (action) {
            is UiAction.Key -> {
                val key = action.action
                if (!ui.chinese) return english(key)
                if (key is KeyAction.Letter && ui.shift == ShiftState.ONCE) ui = ui.copy(shift = ShiftState.OFF)
                send(key)
            }
            UiAction.Shift -> ui = ui.copy(shift = when (ui.shift) {
                ShiftState.OFF -> ShiftState.ONCE
                ShiftState.ONCE -> ShiftState.LOCKED
                ShiftState.LOCKED -> ShiftState.OFF
            })
            UiAction.ToggleLanguage -> {
                if (ui.chinese) send(KeyAction.CommitRaw)
                ui = ui.copy(chinese = !ui.chinese)
            }
            UiAction.MicDown -> voice.press()
            UiAction.MicUp -> voice.release()
            UiAction.OpenApp -> startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun send(action: KeyAction) {
        keys.trySend(action to SystemClock.elapsedRealtimeNanos())
    }

    /** 引擎线程上处理一个键，回主线程上屏。按键顺序靠 [keys] 保证。 */
    private suspend fun process(action: KeyAction, pressedAt: Long) {
        val (out, engineNs) = withContext(RimeRuntime.dispatcher) {
            val t0 = SystemClock.elapsedRealtimeNanos()
            val out = controller.handle(action)
            out to (SystemClock.elapsedRealtimeNanos() - t0)
        }
        apply(out)
        if (action is KeyAction.Reset) return
        val now = SystemClock.elapsedRealtimeNanos()
        metrics.record(engineNs, now - pressedAt)
        if (metrics.count % 50 == 0) writeMetrics()
        if (metrics.firstCandidatesNs == null && out.candidates.isNotEmpty()) {
            metrics.firstCandidatesNs = now - createdAt
            Log.i(TAG, "first candidates ${(now - createdAt) / 1_000_000} ms after service create")
        }
    }

    private fun apply(out: InputOutput) {
        val ic = currentInputConnection
        if (out.deleteBefore > 0) ic?.deleteSurroundingText(out.deleteBefore, 0)
        out.commit?.let { ic?.commitText(it, 1) }
        when (out.passthrough) {
            Passthrough.NONE -> {}
            Passthrough.DELETE -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            Passthrough.ENTER -> if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
        ui = ui.copy(preedit = out.preedit, candidates = out.candidates)
    }

    private fun english(key: KeyAction) {
        val ic = currentInputConnection ?: return
        when (key) {
            KeyAction.Space, KeyAction.Enter, is KeyAction.Punct -> englishSuggestions.learnCurrentWord(ic.getTextBeforeCursor(48, 0))
            else -> {}
        }
        // 点了补全或联想：换掉正在打的半个词，补上空格。
        if (key is KeyAction.Candidate) {
            val word = englishSuggestions.words.getOrNull(key.index) ?: return
            if (englishSuggestions.replaces > 0) ic.deleteSurroundingText(englishSuggestions.replaces, 0)
            ic.commitText("$word ", 1)
            logic.english.learn(word)
        }
        when (key) {
            is KeyAction.Letter -> {
                ic.commitText(key.char.toString(), 1)
                if (ui.shift == ShiftState.ONCE) ui = ui.copy(shift = ShiftState.OFF)
            }
            KeyAction.Backspace -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            KeyAction.Space -> ic.commitText(" ", 1)
            KeyAction.Enter -> if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            is KeyAction.Punct -> ic.commitText(key.english, 1)
            is KeyAction.Number -> ic.commitText(key.key, 1)
            else -> {}
        }
        ui = ui.copy(candidates = englishSuggestions.update(ic.getTextBeforeCursor(48, 0)))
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

    /** 常用词、常用语写成短语表（07-6），返回有没有变。只在引擎线程上调用。 */
    private fun writePhrases(): Boolean =
        runCatching { PhraseSync.write(deployer.paths.user, logic.settings.doublePinyin) }.getOrDefault(false)

    /** 纠错试打用的第二个会话（引擎线程上调用），不动用户正在打的那个。 */
    private fun createProbeSession(): RimeSession? {
        if (RimeRuntime.loadedVersion == null) return null
        return RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID)?.also { it.setOption("ascii_mode", false) }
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

    private fun isPassword(inputType: Int): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }

    private fun enterLabel(info: EditorInfo?): String {
        val options = info?.imeOptions ?: return "换行"
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return "换行"
        return when (options and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_GO -> "前往"
            EditorInfo.IME_ACTION_SEARCH -> "搜索"
            EditorInfo.IME_ACTION_SEND -> "发送"
            EditorInfo.IME_ACTION_NEXT -> "下一项"
            EditorInfo.IME_ACTION_DONE -> "完成"
            else -> "换行"
        }
    }

    @VisibleForTesting
    val uiState: KeyboardUiState get() = ui

    @VisibleForTesting
    var isInputViewActive = false
        private set

    companion object {
        private const val TAG = "EnclaveIme"
        const val METRICS_TAG = "EnclaveMetrics"

        fun metricsFile(context: android.content.Context) = File(context.filesDir, "metrics/keyboard.txt")

        /** 现在的输入法服务实例（同一进程里只有一个），仪器测试用。 */
        @VisibleForTesting
        @Volatile
        var active: EnclaveImeService? = null
            private set
    }
}

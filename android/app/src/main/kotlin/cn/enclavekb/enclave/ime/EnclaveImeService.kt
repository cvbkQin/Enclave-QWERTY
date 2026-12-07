package cn.enclavekb.enclave.ime

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * 输入法服务。Compose 要从视图树上找 LifecycleOwner 和 SavedStateRegistryOwner，
 * InputMethodService 自己没有，所以这里自己实现，并挂到输入法窗口的 decorView 上。
 * P0 骨架：键盘只会直接上屏字母；拼音（07-1 引擎）和完整键盘（07-2）接进来后替换 [KeyboardView]。
 */
class EnclaveImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val voice by lazy { VoiceInput(this) { currentInputConnection?.commitText(it, 1) } }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@EnclaveImeService)
            setViewTreeSavedStateRegistryOwner(this@EnclaveImeService)
            setContent {
                KeyboardView(
                    onText = { currentInputConnection?.commitText(it, 1) },
                    onDelete = { currentInputConnection?.deleteSurroundingText(1, 0) },
                    onEnter = {
                        if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                    },
                    voiceStatus = voice.status,
                    onMicPress = voice::press,
                    onMicRelease = voice::release,
                )
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        voice.release()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        super.onFinishInputView(finishingInput)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 键盘收起后（UI_HIDDEN 及以上）系统要内存时，把语音模型放掉。
        if (level >= TRIM_MEMORY_UI_HIDDEN) voice.trim()
    }

    override fun onDestroy() {
        voice.destroy()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }
}

package cn.enclavekb.enclave.ime

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/** 仪器测试用：一个占满屏的输入框，打开就聚焦、弹键盘。只在 debug 包里。 */
class ImeTestActivity : Activity() {
    lateinit var editText: EditText
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        editText = EditText(this)
        setContentView(editText)
        editText.requestFocus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        keyLog.add(if (hasFocus) "得焦点" else "失焦点")
        if (hasFocus) getSystemService(InputMethodManager::class.java).showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onResume() {
        super.onResume()
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    /** 记下到了这个窗口的按键（键盘的删除键走按键事件）：没人接的也记，测试失败时随信息报出来。 */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = super.dispatchKeyEvent(event)
        keyLog.add(
            KeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_") +
                (if (event.action == KeyEvent.ACTION_DOWN) "↓" else "↑") +
                (if (event.isCanceled) "取消" else "") + (if (handled) "" else "没人接"),
        )
        return handled
    }

    companion object {
        /** 仪器测试用：这个窗口收到的按键、窗口焦点变化（QuickPolishHostTest 查删除键有没有到输入框）。 */
        val keyLog: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

        /** 现在开着的那一个（测试里看输入框和窗口有没有焦点）。 */
        @Volatile
        var current: ImeTestActivity? = null
    }

    /** 测试里转屏、切深色以后键盘偶尔没自己弹出来（SHOW_IMPLICIT 会被系统忽略），再明确要一次。 */
    fun showKeyboard() {
        editText.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(editText, 0)
    }
}

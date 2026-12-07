package cn.enclavekb.enclave.ime

import android.app.Activity
import android.os.Bundle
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
        if (hasFocus) getSystemService(InputMethodManager::class.java).showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
    }

    /** 测试里转屏、切深色以后键盘偶尔没自己弹出来（SHOW_IMPLICIT 会被系统忽略），再明确要一次。 */
    fun showKeyboard() {
        editText.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(editText, 0)
    }
}

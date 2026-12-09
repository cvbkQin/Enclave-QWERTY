package cn.enclavekb.enclave.ime

import android.app.Activity
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/**
 * 仪器测试用：另一个进程里的输入框（manifest 里 android:process=":host"），像微信、短信那样，键盘读写输入框都走跨进程调用。只在 debug 包里。
 * 带 [EXTRA_RESTART]：输入框有字、没字切换时换回车键、重新连键盘（restartInput），像发送键跟着有没有字变的聊天框。
 * 输入框的 privateImeOptions 写 [MARKER]（重连的那种加 ":restart"），测试看键盘连上的是不是它。
 */
class ImeHostActivity : Activity() {
    private lateinit var editText: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val restart = intent.getBooleanExtra(EXTRA_RESTART, false)
        editText = EditText(this)
        editText.privateImeOptions = if (restart) "$MARKER:restart" else MARKER
        if (restart) {
            editText.addTextChangedListener(object : TextWatcher {
                private var empty = true
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val now = s.isNullOrEmpty()
                    if (now == empty) return
                    empty = now
                    editText.imeOptions = if (now) EditorInfo.IME_ACTION_NONE else EditorInfo.IME_ACTION_SEND
                    getSystemService(InputMethodManager::class.java).restartInput(editText)
                }
            })
        }
        setContentView(editText)
        editText.requestFocus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) getSystemService(InputMethodManager::class.java).showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
    }

    companion object {
        const val MARKER = "cn.enclavekb.enclave.test.host"
        const val EXTRA_RESTART = "restart"
    }
}

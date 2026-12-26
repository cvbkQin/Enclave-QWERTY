package cn.enclavekb.enclave.ime

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.PlatformImeOptions

/**
 * 仪器测试用：App 自己那种 Compose 输入框（首次设置「试一试」、各页的搜索框都是 OutlinedTextField），和键盘同一个进程。只在 debug 包里。
 * privateImeOptions 写 [MARKER]，测试看键盘连上的是不是它。
 */
class ComposeHostActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var text by remember { mutableStateOf("") }
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus),
                keyboardOptions = KeyboardOptions(platformImeOptions = PlatformImeOptions(MARKER)),
            )
            LaunchedEffect(Unit) {
                focus.requestFocus()
                keyboard?.show()
            }
        }
    }

    companion object {
        const val MARKER = "cn.enclavekb.enclave.test.compose"
    }
}

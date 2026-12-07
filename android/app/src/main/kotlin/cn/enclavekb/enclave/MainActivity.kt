package cn.enclavekb.enclave

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** P0 的主 App：引导启用输入法，带一个试打框。词库部署、语音模型、测量数据后面加在这里。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    SetupScreen(
                        onOpenImeSettings = {
                            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                        },
                        onPickIme = {
                            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
                        },
                    )
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun SetupScreen(onOpenImeSettings: () -> Unit, onPickIme: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("飞地输入法 安卓版（技术验证）", style = MaterialTheme.typography.headlineSmall)
        Text("1. 在系统设置里打开「飞地输入法」。\n2. 切换到飞地输入法。\n3. 在下面的框里试着打字。")
        Button(onClick = onOpenImeSettings, modifier = Modifier.fillMaxWidth()) { Text("打开输入法设置") }
        Button(onClick = onPickIme, modifier = Modifier.fillMaxWidth()) { Text("切换输入法") }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("试打") },
        )
        VoiceSetupSection()
    }
}

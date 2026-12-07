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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import cn.enclavekb.enclave.ime.EnclaveImeService
import cn.enclavekb.enclave.rime.RimeDeployer
import kotlinx.coroutines.launch

/** P0 的主 App：首次启动部署词库，引导启用输入法，带一个试打框，显示按键耗时。 */
class MainActivity : ComponentActivity() {
    private lateinit var deployer: RimeDeployer
    private var metricsText by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deployer = RimeDeployer(this)
        // 首次启动、或装了带新词库的版本（data_version.txt 变了）时部署。
        lifecycleScope.launch { deployer.deployIfNeeded() }
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    val state by RimeDeployer.state.collectAsState()
                    SetupScreen(
                        deploy = deployText(state),
                        deploying = state is RimeDeployer.State.Copying || state is RimeDeployer.State.Building,
                        progress = (state as? RimeDeployer.State.Copying)?.let { it.done.toFloat() / it.total.coerceAtLeast(1) },
                        metrics = metricsText,
                        onRedeploy = { lifecycleScope.launch { deployer.deploy() } },
                        onRefreshMetrics = ::refreshMetrics,
                        onOpenImeSettings = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                        onPickIme = { getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshMetrics()
    }

    private fun refreshMetrics() {
        val file = EnclaveImeService.metricsFile(this)
        metricsText = if (file.exists()) file.readText().trim() else "还没有数据：切到飞地输入法打几个字，收起键盘后回来看。"
    }

    private fun deployText(state: RimeDeployer.State): String = when (state) {
        RimeDeployer.State.Idle ->
            if (deployer.isDeployed) "词库已部署（${deployer.deployedVersion}${deployer.lastDeployMillis?.let { "，用时 $it ms" } ?: ""}）"
            else "词库还没部署"
        is RimeDeployer.State.Copying -> "正在拷贝词库文件 ${state.done}/${state.total}…"
        RimeDeployer.State.Building -> "正在部署词库…"
        is RimeDeployer.State.Done -> "词库已部署（${state.version}，用时 ${state.millis} ms）"
        is RimeDeployer.State.Failed -> "部署失败：${state.message}"
    }
}

@Composable
private fun SetupScreen(
    deploy: String,
    deploying: Boolean,
    progress: Float?,
    metrics: String,
    onRedeploy: () -> Unit,
    onRefreshMetrics: () -> Unit,
    onOpenImeSettings: () -> Unit,
    onPickIme: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("飞地输入法 安卓版（技术验证）", style = MaterialTheme.typography.headlineSmall)
        Text(deploy)
        if (deploying) {
            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        OutlinedButton(onClick = onRedeploy, enabled = !deploying, modifier = Modifier.fillMaxWidth()) { Text("重新部署") }
        Text("1. 在系统设置里打开「飞地输入法」。\n2. 切换到飞地输入法。\n3. 在下面的框里试着打字。")
        Button(onClick = onOpenImeSettings, modifier = Modifier.fillMaxWidth()) { Text("打开输入法设置") }
        Button(onClick = onPickIme, modifier = Modifier.fillMaxWidth()) { Text("切换输入法") }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("试打") },
        )
        Text("按键耗时", style = MaterialTheme.typography.titleMedium)
        Text(metrics)
        OutlinedButton(onClick = onRefreshMetrics, modifier = Modifier.fillMaxWidth()) { Text("刷新耗时") }
        VoiceSetupSection()
    }
}

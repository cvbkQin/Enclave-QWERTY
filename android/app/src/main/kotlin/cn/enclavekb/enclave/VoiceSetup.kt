package cn.enclavekb.enclave

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.voice.ModelInstaller
import cn.enclavekb.enclave.voice.SenseVoiceModel
import cn.enclavekb.enclave.voice.VoiceRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主 App 里的语音输入设置（07-3，P0 占位样式）：麦克风权限、本地识别模型的下载 / 导入 / 删除。
 * 输入法服务弹不了权限框，所以权限在这里申请。
 */
@Composable
fun VoiceSetupSection() {
    val context = LocalContext.current
    val filesDir = context.filesDir
    val scope = rememberCoroutineScope()
    var hasMic by remember { mutableStateOf(VoiceRecorder.hasPermission(context)) }
    var installed by remember { mutableStateOf(SenseVoiceModel.isInstalled(filesDir)) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var status by remember { mutableStateOf("") }
    val installer = remember { ModelInstaller(filesDir) }
    DisposableEffect(Unit) { onDispose { installer.cancelled = true } }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMic = it }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            status = "正在导入并校验…"
            val names = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        installer.import(uri.toString()) { context.contentResolver.openInputStream(uri)!! }
                    }.getOrNull()
                }
            }
            installed = SenseVoiceModel.isInstalled(filesDir)
            status = when {
                installed -> "导入完成"
                names.isEmpty() -> "选的文件不是这个模型（sha256 对不上）"
                else -> "已导入 ${names.joinToString("、")}，还缺：" +
                    SenseVoiceModel.files.map { it.name }.filterNot { java.io.File(SenseVoiceModel.dir(filesDir), it).isFile }.joinToString("、")
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("语音输入（本地识别）", style = MaterialTheme.typography.titleMedium)
        Text(
            "在键盘上按住麦克风键说话，松开后在手机上识别成文字，录音不出手机、不连我们的服务器。" +
                "需要先下载约 ${SenseVoiceModel.totalSize / 1_000_000} MB 的识别模型（SenseVoice）。",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (hasMic) {
            Text("麦克风：已允许")
        } else {
            Button(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }, modifier = Modifier.fillMaxWidth()) {
                Text("允许使用麦克风")
            }
        }
        Text(if (installed) "识别模型：已就绪" else "识别模型：未安装")
        progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        if (!installed) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = progress == null,
                    onClick = {
                        scope.launch {
                            progress = 0f
                            status = "正在下载…"
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    installer.download { _, done, total ->
                                        if (total > 0) {
                                            progress = done.toFloat() / total
                                            status = "正在下载：${done / 1_000_000} / ${total / 1_000_000} MB"
                                        }
                                    }
                                }
                            }
                            progress = null
                            installed = SenseVoiceModel.isInstalled(filesDir)
                            status = result.fold({ "下载完成" }, { e ->
                                when (e) {
                                    is ModelInstaller.CancelledException -> "下载已暂停，再点「下载模型」会接着下"
                                    is ModelInstaller.NoSpaceException -> "${e.message}。清理一些空间后再点「下载模型」"
                                    else -> "下载没完成：${e.message}\n" +
                                        "已下的部分会保留，再点「下载模型」接着下。一直下不了的话，可以换个网络（比如 Wi-Fi），" +
                                        "或者用电脑下载后点「从手机导入」（做法见下面）。"
                                }
                            })
                        }
                    },
                ) { Text("下载模型") }
                OutlinedButton(enabled = progress == null, onClick = { pickFiles.launch(arrayOf("*/*")) }) {
                    Text("从手机导入")
                }
            }
            Text(
                "从手机导入：用浏览器或电脑打开 hf-mirror.com/csukuangfj/${SenseVoiceModel.NAME}/tree/main" +
                    "（国外网络用 huggingface.co，路径相同），下载 model.int8.onnx 和 tokens.txt 两个文件，" +
                    "放到手机上，点「从手机导入」两个一起选。文件名不用改，App 会按校验值认文件。",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            OutlinedButton(onClick = {
                installer.delete()
                installed = false
                status = "已删除"
            }) { Text("删除模型") }
        }
    }
}

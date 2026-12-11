package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.CloudVoiceConfig
import cn.enclavekb.enclave.ai.CloudVoiceProvider
import cn.enclavekb.enclave.ai.CloudVoiceSettings
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ui.ActionRow
import cn.enclavekb.enclave.ui.CardText
import cn.enclavekb.enclave.ui.Group
import cn.enclavekb.enclave.ui.RowDivider
import cn.enclavekb.enclave.ui.Segmented
import cn.enclavekb.enclave.ui.SegmentedRow

/**
 * 语音页里的「识别方式」（07-8，安卓专有）：本地（默认，录音不出手机）或云端（录音发到用户自己选的服务商，用用户自己的 Key）。
 * 选云端要先确认发往的地址（按地址记，换服务商或地址再问一次）；没同意或没填 Key 时照样用本地。
 */
@Composable
fun CloudVoiceSection() {
    val store = AiServices.store
    var cloud by remember { mutableStateOf(CloudVoiceSettings.wantsCloud(store)) }
    var confirm by remember { mutableStateOf(false) }
    val saved = remember { CloudVoiceSettings.config(store) }
    var provider by remember { mutableStateOf(saved.provider) }
    var baseURL by remember { mutableStateOf(saved.baseURL) }
    var model by remember { mutableStateOf(saved.model) }
    var key by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(AiServices.secrets.get(KeyAccounts.VOICE) != null) }
    var status by remember { mutableStateOf<String?>(null) }

    Group(
        header = L("识别方式", "Recognition", "認識方法"),
        footer = if (cloud) L(
            "云端：按住说话的录音会发送到你填的服务商地址，由它识别后返回文字；用你自己的 Key，无第三方中转，飞地输入法收不到录音。没填 Key 时仍用本地识别。",
            "Cloud: your recording is sent to the provider you set, which returns the text. Uses your own key with no third-party relay; Enclave never receives your audio. Without a key, on-device recognition is used.",
            "クラウド：録音は設定したサービスに送られ、文字にして返されます。自分のキーを使い、第三者の中継はなく、Enclave が録音を受け取ることはありません。キーがない場合は端末内で認識します。",
        ) + (if (cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed()) "" else L(
            "\n还没同意隐私政策，现在仍用本地识别。",
            "\nYou haven't agreed to the Privacy Policy yet, so on-device recognition is used for now.",
            "\nプライバシーポリシーにまだ同意していないため、今は端末内で認識します。",
        )) else L("本地：录音只在这台手机上识别，不联网。", "On-device: recordings are recognized on this phone, offline.", "端末内：録音はこの端末で認識し、通信しません。"),
    ) {
        SegmentedRow(null) {
            Segmented(listOf(false, true), cloud, { if (it) L("云端", "Cloud", "クラウド") else L("本地", "On-device", "端末内") }) {
                if (it && !cloud) {
                    CloudVoiceSettings.save(store, CloudVoiceConfig(provider, baseURL, model))
                    if (CloudVoiceSettings.isConsented(store, CloudVoiceSettings.config(store))) {
                        CloudVoiceSettings.setCloud(store, true)
                        cloud = true
                    } else confirm = true
                }
                else if (!it) {
                    CloudVoiceSettings.setCloud(store, false)
                    cloud = false
                }
            }
        }
        if (cloud) {
            RowDivider()
            SegmentedRow(L("服务商", "Provider", "サービス")) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CloudVoiceProvider.entries.forEach { p ->
                        cn.enclavekb.enclave.ui.CheckRow(p.title, p == provider) {
                            provider = p
                            baseURL = ""
                            model = ""
                        }
                    }
                }
            }
            RowDivider()
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(baseURL, { baseURL = it }, Modifier.fillMaxWidth(), label = { Text(L("地址", "URL", "URL")) },
                    placeholder = { Text(provider.defaultBaseURL) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text(L("模型", "Model", "モデル")) },
                    placeholder = { Text(provider.defaultModel) }, singleLine = true)
                OutlinedTextField(
                    key, { key = it }, Modifier.fillMaxWidth(), label = { Text("API Key") },
                    placeholder = { Text(if (hasKey) L("已保存", "Saved", "保存済み") else L("粘贴你自己的 Key", "Paste your own key", "自分のキーを貼り付け")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                )
            }
            status?.let {
                RowDivider()
                CardText(it)
            }
            RowDivider()
            ActionRow(L("保存", "Save", "保存")) {
                CloudVoiceSettings.save(store, CloudVoiceConfig(provider, baseURL, model))
                if (key.isNotBlank()) AiServices.secrets.set(KeyAccounts.VOICE, key.trim())
                key = ""
                hasKey = AiServices.secrets.get(KeyAccounts.VOICE) != null
                // 换了服务商或地址：先确认发往新地址；同意了才算用上云端（之前这里先写「已保存，就用云端识别」，没同意时其实还是本地）。
                if (!CloudVoiceSettings.isConsented(store, CloudVoiceSettings.config(store))) {
                    status = null
                    confirm = true
                } else status = savedStatus(hasKey)
            }
            if (hasKey) {
                RowDivider()
                ActionRow(L("删除这台手机上的 Key", "Delete Key from This Phone", "この端末のキーを削除"), destructive = true) {
                    AiServices.secrets.set(KeyAccounts.VOICE, null)
                    hasKey = false
                    status = L("已删除，改用本地识别", "Deleted. Using on-device recognition.", "削除しました。端末内で認識します")
                }
            }
        }
    }

    if (confirm) {
        val notAgreed = {
            confirm = false
            status = L("没有同意，暂时仍用本地识别", "Not agreed. Using on-device recognition for now.", "同意されていないため、端末内で認識します")
        }
        AlertDialog(
            onDismissRequest = notAgreed,
            title = { Text(L("改用云端识别？", "Use cloud recognition?", "クラウド認識を使いますか？")) },
            text = {
                val endpoint = CloudVoiceSettings.endpoint(CloudVoiceSettings.config(store))
                Text(L(
                    "按住说话的录音会发送到 $endpoint（${provider.title}），由它识别后返回文字。用你自己的 Key，无第三方中转，飞地输入法收不到录音。换服务商或地址时会再问你。",
                    "Your voice recordings will be sent to $endpoint (${provider.title}) to be turned into text. Uses your own key with no third-party relay; Enclave never receives your audio. You'll be asked again if you change the provider or URL.",
                    "録音は $endpoint（${provider.title}）に送られ、文字にして返されます。自分のキーを使い、第三者の中継はなく、Enclave が録音を受け取ることはありません。サービスや URL を変えると再度確認します。",
                ))
            },
            confirmButton = {
                TextButton(onClick = {
                    CloudVoiceSettings.grant(store, CloudVoiceSettings.config(store))
                    CloudVoiceSettings.setCloud(store, true)
                    cloud = true
                    confirm = false
                    status = savedStatus(hasKey)
                }) { Text(L("同意并使用", "Agree", "同意して使う")) }
            },
            dismissButton = {
                TextButton(onClick = notAgreed) { Text(L("取消", "Cancel", "キャンセル")) }
            },
        )
    }
}

/** 保存（并同意发往的地址）之后那一行：有 Key 就用云端，没 Key 仍用本地。 */
private fun savedStatus(hasKey: Boolean) =
    if (hasKey) L("已保存，按住麦克风键说话就用云端识别", "Saved. Voice input now uses the cloud.", "保存しました。音声入力はクラウドで認識します")
    else L("已保存；还没填 Key，暂时仍用本地识别", "Saved. No key yet, so on-device recognition is still used.", "保存しました。キーがないため端末内で認識します")

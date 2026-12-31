package cn.enclavekb.enclave.aiapp

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import cn.enclavekb.enclave.ai.Withdrawal
import cn.enclavekb.enclave.settings.SendAccess
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.settings.PrivacyConsent

/**
 * 没同意隐私政策前 App 不发 AI 请求（iOS 各页的 needsPrivacy，05 隐私政策：同意前不主动联网）：
 * 测试连接、拉取模型、联网测试都先看 [allows]，没同意弹 [AiPrivacyAlert]。
 */
object AiPrivacy {
    var prompt by mutableStateOf(false)

    /** 同意了返回 true；没同意弹提示框，返回 false。 */
    var unavailable by mutableStateOf(false)
    fun allows(): Boolean {
        if (SendAccess.policy.state.value.step != Withdrawal.Step.IDLE ||
            PrivacyConsent.isAgreed() && SendAccess.ai.state.value.step != Withdrawal.Step.IDLE) {
            unavailable = true
            return false
        }
        return PrivacyConsent.isAgreed().also { if (!it) prompt = true }
    }
}

/** 「用 AI 之前，先同意隐私政策」提示框（iOS 文案）。AppRoot 放一个，「阅读并同意」进隐私说明页。 */
@Composable
fun AiPrivacyAlert(onReadAndAgree: () -> Unit) {
    if (AiPrivacy.unavailable) {
        val dismiss = { AiPrivacy.unavailable = false }
        AlertDialog(onDismissRequest = dismiss, text = { Text(WithdrawalCopy.unavailable) },
            confirmButton = { TextButton(onClick = dismiss) { Text(WithdrawalCopy.cancel) } })
        return
    }
    if (!AiPrivacy.prompt) return
    val close = { AiPrivacy.prompt = false }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(L("用 AI 之前，先同意隐私政策", "Agree to the Privacy Policy to use AI", "AI を使う前にプライバシーポリシーに同意してください")) },
        text = { Text(L("同意后才能测试接口和使用 AI。拼音输入不受影响。", "Agree first to test the API and use AI. Pinyin input still works.", "同意すると API のテストと AI が使えます。ピンイン入力はそのまま使えます。")) },
        confirmButton = { TextButton(onClick = { close(); onReadAndAgree() }) { Text(L("阅读并同意", "Read and Agree", "読んで同意する")) } },
        dismissButton = { TextButton(onClick = close) { Text(L("取消", "Cancel", "キャンセル")) } },
    )
}

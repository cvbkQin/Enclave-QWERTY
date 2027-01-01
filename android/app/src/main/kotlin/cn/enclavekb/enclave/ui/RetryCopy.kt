package cn.enclavekb.enclave.ui

import cn.enclavekb.enclave.ai.L

internal object RetryCopy {
    val waiting get() = L(
        "等待重试",
        "Waiting to retry",
        "再試行待ち",
    )
    fun countdown(s: Int, i: Int) = L(
        "网络中断，${s} 秒后重试（第 ${i} 次，共 3 次）。",
        "Connection lost. Retrying in ${s} s (attempt ${i} of 3).",
        "接続が切れました。${s} 秒後に再試行します（全 3 回中 ${i} 回目）。",
    )
    fun retry(i: Int) = L(
        "正在重试（第 ${i} 次，共 3 次）",
        "Retrying (${i} of 3)",
        "再試行中（全 3 回中 ${i} 回目）",
    )
    val exhausted get() = L(
        "自动重试 3 次仍未成功。",
        "All 3 automatic retries failed.",
        "自動で 3 回再試行しましたが、失敗しました。",
    )
}

package cn.enclavekb.enclave.ui

import cn.enclavekb.enclave.ai.L

internal object BatchCopy {
    val queued get() = L(
        "等待下载",
        "Queued",
        "ダウンロード待ち",
    )
    fun progress(i: Int, n: Int) = L(
        "正在下载第 ${i} 个，共 ${n} 个。",
        "Downloading ${i} of ${n}.",
        "全 ${n} 件中 ${i} 件目をダウンロード中です。",
    )
    val cancel get() = L(
        "取消本批",
        "Cancel batch",
        "一括ダウンロードを中止",
    )
    val warning get() = L(
        "取消会停止本批下载，保留已完成的词库。",
        "Canceling stops this batch and keeps completed dictionaries.",
        "この一括ダウンロードを中止しても、完了した辞書は残ります。",
    )
    val failed get() = L(
        "本批已停止，已完成的词库已保留。",
        "Batch stopped. Completed dictionaries were kept.",
        "一括ダウンロードを停止しました。完了した辞書は残っています。",
    )
    val cancelled get() = L(
        "已取消本批下载。",
        "Batch canceled.",
        "一括ダウンロードを中止しました。",
    )
}

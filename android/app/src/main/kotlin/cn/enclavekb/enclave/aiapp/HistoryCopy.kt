package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.L

internal object HistoryCopy {
    val all get() = L(
        "全部",
        "All",
        "すべて",
    )
    val used get() = L(
        "只看用过的",
        "Used only",
        "使用済みのみ",
    )
    val more get() = L(
        "加载更多",
        "Load more",
        "さらに読み込む",
    )
    val search get() = L(
        "联网搜索",
        "Web search",
        "ウェブ検索",
    )
    val result get() = L(
        "生成结果",
        "Result generated",
        "生成完了",
    )
    fun seconds(seconds: String) = L(
        "${seconds} 秒",
        "${seconds} s",
        "${seconds} 秒",
    )
    val replaced get() = L(
        "替换了输入框",
        "Replaced the text",
        "入力欄を置き換え",
    )
    val inserted get() = L(
        "插入到光标处",
        "Inserted at the cursor",
        "カーソル位置に挿入",
    )
}

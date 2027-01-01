package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.L

internal object ModelCopy {
    val search get() = L(
        "搜索模型名称",
        "Search model names",
        "モデル名を検索",
    )
    val clear get() = L(
        "清空搜索",
        "Clear search",
        "検索をクリア",
    )
    fun count(n: Int) = L(
        "${n} 个匹配结果",
        "${n} matches",
        "${n} 件一致",
    )
    val single get() = L(
        "1 个匹配结果",
        "1 match",
        "1 件一致",
    )
    val none get() = L(
        "没有匹配的模型",
        "No matching models",
        "一致するモデルがありません",
    )
    val select get() = L(
        "选择",
        "Select",
        "選択",
    )
    val manual get() = L(
        "手动输入",
        "Enter manually",
        "手入力",
    )
    val temperatureError get() = L(
        "请输入 0 至 1.5 之间的数，步长为 0.1。",
        "Enter a value from 0 to 1.5 in steps of 0.1.",
        "0 から 1.5 まで、0.1 刻みで入力してください。",
    )
    val fixed get() = L(
        "此模型使用固定温度。",
        "This model uses a fixed temperature.",
        "このモデルの温度は固定です。",
    )
    val maximum get() = L(
        "最大输出",
        "Max output",
        "最大出力",
    )
    val range get() = L(
        "256 至 8192 个 token，每次调整 256。",
        "256 to 8192 tokens, in steps of 256.",
        "256〜8192 トークンの範囲で、256 ずつ調整できます。",
    )
    val tokenError get() = L(
        "请输入 256 至 8192 之间的 256 的倍数。",
        "Enter a multiple of 256 between 256 and 8192.",
        "256〜8192 の範囲で 256 の倍数を入力してください。",
    )
    val minus get() = L(
        "减少 256 个 token",
        "Decrease by 256 tokens",
        "256 トークン減らす",
    )
    val plus get() = L(
        "增加 256 个 token",
        "Increase by 256 tokens",
        "256 トークン増やす",
    )
    val minimumAnswer get() = L(
        "此独立问答接口实际至少使用 4096 个 token 的输出上限。",
        "The output limit for this separate Q&A API is at least 4096 tokens.",
        "この個別の質問用 API では出力上限が最低 4096 トークンになります。",
    )
}

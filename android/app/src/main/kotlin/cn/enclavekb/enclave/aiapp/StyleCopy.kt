package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.L

internal object StyleCopy {
    val reorder get() = L(
        "调整顺序",
        "Reorder",
        "並べ替え",
    )
    val up get() = L(
        "上移",
        "Move up",
        "上へ",
    )
    val down get() = L(
        "下移",
        "Move down",
        "下へ",
    )
    val done get() = L(
        "完成",
        "Done",
        "完了",
    )
    fun week(n: Int) = L(
        "本周 ${n} 次",
        "This week · ${n}",
        "今週 ${n} 回",
    )
    fun position(name: String, i: Int, n: Int) = L(
        "${name}，第 ${i} 项，共 ${n} 项",
        "${name}, ${i} of ${n}",
        "${name}、全 ${n} 件中 ${i} 番目",
    )
    val failed get() = L(
        "顺序未保存，请重试。",
        "Order not saved. Try again.",
        "順番を保存できませんでした。もう一度お試しください。",
    )
    val reset get() = L(
        "恢复这条的默认内容",
        "Restore default text",
        "元の内容に戻す",
    )
    val resetNote get() = L(
        "只替换当前提示词，保存后生效。",
        "Only this prompt will change when you save.",
        "このプロンプトだけが変わります。保存すると反映されます。",
    )
    val missing get() = L(
        "删掉的预设",
        "Deleted presets",
        "削除したプリセット",
    )
    val restore get() = L(
        "加回",
        "Restore",
        "戻す",
    )
    val restoreNote get() = L(
        "加回原组末尾，保留自定义风格。",
        "Restored presets go to the end of their original group. Custom styles are kept.",
        "元のグループの末尾に戻ります。自作のスタイルは残ります。",
    )
    val restoreError get() = L(
        "未能加回，请重试。",
        "Couldn’t restore this preset. Try again.",
        "プリセットを戻せませんでした。もう一度お試しください。",
    )
}

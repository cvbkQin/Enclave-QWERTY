package cn.enclavekb.enclave.ime.keyboard

import cn.enclavekb.enclave.ai.L

internal object PartsCopy {
    val action get() = L("拆字输入", "Find a character by its parts", "部品の読みで漢字を探す")
    val mark get() = L("拆", "拆", "拆")
    val title get() = L("拆字", "Parts", "部品")
    val hint get() = L("依次输入部件拼音", "Type each part in pinyin", "部品のピンインを順に入力")
    val example get() = L("例如　金 + 金 + 金 → 鑫　546 546 546", "Try 金 + 金 + 金 → 鑫　546 546 546", "例　金 + 金 + 金 → 鑫　546 546 546")
    val choose get() = L("选部件", "Parts", "部品選択")
    val split get() = L("分隔", "Split", "区切る")
    val reset get() = L("重输", "Reset", "入力し直す")
    val exit get() = L("退出", "Exit", "終了")
    fun chooseN(n: Int) = L("选第 ${n} 个部件", "Choose part ${n}", "${n} 番目の部品を選択")
    val sound get() = L("读音", "Sound", "読み")
    val back get() = L("返回键盘", "Keyboard", "キーボード")
    val clear get() = L("清除筛选", "Clear filters", "絞り込み解除")
    val noResult get() = L("暂无匹配字，继续输入或按退格修改", "No match. Keep typing or delete a key.", "該当なし。入力を続けるか、削除して修正")
    fun deselected(part: String) = L("已取消选择$part", "Deselected $part", "${part} の選択を解除しました")
    val empty get() = L("暂无匹配字", "No match", "該当なし")
}

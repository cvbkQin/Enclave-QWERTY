package cn.enclavekb.enclave.words

import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import java.time.LocalDate

/** 只给 debug 包的截图脚本（enclave.demoWords）：放几个常用词、常用语和本周上屏次数，截「有内容」的常用词、常用语页。 */
object WordDemo {
    suspend fun seed() {
        val words = listOf(
            CommonWord("有限公司", "you xian gong si", "yxgs"),
            CommonWord("飞地输入法", "fei di shu ru fa", "fd"),
            CommonWord("张伟", "zhang wei"),
            CommonWord("深度求索", "shen du qiu suo", source = CommonWord.SOURCE_IMPORTED),
            CommonWord("通义千问", "tong yi qian wen", source = CommonWord.SOURCE_IMPORTED),
        )
        val phrases = listOf(
            KeyboardPhrase("example@enclavekb.cn", title = "邮箱", shortcut = "yx"),
            KeyboardPhrase("北京市海淀区中关村大街 1 号\n邮编 100080", title = "公司地址", shortcut = "gsdz"),
            KeyboardPhrase("我在开会，稍后回复"),
        )
        WordStore.replaceAll(words, phrases)
        val today = LocalDate.now()
        var days = WordUsage.Days.decode(null)
        repeat(6) { days = WordUsage.Days.add(days, today, listOf(WordUsage.COMMIT, WordUsage.wordKey("有限公司"))) }
        repeat(3) { days = WordUsage.Days.add(days, today.minusDays(2), listOf(WordUsage.COMMIT, WordUsage.wordKey("飞地输入法"))) }
        days = WordUsage.Days.add(days, today.minusDays(1), listOf(WordUsage.COMMIT, WordUsage.wordKey("张伟")))
        Prefs.edit { it[PrefKeys.wordUsageDaily] = WordUsage.Days.encode(days) }
    }
}

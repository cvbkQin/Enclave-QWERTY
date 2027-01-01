package cn.enclavekb.enclave.logic.engine

/**
 * 九宫格组字时显示、回车上屏的拼写，和系统九宫格一样只有按了的键（按一下 4 是 g，不是 gao）。照 iOS Shared/NineKeySpelling.swift（bug #60，PR #261）。
 * 原来拼音行显示的、回车（「确认」）、切中英、收起键盘时上屏的都是首选的整拼：划 GHI 选 G 再确认，上屏成「gao」。
 * 纯函数（NineKeySpellingTest）；键盘拼音行最左边的拼音（KeyboardModel.shownPinyin）和引擎的上屏（[ComposingEngine.commitComposition]）都用它。
 */
object NineKeySpelling {
    /**
     * 九宫格的拼写（首选词的整拼，比如按了 4 是「gao」）截成真正按了的键：每个数字键配一个字母，补全出来的字母不要。
     * 分段选过的字（汉字）原样留着，它们用掉的键从 from（最后一个分段的结束位置）往后算；选过的拼音、划出来的字母（raw 里的字母）照抄。
     */
    fun typed(composition: String, raw: String, from: Int): String {
        val keys = raw.lowercase()
        val start = from.coerceIn(0, keys.length)
        var p = start
        val out = StringBuilder()
        for (c in composition) {
            if (c.code < 128 && c.isLetter()) {
                val lower = c.lowercaseChar()
                if (p >= keys.length) continue
                if (keys[p] == '\'') p += 1
                if (p >= keys.length) continue
                if (keys[p] == lower || (keys[p].isDigit() && digitOf(lower) == keys[p])) {
                    out.append(c)
                    p += 1
                }
                // 不对上就是补全出来的字母：不写，等下一个音节。
            } else if (c == ' ' || c == '\'') {
                if (p < keys.length && keys[p] == '\'') p += 1
                val last = out.lastOrNull()
                if (p < keys.length && last != null && last != ' ' && last != '\'') out.append(c)
            } else {
                out.append(c)
            }
        }
        // 对不上的键（拼写和按键不一致，不该出现）：别把按了的吞掉，退回原来的拼写。
        val typedLetters = keys.substring(start).count { it != '\'' }
        val shownLetters = out.count { it.code < 128 && it.isLetter() }
        return if (shownLetters == typedLetters) out.toString().trim(' ') else composition
    }

    /** 回车上屏的样子：显示的拼写去掉音节间的空格和分隔符（ni hao → nihao）。 */
    fun committed(composition: String, raw: String, from: Int): String =
        typed(composition, raw, from).filter { it != ' ' && it != '\'' }

    private fun digitOf(letter: Char): Char? = when (letter) {
        in 'a'..'c' -> '2'
        in 'd'..'f' -> '3'
        in 'g'..'i' -> '4'
        in 'j'..'l' -> '5'
        in 'm'..'o' -> '6'
        in 'p'..'s' -> '7'
        in 't'..'v' -> '8'
        in 'w'..'z' -> '9'
        else -> null
    }
}

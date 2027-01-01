package cn.enclavekb.enclave.logic.pinyin

/**
 * 模糊拼音，对应 iOS 的 Shared/FuzzyPinyin.swift：每组是一对能互相代替的拼写，部署词库时写进方案的 speller/algebra 生效。
 */
enum class FuzzyPinyin(val id: String, val title: String) {
    ZH("zh", "z = zh"),
    CH("ch", "c = ch"),
    SH("sh", "s = sh"),
    NL("nl", "n = l"),
    LR("lr", "l = r"),
    FH("fh", "f = h"),
    ANG("ang", "an = ang"),
    ENG("eng", "en = eng"),
    ING("ing", "in = ing"),
    IANG("iang", "ian = iang"),
    UANG("uang", "uan = uang");

    /** 拼写运算规则，双向派生。an = ang 不碰 ian / uan，那两组单独开。 */
    val rules: List<String>
        get() = when (this) {
            ZH -> listOf("derive/^zh/z/", "derive/^z([^h])/zh$1/")
            CH -> listOf("derive/^ch/c/", "derive/^c([^h])/ch$1/")
            SH -> listOf("derive/^sh/s/", "derive/^s([^h])/sh$1/")
            NL -> listOf("derive/^n([^g]|$)/l$1/", "derive/^l/n/")
            LR -> listOf("derive/^l/r/", "derive/^r/l/")
            FH -> listOf("derive/^f/h/", "derive/^h/f/")
            ANG -> listOf("derive/^([^iu]*)an$/$1ang/", "derive/^([^iu]*)ang$/$1an/")
            ENG -> listOf("derive/en$/eng/", "derive/eng$/en/")
            ING -> listOf("derive/in$/ing/", "derive/ing$/in/")
            IANG -> listOf("derive/ian$/iang/", "derive/iang$/ian/")
            UANG -> listOf("derive/uan$/uang/", "derive/uang$/uan/")
        }

    /** 快速选择（名字由设置页按 iOS 的文字做成字符串资源）。 */
    enum class Preset(val groups: Set<FuzzyPinyin>) {
        OFF(emptySet()),
        RETROFLEX(setOf(ZH, CH, SH)),
        NASAL(setOf(ANG, ENG, ING, IANG, UANG)),
        SOUTHERN(setOf(ZH, CH, SH, NL, FH, ENG, ING)),
    }

    companion object {
        val initials = listOf(ZH, CH, SH, NL, LR, FH)
        val finals = listOf(ANG, ENG, ING, IANG, UANG)

        fun fromId(id: String): FuzzyPinyin? = entries.firstOrNull { it.id == id }

        /** 写进已部署版本号的后缀；模糊音变了，键盘就知道要重新加载。 */
        fun versionTag(groups: Set<FuzzyPinyin>): String =
            if (groups.isEmpty()) "" else "+fuzzy:" + entries.filter { it in groups }.joinToString(",") { it.id }

        /** 把规则插到方案 speller/algebra 列表最前面（九宫格要在数字映射之前派生）。找不到就原样返回。 */
        fun patchSchema(text: String, groups: Set<FuzzyPinyin>): String {
            if (groups.isEmpty()) return text
            val speller = text.indexOf("\nspeller:\n")
            if (speller < 0) return text
            val algebra = text.indexOf("\n  algebra:\n", speller + "\nspeller:\n".length)
            if (algebra < 0) return text
            val at = algebra + "\n  algebra:\n".length
            val lines = entries.filter { it in groups }.flatMap { it.rules }.joinToString("") { "    - $it\n" }
            return text.substring(0, at) + "    # Enclave 模糊拼音\n" + lines + text.substring(at)
        }
    }
}

/**
 * 部署时对方案文件的改动（iOS 的 App/RimeDeployer.swift 里那几步）：先双拼（全键盘整段换掉拼写规则），
 * 再模糊拼音（插在最前，两个方案都改）。版本号带上这些后缀，键盘看到版本变了就重新加载。
 */
data class SchemaOptions(
    val fuzzy: Set<FuzzyPinyin> = emptySet(),
    val doublePinyin: DoublePinyin? = null,
    val doublePinyinMixFull: Boolean = false,
) {
    val versionTag: String
        get() = FuzzyPinyin.versionTag(fuzzy) + DoublePinyin.versionTag(doublePinyin, doublePinyinMixFull)

    /** 改一个方案文件；不归这里改的文件原样返回。 */
    fun patch(fileName: String, text: String): String {
        var out = text
        if (fileName == QWERTY_SCHEMA_FILE) doublePinyin?.let { out = it.patchSchema(out, doublePinyinMixFull) }
        if (fileName == QWERTY_SCHEMA_FILE || fileName == NINE_KEY_SCHEMA_FILE) out = FuzzyPinyin.patchSchema(out, fuzzy)
        return out
    }

    companion object {
        const val QWERTY_SCHEMA_FILE = "enclave.schema.yaml"
        const val NINE_KEY_SCHEMA_FILE = "enclave_t9.schema.yaml"
    }
}

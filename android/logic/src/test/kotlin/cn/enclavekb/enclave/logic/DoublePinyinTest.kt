package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.common.CommonWords
import cn.enclavekb.enclave.logic.common.PhraseEntry
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin.HintPhase
import cn.enclavekb.enclave.logic.pinyin.FuzzyPinyin
import cn.enclavekb.enclave.logic.pinyin.PinyinTable
import cn.enclavekb.enclave.logic.pinyin.SchemaOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 双拼（照 iOS 的 Tests/DoublePinyinTests.swift）：小鹤、自然码覆盖全部音节、编码互不冲突；生成的拼写规则、
 * 拼写栏规则照 Rime 的方式跑一遍结果对；整张编码表和 Tests/DoublePinyin/codes.tsv 对拍（rime-double-pinyin 的方案算出来的）。
 */
class DoublePinyinTest {
    @Test
    fun everySyllableHasTwoKeyCode() {
        for (scheme in DoublePinyin.entries) for (syllable in PinyinTable.syllables) {
            val code = scheme.code(syllable)
            assertEquals("$scheme $syllable → $code", 2, code?.length)
            assertTrue(code!!.all { it in 'a'..'z' })
        }
    }

    /** 只有 lo 和 luo 共用一个编码。 */
    @Test
    fun codesDoNotCollide() {
        for (scheme in DoublePinyin.entries) {
            val bySyllable = HashMap<String, MutableList<String>>()
            for (entry in scheme.codes) for (code in listOf(entry.code) + entry.alternates) bySyllable.getOrPut(code) { mutableListOf() }.add(entry.syllable)
            assertEquals(listOf("lo"), bySyllable.filter { it.value.size > 1 }.keys.sorted())
        }
    }

    @Test
    fun knownCodes() {
        val flypy = mapOf(
            "shuang" to "ul", "pin" to "pb", "xiang" to "xl", "zhi" to "vi", "chi" to "ii", "a" to "aa", "ai" to "ai",
            "ang" to "ah", "er" to "er", "o" to "oo", "lv" to "lv", "lve" to "lt", "ju" to "ju", "yuan" to "yr",
            "jiong" to "js", "kuai" to "kk", "ying" to "yk", "dui" to "dv", "gua" to "gx", "liu" to "lq",
        )
        val ziranma = mapOf(
            "shuang" to "ud", "pin" to "pn", "xiang" to "xd", "ai" to "ai", "ang" to "ah", "ying" to "yy",
            "kuai" to "ky", "zou" to "zb", "mei" to "mz", "lve" to "lt", "dun" to "dp",
        )
        for ((scheme, table) in listOf(DoublePinyin.FLYPY to flypy, DoublePinyin.ZIRANMA to ziranma)) {
            for ((syllable, code) in table) assertEquals("$scheme $syllable", code, scheme.code(syllable))
        }
        assertEquals(listOf("al"), DoublePinyin.ZIRANMA.codes.first { it.syllable == "ai" }.alternates)
        assertEquals(listOf("ad"), DoublePinyin.FLYPY.codes.first { it.syllable == "ai" }.alternates)
        for (scheme in DoublePinyin.entries) {
            val alternates = scheme.codes.associate { it.syllable to it.alternates }
            for (syllable in listOf("ju", "qu", "xu", "yu")) assertEquals(listOf("${syllable[0]}v"), alternates[syllable])
            assertEquals(emptyList<String>(), alternates["er"])
        }
        val readings = DoublePinyin.FLYPY.readings
        for ((code, syllable) in mapOf("ad" to "ai", "aj" to "an", "ac" to "ao", "ew" to "ei", "ef" to "en", "oz" to "ou", "jv" to "ju", "xv" to "xu")) {
            assertEquals(code, syllable, readings[code])
        }
    }

    /**
     * 整张编码表对拍：Tests/DoublePinyin/codes.tsv 是 scripts/double-pinyin/make_codes.py 用 rime-double-pinyin
     * （小鹤、自然码两个方案）的 speller/algebra 对音节表跑出来的「方案 音节 编码」，和这里按键位表算的主编码要一致。
     */
    @Test
    fun matchesRimeDoublePinyinTable() {
        val file = TestData.file("Tests/DoublePinyin/codes.tsv")
        var checked = 0
        val mismatches = mutableListOf<String>()
        for (line in file.readLines()) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val (schemeId, syllable, code) = line.split('\t')
            val scheme = DoublePinyin.fromId(schemeId)!!
            val ours = scheme.codes.firstOrNull { it.syllable == syllable } ?: continue
            if (code != ours.code && code !in ours.alternates) mismatches.add("$schemeId $syllable: rime $code, 我们 ${ours.code} ${ours.alternates}")
            checked++
        }
        assertTrue("对不上 ${mismatches.size} 个：${mismatches.take(20)}", mismatches.isEmpty())
        assertTrue("条数不对：$checked", checked > 700)
    }

    @Test
    fun encodeCommonWordPinyin() {
        assertEquals("yzxl", DoublePinyin.FLYPY.encode("youxiang"))
        assertEquals("xm", DoublePinyin.FLYPY.encode("xian"))
        assertEquals("bzjyui", DoublePinyin.ZIRANMA.encode("beijingshi"))
        assertNull(DoublePinyin.FLYPY.encode("yx"))
        assertNull(DoublePinyin.FLYPY.encode(""))
        val table = CommonWords.phraseTable(listOf(PhraseEntry("邮箱", "youxiang"), PhraseEntry("公司", "gs")), false, doublePinyin = DoublePinyin.FLYPY)
        assertTrue(table, table.contains("邮箱\tyzxl\t100\n邮箱\tyouxiang\t100\n"))
        assertTrue(table, table.contains("公司\tgs\t100\n"))
        assertFalse(table, table.contains("公司\tgs\t100\n公司"))
        assertEquals(
            CommonWords.phraseTable(listOf(PhraseEntry("邮箱", "youxiang")), true),
            CommonWords.phraseTable(listOf(PhraseEntry("邮箱", "youxiang")), true, doublePinyin = DoublePinyin.FLYPY),
        )
    }

    @Test
    fun keyHints() {
        assertEquals(listOf("zh", "ui"), DoublePinyin.FLYPY.keyHints['v'])
        assertEquals(listOf("uai", "ing"), DoublePinyin.FLYPY.keyHints['k'])
        assertEquals(listOf("ing", "uai"), DoublePinyin.ZIRANMA.keyHints['y'])
        assertNull(DoublePinyin.FLYPY.keyHints['a'])
        for (scheme in DoublePinyin.entries) {
            assertTrue(scheme.keyHints.values.all { it.size in 1..2 })
            for ((key, lines) in scheme.keyHints) for (final in lines) {
                if (final in listOf("zh", "ch", "sh")) continue
                assertEquals("$scheme $final", key, scheme.finalKeys[final])
            }
        }
    }

    @Test
    fun versionTag() {
        assertEquals("", DoublePinyin.versionTag(null))
        assertEquals(DoublePinyin.ZIRANMA, DoublePinyin.fromVersion("shared:2026-10-31+t9delim+sp:ziranma+grammar"))
        assertNull(DoublePinyin.fromVersion("shared:2026-10-31+t9delim+fuzzy:zh"))
        assertEquals(DoublePinyin.FLYPY, DoublePinyin.fromVersion("x" + DoublePinyin.versionTag(DoublePinyin.FLYPY)))
        assertEquals("+sp:flypy+spmix", DoublePinyin.versionTag(DoublePinyin.FLYPY, mixFull = true))
        assertTrue(DoublePinyin.mixesFull("shared:x+sp:flypy+spmix"))
        assertFalse(DoublePinyin.mixesFull("shared:x+sp:flypy+grammar"))
    }

    @Test
    fun algebraProducesCodes() {
        for (scheme in DoublePinyin.entries) {
            val spellings = PinyinTable.syllables.toMutableSet().apply { add("hm") }
            val result = RimeAlgebra.run(scheme.algebra(), spellings)
            val expected = HashSet<String>()
            for (entry in scheme.codes) {
                expected.add(entry.code)
                expected.addAll(entry.alternates)
                expected.add(entry.code.take(1))
                expected.addAll(entry.alternates.map { it.take(1) })
            }
            assertEquals("$scheme 多 ${(result - expected).sorted()} 少 ${(expected - result).sorted()}", expected, result)
        }
        val fuzzy = FuzzyPinyin.ZH.rules + DoublePinyin.FLYPY.algebra()
        assertEquals(setOf("zi", "vi", "z", "v"), RimeAlgebra.run(fuzzy, setOf("zi", "zhi")))
    }

    @Test
    fun algebraMixFull() {
        val result = RimeAlgebra.run(DoublePinyin.FLYPY.algebra(mixFull = true), setOf("xiang", "hao", "ai"))
        assertTrue(result.sorted().toString(), result.containsAll(listOf("xiang", "hao", "ai", "xl", "hc", "ad", "x", "h", "a")))
        val text = TestData.file("Configs/Rime/enclave.schema.yaml").readText()
        val patched = DoublePinyin.FLYPY.patchSchema(text, mixFull = true)
        assertTrue(patched.contains("abbrev/^([zcs]h).+$/$1/"))
        assertTrue(patched.contains("    # Enclave 双拼（flypy，也能打全拼）\n    - derive/^a$/AA/"))
        assertFalse(patched.contains("erase/^.*[a-z].*$/"))
    }

    @Test
    fun pairsAndDynamicHints() {
        assertEquals(listOf("ni", "bz"), DoublePinyin.pairs("nibz").map { it.keys })
        assertEquals(listOf("ni", "hc", "x"), DoublePinyin.pairs("nihcx").map { it.keys })
        assertEquals(listOf("x", "xl"), DoublePinyin.pairs("x'xl").map { it.keys })
        assertEquals(listOf(4 to 6), DoublePinyin.pairs("nihcxl", 4).map { it.start to it.end })
        assertTrue(DoublePinyin.FLYPY.isSyllableCode("ni"))
        assertTrue(DoublePinyin.FLYPY.isSyllableCode("jv"))
        assertFalse(DoublePinyin.FLYPY.isSyllableCode("bz"))

        assertEquals(HintPhase.Initial, DoublePinyin.hintPhase(""))
        assertEquals(HintPhase.Final('x'), DoublePinyin.hintPhase("x"))
        assertEquals(HintPhase.Initial, DoublePinyin.hintPhase("xl"))
        assertEquals(HintPhase.Initial, DoublePinyin.hintPhase("x'"))
        assertEquals(HintPhase.Final('x'), DoublePinyin.hintPhase("nihcx", 4))

        val scheme = DoublePinyin.FLYPY
        assertEquals(mapOf('u' to listOf("sh"), 'i' to listOf("ch"), 'v' to listOf("zh")), scheme.hints(HintPhase.Initial))
        val afterX = scheme.hints(HintPhase.Final('x'))
        assertEquals(listOf("ing"), afterX['k'])
        assertEquals(listOf("iang"), afterX['l'])
        assertEquals(listOf("iong"), afterX['s'])
        assertEquals(emptyList<String>(), afterX['u'])
        assertNull(afterX['d'])
        assertTrue(scheme.keyFits('u', HintPhase.Final('x')))
        assertTrue(scheme.keyFits('v', HintPhase.Final('x')))
        assertFalse(scheme.keyFits('d', HintPhase.Final('x')))
        assertTrue(scheme.keyFits('d', HintPhase.Initial))
        assertEquals(listOf("uang"), scheme.hints(HintPhase.Final('v'))['l'])
        assertEquals(listOf("uo"), scheme.hints(HintPhase.Final('l'))['o'])
        assertEquals(listOf("ang"), scheme.hints(HintPhase.Final('a'))['h'])
        assertEquals(emptyList<String>(), scheme.hints(HintPhase.Final('a'))['a'])
        assertEquals(scheme.keyHints['k'], scheme.hints(HintPhase.All)['k'])
    }

    @Test
    fun zeroInitialExamples() {
        assertEquals(
            listOf("aa", "ai", "an", "ah", "ao", "ee", "ei", "en", "eg", "er", "oo", "ou"),
            DoublePinyin.FLYPY.zeroInitialExamples.map { it.code },
        )
        assertEquals(listOf("ad"), DoublePinyin.FLYPY.zeroInitialExamples.first { it.syllable == "ai" }.alternates)
        assertEquals(listOf("ob"), DoublePinyin.ZIRANMA.zeroInitialExamples.first { it.syllable == "ou" }.alternates)
    }

    @Test
    fun preeditShowsFullPinyin() {
        val rules = DoublePinyin.FLYPY.preeditFormat
        assertEquals("xiang hao", RimeAlgebra.format(rules, "xl hc"))
        assertEquals("shuang pin", RimeAlgebra.format(rules, "ul pb"))
        assertEquals("xiang xiang'x", RimeAlgebra.format(rules, "xl xl'x"))
        assertEquals("luo", RimeAlgebra.format(rules, "lo"))
        assertEquals("a ang", RimeAlgebra.format(rules, "aa ah"))
        assertEquals("ai", RimeAlgebra.format(DoublePinyin.ZIRANMA.preeditFormat, "al"))
        assertEquals("xiang hao", RimeAlgebra.format(DoublePinyin.ZIRANMA.preeditFormat, "xd hk"))
    }

    @Test
    fun patchSchema() {
        val text = TestData.file("Configs/Rime/enclave.schema.yaml").readText()
        val patched = DoublePinyin.FLYPY.patchSchema(text)
        assertNotEquals(text, patched)
        assertFalse(patched.contains("abbrev/^([zcs]h).+$/$1/"))
        assertFalse(patched.contains("derive/([aeio])ng$/$1gn/"))
        assertTrue(patched.contains("  algebra:\n    # Enclave 双拼（flypy）\n    - xform/^a$/AA/"))
        assertTrue(patched.contains("  preedit_format:\n    # Enclave 双拼（flypy）"))
        assertTrue(patched.contains("    - xform/([jqxy])v/$1u/"))
        assertTrue(patched.contains("translator:\n  dictionary: enclave\n"))
        assertTrue(patched.endsWith(text.split("# 中英混输").last()))
        val both = FuzzyPinyin.patchSchema(patched, setOf(FuzzyPinyin.ZH))
        assertTrue(both.contains("  algebra:\n    # Enclave 模糊拼音\n    - derive/^zh/z/\n    - derive/^z([^h])/zh$1/\n    # Enclave 双拼"))
        assertTrue(patched.contains("  alphabet: zyxwvutsrqponmlkjihgfedcba\n"))
        // 部署时一起改：双拼只改全键盘，模糊拼音两个方案都改，版本号带上后缀。
        val options = SchemaOptions(setOf(FuzzyPinyin.ZH), DoublePinyin.FLYPY)
        assertEquals(both, options.patch(SchemaOptions.QWERTY_SCHEMA_FILE, text))
        val nine = TestData.file("Configs/Rime/enclave_t9.schema.yaml").readText()
        assertEquals(FuzzyPinyin.patchSchema(nine, setOf(FuzzyPinyin.ZH)), options.patch(SchemaOptions.NINE_KEY_SCHEMA_FILE, nine))
        assertEquals("abc", options.patch("default.yaml", "abc"))
        assertEquals("+fuzzy:zh+sp:flypy", options.versionTag)
    }
}

/** 照 Rime 拼写运算的方式跑规则（只实现这里用到的几种），同 iOS 测试里的那份。 */
object RimeAlgebra {
    private fun split(rule: String): Triple<String, String, String> {
        val parts = rule.split('/')
        return Triple(parts[0], parts[1], if (parts.size > 2) parts[2] else "")
    }

    fun run(rules: List<String>, input: Set<String>): Set<String> {
        var spellings = input.toSet()
        for (rule in rules) {
            val (op, a, b) = split(rule)
            val regex = Regex(a)
            spellings = when (op) {
                "xform" -> spellings.map { regex.replace(it, b) }.toSet()
                "derive", "abbrev" -> spellings + spellings.filter { regex.containsMatchIn(it) }.map { regex.replace(it, b) }
                "erase" -> spellings.filter { !regex.containsMatchIn(it) }.toSet()
                "xlit" -> {
                    val map = a.zip(b).toMap()
                    spellings.map { s -> s.map { map[it] ?: it }.joinToString("") }.toSet()
                }
                else -> error("没实现的运算 $op")
            }
        }
        return spellings
    }

    fun format(rules: List<String>, text: String): String = run(rules, setOf(text)).firstOrNull() ?: ""
}

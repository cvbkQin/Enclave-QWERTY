package cn.enclavekb.enclave.backup

import cn.enclavekb.enclave.ai.AIHistoryEntry
import cn.enclavekb.enclave.settings.EnclaveSettings
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 备份恢复（07-6）：格式和 iOS 一致，iOS 做的文件安卓能恢复，安卓做的文件按 iOS 的规则能读。 */
class BackupTest {
    private val password = "飞地 2026"

    // MARK: 打包

    @Test fun archiveRoundTrip() {
        val files = listOf("manifest.json" to """{"format":1}""".toByteArray(), "常用词.json" to "你好，飞地".toByteArray(), "empty.txt" to ByteArray(0))
        val read = BackupArchive.read(BackupArchive.write(files))
        assertEquals(3, read.size)
        for ((name, data) in files) assertArrayEquals(name, data, read[name])
    }

    @Test fun archiveReadsDeflateFromIosFixture() {
        // iOS 测试用的同一份文件（Python zipfile 用 deflate 打的包）。
        val read = BackupArchive.read(repoFile("Tests/Fixtures/backup-deflate.enclave").readBytes())
        assertEquals("""{"format":1}""", read["manifest.json"]!!.decodeToString())
        assertTrue(read["common-words.json"]!!.decodeToString().startsWith("""{"words":[],"keyboardTexts":["你好，飞地"]}"""))
        assertEquals(960, read["common-words.json"]!!.size)
    }

    @Test fun archiveRejectsDamage() {
        assertThrows { BackupArchive.read("not a zip at all, just some text".toByteArray()) }
        val data = BackupArchive.write(listOf("a.txt" to "hello world".toByteArray()))
        val hello = "hello".toByteArray()
        val index = (0..data.size - hello.size).first { i -> hello.indices.all { data[i + it] == hello[it] } }
        data[index] = 'j'.code.toByte()
        assertThrows { BackupArchive.read(data) }
    }

    @Test fun crc32() = assertEquals(0xCBF43926L, BackupArchive.crc32("123456789".toByteArray()))

    // MARK: 加密

    @Test fun pbkdf2KnownAnswer() {
        // RFC 7914 第 11 节（P="passwd"，S="salt"，c=1），和 iOS 的测试同一个向量。
        val key = BackupCrypto.deriveKey("passwd", "salt".toByteArray(), 1)
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", key.hex())
        // RFC 7914（P="Password"，S="NaCl"，c=80000）前 32 字节。
        assertEquals("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56",
            BackupCrypto.deriveKey("Password", "NaCl".toByteArray(), 80000).hex())
    }

    @Test fun cryptoRoundTrip() {
        val plain = """{"apiKey":"sk-test"}""".toByteArray()
        val sealed = BackupCrypto.seal(plain, password, 1000)
        assertEquals(16, sealed.salt.size)
        assertEquals(12 + plain.size + 16, sealed.data.size)
        assertArrayEquals(plain, BackupCrypto.open(sealed, password))
        assertNull(BackupCrypto.open(sealed, "飞地 2027"))
    }

    // MARK: iOS → 安卓

    @Test fun restoresIosBackup() {
        val file = BackupFormat.open(repoFile("android/app/src/test/resources/backup/ios-sample.enclave").readBytes(), "飞地输入法备份 2026-12-07.enclave")
        assertEquals("飞地输入法备份 2026-12-07", file.name)
        assertEquals(listOf(BackupItem.SETTINGS, BackupItem.STYLES, BackupItem.COMMON_WORDS, BackupItem.LEARNED_WORDS), file.items)
        assertEquals(2, file.keyCount)
        assertEquals(mapOf("apiKey" to "sk-test-polish", "apiKey.answer" to "sk-test-answer"), BackupFormat.decryptKeys(file, password))
        assertNull(BackupFormat.decryptKeys(file, "wrong"))

        val current = BackupData(
            settings = EnclaveSettings().with("keyboardLayout", "qwerty"),
            commonWords = listOf(CommonWord("飞地输入法", "fei di", "fdsrf")),
            phrases = listOf(KeyboardPhrase("收到", title = "好")),
        )
        val result = BackupFormat.restore(file, file.items.toSet(), password, MergeMode.MERGE, current)
        val s = result.data.settings
        assertEquals(KeyboardLayout.NINE_KEY, s.keyboardLayout)
        assertTrue(s.traditionalOutput)
        assertFalse(s.keyHaptics)
        // 安卓用不到的字段原样留着（再导出给 iOS 时不丢）。
        assertEquals(JsonPrimitive("https://api.deepseek.com/v1"), s.json["baseURL"])
        assertEquals(JsonPrimitive(false), result.data.defaults["prediction.enabled"])
        assertEquals(JsonPrimitive("ja"), result.data.defaults["appLanguage"])
        assertNotNull(result.data.savedApis)
        // 风格：合并进来 2 条润色、1 条问答，默认的是「撒娇」。
        val styles = s.json["styles"] as JsonArray
        assertEquals(2, styles.size)
        val selected = (s.json["selectedStyleID"] as JsonPrimitive).content
        assertEquals("撒娇", styles.map { it as JsonObject }.first { (it["id"] as JsonPrimitive).content == selected }["name"].let { (it as JsonPrimitive).content })
        // 常用词：同字的留现有的，通讯录来的不带。
        assertEquals(listOf("飞地输入法"), result.data.commonWords.map { it.text })
        assertEquals("fdsrf", result.data.commonWords[0].shortcut)
        // 常用语：内容相同合并，现有的标题留着；新的加在后面。
        assertEquals(listOf(KeyboardPhrase("收到", "好", ""), KeyboardPhrase("我在开会，稍后回复", "开会", "kh")), result.data.phrases)
        // 学到的词原样交给拼音引擎合并（BackupService 做）；Key 安卓这一版不恢复，结果里写明。
        assertTrue(result.learnedWords!!.contains("ni hao \t你好\tc=3"))
        val kinds = result.report.map { it.kind }
        assertTrue(ReportRow.Kind.KEYS_UNSUPPORTED in kinds)
        val words = result.report.first { it.kind == ReportRow.Kind.COMMON_WORDS }
        assertEquals(0, words.added)
        assertEquals(1, words.existing)
    }

    @Test fun wrongPasswordChangesNothing() {
        val file = BackupFormat.open(repoFile("android/app/src/test/resources/backup/ios-sample.enclave").readBytes(), "x.enclave")
        try {
            BackupFormat.restore(file, file.items.toSet(), "wrong", MergeMode.MERGE, BackupData())
            fail("密码错了要报错")
        } catch (e: BackupException) {
            assertEquals(BackupError.WRONG_PASSWORD, e.error)
        }
    }

    @Test fun rejectsNonBackupAndNewerFormat() {
        try {
            BackupFormat.open("hello".toByteArray(), "a.enclave"); fail()
        } catch (e: BackupException) { assertEquals(BackupError.NOT_BACKUP, e.error) }
        val newer = BackupArchive.write(listOf("manifest.json" to """{"format":2,"app":"9","device":"x","exportedAt":1,"counts":{},"items":[]}""".toByteArray()))
        try {
            BackupFormat.open(newer, "a.enclave"); fail()
        } catch (e: BackupException) { assertEquals(BackupError.TOO_NEW, e.error) }
    }

    // MARK: 安卓 → 安卓（往返）、安卓 → iOS

    @Test fun androidRoundTrip() {
        val ios = BackupFormat.open(repoFile("android/app/src/test/resources/backup/ios-sample.enclave").readBytes(), "x.enclave")
        val restored = BackupFormat.restore(ios, ios.items.toSet(), null, MergeMode.REPLACE, BackupData()).data
        val learned = ios.files["learned-words.txt"]!!.decodeToString()
        val withKeys = restored.copy(keys = mapOf("apiKey" to "sk-安卓"), learnedWords = learned, history = listOf(historyEntry("h-1", 1796600000.0)))
        val bytes = BackupFormat.makeArchive(withKeys, BackupItem.defaultOn + BackupItem.HISTORY, password, "android 0.1", "Pixel 9", 1796600000.5, iterations = 1000)
        // 交给 CI 里的 scripts/android-backup-fixture.py check 按 iOS 的规则检查。
        File("build/backup-roundtrip").apply { mkdirs() }.resolve("android-export.enclave").writeBytes(bytes)

        val file = BackupFormat.open(bytes, "android-export.enclave")
        // 学到的词：引擎导出的快照原样放进去，数出来 1 个词。
        assertEquals(listOf(BackupItem.SETTINGS, BackupItem.STYLES, BackupItem.COMMON_WORDS, BackupItem.LEARNED_WORDS, BackupItem.HISTORY), file.items)
        assertEquals(1, file.count(BackupItem.HISTORY))
        assertEquals(learned, file.files["learned-words.txt"]!!.decodeToString())
        assertEquals(1, file.count(BackupItem.LEARNED_WORDS))
        assertEquals(1, file.keyCount)
        assertEquals(mapOf("apiKey" to "sk-安卓"), BackupFormat.decryptKeys(file, password))
        val again = BackupFormat.restore(file, file.items.toSet(), null, MergeMode.REPLACE, BackupData()).data
        assertEquals(restored.settings.json, again.settings.json)
        assertEquals(restored.defaults, again.defaults)
        assertEquals(restored.commonWords, again.commonWords)
        assertEquals(restored.phrases, again.phrases)
        assertEquals(restored.savedApis, again.savedApis)
        assertEquals(withKeys.history, again.history)
        assertEquals(learned, BackupFormat.restore(file, file.items.toSet(), null, MergeMode.REPLACE, BackupData()).learnedWords)
        // 设置项里不带风格（风格单独一项）。
        val settingsJson = kotlinx.serialization.json.Json.parseToJsonElement(file.files["settings.json"]!!.decodeToString()) as JsonObject
        assertFalse("styles" in (settingsJson["settings"] as JsonObject))
    }

    @Test fun learnedCountLikeIos() {
        val snapshot = "# Rime user dictionary\n#@/db_name\tenclave.userdb\n#@/tick\t12\n" +
            "ni hao \t你好\tc=3 d=1 t=1\n" +
            "fei di \t飞地\tc=-1 d=0.5 t=2\n" +
            "\n" +
            "shu ru \t输入\tc=1 d=1 t=3\n" +
            "坏行\n"
        assertEquals(2, BackupFormat.learnedCount(snapshot))
        assertEquals(0, BackupFormat.learnedCount(""))
    }

    @Test fun learnedWordsOnlyWhenExported() {
        // 没选学到的词（learnedWords 为 null）就不写这一项；没打过字（空字符串）照样写，0 个。
        val none = BackupFormat.open(BackupFormat.makeArchive(BackupData(), setOf(BackupItem.LEARNED_WORDS), null, "a", "d", 1.0), "x.enclave")
        assertEquals(emptyList<BackupItem>(), none.items)
        val empty = BackupFormat.open(BackupFormat.makeArchive(BackupData(learnedWords = ""), setOf(BackupItem.LEARNED_WORDS), null, "a", "d", 1.0), "x.enclave")
        assertEquals(listOf(BackupItem.LEARNED_WORDS), empty.items)
        assertEquals(0, empty.count(BackupItem.LEARNED_WORDS))
        // 恢复时没选这一项就不交给引擎。
        val ios = BackupFormat.open(repoFile("android/app/src/test/resources/backup/ios-sample.enclave").readBytes(), "x.enclave")
        assertNull(BackupFormat.restore(ios, setOf(BackupItem.SETTINGS), null, MergeMode.MERGE, BackupData()).learnedWords)
    }

    // MARK: AI 历史、Key（07-11）

    private fun historyEntry(id: String, date: Double) = AIHistoryEntry(
        id, AIHistoryEntry.Kind.POLISH, date, "原文 $id", "",
        listOf(AIHistoryEntry.Version(text = "结果 $id", style = "正式", at = date, use = AIHistoryEntry.Use.REPLACED)),
    )

    @Test fun historyMergeAndReplace() {
        val current = listOf(historyEntry("a", 100.0), historyEntry("b", 50.0))
        val backup = listOf(historyEntry("b", 50.0), historyEntry("c", 80.0))
        // 合并：按 id 加上没有的，新的在前。
        val merged = BackupFormat.mergeHistory(current, backup, MergeMode.MERGE)
        assertEquals(listOf("a", "c", "b"), merged.entries.map { it.id })
        assertEquals(1, merged.added)
        // 替换：直接用备份里的。
        val replaced = BackupFormat.mergeHistory(current, backup, MergeMode.REPLACE)
        assertEquals(listOf("c", "b"), replaced.entries.map { it.id })
        assertEquals(2, replaced.added)
        // 文件里：iOS 要的键都在（edited 这类有默认值的也写），没有的可选项不写 null。
        val file = BackupFormat.open(BackupFormat.makeArchive(BackupData(history = backup), setOf(BackupItem.HISTORY), null, "a", "d", 1.0), "x.enclave")
        val json = file.files["ai-history.json"]!!.decodeToString()
        assertTrue(json.contains("\"edited\""))
        assertFalse(json.contains("null"))
        val restored = BackupFormat.restore(file, setOf(BackupItem.HISTORY), null, MergeMode.MERGE, BackupData(history = current))
        assertEquals(listOf("a", "c", "b"), restored.data.history!!.map { it.id })
        assertEquals(ReportRow(ReportRow.Kind.HISTORY, added = 1), restored.report.single())
    }

    @Test fun keysForSavedSetupsAreRestored() {
        val saved = JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("ABC"), "name" to JsonPrimitive("DeepSeek")))))
        val data = BackupData(
            settings = EnclaveSettings(),
            savedApis = saved,
            keys = mapOf("apiKey" to "sk-1", "apiKey.saved.ABC" to "sk-2", "apiKey.saved.GONE" to "sk-3"),
        )
        val file = BackupFormat.open(BackupFormat.makeArchive(data, setOf(BackupItem.SETTINGS), password, "a", "d", 1.0, iterations = 1000), "x.enclave")
        assertEquals(3, file.keyCount)
        val result = BackupFormat.restore(file, setOf(BackupItem.SETTINGS), password, MergeMode.MERGE, BackupData(), setOf("apiKey", "apiKey.answer", "voice.apiKey"))
        // 恢复后的「我的配置」里有 ABC，没有 GONE。
        assertEquals(mapOf("apiKey" to "sk-1", "apiKey.saved.ABC" to "sk-2"), result.data.keys)
        assertEquals(true, result.keysRestored)
        // 没开 Key 那一项（不给密码）：其他照常恢复，Key 写「没有恢复」。
        val noKeys = BackupFormat.restore(file, setOf(BackupItem.SETTINGS), null, MergeMode.MERGE, BackupData(), setOf("apiKey"))
        assertEquals(false, noKeys.keysRestored)
        assertTrue(noKeys.report.any { it.kind == ReportRow.Kind.KEYS_NOT_RESTORED })
    }

    /** 恢复了「我的配置」：现在有、恢复后没了的那几条的 Key 要删（iOS old.deleteKey()）；备份里没带「我的配置」时一个不删。 */
    @Test fun droppedSavedSetupKeys() {
        fun saved(vararg ids: String) = JsonArray(ids.map { JsonObject(mapOf("id" to JsonPrimitive(it))) })
        assertEquals(setOf("apiKey.saved.B"), BackupFormat.droppedSavedKeyAccounts(saved("A", "B"), saved("A", "C")))
        assertEquals(emptySet<String>(), BackupFormat.droppedSavedKeyAccounts(saved("A", "B"), null))
        assertEquals(emptySet<String>(), BackupFormat.droppedSavedKeyAccounts(null, saved("A")))
    }

    @Test fun freshAndroidExportHasNoStylesOrSavedApis() {
        val data = BackupData(commonWords = listOf(CommonWord("你好", "ni hao")))
        val file = BackupFormat.open(BackupFormat.makeArchive(data, BackupItem.defaultOn, null, "a", "d", 1.0), "x.enclave")
        assertEquals(listOf(BackupItem.SETTINGS, BackupItem.COMMON_WORDS), file.items)
        val settingsJson = kotlinx.serialization.json.Json.parseToJsonElement(file.files["settings.json"]!!.decodeToString()) as JsonObject
        // 不写 savedAPIs：iOS 恢复时就不会动那边的「我的预设」。
        assertFalse("savedAPIs" in settingsJson)
        assertEquals(0, file.keyCount)
    }

    // MARK: 合并规则（和 iOS BackupTests 同样的例子）

    @Test fun stylesMerge() {
        fun style(name: String, prompt: String) = BackupFormat.Style(CommonWord.newId(), name, prompt, JsonObject(emptyMap()))
        val a = style("正式", "旧的正式"); val b = style("口语", "口语")
        val c = style("正式", "新的正式"); val d = style("撒娇", "撒娇")
        val result = BackupFormat.mergeStyles(BackupFormat.Styles(listOf(a, b), b.id), BackupFormat.Styles(listOf(c, d), c.id), MergeMode.MERGE)
        assertEquals(1, result.added)
        assertEquals(listOf("正式", "口语", "撒娇"), result.styles.list.map { it.name })
        assertEquals(a.id, result.styles.list[0].id)
        assertEquals("新的正式", result.styles.list[0].prompt)
        assertEquals(a.id, result.styles.selectedID)
    }

    @Test fun stylesReplace() {
        fun style(name: String) = BackupFormat.Style(CommonWord.newId(), name, name, JsonObject(emptyMap()))
        val a = style("正式"); val c = style("撒娇")
        val result = BackupFormat.mergeStyles(BackupFormat.Styles(listOf(a), a.id), BackupFormat.Styles(listOf(c), "gone"), MergeMode.REPLACE)
        assertEquals(listOf("撒娇"), result.styles.list.map { it.name })
        assertNull(result.styles.selectedID)
    }

    private fun repoFile(path: String): File {
        // 单元测试的工作目录是 android/app。
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "Tests/Fixtures").isDirectory) dir = dir.parentFile
        return File(dir ?: error("找不到仓库根目录"), path)
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun assertThrows(block: () -> Unit) {
        try { block(); fail("应该报错") } catch (_: Exception) {}
    }
}

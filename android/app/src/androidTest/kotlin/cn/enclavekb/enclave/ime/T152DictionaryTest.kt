package cn.enclavekb.enclave.ime

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.dicts.ExtDictFormat
import cn.enclavekb.enclave.engine.LibrimeEngine
import cn.enclavekb.enclave.logic.correction.Corrector
import cn.enclavekb.enclave.logic.correction.KeyLM
import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.pinyin.PinyinTable
import cn.enclavekb.enclave.logic.predict.EmojiTable
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.SchemaOptions
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimePaths
import cn.enclavekb.enclave.rime.RimeRuntime
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith

/** Only in the validation PR. No host text, no persistent learner, no network or model downloads. */
@RunWith(AndroidJUnit4::class)
class T152DictionaryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val assets = instrumentation.context.assets
    private data class Case(val id: String, val text: String, val syllables: String)

    private fun rows(file: String) = assets.open("t152/$file.tsv").bufferedReader().useLines {
        lines -> lines.map { it.split('\t') }.toList()
    }

    private fun copyData(path: String, dest: File) {
        val children = app.assets.list(path).orEmpty()
        if (children.isNotEmpty()) {
            check(dest.mkdirs())
            for (child in children) copyData("$path/$child", File(dest, child))
        } else {
            app.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
        }
    }

    private fun keyLM(previous: Boolean, root: File, name: String): KeyLM {
        val dest = File(root, name)
        val input = if (previous) assets.open("t152/$name") else app.assets.open("logic/keylm/$name")
        input.use { stream -> dest.outputStream().use { stream.copyTo(it) } }
        return checkNotNull(KeyLM.open(dest))
    }

    private fun keys(py: String, nine: Boolean, scheme: DoublePinyin?): String {
        val full = py.replace(" ", "")
        if (nine) return full.map { "22233344455566677778889999"[it - 'a'] }.joinToString("")
        if (scheme == null) return full
        return py.split(' ').joinToString("") { checkNotNull(scheme.code(it)) }
    }

    /** Same 11 + 2 dictionaries as the 993 learning trials. Use Android's import and deduplication. */
    private fun installLearningPacks(shared: File) {
        val ids = assets.open("t152/packs.txt").bufferedReader().use { it.readLines() }
        check(ids.size == 13 && ids.takeLast(2) == listOf("pinpai", "chanpin"))
        val folder = File(shared, "ext_dicts")
        folder.mkdirs()
        val inputs = ids.mapIndexed { idx, id ->
            val name = "ext_$id.dict.yaml"
            val stream = if (idx < 11) app.assets.open("ext_dicts/$name") else assets.open("t152/$name")
            stream.bufferedReader().use { it.readText() }
        }
        val deduped = ExtDictFormat.deduplicate(inputs).first
        check(deduped.size == ids.size)
        ids.zip(deduped).forEach { (id, data) -> File(folder, "ext_$id.dict.yaml").writeText(data) }
        val dict = File(shared, "enclave.dict.yaml")
        val original = dict.readText()
        val patched = ExtDictFormat.patchImportTables(original, ids.map { "ext_dicts/ext_$it" })
        check(patched != original && ids.all { "ext_dicts/ext_$it" in patched })
        dict.writeText(patched)
    }

    /** Rebuild each layout in a fresh test-only directory. Use the actual Android JNI and controller. */
    private fun replay(cases: List<Case>, previous: Boolean, nine: Boolean, scheme: DoublePinyin?, reverseLearning: Boolean? = null): Map<String, Int> {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "t152-").toFile()
        val shared = File(root, "shared")
        val user = File(root, "user")
        val runtime = RimeRuntime
        runtime.stop()
        val engine = runtime.engine
        check(engine is LibrimeEngine)
        try {
            copyData("rime", shared)
            check(user.mkdirs())
            if (previous) {
                assets.open("t152/previous.yaml").use { input ->
                    File(shared, "cn_dicts/jichu.dict.yaml").outputStream().use { input.copyTo(it) }
                }
            }
            if (reverseLearning != null) installLearningPacks(shared)
            val options = SchemaOptions(doublePinyin = scheme)
            val file = File(shared, SchemaOptions.QWERTY_SCHEMA_FILE)
            file.writeText(options.patch(file.name, file.readText()))
            val qw = keyLM(previous, root, "qw.eklm")
            val t9 = keyLM(previous, root, "t9.eklm")
            val config = ComposingEngine.Config(
                qwertyCorrector = Corrector(qw, false),
                nineKeyCorrector = Corrector(t9, true),
                doublePinyin = scheme,
                doublePinyinCorrector = scheme?.let { Corrector(qw, false, it) },
            )
            check(engine.deploy(shared.path, user.path, null))
            check(File(user, "build/enclave.schema.yaml").isFile)
            check(runtime.ensureStarted(RimePaths(shared, user), root.name))
            val schema = if (nine) InputController.NINE_KEY_SCHEMA else InputController.QWERTY_SCHEMA
            val session = checkNotNull(engine.createSession(schema))
            val controller = InputController(probe = { engine.createSession(schema) },
                hooks = LogicHooks(config = { config }), session = { session })
            try {
                controller.reloadConfig()
                controller.handle(KeyAction.Schema(nine))
                val menus = HashMap<String, List<String>>()
                if (reverseLearning != null) {
                    learning(controller, reverseLearning)
                    return emptyMap()
                }
                val scores = cases.associate { sample ->
                    val raw = keys(sample.syllables, nine, scheme)
                    val list = menus.getOrPut(raw) {
                        controller.handle(KeyAction.ClearComposition)
                        var output = InputOutput()
                        for (key in raw) output = controller.handle(if (nine) KeyAction.Raw(key) else KeyAction.Letter(key))
                        check(output.candidates.isNotEmpty()) { "empty menu: " + sample.id }
                        output.candidates.take(10)
                    }
                    val index = list.indexOf(sample.text)
                    sample.id to if (index < 0) 11 else index + 1
                }
                if (nine && !previous) {
                    exerciseCandidates(controller, cases)
                }
                return scores
            } finally {
                controller.engine.close()
                session.destroy()
            }
        } finally {
            runtime.stop()
            root.deleteRecursively()
        }
    }

    /** Compare the actual T9 text menu with emoji on/off. No model, no optional packs. */
    private fun exerciseCandidates(controller: InputController, cases: List<Case>) {
        val original = controller.engine.config
        val table = EmojiTable(app.assets.open("logic/emoji/zh_emoji.tsv").bufferedReader().use { it.readText() })
        // Use Android's own candidate insertion and key handling. No font fallback in this data check.
        val config = original.copy(emoji = table)
        fun type(raw: String, icons: Boolean = false): InputOutput {
            controller.engine.config = if (icons) config else original
            var output = controller.handle(KeyAction.Reset)
            for (c in raw) output = controller.handle(KeyAction.Raw(c))
            return output
        }
        fun slot(plain: List<String>, menu: List<String>): Int? {
            if (plain == menu) return null
            val at = menu.indices.first { plain.getOrNull(it) != menu[it] }
            check(at in 1..6 && menu[at] == table.emoji(menu[at - 1]))
            check(menu.toMutableList().apply { removeAt(at) } == plain)
            return at
        }
        val wanted = rows("emoji")
        val ordinary = cases.take(450).map { keys(it.syllables, true, null) }
        val edges = rows("boundaries").map { it.single() }
        val direct = mutableSetOf<Int>()
        val probes = wanted.map { it[0] } + ordinary + edges
        check(wanted.size == 144 && probes.size == 617)
        for ((n, raw) in probes.withIndex()) {
            val plain = type(raw).candidates
            val menu = type(raw, true).candidates
            val at = slot(plain, menu) ?: continue
            check(at <= 4 && !controller.engine.isSupplementaryEmoji(at))
            if (n < wanted.size && menu[at - 1] == wanted[n][1] && menu[at] == wanted[n][2]) direct.add(n)
        }
        val readings = rows("emoji-readings")
        val manual = mutableSetOf<Int>()
        check(readings.size == 30)
        for ((index, spelling) in readings) {
            val n = index.toInt()
            val (digits, word, icon) = wanted[n]
            check(keys(spelling, true, null) == digits)
            val parts = spelling.split(' ')
            type(digits, true)
            for (end in 1..parts.size) {
                val prefix = parts.take(end).joinToString("'")
                val rest = keys(parts.drop(end).joinToString(""), true, null)
                val raw = if (rest.isEmpty()) prefix else prefix + "'" + rest
                val menu = controller.handle(KeyAction.ReplaceInput(raw)).candidates
                if (parts.size > 1) check(menu.indices.none(controller.engine::isSupplementaryEmoji))
                if (menu.zipWithNext().contains(word to icon)) manual.add(n)
            }
        }
        val syllables = PinyinTable.syllables.sorted()
        var extras = 0
        for (syllable in syllables) {
            val digits = keys(syllable, true, null)
            type(digits)
            val plain = controller.handle(KeyAction.ReplaceInput(syllable)).candidates
            val initial = type(digits, true).candidates
            val chosen = controller.handle(KeyAction.ReplaceInput(syllable)).candidates
            val pos = slot(plain, chosen) ?: continue
            if (pos < 5) continue
            check(controller.engine.isSupplementaryEmoji(pos))
            check(controller.handle(KeyAction.DeleteCandidate(pos, chosen[pos])).candidates == chosen)
            val expanded = controller.handle(KeyAction.LoadMoreCandidates).candidates
            check(expanded.take(chosen.size) == chosen)
            val result = controller.handle(KeyAction.Candidate(pos))
            check(result.commit == chosen[pos] && !controller.hasReversibleCommit)
            check(type(digits, true).candidates == initial)
            check(controller.handle(KeyAction.ReplaceInput(syllable)).candidates == chosen)
            extras++
        }
        Log.i("EnclaveMetrics", "T152 icons n=617 direct=" + direct.size + " reachable=" + (direct + manual).size +
            " additionalSlots=" + extras + " syllables=" + syllables.size +
            " misses=" + (wanted.indices.toSet() - direct - manual))
        check(0 in direct && extras >= 16 && syllables.size == 412)
        check(direct.size >= 114 && (direct + manual).size >= 138)
        check((direct + manual).containsAll(listOf(45, 53, 54)))
        controller.engine.config = original
    }

    /** Isolated learning order for each direction. Require the exact chosen word on every commit. */
    private fun learning(controller: InputController, reverse: Boolean) {
        val samples = rows("learning")
        val floors = rows("floors").associate { it[0] to it[1].toInt() }
        val direction = if (reverse) "reverse" else "forward"
        val minimum = floors.getValue(direction)
        check(floors.values.sum() == 194)
        val missing = mutableListOf<String>()
        var complete = 0
        var writes = 0
        var first = 0
        check(samples.size == 20)
        for ((sample, row) in samples.withIndex()) {
            val (left, right, digits) = row
            for (i in 0..6) {
                val word = if ((i == 0) != reverse) left else right
                var out = controller.handle(KeyAction.Reset)
                for (c in digits) out = controller.handle(KeyAction.Raw(c))
                val index = out.candidates.take(10).indexOf(word)
                if (index == -1) {
                    missing += "$sample/$i"
                    break
                }
                if (i < 6) {
                    check(controller.handle(KeyAction.Candidate(index)).commit == word)
                    writes++
                } else {
                    complete++
                    if (index == 0) first++
                }
            }
        }
        Log.i("EnclaveMetrics", "T152 learning reverse=" + reverse + " complete=" + complete + " first=" + first + " writes=" + writes)
        // 993 simulator.py learn(), grammar disabled. Reverse and forward are not interchangeable.
        check(complete >= 16 && writes >= minimum && first >= 16) {
            "$direction complete=$complete first=$first writes=$writes required=$minimum missing=$missing"
        }
    }

    private fun counts(ranks: Map<String, Int>) =
        listOf(1, 3, 5).map { top -> ranks.values.count { it <= top } }

    @Test
    fun compareBaseTables(): Unit = runBlocking {
        val fixed = rows("cases").map { Case(it[0], it[1], it[2]) }
        check(fixed.size == 715 && fixed.map { it.id }.distinct().size == 715)
        val target = rows("targets").associate { it[0] to it[1] }
        val pairs = rows("pairs")
        check(pairs.size == 9 && target.size == 28)
        val references = fixed.associate { it.text to it.syllables }
        val oldCodes = mapOf("先调整" to "xian tiao zheng", "补充锌" to "bu chong xin", "不充值" to "bu chong zhi")
        val codes = references + oldCodes + target
        val guards = pairs.flatMapIndexed { index, pair ->
            pair.mapIndexed { side, word -> Case("pair-$index-$side", word, codes.getValue(word)) }
        }
        val cases = fixed + guards
        val failures = mutableListOf<String>()
        val layouts = listOf("t9" to null, "qw" to null, "flypy" to DoublePinyin.FLYPY, "ziranma" to DoublePinyin.ZIRANMA)
        RimeDeployer(app).exclusive {
            withContext(RimeRuntime.dispatcher) {
                for ((name, scheme) in layouts) {
                    val nine = name == "t9"
                    val old = replay(cases, true, nine, scheme)
                    val now = replay(cases, false, nine, scheme)
                    check(old.keys == now.keys && now.size == cases.size)
                    val lower = fixed.filter { old.getValue(it.id) <= 5 && now.getValue(it.id) > old.getValue(it.id) }
                    val measured = fixed.filter { it.text in target }
                    check(measured.map { it.text }.distinct().size >= 20)
                    val late = measured.filter { now.getValue(it.id) > if (nine && !it.id.startsWith("P")) 3 else 2 }
                    val protected = guards.filter { it.id.endsWith("-0") && old.getValue(it.id) <= 5 &&
                        now.getValue(it.id) > old.getValue(it.id) }
                    val changes = (lower + late + protected).distinct().joinToString { it.id + "=" + old[it.id] + "->" + now[it.id] }
                    val primary = fixed.take(675).map { it.id }.toSet()
                    fun totals(r: Map<String, Int>) = counts(r.filterKeys { it in primary })
                    Log.i("EnclaveMetrics", "T152 summary $name n=715 top135=" + totals(old) + "->" + totals(now) +
                        " X35=" + old["X35"] + "->" + now["X35"] + " targets=" + measured.size +
                        " pairs=" + guards.map { now[it.id] } + " lower/late/protected=" + changes)
                    if (lower.any { !nine || it.id != "X35" } || late.isNotEmpty() || protected.isNotEmpty()) {
                        failures.add("$name: $changes")
                    }
                }
                // Only the bidirectional learning trials load the reviewed optional dictionaries.
                for (reverse in listOf(false, true)) {
                    replay(cases, false, true, null, reverseLearning = reverse)
                }
            }
        }
        check(failures.isEmpty()) { failures.joinToString() }
    }
}

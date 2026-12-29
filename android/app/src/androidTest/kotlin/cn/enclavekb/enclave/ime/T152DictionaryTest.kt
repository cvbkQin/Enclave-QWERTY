package cn.enclavekb.enclave.ime

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.engine.LibrimeEngine
import cn.enclavekb.enclave.logic.correction.Corrector
import cn.enclavekb.enclave.logic.correction.KeyLM
import cn.enclavekb.enclave.logic.engine.ComposingEngine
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

    /** Rebuild each layout in a fresh test-only directory. Use the actual Android JNI and controller. */
    private fun replay(cases: List<Case>, previous: Boolean, nine: Boolean, scheme: DoublePinyin?): Map<String, Int> {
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
                return cases.associate { sample ->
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
            } finally {
                controller.engine.close()
                session.destroy()
            }
        } finally {
            runtime.stop()
            root.deleteRecursively()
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
            }
        }
        check(failures.isEmpty()) { failures.joinToString() }
    }
}

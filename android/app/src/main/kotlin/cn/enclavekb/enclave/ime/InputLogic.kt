package cn.enclavekb.enclave.ime

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Paint
import android.util.Log
import cn.enclavekb.enclave.logic.correction.CorrectionMemory
import cn.enclavekb.enclave.settings.DataStoreKeyValueStore
import cn.enclavekb.enclave.logic.correction.Corrector
import cn.enclavekb.enclave.logic.correction.KeyLM
import cn.enclavekb.enclave.logic.correction.TouchTrail
import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.predict.EmojiTable
import cn.enclavekb.enclave.logic.predict.EnglishPredictor
import cn.enclavekb.enclave.logic.predict.Predictor
import cn.enclavekb.enclave.logic.store.KeyValueStore
import cn.enclavekb.enclave.logic.store.LogicSettings
import cn.enclavekb.enclave.logic.text.TraditionalChinese
import cn.enclavekb.enclave.logic.touch.KeyRect
import cn.enclavekb.enclave.logic.touch.TouchCalibration
import cn.enclavekb.enclave.logic.touch.TouchPrior
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.nio.ByteBuffer

/**
 * 键盘进程里的输入逻辑（:logic，07-5）：设置、纠错表、联想、英文补全、emoji、繁体、动态热区和触点。
 * 数据在 assets/logic/（scripts/fetch-logic-android.sh 生成）；没有时对应的功能不开，打字照常。
 *
 * 线程：纠错表、繁体表在引擎线程上第一次用时加载；触点（[touch]）在主线程上用。
 */
class InputLogic private constructor(private val app: Context) {
    // 07-6：存到 DataStore，和设置页、备份同一份（键名和 iOS 一样）。
    val store: KeyValueStore = DataStoreKeyValueStore
    val settings = LogicSettings(store)
    val memory = CorrectionMemory(store)
    val trail = TouchTrail()
    val calibration = TouchCalibration(store)
    val prior = TouchPrior(calibration)
    val predictor = Predictor(store)
    val english = EnglishPredictor(store)

    /** 全键盘、九宫格的纠错表（APK 里没有时为 null）。只在引擎线程上用。 */
    val qwertyLM: KeyLM? by lazy { openKeyLM(KeyLM.QWERTY_FILE) }
    val nineKeyLM: KeyLM? by lazy { openKeyLM(KeyLM.NINE_KEY_FILE) }
    /**
     * 主线程用的一份全键盘可能性表（iOS syllableLM，和引擎线程上的分开：KeyLM 查过的会记下来，不是线程安全的）。
     * 九宫格拼音栏给一样长的读法排序用。映射同一个文件，不多占内存。
     */
    val syllableLM: KeyLM? by lazy { openKeyLM(KeyLM.QWERTY_FILE) }

    val emoji: EmojiTable? by lazy {
        readAsset("$ASSET_DIR/emoji/zh_emoji.tsv")?.let { bytes ->
            val paint = Paint()
            EmojiTable(String(bytes, Charsets.UTF_8)) { paint.hasGlyph(it) }
        }
    }

    val traditional: TraditionalChinese? by lazy {
        val chars = readAsset("$ASSET_DIR/traditional/${TraditionalChinese.CHARS_FILE}") ?: return@lazy null
        val phrases = readAsset("$ASSET_DIR/traditional/${TraditionalChinese.PHRASES_FILE}") ?: return@lazy null
        TraditionalChinese(String(chars, Charsets.UTF_8), ByteBuffer.wrap(phrases))
    }

    /** 常用词、常用语（07-6 做存储和页面时接上），键盘弹出时写成短语表。 */
    var commonWords: () -> List<cn.enclavekb.enclave.logic.common.PhraseEntry> = { emptyList() }
    var priorityPhrases: () -> List<cn.enclavekb.enclave.logic.common.PhraseEntry> = { emptyList() }

    private var correctors: Triple<Corrector?, Corrector?, Corrector?>? = null
    private var correctorScheme: DoublePinyin? = null

    /**
     * 引擎外层这次用的配置。deployedVersion 是已部署词库的版本（带 +sp:flypy 这样的后缀）。只在引擎线程上调用。
     */
    fun engineConfig(deployedVersion: String?, nineKey: Boolean = false): ComposingEngine.Config {
        val scheme = deployedVersion?.let(DoublePinyin::fromVersion)
        if (correctors == null || correctorScheme != scheme) {
            correctors = Triple(
                qwertyLM?.let { Corrector(it, false) },
                nineKeyLM?.let { Corrector(it, true) },
                if (scheme != null) qwertyLM?.let { Corrector(it, false, scheme) } else null,
            )
            correctorScheme = scheme
        }
        val (qwerty, nine, double) = correctors!!
        emoji?.enabled = settings.emojiSuggestions
        return ComposingEngine.Config(
            nineKey = nineKey,
            qwertyCorrector = qwerty,
            nineKeyCorrector = nine,
            doublePinyinCorrector = double,
            doublePinyin = scheme,
            doublePinyinMixFull = deployedVersion?.let(DoublePinyin::mixesFull) ?: false,
            correctsQwerty = memory.isEnabled(false),
            correctsNineKey = memory.isEnabled(true),
            memory = memory,
            touchTrail = trail,
            emoji = emoji,
            priorityPhrases = priorityPhrases().map { it.text }.toSet(),
        )
    }

    /** 键盘弹出时：读校准开关；中文联想表、英文词表在后台读（没读完之前不联想）。不在主线程调用。 */
    fun prepare(sharedDir: File?) {
        sharedDir?.let { predictor.load(File(it, Predictor.FILE_NAME)) }
        if (predictor.englishEnabled) english.load { name -> readAsset("$ASSET_DIR/english/$name.tsv") }
    }

    /** 键盘收起：学到的英文词、手指习惯写回去。 */
    fun flush() {
        calibration.flush()
        english.flush()
    }

    // MARK: 键盘界面（07-4）用的触摸接口，主线程调用

    /**
     * 动态热区：手指落在 (x, y)，原本命中 hit；raw 是正在拼的拼音（没在拼时 null）。返回判给的键。
     * keys 是这一页所有的键（坐标和 hit 同一套）。
     */
    fun resolveTouch(x: Float, y: Float, hit: KeyRect, keys: List<KeyRect>, raw: String?, doublePinyin: DoublePinyin? = null): KeyRect {
        if (raw == null && !calibration.hasShifts) return hit
        return prior.resolve(x, y, hit, keys, raw, doublePinyin)
    }

    /** 按下了一个键（已经判好）：字母、九宫格数字记落点给纠错和校准；删除撤掉最后一个；别的键清空。 */
    fun keyTouched(key: KeyRect, x: Float, y: Float, isDelete: Boolean = false) {
        val entry = prior.trailEntry(key, x, y)
        when {
            entry != null -> {
                trail.record(entry.first, entry.second)
                prior.calibrationKey(key)?.let { calibration.observe(it, entry.second.dx, entry.second.dy) }
            }
            isDelete -> { trail.dropLast(); calibration.undo() }
            else -> { trail.clear(); calibration.confirm() }
        }
    }

    private fun openKeyLM(name: String): KeyLM? = try {
        // keylm 不压缩地放在 APK 里（app/build.gradle.kts 的 noCompress），直接映射，不读进内存。
        app.assets.openFd("$ASSET_DIR/keylm/$name").use { afd ->
            KeyLM.map(FileInputStream(afd.fileDescriptor).channel, afd.startOffset, afd.length)
        }
    } catch (_: FileNotFoundException) {
        null
    } catch (e: Exception) {
        Log.w(TAG, "open $name failed", e)
        null
    }

    private fun readAsset(path: String): ByteArray? = try {
        app.assets.open(path).use { it.readBytes() }
    } catch (_: FileNotFoundException) {
        null
    }

    companion object {
        private const val TAG = "EnclaveLogic"
        private const val PREFS = "enclave_logic"
        const val ASSET_DIR = "logic"

        @Volatile private var instance: InputLogic? = null

        fun get(context: Context): InputLogic =
            instance ?: synchronized(this) { instance ?: InputLogic(context.applicationContext).also { instance = it } }
    }
}

/** SharedPreferences 的 KeyValueStore（07-6 换成 DataStore 时只换这里）。 */
class PrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getBoolean(key: String): Boolean? = if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    override fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

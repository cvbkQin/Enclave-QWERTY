package cn.enclavekb.enclave.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.enclaveStore: DataStore<Preferences> by preferencesDataStore(name = "enclave")

/**
 * 设置的存储（对应 iOS 的 App Group UserDefaults，`Shared/SharedStorage.swift`）：一个 Preferences DataStore。
 * 键盘和 App 在同一个进程里，共用这一个实例；键盘读 [snapshot]（同步，不等），App 的界面收 [settings] 流。
 * 键名照 iOS：整份设置在 `settings.v1`（JSON），其他开关各自一个键（见 [PrefKeys]）。
 */
object Prefs {
    private lateinit var store: DataStore<Preferences>
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var data: StateFlow<Preferences>
        private set

    val isReady: Boolean get() = ::data.isInitialized

    /** Application.onCreate 里调一次。第一次读要等文件读完（很小，几毫秒）。 */
    fun init(context: Context) {
        if (isReady) return
        store = context.applicationContext.enclaveStore
        val first = runBlocking { store.data.first() }
        data = store.data.stateIn(scope, SharingStarted.Eagerly, first)
    }

    internal suspend fun persisted(): Preferences = store.data.first()

    val snapshot: Preferences get() = data.value

    val settings: StateFlow<EnclaveSettings> by lazy {
        data.map { EnclaveSettings.decode(it[SETTINGS]) }.stateIn(scope, SharingStarted.Eagerly, EnclaveSettings.decode(snapshot[SETTINGS]))
    }

    fun currentSettings(): EnclaveSettings = EnclaveSettings.decode(snapshot[SETTINGS])

    internal val aiRouteRevision = stringPreferencesKey("ai.routeRevision")
    private val routeFields = listOf("baseURL", "model", "temperature", "maxTokens", "separateAnswer",
        "answerBaseURL", "answerModel", "answerTemperature", "answerMaxTokens")

    suspend fun updateSettings(transform: (EnclaveSettings) -> EnclaveSettings) {
        store.edit { prefs ->
            val old = EnclaveSettings.decode(prefs[SETTINGS])
            val next = transform(old)
            // 直接切换问答共用方式也要作废旧请求和补写，改回原值不恢复旧任务。
            if (routeFields.any { old.json[it] != next.json[it] }) {
                prefs[aiRouteRevision] = java.util.UUID.randomUUID().toString()
            }
            prefs[SETTINGS] = next.encode()
        }
    }

    /** 界面上点开关用：不等写完。 */
    fun setSettings(key: String, value: Any?) = scope.launch { updateSettings { it.with(key, value) } }

    fun setSettingsFuzzy(groups: Set<FuzzyPinyin>) = scope.launch { updateSettings { it.withFuzzy(groups) } }

    suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit { block(it) }
    }

    fun launchEdit(block: (MutablePreferences) -> Unit) = scope.launch { edit(block) }

    fun bool(key: PrefKeys.Bool): Boolean = snapshot[key.key] ?: key.default

    fun setBool(key: PrefKeys.Bool, value: Boolean) = launchEdit { it[key.key] = value }

    private val SETTINGS = stringPreferencesKey(EnclaveSettings.KEY)
}

/** 键名和默认值都照 iOS（每个键后面注明 iOS 里在哪）。 */
object PrefKeys {
    class Bool(name: String, val default: Boolean) {
        val key = booleanPreferencesKey(name)
        val name: String get() = key.name
    }

    // Shared/Predictor.swift
    val prediction = Bool("prediction.enabled", true)
    val predictionEnglish = Bool("prediction.english", true)
    val predictionSpaceChain = Bool("prediction.spaceChain", true)
    // Shared/EmojiSuggestions.swift
    val emojiSuggestions = Bool("emojiSuggestions.enabled", true)
    // Shared/Correction/CorrectionMemory.swift
    val correctionQwerty = Bool("correction.qwerty", true)
    val correctionNineKey = Bool("correction.nineKey", true)
    // Shared/TouchCalibration.swift
    val touchCalibration = Bool("touch.calibration.enabled", true)
    // Keyboard/WordPanel.swift
    val pickAutoClose = Bool("pick.autoClose", true)
    // Shared/AIHistory.swift
    val historyEnabled = Bool("history.enabled", true)
    val historyRetentionDays = intPreferencesKey("history.retentionDays")
    // Shared/Loc.swift：system / zh / en / ja
    val appLanguage = stringPreferencesKey("appLanguage")
    // Shared/CommonWords.swift
    val useTextReplacement = Bool("commonWords.useTextReplacement", false)
    val useContacts = Bool("commonWords.useContacts", false)
    val commonWords = stringPreferencesKey("commonWords.v2")
    val keyboardPhrases = stringPreferencesKey("commonWords.keyboard.v2")
    // Shared/UsageStats.swift 里常用词上屏的按天计数（07-11）：只在本机，不备份。
    val wordUsageDaily = stringPreferencesKey("stats.wordDaily")
    // Shared/GrammarModel.swift
    val grammarEnabled = Bool("grammar.enabled", true)
    val grammarDownloadedLine = stringPreferencesKey("grammar.downloadedLine")
    val grammarDownloadedAt = longPreferencesKey("grammar.downloadedAt")
    val grammarDownloadedVersion = stringPreferencesKey("grammar.downloadedVersion")
    val grammarLine = stringPreferencesKey("grammar.line")
    // App/GrammarDownloader.swift 的 GrammarProgress（iOS bug #52）：从头下那一刻清单里的 sha256、版本、地址，
    // 续传用的 ETag / Last-Modified 和文件总大小（dicts.GrammarStart）。下完、换线路、删掉时清掉；不备份。
    val grammarStartSha = stringPreferencesKey("grammar.progress.sha256")
    val grammarStartVersion = stringPreferencesKey("grammar.progress.version")
    val grammarStartUrl = stringPreferencesKey("grammar.progress.url")
    val grammarStartValidator = stringPreferencesKey("grammar.progress.validator")
    val grammarStartTotal = longPreferencesKey("grammar.progress.total")
    // App/ExtDicts.swift
    val extDictsInstalled = stringPreferencesKey("extDicts.installed")
    val extDictsOff = stringSetPreferencesKey("extDicts.off")
    val extDictsRemovedBuiltins = stringSetPreferencesKey("extDicts.removedBuiltins")
    val extDictsBuiltinServer = stringPreferencesKey("extDicts.builtinServer")
    val extDictsCatalog = stringPreferencesKey("extDicts.catalog")
    val extDictsCatalogETag = stringPreferencesKey("extDicts.catalogETag")
    // App/DictAutoUpdate.swift
    val dictsAutoUpdate = Bool("dicts.autoUpdate", true)
    val dictsLastCheck = longPreferencesKey("dicts.lastCheck")
    val dictsLastFailure = longPreferencesKey("dicts.lastFailure")
    // App/DictAutoUpdate.swift 的 recent、seenIDs：页面顶上「自动更新了…」提示和「刚更新」（JSON，dicts.RecentUpdate），
    // 看过的在线词库（没看过的标「新」；没有这个键表示还没看过热门词库页，第一次不标）。不备份。
    val dictsRecentUpdate = stringPreferencesKey("dicts.recentUpdate")
    val dictsSeenCatalog = stringSetPreferencesKey("dicts.seenCatalog")
    // App/Backup/Backup.swift
    val backupItems = stringSetPreferencesKey("backup.items")
    val backupLastExport = longPreferencesKey("backup.lastExport")
    /** iOS 的「我的预设」（安卓 07-8 才有）：从 iOS 备份恢复来的原样存着，再导出时带回去。 */
    val savedApisRaw = stringPreferencesKey("backup.savedAPIs.raw")
    // Shared/ClipboardHistory.swift（07-9）：只在本机，不备份、不同步。
    val clipboardEnabled = Bool("clipboard.history.enabled", true)
    val clipboardAutoSave = Bool("clipboard.autoSave", false)
    val clipboardMaxCount = intPreferencesKey("clipboard.maxCount")
    val clipboardConsentAt = doublePreferencesKey("clipboard.autoSave.consentAt")
    val clipboardPanelLeftAt = doublePreferencesKey("clipboard.panelLeftAt")
    /** 安卓专有：上次看过的那次复制（ClipDescription 的时间戳，iOS 用 changeCount）。 */
    val clipboardLastSeen = longPreferencesKey("android.clipboard.lastSeen")
    // App/SettingsView.swift DoublePinyin.lastChosen：最近选的双拼方案，「打法」切回全拼再切双拼时还是它（不备份）。
    val doublePinyinLastScheme = stringPreferencesKey("doublePinyin.lastScheme")
    // Shared/CommonWords.swift：键盘常用语的显示方式 both / title / content
    val phraseDisplay = stringPreferencesKey("commonWords.keyboard.display")
    // Keyboard/KeyboardModel+Clipboard.swift：「常用 / 剪贴板」左栏占的比例
    val quickSplit = doublePreferencesKey("quick.split")
    /** 安卓专有：看过启用引导。 */
    val setupSeen = Bool("android.setupSeen", false)

    /** 备份「设置」一项里带上的布尔开关（键表见 BackupFormat.settingsDefaultsKeys）。 */
    val backupBools = listOf(
        prediction, predictionEnglish, predictionSpaceChain, emojiSuggestions,
        correctionQwerty, correctionNineKey, touchCalibration, pickAutoClose,
        historyEnabled, useTextReplacement, useContacts, grammarEnabled,
    )
}

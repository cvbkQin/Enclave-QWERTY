package cn.enclavekb.enclave

import android.app.Application
import android.content.Context
import cn.enclavekb.enclave.diag.Diagnostics
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.ime.InputLogic
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.PhraseSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 进程启动时准备共用的东西（主 App 和键盘在同一个进程）：设置存储、诊断记录、扩展词库和整句模型的状态。
 * 都很轻（读几个小文件），不联网。
 */
class EnclaveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // :voice 进程（07-7 的本地语音识别）只跑识别，不碰设置、剪贴板、诊断、词库：
        // DataStore 不能两个进程同时开同一个文件，诊断记录两个进程同时写会互相覆盖，也省下这个进程的内存和启动时间。
        if (cn.enclavekb.enclave.voice.VoiceService.isVoiceProcess(this)) return
        Prefs.init(this)
        // 07-8：AI 的设置、Key、历史。
        cn.enclavekb.enclave.aiapp.AiServices.init(this)
        Diagnostics.init(this)
        cn.enclavekb.enclave.clipboard.ClipboardRecords.init(this)
        ExtDictStore.init(this)
        GrammarDownloader.init(this)
        Deploy.init(this)
        // :logic（07-5）的常用词、常用语从这里取；改模糊拼音、双拼后自动重新部署（照 iOS，改完切回键盘就能用）。
        InputLogic.get(this).apply {
            commonWords = PhraseSync::entries
            priorityPhrases = PhraseSync::priority
        }
        appScope.launch {
            Prefs.settings.map { Triple(it.fuzzyPinyin, it.doublePinyin, it.doublePinyinMixFull) }
                .distinctUntilChanged().drop(1)
                .collect { ExtDictStore.redeploySoon() }
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

/** 词库部署的入口：装、删、开关扩展词库，下完整句模型，都走这里重新部署。 */
object Deploy {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var deployer: RimeDeployer
        private set

    fun init(context: Context) {
        deployer = RimeDeployer(context)
        ExtDictStore.onRedeploy = { deployUntilCurrent() }
    }

    fun deployNow() = scope.launch { deployUntilCurrent(force = true) }

    /** 部署途中又改了（开关了词库、下完了模型）：再部署一次，最多三次。 */
    suspend fun deployUntilCurrent(force: Boolean = false) {
        var first = force
        repeat(3) {
            if (!first && deployer.isDeployed) return
            first = false
            if (!deployer.deploy()) return
        }
    }
}

package cn.enclavekb.enclave

import android.app.Application
import android.content.Context
import cn.enclavekb.enclave.diag.Diagnostics
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.ime.InputLogic
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.PhraseSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        // :deploy 进程（07-6）只编译词库：同样不开 DataStore、不碰诊断，主进程的东西一样都不要。
        if (cn.enclavekb.enclave.rime.DeployService.isDeployProcess(this)) return
        // :host 进程只在 debug 包里有：仪器测试用的另一个进程里的输入框（像微信那样跨进程连键盘），什么都不用准备，也不能和主进程同时开 DataStore。
        if (isTestHostProcess()) return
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

    private fun isTestHostProcess(): Boolean {
        val name = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            android.app.Application.getProcessName()
        } else {
            runCatching { java.io.File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrNull()
        }
        return name == "$packageName:host"
    }
}

/** 词库部署的入口：装、删、开关扩展词库，下完整句模型，都走这里重新部署。 */
object Deploy {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var deployer: RimeDeployer
        private set

    fun init(context: Context) {
        deployer = RimeDeployer(context)
        // 上次换词库换到一半进程被杀：先退回旧版（几次改名，在键盘读目录之前做完）；临时目录放后台删。
        deployer.dirs.rollBack()
        scope.launch { deployer.exclusive { withContext(Dispatchers.IO) { deployer.dirs.deleteLeftovers() } } }
        ExtDictStore.onRedeploy = { deployUntilCurrent() }
    }

    private val active = cn.enclavekb.enclave.rime.DeployRequests()
    val running = active.running

    /** 异步工作真正开始前重读，避免使用页面上一次重组时的状态。 */
    internal fun currentStatus(ownRequest: Boolean = false): DeploymentStatus {
        val busy = active.running.value > (if (ownRequest) 1 else 0) || RimeDeployer.isRunning ||
            ExtDictStore.pendingDeploy.value != null || GrammarDownloader.state.value.verifying
        val failure = (RimeDeployer.state.value as? RimeDeployer.State.Failed)?.retryable
        return DeploymentStatus.resolve(busy, failure, !busy && deployer.interrupted,
            !busy && failure == null && deployer.isDeployed)
    }

    /** 点击只能在没有执行中或等待中的部署时启动，不排入第二个强制任务。 */
    internal fun retryWhenIdle(requested: DeploymentStatus) {
        if (!requested.canRetry && requested != DeploymentStatus.READY) return
        if (ExtDictStore.pendingDeploy.value != null || RimeDeployer.isRunning ||
            GrammarDownloader.state.value.verifying || !active.tryManual()) return
        scope.launch {
            try {
                val latest = currentStatus(ownRequest = true)
                if (latest == requested) runPasses(true)
            } finally {
                active.finish()
            }
        }
    }

    fun deployNow() = retryWhenIdle(currentStatus())

    /** 部署到最新（App 启动时）：放在进程级的协程里，用户中途退出 App 也接着部署完。 */
    fun ensureCurrent() = scope.launch { deployUntilCurrent() }

    /**
     * 部署途中又改了（开关了词库、下完了模型）：再部署一次，最多三次。不是强制的那几次拿到锁后再看一次是不是已经最新，
     * 排在别的部署后面的不再重复部署（[RimeDeployer.deploy] 的 onlyIfNeeded）。
     */
    suspend fun deployUntilCurrent(force: Boolean = false) {
        active.startAutomatic()
        try {
            runPasses(force)
        } finally {
            active.finish()
        }
    }

    private suspend fun runPasses(force: Boolean) {
        if ((RimeDeployer.state.value as? RimeDeployer.State.Failed)?.retryable == false) return
        var forced = force
        repeat(3) { pass ->
            if (!forced && deployer.isDeployed) return
            if (!deployer.deploy(onlyIfNeeded = !forced, followUp = pass > 0)) return
            forced = false
        }
    }
}

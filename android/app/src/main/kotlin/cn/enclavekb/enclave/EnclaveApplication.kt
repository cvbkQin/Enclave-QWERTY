package cn.enclavekb.enclave

import android.app.Application
import android.content.Context
import cn.enclavekb.enclave.diag.Diagnostics
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 进程启动时准备共用的东西（主 App 和键盘在同一个进程）：设置存储、诊断记录、扩展词库和整句模型的状态。
 * 都很轻（读几个小文件），不联网。
 */
class EnclaveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Diagnostics.init(this)
        ExtDictStore.init(this)
        GrammarDownloader.init(this)
        Deploy.init(this)
    }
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

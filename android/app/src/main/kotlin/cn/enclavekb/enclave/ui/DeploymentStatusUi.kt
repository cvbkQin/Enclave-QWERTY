package cn.enclavekb.enclave.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.rime.DeploymentFailure
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.Prefs

/** 各页共享状态优先级和操作条件，接续期间不闪回上一轮结果。 */
@Composable
internal fun currentDeploymentStatus(deploy: RimeDeployer.State): DeploymentStatus {
    val pending by ExtDictStore.pendingDeploy.collectAsState()
    val running by Deploy.running.collectAsState()
    val progress by RimeDeployer.progress.collectAsState()
    val grammar by GrammarDownloader.state.collectAsState()
    val ext by ExtDictStore.state.collectAsState()
    val settings by Prefs.settings.collectAsState()
    val busy = pending != null || running != 0 || progress != null || isBusy(deploy)
    val failure = (deploy as? RimeDeployer.State.Failed)?.retryable
    // 下载字节、文件复制计数变化时不反复读已部署目录。
    return remember(busy, failure, deploy is RimeDeployer.State.Done, ResumeTick.value,
        grammar.installed, grammar.enabled, grammar.downloadedAt, ext.off, ext.removedBuiltins,
        ext.installed, ext.builtinServer, settings) {
        DeploymentStatus.resolve(busy, failure, !busy && Deploy.deployer.interrupted,
            !busy && failure == null && Deploy.deployer.isDeployed)
    }
}

@Composable
internal fun DeploymentStatus.label(): String = when (this) {
    DeploymentStatus.BUSY -> stringResource(R.string.deploy_running)
    DeploymentStatus.INITIAL -> stringResource(R.string.dicts_status_needed)
    DeploymentStatus.UNCONFIRMED -> L("状态待确认", "Status unknown", "状態を確認できません")
    DeploymentStatus.INTERRUPTED -> L("部署中断", "Interrupted", "適用中断")
    DeploymentStatus.FAILED -> stringResource(R.string.deploy_failed)
    DeploymentStatus.READY -> stringResource(R.string.deploy_ready)
}

@Composable
fun deployFailureText(failed: RimeDeployer.State.Failed): String =
    when (DeploymentFailure.resolve(failed.retryable, failed.stage?.stage, failed.code)) {
        DeploymentFailure.UNCONFIRMED -> L("无法确认部署是否结束。", "Installation status is unknown.", "適用が終了したか確認できません。")
        DeploymentFailure.COMPILE -> stringResource(R.string.deploy_compile_failed)
        DeploymentFailure.GENERAL -> stringResource(R.string.deploy_failed)
        DeploymentFailure.SYSTEM -> stringResource(R.string.deploy_error_code, failed.code.orEmpty())
    }

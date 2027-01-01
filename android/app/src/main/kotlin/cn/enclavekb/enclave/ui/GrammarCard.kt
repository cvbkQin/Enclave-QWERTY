package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.DictUpdatePolicy
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.dicts.GrammarModel
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs

/*
 * 词库页的「整句模型」卡（iOS App/GrammarCard.swift，design/dict-update DU1）：大数字（MB 或 %）后面一个彩色小标签，
 * 一眼看出是未下载、正在下载、已暂停、下载失败、正在装进词库、已下载（关掉开关时「已关闭」）。
 * 有新版本只提示，点「更新」才下，用已经拿到的清单判断，不为这个另外联网（05 隐私政策）。
 * 安卓没有 iOS 的「重试中」倒计时：网络断了直接算下载失败，点「重试」接着下。
 */

private enum class GrammarPhase { NOT_DOWNLOADED, DOWNLOADING, PAUSED, FAILED, VERIFYING, WAITING, INSTALLING, INSTALLED, OFF }

@Composable
fun GrammarCard() {
    val g by GrammarDownloader.state.collectAsState()
    val deploy by RimeDeployer.state.collectAsState()
    val ext by ExtDictStore.state.collectAsState()
    val prefs by Prefs.data.collectAsState()
    val status = currentDeploymentStatus(deploy)
    val busy = status == DeploymentStatus.BUSY
    var confirmDelete by remember { mutableStateOf(false) }
    val active = g.installed && g.enabled && status == DeploymentStatus.READY
    val failedDeploy = deploy as? RimeDeployer.State.Failed
    val canRetry = status.canRetry
    val phase = when {
        g.verifying -> GrammarPhase.VERIFYING
        g.downloading -> GrammarPhase.DOWNLOADING
        g.failure != null && !g.installed -> GrammarPhase.FAILED
        g.installed && !g.enabled -> GrammarPhase.OFF
        active -> GrammarPhase.INSTALLED
        g.installed -> if (busy) GrammarPhase.INSTALLING else GrammarPhase.WAITING
        g.paused -> GrammarPhase.PAUSED
        else -> GrammarPhase.NOT_DOWNLOADED
    }
    val percent = "${(g.fraction * 100).toInt()}"
    val modelSize = megabytes(g.installedSize ?: g.expected)

    DashCard {
        DashCardHeader(R.drawable.ic_ai, stringResource(R.string.grammar_title), DashColors.input, note = "CC BY 4.0")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (phase) {
                GrammarPhase.NOT_DOWNLOADED -> {
                    BadgeHeader(megabytes(g.expected), "MB", phase)
                    SmallText(stringResource(R.string.grammar_about))
                    LinePicker(g, showsNote = false)
                    PrimaryButton(stringResource(R.string.grammar_download)) { GrammarDownloader.download() }
                }
                GrammarPhase.DOWNLOADING -> {
                    BadgeHeader(if (g.knownTotal) percent else megabytes(g.received), if (g.knownTotal) "%" else "MB",
                        phase, waiting = g.seconds > 0)
                    if (g.retry > 0) RetryMessage(g.retry, g.seconds)
                    if (g.knownTotal) GrammarBar(g.fraction, MaterialTheme.colorScheme.primary)
                    SmallText(progressText(g))
                    LinePicker(g, showsNote = true)
                    SoftButton(stringResource(R.string.grammar_pause)) { GrammarDownloader.pause() }
                }
                GrammarPhase.PAUSED -> {
                    if (g.knownTotal) BadgeHeader(percent, "%", phase) else BadgeHeader(megabytes(g.received), "MB", phase)
                    if (g.knownTotal) GrammarBar(g.fraction, MaterialTheme.colorScheme.onSurfaceVariant)
                    SmallText(progressText(g))
                    LinePicker(g, showsNote = true)
                    PrimaryButton(stringResource(R.string.grammar_resume_button)) { GrammarDownloader.download() }
                }
                GrammarPhase.FAILED -> {
                    if (g.knownTotal) BadgeHeader(percent, "%", phase) else BadgeHeader(megabytes(g.received), "MB", phase)
                    if (g.knownTotal) GrammarBar(g.fraction, DashColors.redText())
                    SmallText(if (g.exhausted) RetryCopy.exhausted else failureText(g.failure), DashColors.redText())
                    if (g.received > 0) SmallText(progressText(g))
                    // 失败时不另外显示线路选择：换线路就用下面这个按钮，从头下。
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(stringResource(R.string.grammar_retry)) { GrammarDownloader.download() }
                        val other = if (g.line == GrammarModel.Line.GLOBAL) GrammarModel.Line.CN else GrammarModel.Line.GLOBAL
                        SoftButton(stringResource(if (other == GrammarModel.Line.CN) R.string.grammar_switch_to_cn else R.string.grammar_switch_to_global)) {
                            GrammarDownloader.setLine(other)
                            GrammarDownloader.download()
                        }
                    }
                }
                GrammarPhase.VERIFYING, GrammarPhase.INSTALLING -> {
                    BadgeHeader(if (g.verifying) megabytes(g.received) else modelSize, "MB", phase)
                    if (!g.verifying) SmallText(L("文件已保留，正在等待本机部署完成。", "File saved. Waiting for installation.", "ファイルは保存されています。端末での適用を待っています。"))
                }
                GrammarPhase.INSTALLED, GrammarPhase.OFF, GrammarPhase.WAITING -> {
                    if (phase == GrammarPhase.WAITING && canRetry) SmallText(L("文件已保留，在上方重试部署即可。", "The file is saved. Retry installation above.", "ファイルは保存されています。上のカードから再試行できます。"))
                    BadgeHeader(modelSize, "MB", phase)
                    if (!busy && status != DeploymentStatus.UNCONFIRMED) updateVersion(g, ext)?.let { UpdateBar(it, megabytes(ext.catalog.grammar?.size ?: g.expected)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.grammar_use), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Switch(g.enabled, { GrammarDownloader.setEnabled(it) }, enabled = !busy && status != DeploymentStatus.UNCONFIRMED)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        downloadedText(prefs[PrefKeys.grammarDownloadedLine], g.downloadedAt)?.let { SmallText(it) }
                        if (phase != GrammarPhase.WAITING) SmallText(stringResource(if (g.enabled) R.string.grammar_footer else R.string.grammar_off_note))
                    }
                    failedDeploy?.takeIf { it.retryable }?.let { SmallText(deployFailureText(it), DashColors.redText()) }
                    g.failure?.let { SmallText(if (g.exhausted) RetryCopy.exhausted else failureText(it), DashColors.redText()) }
                    Text(
                        stringResource(R.string.grammar_delete),
                        Modifier.clip(RoundedCornerShape(6.dp)).then(if (busy || status == DeploymentStatus.UNCONFIRMED) Modifier else Modifier.clickable { confirmDelete = true }).padding(vertical = 4.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.grammar_delete_confirm)) },
            confirmButton = {
                TextButton({ GrammarDownloader.delete(); confirmDelete = false }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** 「391」：MB，四舍五入。 */
private fun megabytes(bytes: Long) = "${Math.round(bytes / 1_000_000.0)}"

/** 服务器上的模型换了版本（DU1 ⑧）：返回新版本号。更早下的没记版本按大小比。 */
private fun updateVersion(g: GrammarDownloader.State, ext: ExtDictStore.State): String? {
    val server = ext.catalog.grammar ?: return null
    if (!g.installed || server.version.isEmpty()) return null
    val local = g.downloadedVersion
    if (local != null) return server.version.takeIf { DictUpdatePolicy.compare(it, local) > 0 }
    val size = server.size ?: return null
    val installed = g.installedSize ?: return null
    return server.version.takeIf { size != installed }
}

@Composable
private fun lineName(line: GrammarModel.Line) =
    stringResource(if (line == GrammarModel.Line.CN) R.string.grammar_line_name_cn else R.string.grammar_line_name_global)

/** 「176 / 391 MB · 非中国大陆线路」。 */
@Composable
private fun progressText(g: GrammarDownloader.State) = if (!g.knownTotal) "${megabytes(g.received)} MB · " + lineName(g.line) else "${megabytes(g.received)} / ${megabytes(g.expected)} MB · " + lineName(g.line)

/** 「非中国大陆线路 · 11月26日下载」。 */
@Composable
private fun downloadedText(lineRaw: String?, at: Long?): String? {
    val line = GrammarModel.Line.of(lineRaw) ?: return null
    val name = lineName(line)
    return if (at == null) name else name + " · " + stringResource(R.string.grammar_downloaded_on, monthDay(at))
}

@Composable
private fun failureText(failure: GrammarDownloader.Failure?) =
    stringResource(if (failure == GrammarDownloader.Failure.CORRUPT) R.string.grammar_corrupt else R.string.grammar_network)

/** 大数字 + 单位 + 状态小标签。 */
@Composable
private fun BadgeHeader(value: String, unit: String, phase: GrammarPhase, waiting: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        DashBigNumber(value, unit)
        Spacer(Modifier.width(10.dp))
        if (waiting) {
            val color = MaterialTheme.colorScheme.primary
            StatusBadge(RetryCopy.waiting, color, color.copy(alpha = 0.12f))
        } else GrammarBadge(phase)
    }
}

/** 小标签的颜色照 iOS GrammarBadge：灰（未下载、已暂停、已关闭）、紫（下载中、安装中）、红（失败）、绿（已下载）。 */
@Composable
private fun GrammarBadge(phase: GrammarPhase) {
    val purple = MaterialTheme.colorScheme.primary
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    when (phase) {
        GrammarPhase.NOT_DOWNLOADED -> StatusBadge(stringResource(R.string.grammar_badge_not_downloaded), gray, DashColors.grayFill())
        GrammarPhase.DOWNLOADING -> StatusBadge(stringResource(R.string.grammar_downloading), purple, purple.copy(alpha = 0.12f))
        GrammarPhase.PAUSED -> StatusBadge(stringResource(R.string.grammar_badge_paused), gray, DashColors.grayFill())
        GrammarPhase.FAILED -> StatusBadge(stringResource(R.string.grammar_badge_failed), DashColors.redText(), Color(0xFFFF3B30).copy(alpha = 0.12f))
        GrammarPhase.VERIFYING -> StatusBadge(L("正在校验", "Checking file", "検証中"), purple, purple.copy(alpha = 0.12f), spinning = true)
        GrammarPhase.WAITING -> StatusBadge(L("已下载，等待部署", "Downloaded, not yet active", "ダウンロード済み・適用待ち"), gray, DashColors.grayFill())
        GrammarPhase.INSTALLING -> StatusBadge(stringResource(R.string.grammar_badge_installed), purple, purple.copy(alpha = 0.12f))
        GrammarPhase.INSTALLED -> StatusBadge(
            L("已启用", "Enabled", "有効"), DashColors.greenText(), Color(0xFF34C759).copy(alpha = 0.15f), icon = R.drawable.ic_check,
        )
        GrammarPhase.OFF -> StatusBadge(stringResource(R.string.grammar_badge_off), gray, DashColors.grayFill())
    }
}

/** 进度条：高 6，两头圆，颜色跟标签走。 */
@Composable
private fun GrammarBar(fraction: Float, color: Color) {
    LinearProgressIndicator(
        { fraction }, Modifier.fillMaxWidth().height(6.dp), color = color, trackColor = DashColors.grayFill(),
        strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
    )
}

/** 「下载线路」两段选择（安卓分段按钮）；有进度时下面一行「换线路要从头下」。下载中换线路：从新线路从头下，不弹确认。 */
@Composable
private fun LinePicker(g: GrammarDownloader.State, showsNote: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallText(stringResource(R.string.grammar_line))
        Segmented(listOf(GrammarModel.Line.GLOBAL, GrammarModel.Line.CN), g.line, {
            stringResource(if (it == GrammarModel.Line.CN) R.string.grammar_line_cn else R.string.grammar_line_global)
        }) { line ->
            val restart = g.downloading
            GrammarDownloader.setLine(line)
            if (restart) GrammarDownloader.download()
        }
        if (showsNote) SmallText(stringResource(R.string.grammar_line_restart))
    }
}

/** 有新版本：浅紫底一条，右边「更新」（391 MB 太大，不自动下）。 */
@Composable
private fun UpdateBar(version: String, size: String) {
    val purple = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(purple.copy(alpha = 0.12f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_history), contentDescription = null, tint = purple, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.grammar_update_title, editionText(version)), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
            SmallText(stringResource(R.string.grammar_update_size, size))
        }
        Button({ GrammarDownloader.download() }, Modifier.padding(start = 8.dp).height(32.dp), contentPadding = ButtonDefaults.TextButtonContentPadding, colors = primaryButtonColors()) {
            Text(stringResource(R.string.dicts_update))
        }
    }
}

/** 整条浅紫按钮（iOS SoftPurpleButtonStyle）。 */
@Composable
internal fun SoftButton(title: String, onClick: () -> Unit) {
    val purple = MaterialTheme.colorScheme.primary
    FilledTonalButton(
        onClick, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = purple.copy(alpha = 0.12f), contentColor = purple),
    ) { Text(title, fontWeight = FontWeight.SemiBold) }
}

@Composable
internal fun RetryMessage(attempt: Int, seconds: Int) {
    val description = if (seconds > 0) RetryCopy.waiting else RetryCopy.retry(attempt)
    androidx.compose.material3.Text(
        if (seconds > 0) RetryCopy.countdown(seconds, attempt) else description,
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
        },
        style = MaterialTheme.typography.bodyMedium,
    )
}

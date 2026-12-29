package cn.enclavekb.enclave.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ime.EnclaveImeService
import cn.enclavekb.enclave.ime.KeyMetrics
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.rime.RimeDeployer

/*
 * 测试工具页（T128，02 定稿 design/android-对齐/测试工具页/说明.md）：三张卡，打字速度（照 iOS TypingSpeedCard）→ 试打 → 词库部署。
 * 只在开发版有。回到这页（ResumeTick）重读按键耗时、重看默认输入法。
 */

/** 等宽数字。 */
private val Tabular = "tnum"

@Composable
fun TestToolsScreen(onRedeploy: () -> Unit, onOpenImeSettings: () -> Unit, onPickIme: () -> Unit) {
    DashCards {
        TypingSpeedCard()
        TryTypingCard(onOpenImeSettings, onPickIme)
        DeployCard(onRedeploy)
    }
}

// MARK: ① 打字速度

@Composable
private fun TypingSpeedCard() {
    val context = LocalContext.current
    val tick = ResumeTick.value
    var cleared by remember { mutableIntStateOf(0) }
    val stats = remember(tick, cleared) { KeyMetrics.Summary.read(EnclaveImeService.metricsFile(context))?.takeIf { it.count > 0 } }
    DashCard {
        DashCardHeader(
            R.drawable.ic_keyboard, L("打字速度", "Typing speed", "入力の速さ"), DashColors.input,
            note = stats?.let { L("最近 ${it.count} 个按键", "Last ${it.count} keys", "直近 ${it.count} キー") },
        )
        if (stats == null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DashBigNumber("0", L("个按键", "keys", "キー"))
                ToolNote(L(
                    "用飞地输入法打几个拼音，收起键盘回到这页就有数据了。",
                    "Type some pinyin with the Enclave keyboard, hide it and come back here to see your stats.",
                    "Enclave キーボードでピンインを入力し、キーボードを閉じてこのページに戻ると記録が表示されます。",
                ))
            }
            return@DashCard
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val smooth = stats.totalMedianMs <= 30
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                DashBigNumber("%.0f".format(stats.totalMedianMs), L("毫秒 · 一般", "ms · typical", "ミリ秒 · 通常"))
                Spacer(Modifier.weight(1f))
                Text(
                    if (smooth) L("感觉不到卡", "Feels instant", "遅れを感じない") else L("有点卡", "A bit slow", "少し遅い"),
                    Modifier.padding(start = 8.dp, bottom = 5.dp),
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = if (smooth) DashColors.greenText() else DashColors.orangeText(),
                )
            }
            LatencyScale(stats.totalMedianMs, stats.totalP90Ms, stats.totalMaxMs)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmallStat(ms(stats.engineMedianMs), L("其中拼音引擎", "Pinyin engine", "うちエンジン"), Modifier.weight(1f))
                SmallStat(stats.engineReadyMs?.let(::ms) ?: "–", L("冷启动到能打字", "Cold start to ready", "コールド起動→入力可"), Modifier.weight(1f))
                SmallStat(stats.firstCandidatesMs?.let(::ms) ?: "–", L("冷启动到出候选", "Cold start to candidates", "コールド起動→候補"), Modifier.weight(1f))
            }
            // 脚注后面紧跟「清空记录」（iOS 同一行的按钮）：键盘在同一个进程，内存里的记录一起清，不然收起键盘又写回去。
            val primary = MaterialTheme.colorScheme.primary
            val clear = L("清空记录", "Clear", "記録を消去")
            Text(
                buildAnnotatedString {
                    append(L("从按键到候选出来。30 毫秒以内基本感觉不到。", "From key press to candidates shown. Under 30 ms feels instant.", "キーを押してから候補が出るまで。30 ミリ秒以内ならほぼ感じません。"))
                    append(" ")
                    withLink(
                        LinkAnnotation.Clickable("clear", TextLinkStyles(SpanStyle(color = primary, fontWeight = FontWeight.SemiBold))) {
                            EnclaveImeService.clearMetrics(context)
                            cleared++
                        },
                    ) { append(clear) }
                },
                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun ms(value: Double) = "%.0f ms".format(value)

/** 从绿到红的刻度条（iOS LatencyScale）：0–100 ms，更慢的贴着最右；三根竖线是一般、较慢 10%、最慢，下面一行图例。 */
@Composable
private fun LatencyScale(typical: Double, slow: Double, slowest: Double) {
    val colors = if (DashColors.dark()) {
        listOf(Color(0xFF30D158), Color(0xFFFFD60A), Color(0xFFFF9F0A), Color(0xFFFF453A))
    } else {
        listOf(Color(0xFF34C759), Color(0xFFFFCC00), Color(0xFFFF9500), Color(0xFFFF3B30))
    }
    val tick = MaterialTheme.colorScheme.onSurface
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(16.dp)) {
            val bar = 8.dp.toPx()
            drawRoundRect(
                Brush.horizontalGradient(colors), topLeft = Offset(0f, (size.height - bar) / 2),
                size = Size(size.width, bar), cornerRadius = CornerRadius(bar / 2),
            )
            val w = 2.dp.toPx()
            for (value in listOf(typical, slow, slowest)) {
                val x = (value / 100.0).coerceIn(0.0, 1.0).toFloat() * size.width
                drawRect(tick, topLeft = Offset((x - w / 2).coerceIn(0f, size.width - w), 0f), size = Size(w, size.height))
            }
        }
        // 三个值常挤在一起，标签不贴着刻度，排成一行写在下面。
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Legend(L("一般", "Typical", "通常"), typical)
            Legend(L("较慢 10%", "Slow 10%", "遅い10%"), slow)
            Legend(L("最慢", "Slowest", "最大"), slowest)
        }
    }
}

@Composable
private fun Legend(title: String, value: Double) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = TextStyle(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        Text(ms(value), style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = Tabular), maxLines = 1, softWrap = false)
    }
}

/** 小数字（iOS TypingSmallStat）：22 粗体等宽数字，下面 12 灰色名字，最多两行。 */
@Composable
private fun SmallStat(value: String, label: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = Tabular), maxLines = 1)
        Text(label, style = TextStyle(fontSize = 12.sp, lineHeight = 15.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

@Composable
private fun ToolNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = color)
}

// MARK: ② 试打

@Composable
private fun TryTypingCard(onOpenImeSettings: () -> Unit, onPickIme: () -> Unit) {
    // 回到这页、系统选输入法的框关掉（焦点回来）时 ResumeTick 会变，重看一次默认输入法。
    val using = ImeStatus.current().isDefault
    var text by remember { mutableStateOf("") }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    DashCard {
        DashCardHeader(R.drawable.ic_edit, L("试打", "Try typing", "試し入力"), DashColors.input)
        if (using) {
            StatusBadge(
                L("正在用飞地输入法", "Using Enclave", "Enclave を使用中"), DashColors.greenText(),
                Color(0xFF34C759).copy(alpha = 0.15f), icon = R.drawable.ic_check,
            )
        } else {
            val orange = DashColors.orangeText()
            StatusBadge(L("没在用飞地输入法", "Not using Enclave", "Enclave を使っていません"), orange, orange.copy(alpha = 0.14f))
            ToolNote(L(
                "先在「输入法设置」里打开飞地，再点「切换输入法」选它。",
                "Turn on Enclave in Keyboard settings, then tap Switch keyboard and pick it.",
                "「キーボード設定」で Enclave をオンにしてから、「キーボードを切り替え」で選びます。",
            ))
        }
        // 没字、没焦点时框里写「点这里试着打字」；有焦点或有字时标签「试打」浮到边框上（安卓样子）。
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = if (focused || text.isNotEmpty()) ({ Text(L("试打", "Try typing", "試し入力")) }) else null,
            placeholder = { Text(L("点这里试着打字", "Tap here and type", "ここをタップして入力")) },
            interactionSource = source,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPickIme, modifier = Modifier.weight(1f)) {
                Text(L("切换输入法", "Switch keyboard", "キーボードを切り替え"), maxLines = 1)
            }
            OutlinedButton(onClick = onOpenImeSettings, modifier = Modifier.weight(1f)) {
                Text(L("输入法设置", "Keyboard settings", "キーボード設定"), maxLines = 1)
            }
        }
    }
}

// MARK: ③ 词库部署

@Composable
private fun DeployCard(onRedeploy: () -> Unit) {
    val context = LocalContext.current
    val state by RimeDeployer.state.collectAsState()
    val status = currentDeploymentStatus(state)
    val modelVerifying = cn.enclavekb.enclave.dicts.GrammarDownloader.state.collectAsState().value.verifying
    val busy = status == DeploymentStatus.BUSY
    val tick = ResumeTick.value
    // 部署开始、结束和回到这页时重读版本文件（拷贝时每个文件变一次状态，不跟着重读）。
    val version = remember(busy, tick) { Deploy.deployer.deployedVersion }
    val deployedAt = remember(busy, tick) { Deploy.deployer.deployedAt }
    val millis = (state as? RimeDeployer.State.Done)?.millis ?: remember(busy, tick) { Deploy.deployer.lastDeployMillis }
    val purple = MaterialTheme.colorScheme.primary
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    DashCard {
        DashCardHeader(
            R.drawable.ic_sync, L("词库部署", "Dictionary install", "辞書の作成"), DashColors.input,
            note = deployedAt?.takeIf { version != null && !busy }?.let { stringResource(R.string.dicts_deployed_on, monthDay(it)) },
        )
        val s = state
        when {
            busy -> {
                val label = if (s is RimeDeployer.State.Copying) {
                    L("正在拷贝 ${s.done}/${s.total}", "Copying ${s.done}/${s.total}", "コピー中 ${s.done}/${s.total}")
                } else {
                    stringResource(R.string.dicts_status_deploying)
                }
                StatusBadge(label, purple, purple.copy(alpha = 0.12f), spinning = true)
                if (s is RimeDeployer.State.Copying) {
                    LinearProgressIndicator(progress = { s.done.toFloat() / s.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            s is RimeDeployer.State.Failed -> {
                StatusBadge(status.label(), if (s.retryable) DashColors.redText() else DashColors.orangeText(), DashColors.grayFill())
                ToolNote(deployFailureText(s))
            }
            else -> if (status != DeploymentStatus.READY) {
                StatusBadge(status.label(), gray, DashColors.grayFill())
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadge(
                        L("已部署", "Installed", "インストール済み"), DashColors.greenText(),
                        Color(0xFF34C759).copy(alpha = 0.15f), icon = R.drawable.ic_check,
                    )
                    millis?.let {
                        val seconds = "%.1f".format(it / 1000.0)
                        ToolNote(L("用时 $seconds 秒", "Took $seconds s", "所要 $seconds 秒"))
                    }
                }
            }
        }
        // 版本只写前 8 位和扩展词库几个；长按复制完整的，报 bug 时贴。
        version?.let { full ->
            val ext = full.substringAfter("+ext:", "").split(',').count { it.isNotBlank() }
            val copied = stringResource(R.string.ime_copied)
            Text(
                L("版本 ${full.take(8)} · 扩展词库 $ext 个", "Version ${full.take(8)} · $ext extra dictionaries", "バージョン ${full.take(8)} · 追加辞書 $ext 個"),
                Modifier.pointerInput(full) {
                    detectTapGestures(onLongPress = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("version", full))
                        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    })
                },
                style = TextStyle(fontSize = 12.sp, fontFeatureSettings = Tabular),
                color = gray,
            )
        }
        ToolNote(
            L(
                "改模糊拼音、双拼、扩展词库后会自己重新部署，这里只在出问题时手动用。",
                "Changing fuzzy pinyin, Shuangpin or extra dictionaries reinstalls automatically. Use this only when something goes wrong.",
                "あいまい入力・双拼・追加辞書を変えると自動で再作成します。ここは問題があるときだけ使います。",
            ),
        )
        OutlinedButton(
            onClick = onRedeploy, enabled = status.forActions(modelVerifying).canRedeploy, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = gray),
        ) { Text(L("重新部署", "Reinstall", "再作成")) }
    }
}

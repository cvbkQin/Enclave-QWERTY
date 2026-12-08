package cn.enclavekb.enclave.ui

import androidx.compose.foundation.layout.Box
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.aiapp.AiRoute
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.aiapp.ApiTest
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.words.CommonWord
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.InputLanguage
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.voice.SenseVoiceModel
import cn.enclavekb.enclave.voice.VoiceRecorder
import cn.enclavekb.enclave.words.WordStore

/**
 * 首页（iOS HomeView，02 对照第 1 条）：首次设置没做完时整页是设置三步（[HomeSetup]）；做完以后是「摘要」：
 * 「AI 还没连上」卡（只在同意了隐私政策、接口没配好或上次测试失败时）、AI 卡（今天几次、7 天柱状图）、接口卡（润色、问答两行）、
 * 2×2 的键盘 / 词库 / 常用词 / 键盘常用语，下面一张安卓才有的通栏「语音输入」卡。
 */
@Composable
fun HomeScreen(push: (Route) -> Unit, openTab: (Tab) -> Unit, bottomBar: @Composable () -> Unit) {
    val progress = SetupProgress.current()
    if (!progress.allDone) {
        HomeSetup(progress, push, bottomBar)
        return
    }
    val settings by Prefs.settings.collectAsState()
    val ai = cn.enclavekb.enclave.aiapp.aiSettings()
    val words by WordStore.words.collectAsState()
    val phrases by WordStore.phrases.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val stats = remember(tick) { HomeAiData.stats() }
    Page(stringResource(R.string.home_summary), onBack = null, caption = todayCaption(), bottomBar = bottomBar) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val testFailed = AiServices.isReady && ai.polish.isConfigured && AiSettings.testOK(AiServices.store, ai.polish) == false
            if (progress.privacyAgreed && (!ai.polish.isConfigured || testFailed)) {
                AiSetupCard(
                    onGuide = { push(Route.Ai(AiRoute.Editor(answer = false, id = null, commonUrls = true))) },
                    onHaveKey = { push(Route.Ai(AiRoute.Api(answer = false))) },
                )
            }
            SummaryCard(stats)
            ApiCard(ai) { openTab(Tab.AI) }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val layout = when {
                    settings.inputLanguage == InputLanguage.ENGLISH_ONLY -> stringResource(R.string.lang_english_only)
                    settings.keyboardLayout == KeyboardLayout.NINE_KEY -> stringResource(R.string.layout_nine_short)
                    else -> stringResource(R.string.layout_qwerty_short)
                }
                val fuzzy = if (settings.fuzzyPinyin.isEmpty()) stringResource(R.string.home_fuzzy_off)
                else stringResource(R.string.home_fuzzy_on, settings.fuzzyPinyin.size.toString())
                GridCard(R.drawable.ic_keyboard, stringResource(R.string.tab_keyboard), HomeBlue, layout, fuzzy) { openTab(Tab.KEYBOARD) }
                val dict = dictStatus()
                GridCard(
                    R.drawable.ic_book, stringResource(R.string.dicts_title), HomeBlue,
                    stringResource(if (Prefs.bool(PrefKeys.predictionEnglish)) R.string.home_dict_pinyin_english else R.string.home_dict_pinyin),
                    dict.first, dict.second,
                ) { push(Route.Dicts) }
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val manual = words.count { it.source == CommonWord.SOURCE_MANUAL }
                val imported = words.count { it.source == CommonWord.SOURCE_IMPORTED }
                GridCard(
                    R.drawable.ic_book, stringResource(R.string.words_title), HomeBlue, "${words.size}",
                    if (words.isEmpty()) stringResource(R.string.home_none_tap_to_add) else stringResource(R.string.home_words_detail, manual.toString(), imported.toString()),
                ) { push(Route.Words) }
                GridCard(
                    R.drawable.ic_star, stringResource(R.string.phrases_title), HomeOrange, "${phrases.size}",
                    if (phrases.isEmpty()) stringResource(R.string.home_none_tap_to_add) else phrases.take(2).joinToString(" · ") { it.displayTitle ?: it.text.replace('\n', ' ') },
                ) { push(Route.Phrases) }
            }
            VoiceCard { push(Route.Voice) }
        }
    }
}

private val HomeBlue = Color(0xFF007AFF)
private val HomeOrange = Color(0xFFFF9F0A)
private val HomeGray = Color(0xFF8E8E93)

/** 卡片：圆角 16，内边距 16（iOS HomeCard）。 */
@Composable
private fun HomeCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** 卡片头：彩色小图标 + 半粗标题，同一颜色；右边可放一段。 */
@Composable
private fun HomeCardHeader(@DrawableRes icon: Int, title: String, color: Color, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = color)
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** 跳过 AI 后首页最上面的深紫卡（iOS AISetupCard，OB8）。 */
@Composable
private fun AiSetupCard(onGuide: () -> Unit, onHaveKey: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2A2160), Color(0xFF4A3BD6))))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("✦ " + stringResource(R.string.home_ai_not_connected), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFD9D3FF))
        Text(stringResource(R.string.home_ai_card_title), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White, lineHeight = 25.sp)
        Text(stringResource(R.string.home_ai_card_minutes), fontSize = 13.sp, color = Color(0xFFCFC8FF))
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).clickable(onClick = onGuide),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.home_ai_card_guide), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF4A3BD6), maxLines = 1) }
            Box(
                Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onHaveKey).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.home_ai_card_have_key), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1) }
        }
    }
}

/** AI 卡：今天几次、本周合计和平均耗时、7 天柱状图（今天那根实心）。 */
@Composable
private fun SummaryCard(stats: HomeAiData.Stats) {
    val purple = MaterialTheme.colorScheme.primary
    HomeCard {
        HomeCardHeader(R.drawable.ic_ai, "AI", purple)
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${stats.today}", fontSize = 40.sp, fontWeight = FontWeight.Bold, lineHeight = 44.sp)
            Text(stringResource(R.string.home_times_today), Modifier.padding(start = 6.dp, bottom = 6.dp), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Column(Modifier.padding(bottom = 6.dp), horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.home_week_count, stats.week.toString()), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                stats.averageSeconds?.let { Text(stringResource(R.string.home_average_seconds, it), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        BarChart(stats.days, purple)
        if (stats.week == 0) Text(stringResource(R.string.home_stats_empty), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BarChart(values: List<Int>, color: Color) {
    val top = maxOf(values.maxOrNull() ?: 0, 1)
    val empty = values.all { it == 0 }
    val labels = weekdayLabels()
    val emptyColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, v ->
                val last = i == values.lastIndex
                val h = if (empty) 64f * 0.35f else maxOf(4f, 64f * v / top)
                Box(
                    Modifier.weight(1f).height(h.dp).clip(RoundedCornerShape(4.dp))
                        .background(if (empty) emptyColor else if (last) color else color.copy(alpha = 0.25f)),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEach { Text(it, Modifier.weight(1f), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
        }
    }
}

/** 最近 7 天的星期标签，今天在最后：「二 三 … 一」/ T W …。 */
@Composable
private fun weekdayLabels(): List<String> {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val format = java.text.SimpleDateFormat("EEEEE", locale)
    return (6 downTo 0).map { ago -> format.format(java.util.Date(System.currentTimeMillis() - ago * 86_400_000L)) }
}

/** 接口卡（iOS IA1）：右上连接状态；润色、问答各一行「服务商 · 模型」；问答没单独设时写「和润色用同一个」。点了去接口和提示词。 */
@Composable
private fun ApiCard(ai: AiSettings, onClick: () -> Unit) {
    val purple = MaterialTheme.colorScheme.primary
    val configured = ai.polish.isConfigured
    @Suppress("UNUSED_VARIABLE") val tests = ApiTest.states.toMap()
    val polish = HomeAiData.status(ai, answer = false)
    val answer = HomeAiData.status(ai, answer = true)
    HomeCard(onClick = onClick) {
        HomeCardHeader(R.drawable.ic_ai, stringResource(R.string.home_api), purple) {
            val (text, color) = when {
                !configured -> stringResource(R.string.home_not_set_up) to HomeGray
                polish == HomeAiData.Status.FAILED -> stringResource(if (ai.usesAnswerEndpoint) R.string.home_polish_failed else R.string.home_connection_failed) to EnclaveColors.red
                ai.usesAnswerEndpoint && answer == HomeAiData.Status.FAILED -> stringResource(R.string.home_answer_failed) to EnclaveColors.red
                polish == HomeAiData.Status.OK -> stringResource(R.string.home_connected) to EnclaveColors.green
                else -> stringResource(R.string.home_not_tested) to HomeGray
            }
            if (color != HomeGray) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(4.dp))
            }
            Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
        }
        if (configured) {
            ApiLine(stringResource(R.string.setup_polish), cn.enclavekb.enclave.aiapp.providerName(ai.polish), ai.polish.model)
            if (ai.usesAnswerEndpoint) ApiLine(stringResource(R.string.setup_answer), cn.enclavekb.enclave.aiapp.providerName(ai.answer), ai.answer.model)
            else ApiLine(stringResource(R.string.setup_answer), null, stringResource(R.string.home_same_as_polish))
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(stringResource(R.string.home_not_set_up_big), fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(stringResource(R.string.home_add_key_hint), Modifier.padding(start = 8.dp, bottom = 3.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ApiLine(label: String, name: String?, detail: String) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(label, Modifier.width(48.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (name != null) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            detail, Modifier.padding(bottom = if (name != null) 1.dp else 0.dp), fontSize = if (name != null) 13.sp else 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 2×2 的小卡：卡片头、一行大字、一行灰字（可带状态点）。 */
@Composable
private fun RowScope.GridCard(@DrawableRes icon: Int, title: String, color: Color, value: String, detail: String, dot: Color? = null, onClick: () -> Unit) {
    HomeCard(Modifier.weight(1f).fillMaxHeight(), onClick = onClick) {
        HomeCardHeader(icon, title, color)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            // 放不下先缩字，最小到 0.7 倍，不用省略号（iOS minimumScaleFactor(0.7)，02 复查 #224）。
            androidx.compose.foundation.text.BasicText(
                value, maxLines = 1, softWrap = false,
                style = androidx.compose.ui.text.TextStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface),
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 15.4.sp, maxFontSize = 22.sp, stepSize = 0.5.sp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dot != null) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(4.dp))
                }
                Text(detail, fontSize = 12.sp, color = dot ?: MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 词库格子的状态（iOS pinyinStatus）：已就绪绿点（后面带整句模型、扩展词库），需要重新部署橙点，部署中灰字，失败红点。 */
@Composable
private fun dictStatus(): Pair<String, Color?> {
    val deploy by RimeDeployer.state.collectAsState()
    val ext by ExtDictStore.state.collectAsState()
    val grammar by GrammarDownloader.state.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    return when {
        deploy is RimeDeployer.State.Copying || deploy == RimeDeployer.State.Building -> stringResource(R.string.deploy_running) to null
        deploy is RimeDeployer.State.Failed -> stringResource(R.string.deploy_failed) to EnclaveColors.red
        !Deploy.deployer.isDeployed -> stringResource(R.string.deploy_needed) to Color(0xFFFF9500)
        else -> {
            var text = stringResource(R.string.deploy_ready)
            if (grammar.installed && grammar.enabled) text += " · " + stringResource(R.string.home_with_grammar)
            if (ext.activeCount > 0) text += " · " + stringResource(R.string.home_ext_count, ext.activeCount.toString())
            text to EnclaveColors.green
        }
    }
}

/** 安卓才有的通栏「语音输入」卡：左边标题，右边本地或云端，下面一行状态。 */
@Composable
private fun VoiceCard(onClick: () -> Unit) {
    val context = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val cloud = remember(tick) { AiServices.cloudVoice() != null }
    val ready = cloud || SenseVoiceModel.isInstalled(context.filesDir) && VoiceRecorder.hasPermission(context)
    HomeCard(onClick = onClick) {
        HomeCardHeader(R.drawable.ic_mic, stringResource(R.string.voice_title), EnclaveColors.green) {
            Text(stringResource(if (cloud) R.string.home_voice_cloud else R.string.home_voice_local), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (ready) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(EnclaveColors.green))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                stringResource(if (ready) R.string.voice_ready else R.string.voice_not_ready), fontSize = 13.sp,
                color = if (ready) EnclaveColors.green else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 「词库」一行：部署状态、扩展词库个数、有没有整句模型（iOS 首页的拼音行）。 */
@Composable
fun DictionaryRow(onClick: () -> Unit) {
    val deploy by RimeDeployer.state.collectAsState()
    val ext by ExtDictStore.state.collectAsState()
    val grammar by GrammarDownloader.state.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val text = when {
        deploy is RimeDeployer.State.Copying || deploy == RimeDeployer.State.Building -> stringResource(R.string.deploy_running)
        deploy is RimeDeployer.State.Failed -> stringResource(R.string.deploy_failed)
        !Deploy.deployer.isDeployed -> stringResource(R.string.deploy_needed)
        else -> stringResource(R.string.deploy_ready)
    }
    var detail = text
    if (ext.activeCount > 0) detail += " · " + stringResource(R.string.home_ext_count, ext.activeCount.toString())
    if (grammar.installed && grammar.enabled) detail += " · " + stringResource(R.string.home_with_grammar)
    SettingRow(stringResource(R.string.dicts_title), icon = R.drawable.ic_book, iconColor = MaterialTheme.colorScheme.tertiary, onClick = onClick, subtitle = detail)
}

@Composable
fun VoiceRow(onClick: () -> Unit) {
    val context = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val ready = SenseVoiceModel.isInstalled(context.filesDir) && VoiceRecorder.hasPermission(context)
    SettingRow(
        stringResource(R.string.voice_title), icon = R.drawable.ic_mic, iconColor = Color(0xFF34C759),
        value = stringResource(if (ready) R.string.voice_ready else R.string.voice_not_ready),
        onClick = onClick,
    )
}

/** 首页大标题上的日期（iOS：month().day().weekday(.wide)）：「12月8日 星期二」「Tuesday, December 8」。跟着 App 的语言。 */
@Composable
fun todayCaption(): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val now = java.util.Date()
    fun format(skeleton: String) = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(now)
    // 中文、日文照 iOS 在日和星期之间空一格：「12月8日 星期二」。
    return if (locale.language == "zh" || locale.language == "ja") format("MMMMd") + " " + format("EEEE") else format("MMMMdEEEE")
}

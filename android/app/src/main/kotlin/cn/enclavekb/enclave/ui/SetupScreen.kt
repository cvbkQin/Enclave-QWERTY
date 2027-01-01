package cn.enclavekb.enclave.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.LLMFailure
import cn.enclavekb.enclave.ai.ModelOutput
import cn.enclavekb.enclave.ai.Prompts
import cn.enclavekb.enclave.aiapp.AiRoute
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.aiapp.ApiTest
import cn.enclavekb.enclave.aiapp.AppSend
import cn.enclavekb.enclave.aiapp.rememberAppSend
import cn.enclavekb.enclave.aiapp.aiSettings
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent

/** 输入法在系统里的状态：启用了没有、是不是当前默认的。 */
data class ImeStatus(val enabled: Boolean, val isDefault: Boolean) {
    companion object {
        fun of(context: Context): ImeStatus {
            val imm = context.getSystemService(InputMethodManager::class.java)
            val enabled = imm.enabledInputMethodList.any { it.packageName == context.packageName }
            val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
            return ImeStatus(enabled, current.startsWith(context.packageName + "/"))
        }

        @Composable
        fun current(): ImeStatus {
            val context = LocalContext.current
            @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
            return of(context)
        }
    }
}

/**
 * 「设置飞地输入法」三步做到哪了（iOS WelcomeSetup.Progress，02 对照第 2 条）：
 * 1. 在系统设置里打开飞地输入法；2. 切换到飞地输入法（安卓没有「完全访问」，由这一步顶上）；3. 连接 AI（润色接口配好且测通过）。
 * 第 2 步切过一次就算做完：之后换回别的输入法，首页不再退回设置页。没同意隐私政策（只用基础打字）时只看前两步。
 */
data class SetupProgress(val enabled: Boolean, val switched: Boolean, val ai: Boolean, val privacyAgreed: Boolean) {
    enum class State { TODO, CURRENT, DONE }

    val done: List<Boolean> get() = listOf(enabled, switched, ai)
    val stepCount: Int get() = if (privacyAgreed) 3 else 2

    /** 现在做哪一步：第一个没做完的；都做完为 null。 */
    val current: Int? get() = (0 until stepCount).firstOrNull { !done[it] }

    fun state(index: Int): State = when {
        done[index] -> State.DONE
        current == index -> State.CURRENT
        else -> State.TODO
    }

    /** 首页换回摘要：三步都好；只用基础打字的只看前两步。 */
    val allDone: Boolean get() = current == null

    companion object {
        val switchedOnce = PrefKeys.Bool("android.setup.switchedOnce", false)

        /**
         * 打开 App（或在隐私说明点了同意）后要不要自动进首次设置（iOS AppRouter.showSetupGuideIfNeeded）：
         * 同意了隐私政策、没看过首次设置、润色接口也没配。没同意的不弹，首页整页就是没做完的两步。
         */
        fun opensGuide(agreed: Boolean, seen: Boolean, aiConfigured: Boolean): Boolean = agreed && !seen && !aiConfigured

        /** 只给 debug 包截图用（enclave.demoSetup）：done 前两步算做完，enabled 只算第 1 步做完。 */
        @Volatile var demoSetup: String? = null

        @Composable
        fun current(): SetupProgress {
            val status = ImeStatus.current()
            val prefs by Prefs.data.collectAsState()
            val settings = aiSettings()
            val once = prefs[switchedOnce.key] ?: false
            LaunchedEffect(status.isDefault) { if (status.isDefault && !once) Prefs.setBool(switchedOnce, true) }
            @Suppress("UNUSED_VARIABLE") val tests = ApiTest.states[false]
            val ai = settings.polish.isConfigured && AiServices.isReady && AiSettings.testOK(AiServices.store, settings.polish) == true
            val demo = demoSetup
            return SetupProgress(status.enabled || demo != null, status.isDefault || once || demo == "done", ai, PrivacyConsent.isAgreed(prefs))
        }
    }
}

/**
 * 首次设置（iOS WelcomeSetupView）。guide：第一次打开时进来的，底部多「暂时跳过，只用打字」；从设置里进来的没有。
 * 该做的都做完了，换成「一切就绪」页。
 */
@Composable
fun SetupScreen(guide: Boolean, onBack: () -> Unit, push: (Route) -> Unit) {
    val progress = SetupProgress.current()
    LaunchedEffect(Unit) { Prefs.setBool(PrefKeys.setupSeen, true) }
    if (progress.allDone) {
        SetupDoneScreen(onBack)
        return
    }
    Page(
        stringResource(R.string.setup_title), onBack,
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SetupButtons(progress, push, onPrivacy = { push(Route.Privacy) })
                if (guide) SecondaryButton(stringResource(R.string.setup_skip), onBack)
            }
        },
    ) {
        SetupBody(progress)
    }
}

/**
 * 首页在三步没做完时整页显示这个（iOS HomeView：没设置好时首页就是欢迎设置页）。
 * 没有日期和「首页」标题，从「设置飞地输入法」开始（上边距 40）；按钮固定在页签栏上面，不跟着内容滚（02 对照 07-10 第 1 条）。
 */
@Composable
fun HomeSetup(progress: SetupProgress, push: (Route) -> Unit, bottomBar: @Composable () -> Unit) {
    androidx.compose.material3.Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) { SetupButtons(progress, push, onPrivacy = { push(Route.Privacy) }) }
                bottomBar()
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(top = 24.dp)) {
            SetupBody(progress)
        }
    }
}

@Composable
private fun SetupBody(progress: SetupProgress) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.setup_heading), fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(stringResource(R.string.setup_intro), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 24.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                (0 until progress.stepCount).forEach { index ->
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    StepRow(index, progress)
                }
            }
        }
        Text(stringResource(R.string.setup_progress_kept), Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StepRow(index: Int, progress: SetupProgress) {
    val state = progress.state(index)
    val settings = aiSettings()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        StepMark(index + 1, state)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(
                    when (index) {
                        0 -> R.string.setup_step_enable
                        1 -> R.string.setup_step_default
                        else -> R.string.setup_step_ai
                    },
                ),
                Modifier.heightIn(min = 28.dp).padding(top = 3.dp),
                fontSize = 17.sp,
                fontWeight = if (state == SetupProgress.State.CURRENT) FontWeight.SemiBold else FontWeight.Normal,
                color = if (state == SetupProgress.State.TODO) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            when (state) {
                SetupProgress.State.DONE -> Text(
                    when (index) {
                        0 -> stringResource(R.string.setup_done_enabled)
                        1 -> stringResource(R.string.setup_done_switched)
                        else -> cn.enclavekb.enclave.aiapp.providerName(settings.polish) + " · " + settings.polish.model
                    },
                    fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SetupProgress.State.CURRENT -> {
                    Text(
                        when (index) {
                            0 -> stringResource(R.string.setup_step_enable_detail, systemImeName())
                            1 -> stringResource(R.string.setup_step_default_detail, systemImeName())
                            else -> stringResource(R.string.setup_step_ai_detail)
                        },
                        fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (index < 2) SetupIllustration(index)
                    if (index == 0) Text(stringResource(R.string.setup_step_enable_note), fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (index == 2 && settings.polish.isConfigured) ConfigBox(settings)
                }
                SetupProgress.State.TODO -> Unit
            }
        }
    }
}

/** 编号：当前紫色实心、做完绿勾、没轮到灰色描边。 */
@Composable
private fun StepMark(number: Int, state: SetupProgress.State) {
    val purple = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(28.dp).clip(CircleShape).then(
            when (state) {
                SetupProgress.State.DONE -> Modifier.background(EnclaveColors.green)
                SetupProgress.State.CURRENT -> Modifier.background(purple)
                SetupProgress.State.TODO -> Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (state == SetupProgress.State.DONE) Icon(painterResource(R.drawable.ic_check), null, tint = Color.White, modifier = Modifier.size(18.dp))
        else Text(
            "$number", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            color = if (state == SetupProgress.State.CURRENT) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 填了地址和模型、还没测通：地址、模型、Key 三行和测试结果（iOS configBox）。 */
@Composable
private fun ConfigBox(settings: AiSettings) {
    val key = AiServices.polishKey.orEmpty()
    Column(
        Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.background).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConfigLine(stringResource(R.string.setup_config_url), settings.polish.baseURL)
        ConfigLine(stringResource(R.string.setup_config_model), settings.polish.model)
        ConfigLine("Key", if (key.isEmpty()) stringResource(R.string.setup_config_no_key) else maskKey(key))
        when (val s = ApiTest.states[false]) {
            ApiTest.State.Running -> Text(stringResource(R.string.setup_testing), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            is ApiTest.State.Ok -> Text(stringResource(R.string.setup_test_ok, "%.1f".format(s.seconds)), fontSize = 13.sp, color = EnclaveColors.green)
            is ApiTest.State.Failed -> Text(s.message, fontSize = 13.sp, color = EnclaveColors.red)
            null -> if (AiServices.isReady && AiSettings.testOK(AiServices.store, settings.polish) == false) {
                Text(stringResource(R.string.setup_test_failed_last), fontSize = 13.sp, color = EnclaveColors.red)
            }
        }
    }
}

@Composable
private fun ConfigLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(44.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun maskKey(key: String): String = if (key.length <= 10) "•".repeat(key.length) else key.take(4) + "••••" + key.takeLast(4)

/** 底部按钮，跟着当前那步换（iOS buttons）。 */
@Composable
private fun SetupButtons(progress: SetupProgress, push: (Route) -> Unit, onPrivacy: () -> Unit) {
    val context = LocalContext.current
    val settings = aiSettings()
    val sender = rememberAppSend()
    when (progress.current) {
        0 -> PrimaryButton(stringResource(R.string.setup_open_settings)) { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        1 -> PrimaryButton(stringResource(R.string.setup_pick_ime)) { context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        2 -> when {
            !progress.privacyAgreed -> PrimaryButton(stringResource(R.string.setup_agree_privacy_first), onClick = onPrivacy)
            settings.polish.isConfigured -> {
                val running = ApiTest.states[false] == ApiTest.State.Running
                PrimaryButton(stringResource(if (running) R.string.setup_testing_short else R.string.setup_test_connection), enabled = !running) {
                    val (config, key) = ApiTest.current(settings, answer = false)
                    sender.test(config, key, false)
                }
                SecondaryButton(stringResource(R.string.setup_change_api)) { push(Route.Ai(AiRoute.Api(answer = false))) }
            }
            else -> {
                PrimaryButton(stringResource(R.string.setup_choose_provider)) { push(Route.Ai(AiRoute.Editor(answer = false, id = null, commonUrls = true))) }
                SecondaryButton(stringResource(R.string.setup_have_key)) { push(Route.Ai(AiRoute.Editor(answer = false, id = null))) }
            }
        }
        else -> Unit
    }
}

// MARK: 一切就绪（iOS SetupDoneView，design/settings-order/SO2）

/**
 * 三步都做完：绿勾、「一切就绪」，AI 组列出润色、问答各用哪个接口，「试试润色」当场试一次。
 * 没连 AI（只用基础打字）时只留一个试打框（以前首次设置里的「试着打几个字」挪到这里）。
 */
@Composable
fun SetupDoneScreen(onBack: () -> Unit) {
    val settings = aiSettings()
    val prefs by Prefs.data.collectAsState()
    val withAi = PrivacyConsent.isAgreed(prefs) && settings.polish.isConfigured
    Page(
        stringResource(R.string.setup_title), onBack,
        bottomBar = {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                PrimaryButton(stringResource(R.string.setup_start_using), onClick = onBack)
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 24.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(EnclaveColors.green), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, tint = Color.White, modifier = Modifier.size(40.dp))
            }
            Text(stringResource(R.string.setup_all_set), Modifier.padding(top = 6.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.setup_all_set_detail), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(16.dp))
        Group { TourEntry() }
        if (withAi) {
            Group(header = "AI") {
                SettingRow(stringResource(R.string.setup_polish), value = cn.enclavekb.enclave.aiapp.providerName(settings.polish) + " · " + settings.polish.model, chevron = false)
                RowDivider()
                SettingRow(
                    stringResource(R.string.setup_answer), chevron = false,
                    value = if (settings.usesAnswerEndpoint) cn.enclavekb.enclave.aiapp.providerName(settings.answer) + " · " + settings.answer.model
                    else stringResource(R.string.setup_same_as_polish),
                )
            }
            Group(header = stringResource(R.string.setup_try_polish)) { TryPolishCard(settings) }
        } else {
            Group(header = stringResource(R.string.setup_step_try), footer = stringResource(R.string.setup_step_try_detail)) {
                var text by remember { mutableStateOf("") }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(12.dp), placeholder = { Text(stringResource(R.string.setup_try_placeholder)) })
            }
        }
    }
}

/** 预填一段口语原文，点「润色这句」才真的调用一次；成功上下分原文 / 润色后，失败一行红字和「再试一次」（iOS TryPolishCard）。 */
@Composable
private fun TryPolishCard(settings: AiSettings) {
    val sender = rememberAppSend()
    val sample = stringResource(R.string.setup_try_polish_sample)
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, Double>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val failedPrefix = stringResource(R.string.setup_try_failed_prefix)
    val failedEmpty = stringResource(R.string.setup_try_failed_empty)
    val failedSuffix = stringResource(R.string.setup_try_failed_suffix)
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val done = result
        if (done != null) {
            TryBlock(stringResource(R.string.setup_original), sample, primary = false)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            TryBlock(stringResource(R.string.setup_polished), done.first, primary = true)
            Text(
                cn.enclavekb.enclave.aiapp.providerName(settings.polish) + " · " + stringResource(R.string.setup_seconds, "%.1f".format(done.second)),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            TryBlock(stringResource(R.string.setup_original), sample, primary = true)
            error?.let { Text(it, fontSize = 13.sp, color = EnclaveColors.red) }
            Text(
                stringResource(
                    when {
                        running -> R.string.setup_polishing
                        error == null -> R.string.setup_polish_this
                        else -> R.string.setup_try_again
                    },
                ),
                Modifier.heightIn(min = 32.dp).clickable(enabled = !running) {
                    val config = settings.polish
                    val key = AiServices.polishKey
                    sender.request(config, AppSend.Use.SAMPLE, {
                        config == AiServices.settings.polish && key == AiServices.polishKey &&
                            settings.selectedStyle == AiServices.settings.selectedStyle
                    }) { valid ->
                        running = true
                        error = null
                        val started = System.currentTimeMillis()
                        try {
                            var raw = ""
                            LLMClient(config, key).stream(Prompts.polish(sample, settings.selectedStyle), canSend = valid).collect { raw += it }
                            if (!valid()) return@request
                            val text = ModelOutput.clean(raw)
                            if (text.isEmpty()) error = failedEmpty
                            else result = text to (System.currentTimeMillis() - started) / 1000.0
                        } catch (e: Exception) {
                            if (!valid()) return@request
                            val failure = LLMFailure.of(e)
                            val name = cn.enclavekb.enclave.aiapp.providerName(config)
                            error = failedPrefix + failure.title(name) + failedSuffix.format(failure.note(name))
                        } finally {
                            running = false
                        }
                    }
                }.padding(top = 6.dp),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun TryBlock(label: String, text: String, primary: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, fontSize = 17.sp, color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// MARK: 第 1、2 步的插图（iOS WelcomeIllustration，App/WelcomeSetup.swift；控件画成安卓样子）

/** 系统里要点的那个地方：顶上一行路径，下面画「管理键盘」的开关（第 1 步）或选输入法的弹窗（第 2 步），要点的那行紫框加编号。 */
@Composable
private fun SetupIllustration(index: Int) {
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.background),
    ) {
        Row(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(13.dp), tint = gray)
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (index == 0) R.string.setup_illus_path_enable else R.string.setup_illus_path_default),
                fontSize = 12.sp, color = gray, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        val ime = systemImeName()
        Column(Modifier.fillMaxWidth().padding(8.dp)) {
            if (index == 0) {
                IllustrationRow("Gboard", highlight = null) { androidx.compose.material3.Switch(true, null, Modifier.scale(0.75f)) }
                IllustrationRow(ime, highlight = 1) { androidx.compose.material3.Switch(true, null, Modifier.scale(0.75f)) }
            } else {
                Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 2.dp) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(stringResource(R.string.setup_illus_choose), Modifier.padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        IllustrationRow("Gboard", highlight = null, leading = { androidx.compose.material3.RadioButton(false, null, Modifier.scale(0.8f)) })
                        IllustrationRow(ime, highlight = 2, leading = { androidx.compose.material3.RadioButton(true, null, Modifier.scale(0.8f)) })
                    }
                }
            }
        }
    }
}

/** 插图里的一行；highlight 不为空时加 2dp 紫框，右上角一个紫色编号圆点。 */
@Composable
private fun IllustrationRow(title: String, highlight: Int?, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val purple = EnclaveColors.purple
    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth().height(40.dp)
                .then(if (highlight != null) Modifier.border(2.dp, purple, RoundedCornerShape(10.dp)) else Modifier)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(title, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1)
            trailing?.invoke()
        }
        if (highlight != null) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-6).dp).size(20.dp).clip(CircleShape).background(purple),
                contentAlignment = Alignment.Center,
            ) { Text(highlight.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** 润色接口配好了没有（iOS settings.isConfigured），不在 Compose 里用。 */
fun aiConfigured(): Boolean = AiServices.isReady && AiServices.settings.polish.isConfigured

/**
 * 系统设置的「管理键盘」、输入法列表里飞地叫什么（iOS bug #36 的同类）：系统按手机的语言显示输入法名字，
 * 不跟 App 里选的语言（App 选英文、手机是中文时，系统里叫「飞地输入法」，不叫「Enclave」；手机是法文时用默认的中文名）。
 * 取系统登记的名字（InputMethodInfo.loadLabel，和系统设置用的同一个）；取不到时用不换语言的 applicationContext 读 ime_name。
 */
fun systemImeName(context: Context): String = runCatching {
    context.getSystemService(InputMethodManager::class.java).inputMethodList
        .firstOrNull { it.packageName == context.packageName }
        ?.loadLabel(context.packageManager)?.toString()
}.getOrNull()?.takeIf { it.isNotBlank() } ?: context.applicationContext.getString(R.string.ime_name)

/** 回到前台时重读（可能刚在系统里换了语言）。 */
@Composable
fun systemImeName(): String {
    val context = LocalContext.current
    val tick = ResumeTick.value
    return remember(tick) { systemImeName(context) }
}

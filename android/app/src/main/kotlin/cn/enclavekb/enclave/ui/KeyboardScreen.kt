package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.InputLanguage
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.PinyinDisplay
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.WordStore

/**
 * 键盘设置（iOS SettingsView.swift 的 KeyboardSettingsView）：主要语言、中文布局、打法、拼音、英文、按键、词库和常用词。
 * 键名和取值照 iOS；键盘那边按这些设置变（07-4 的界面、07-5 的输入逻辑读 [Prefs]）。
 * 模糊拼音、双拼改了要重新部署词库（07-5 接上部署时的改动后生效）。
 */
@Composable
fun KeyboardScreen(push: (Route) -> Unit, bottomBar: @Composable () -> Unit) {
    val settings by Prefs.settings.collectAsState()
    val prefs by Prefs.data.collectAsState()
    val words by WordStore.words.collectAsState()
    val phrases by WordStore.phrases.collectAsState()
    fun bool(key: PrefKeys.Bool) = prefs[key.key] ?: key.default
    Page(stringResource(R.string.tab_keyboard), onBack = null, caption = keyboardCaption(settings), bottomBar = bottomBar) {
        Group(
            header = stringResource(R.string.kb_primary_language),
            footer = stringResource(
                when (settings.inputLanguage) {
                    InputLanguage.CHINESE -> R.string.kb_lang_footer_chinese
                    InputLanguage.ENGLISH_FIRST -> R.string.kb_lang_footer_english_first
                    InputLanguage.ENGLISH_ONLY -> R.string.kb_lang_footer_english_only
                },
            ),
        ) {
            SegmentedRow(null) {
                Segmented(InputLanguage.entries, settings.inputLanguage, {
                    stringResource(
                        when (it) {
                            InputLanguage.CHINESE -> R.string.lang_chinese
                            InputLanguage.ENGLISH_FIRST -> R.string.lang_english_first
                            InputLanguage.ENGLISH_ONLY -> R.string.lang_english_only
                        },
                    )
                }) { Prefs.setSettings("inputLanguage", it) }
            }
        }
        if (settings.inputLanguage != InputLanguage.ENGLISH_ONLY) {
            // 中文布局（iOS LayoutCard，KS1、KS2）：两张带键盘小图的卡，选中的紫框加勾；全键盘卡下面写「全拼」或「双拼 · 小鹤」。
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                CardsHeader(stringResource(R.string.kb_chinese_layout))
                val qwerty = settings.keyboardLayout == KeyboardLayout.QWERTY
                val schemeShort = settings.doublePinyin?.let { schemeShortTitle(it) }
                val detail = qwertyDetail(schemeShort)
                CardPair(
                    { m ->
                        LayoutCard(KeyboardLayout.NINE_KEY, !qwerty, if (qwerty) AnnotatedString(" ") else null, m) {
                            Prefs.setSettings("keyboardLayout", KeyboardLayout.NINE_KEY)
                        }
                    },
                    { m ->
                        LayoutCard(KeyboardLayout.QWERTY, qwerty, if (qwerty) detail else null, m) {
                            Prefs.setSettings("keyboardLayout", KeyboardLayout.QWERTY)
                        }
                    },
                )
                if (!qwerty) {
                    Text(
                        stringResource(R.string.kb_nine_footer), Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (settings.keyboardLayout == KeyboardLayout.QWERTY) {
                // 打法（iOS KS2）：卡片里一行，左边「打法」，右边窄的「全拼 | 双拼」，不要组头（02 复查 r9）。
                // 选双拼再多一行进「双拼方案」（方案、键上提示、预览都在那页）。
                val double = settings.doublePinyin
                val last = lastDoublePinyin(prefs)
                Group(
                    footer = listOfNotNull(
                        deployStatusLine(),
                        if (double != null) stringResource(R.string.kb_typing_footer_double)
                        else stringResource(R.string.kb_typing_footer_full, schemeTitle(last), niHaoCode(last)),
                        stringResource(R.string.kb_quick_punct_footer),
                    ).joinToString("\n"),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.kb_typing), Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        Segmented(listOf(false, true), double != null, {
                            stringResource(if (it) R.string.kb_double else R.string.kb_full)
                        }, Modifier.width(150.dp)) { setDoublePinyinOn(it) }
                    }
                    if (double != null) {
                        RowDivider()
                        SettingRow(stringResource(R.string.kb_double_scheme), value = schemeShortTitle(double), onClick = { push(Route.DoublePinyin) })
                    }
                    // 「，。」键（iOS PU2 ③）：一行，右边小菜单选空格左边还是右边。只管键盘排法，不用重新部署。
                    RowDivider()
                    QuickPunctRow(settings.quickPunctSide) { Prefs.setSettings("quickPunctSide", it) }
                }
            }
            // 拼音组最上面是拼音显示（iOS PinyinDisplayCard，KS1 ②）：上方一行 / 侧边两张小图卡。
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                CardsHeader(stringResource(R.string.kb_pinyin))
                CardPair(
                    { m -> PinyinDisplayCard(PinyinDisplay.ROW, settings.pinyinDisplay == PinyinDisplay.ROW, m) { Prefs.setSettings("pinyinDisplay", PinyinDisplay.ROW) } },
                    { m -> PinyinDisplayCard(PinyinDisplay.SIDE, settings.pinyinDisplay == PinyinDisplay.SIDE, m) { Prefs.setSettings("pinyinDisplay", PinyinDisplay.SIDE) } },
                )
                Text(
                    stringResource(R.string.kb_pinyin_display_footer), Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Group {
                SettingRow(
                    stringResource(R.string.fuzzy_title),
                    value = if (settings.fuzzyPinyin.isEmpty()) stringResource(R.string.value_off)
                    else stringResource(R.string.fuzzy_on_count, settings.fuzzyPinyin.size.toString()),
                    onClick = { push(Route.Fuzzy) },
                )
                RowDivider()
                SwitchRow(stringResource(R.string.kb_correction_qwerty), bool(PrefKeys.correctionQwerty), stringResource(R.string.kb_correction_qwerty_sub)) {
                    Prefs.setBool(PrefKeys.correctionQwerty, it)
                }
                RowDivider()
                SwitchRow(stringResource(R.string.kb_correction_nine), bool(PrefKeys.correctionNineKey), stringResource(R.string.kb_correction_nine_sub)) {
                    Prefs.setBool(PrefKeys.correctionNineKey, it)
                }
                RowDivider()
                SwitchRow(stringResource(R.string.kb_prediction), bool(PrefKeys.prediction), stringResource(R.string.kb_prediction_sub)) {
                    Prefs.setBool(PrefKeys.prediction, it)
                }
                if (bool(PrefKeys.prediction)) {
                    RowDivider()
                    SwitchRow(stringResource(R.string.kb_space_chain), bool(PrefKeys.predictionSpaceChain), stringResource(R.string.kb_space_chain_sub)) {
                        Prefs.setBool(PrefKeys.predictionSpaceChain, it)
                    }
                }
                RowDivider()
                SwitchRow(stringResource(R.string.kb_emoji), bool(PrefKeys.emojiSuggestions), stringResource(R.string.kb_emoji_sub)) {
                    Prefs.setBool(PrefKeys.emojiSuggestions, it)
                }
                RowDivider()
                SwitchRow(stringResource(R.string.kb_traditional), settings.traditionalOutput, stringResource(R.string.kb_traditional_sub)) {
                    Prefs.setSettings("traditionalOutput", it)
                }
            }
        }
        Group(header = stringResource(R.string.kb_english)) {
            SwitchRow(stringResource(R.string.kb_english_suggestions), bool(PrefKeys.predictionEnglish), stringResource(R.string.kb_english_suggestions_sub)) {
                Prefs.setBool(PrefKeys.predictionEnglish, it)
            }
            RowDivider()
            SwitchRow(stringResource(R.string.kb_auto_cap), settings.autoCapitalize, stringResource(R.string.kb_auto_cap_sub)) {
                Prefs.setSettings("autoCapitalize", it)
            }
        }
        Group(header = stringResource(R.string.kb_keys)) {
            // 「按键判定 ›」（iOS 这一组第一行，07-4 的 TouchCalibrationRow：右边「按手指习惯 · N 个键」，关着时「关」）。
            TouchCalibrationRow { push(Route.TouchCalibration) }
            RowDivider()
            SwitchRow(stringResource(R.string.kb_haptics), settings.keyHaptics) { Prefs.setSettings("keyHaptics", it) }
            RowDivider()
            SwitchRow(stringResource(R.string.kb_sound), settings.keySound, stringResource(R.string.kb_sound_sub)) { Prefs.setSettings("keySound", it) }
            RowDivider()
            SwitchRow(
                cn.enclavekb.enclave.ai.L("按键气泡", "Key pop-ups", "キーポップアップ"), settings.keyPopup,
                cn.enclavekb.enclave.ai.L("关闭后，按下字符键时只变色", "When off, character keys only change color when pressed", "オフにすると、文字キーを押したときは色だけが変わります"),
            ) { Prefs.setSettings("keyPopup", it) }
        }
        Group(header = stringResource(R.string.kb_dicts_words)) {
            DictionaryStatusRow { push(Route.Dicts) }
            RowDivider()
            SettingRow(stringResource(R.string.words_title), icon = R.drawable.ic_book_text, iconColor = Color(0xFF007AFF), value = countText(words.size), onClick = { push(Route.Words) })
            RowDivider()
            SettingRow(stringResource(R.string.phrases_title), icon = R.drawable.ic_star, iconColor = Color(0xFFFF9F0A), value = countText(phrases.size), onClick = { push(Route.Phrases) })
            RowDivider()
            VoiceRow { push(Route.Voice) }
        }
        // 07-9：剪贴板设置照 iOS 放在键盘页最下面一组（ClipboardScreen.kt）。
        ClipboardSettingsGroup()
    }
}

/**
 * 「词库」一行照 iOS KeyboardSettingsView：不写副标题，右边一个 7dp 的圆点加部署状态（02 复查 r10 第 3 条）。
 * 已就绪绿、部署中…灰、需要重新部署橙、部署失败红（iOS pinyinStatus）；扩展词库和整句模型到词库页里看。
 * 圆点和文字之间 12，照 iOS 那一行 HStack(spacing: 12)。
 */
@Composable
private fun DictionaryStatusRow(onClick: () -> Unit) {
    val deploy by RimeDeployer.state.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = ResumeTick.value
    val dark = DashColors.dark()
    val (text, dot) = when {
        deploy is RimeDeployer.State.Copying || deploy == RimeDeployer.State.Building ->
            stringResource(R.string.deploy_status_running) to Color(0xFF8E8E93)
        deploy is RimeDeployer.State.Failed -> stringResource(R.string.deploy_failed) to (if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30))
        !Deploy.deployer.isDeployed -> stringResource(R.string.deploy_needed) to (if (dark) Color(0xFFFF9F0A) else Color(0xFFFF9500))
        else -> stringResource(R.string.deploy_ready) to EnclaveColors.green
    }
    SettingRow(stringResource(R.string.dicts_title), icon = R.drawable.ic_book, iconColor = DashColors.input, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Text(
                text, Modifier.padding(start = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            // 放了 trailing 的 SettingRow 不画右箭头，这里照它的样子补上。
            Icon(
                painterResource(R.drawable.ic_chevron_right), contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
            )
        }
    }
}

/** 键盘页大标题上的灰字（iOS KeyboardSettingsView.caption）：「全键盘 · 双拼 · 中文」，只用英文时布局算全键盘。 */
@Composable
fun keyboardCaption(settings: cn.enclavekb.enclave.settings.EnclaveSettings): String {
    val englishOnly = settings.inputLanguage == InputLanguage.ENGLISH_ONLY
    val layout = if (englishOnly) KeyboardLayout.QWERTY else settings.keyboardLayout
    val parts = mutableListOf(stringResource(if (layout == KeyboardLayout.NINE_KEY) R.string.layout_nine_short else R.string.layout_qwerty_short))
    if (layout == KeyboardLayout.QWERTY && !englishOnly && settings.doublePinyin != null) parts += stringResource(R.string.caption_double_pinyin)
    parts += stringResource(
        when (settings.inputLanguage) {
            InputLanguage.CHINESE -> R.string.lang_chinese
            InputLanguage.ENGLISH_FIRST -> R.string.lang_english_first
            InputLanguage.ENGLISH_ONLY -> R.string.lang_english_only
        },
    )
    return parts.joinToString(" · ")
}

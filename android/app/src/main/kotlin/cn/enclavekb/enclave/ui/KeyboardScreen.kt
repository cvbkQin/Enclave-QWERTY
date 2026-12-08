package cn.enclavekb.enclave.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.settings.FuzzyPinyin
import cn.enclavekb.enclave.settings.InputLanguage
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.PinyinDisplay
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.Side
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
            Group(
                header = stringResource(R.string.kb_chinese_layout),
                footer = if (settings.keyboardLayout == KeyboardLayout.NINE_KEY) stringResource(R.string.kb_nine_footer) else null,
            ) {
                SegmentedRow(null) {
                    Segmented(listOf(KeyboardLayout.NINE_KEY, KeyboardLayout.QWERTY), settings.keyboardLayout, {
                        stringResource(if (it == KeyboardLayout.NINE_KEY) R.string.layout_nine_short else R.string.layout_qwerty)
                    }) { Prefs.setSettings("keyboardLayout", it) }
                }
            }
            if (settings.keyboardLayout == KeyboardLayout.QWERTY) {
                // 小标题统一放卡片外面做灰色组头（02 意见）。
                // 打法（iOS KS2）：选双拼再多一行进「双拼方案」（方案、键上提示、预览都在那页）。
                val double = settings.doublePinyin
                val last = lastDoublePinyin(prefs)
                Group(
                    header = stringResource(R.string.kb_typing),
                    footer = listOfNotNull(
                        deployStatusLine(),
                        if (double != null) stringResource(R.string.kb_typing_footer_double)
                        else stringResource(R.string.kb_typing_footer_full, schemeTitle(last), niHaoCode(last)),
                    ).joinToString("\n"),
                ) {
                    SegmentedRow(null) {
                        Segmented(listOf(false, true), double != null, {
                            stringResource(if (it) R.string.kb_double else R.string.kb_full)
                        }) { setDoublePinyinOn(it) }
                    }
                    if (double != null) {
                        RowDivider()
                        SettingRow(stringResource(R.string.kb_double_scheme), value = schemeShortTitle(double), onClick = { push(Route.DoublePinyin) })
                    }
                }
                Group(header = stringResource(R.string.kb_quick_punct), footer = stringResource(R.string.kb_quick_punct_footer)) {
                    SegmentedRow(null) {
                        Segmented(listOf(Side.LEFT, Side.RIGHT), settings.quickPunctSide, {
                            stringResource(if (it == Side.LEFT) R.string.kb_left_of_space else R.string.kb_right_of_space)
                        }) { Prefs.setSettings("quickPunctSide", it) }
                    }
                }
            }
            Group(header = stringResource(R.string.kb_pinyin_display)) {
                SegmentedRow(null) {
                    Segmented(PinyinDisplay.entries, settings.pinyinDisplay, {
                        stringResource(if (it == PinyinDisplay.ROW) R.string.kb_pinyin_row else R.string.kb_pinyin_side)
                    }) { Prefs.setSettings("pinyinDisplay", it) }
                }
            }
            Group(header = stringResource(R.string.kb_pinyin)) {
                SettingRow(
                    stringResource(R.string.fuzzy_title),
                    value = if (settings.fuzzyPinyin.isEmpty()) stringResource(R.string.state_off)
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
            SwitchRow(stringResource(R.string.kb_haptics), settings.keyHaptics) { Prefs.setSettings("keyHaptics", it) }
            RowDivider()
            SwitchRow(stringResource(R.string.kb_sound), settings.keySound, stringResource(R.string.kb_sound_sub)) { Prefs.setSettings("keySound", it) }
        }
        Group(header = stringResource(R.string.kb_dicts_words)) {
            DictionaryRow { push(Route.Dicts) }
            RowDivider()
            SettingRow(stringResource(R.string.words_title), icon = R.drawable.ic_book, value = countText(words.size), onClick = { push(Route.Words) })
            RowDivider()
            SettingRow(stringResource(R.string.phrases_title), icon = R.drawable.ic_star, iconColor = Color(0xFFFF9F0A), value = countText(phrases.size), onClick = { push(Route.Phrases) })
            RowDivider()
            VoiceRow { push(Route.Voice) }
        }
        // 07-9：剪贴板设置照 iOS 放在键盘页最下面一组（ClipboardScreen.kt）。
        ClipboardSettingsGroup()
    }
}

/** 模糊拼音（iOS FuzzyPinyinView）：声母、韵母两组开关；改了要重新部署词库。 */
@Composable
fun FuzzyScreen(onBack: () -> Unit) {
    val settings by Prefs.settings.collectAsState()
    val on = settings.fuzzyPinyin
    fun toggle(g: FuzzyPinyin, value: Boolean) = Prefs.setSettingsFuzzy(if (value) on + g else on - g)
    Page(stringResource(R.string.fuzzy_title), onBack) {
        Group(header = stringResource(R.string.fuzzy_initials)) {
            listOf(FuzzyPinyin.ZH, FuzzyPinyin.CH, FuzzyPinyin.SH, FuzzyPinyin.NL, FuzzyPinyin.LR, FuzzyPinyin.FH).forEachIndexed { i, g ->
                if (i > 0) RowDivider()
                SwitchRow(g.title, g in on) { toggle(g, it) }
            }
        }
        Group(header = stringResource(R.string.fuzzy_finals), footer = stringResource(R.string.fuzzy_footer)) {
            listOf(FuzzyPinyin.ANG, FuzzyPinyin.ENG, FuzzyPinyin.ING, FuzzyPinyin.IANG, FuzzyPinyin.UANG).forEachIndexed { i, g ->
                if (i > 0) RowDivider()
                SwitchRow(g.title, g in on) { toggle(g, it) }
            }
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

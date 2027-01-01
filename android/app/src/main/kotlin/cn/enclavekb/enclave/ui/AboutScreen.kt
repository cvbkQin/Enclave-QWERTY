package cn.enclavekb.enclave.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.BuildConfig
import cn.enclavekb.enclave.R

/**
 * 关于（iOS AboutView，02 对照第 11 条）：顶上图标、名字、版本；隐私政策（App 里的全文）、联系我们；
 * 「致谢」组：万象拼音、SenseVoice、THUOCL 各一行，点进去看署名全文，最后「开源许可 N 项」。
 * 不放备案号（05：等上国内商店前做变更备案再加）；用户协议 iOS 链的是 App Store 的标准协议，安卓没有对应的，等 05 定。
 */
@Composable
fun AboutScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val context = LocalContext.current
    val licenseCount = remember { engineComponents.size + androidComponents.size + context.assets.list("licenses/voice").orEmpty().size }
    Page(stringResource(R.string.about_title), onBack) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIcon()
            Text(stringResource(R.string.app_name), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                cn.enclavekb.enclave.AppVersion.devLabel?.let { stringResource(R.string.about_dev_version_line, it, cn.enclavekb.enclave.AppVersion.build) }
                    ?: stringResource(R.string.about_version_line, BuildConfig.VERSION_NAME, cn.enclavekb.enclave.AppVersion.build),
                fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Group {
            SettingRow(stringResource(R.string.privacy_policy), onClick = { push(Route.PrivacyPolicy) })
            RowDivider()
            SettingRow(stringResource(R.string.about_contact), onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + PrivacyPolicyText.EMAIL))) }
            })
        }
        Group(header = stringResource(R.string.about_thanks), footer = stringResource(R.string.attribution_wanxiang)) {
            val wanxiang = stringResource(R.string.about_thanks_wanxiang)
            val wanxiangText = stringResource(R.string.attribution_wanxiang)
            SettingRow(wanxiang, value = "CC BY 4.0", onClick = { push(Route.LicenseText(wanxiang, "rime/LICENSE-wanxiang", wanxiangText)) })
            RowDivider()
            // 英文联想用了 Tatoeba 例句的统计，CC BY 要署名（02 对照 07-10 第 12 条）。
            val tatoeba = stringResource(R.string.about_thanks_tatoeba)
            val tatoebaText = stringResource(R.string.attribution_tatoeba)
            SettingRow(tatoeba, value = "CC BY 2.0 FR", onClick = { push(Route.LicenseText(tatoeba, null, tatoebaText)) })
            RowDivider()
            // T130：默认本地语音换成 X-ASR（Apache-2.0），署名照 05 审核意见第 12 节；SenseVoice 留作备选，署名照旧。
            val xasr = stringResource(R.string.about_thanks_xasr)
            val xasrText = stringResource(R.string.attribution_xasr)
            SettingRow(xasr, value = "Apache-2.0", onClick = { push(Route.LicenseText(xasr, "licenses/voice/x-asr-LICENSE.txt", xasrText)) })
            RowDivider()
            val sensevoice = stringResource(R.string.about_thanks_sensevoice)
            val sensevoiceText = stringResource(R.string.attribution_sensevoice)
            SettingRow(sensevoice, value = "FunASR 1.1", onClick = { push(Route.LicenseText(sensevoice, null, sensevoiceText)) })
            RowDivider()
            SettingRow(stringResource(R.string.about_licenses), value = stringResource(R.string.about_license_count, licenseCount.toString()), onClick = { push(Route.Licenses) })
        }
    }
}

/** 一条开源组件：名字、版权、许可名、许可全文在 assets 里的位置。 */
data class OpenSourceItem(val name: String, val copyright: String, val license: String, val asset: String)

/**
 * 开源许可（iOS LicensesView + 05 的要求）：
 * 拼音引擎那一组照 iOS 的 OpenSource.components（安卓不编 glog）；语音那一组列出 android/voice/licenses/ 里的全部文件
 * （构建时拷到 assets/licenses/voice/，见 app/build.gradle.kts），一个不漏；再加万象词库和 THUOCL 的许可原文。
 */
@Composable
fun LicensesScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val context = LocalContext.current
    val voiceFiles = remember { context.assets.list("licenses/voice").orEmpty().sorted() }
    Page(stringResource(R.string.about_licenses), onBack) {
        Group(header = stringResource(R.string.licenses_engine)) {
            engineComponents.forEachIndexed { i, c ->
                if (i > 0) RowDivider()
                SettingRow(c.name, subtitle = c.license, onClick = { push(Route.LicenseText(c.name, "licenses/${c.asset}", c.copyright)) })
            }
        }
        Group(header = stringResource(R.string.licenses_voice), footer = stringResource(R.string.licenses_voice_footer)) {
            voiceFiles.forEachIndexed { i, f ->
                if (i > 0) RowDivider()
                SettingRow(f.substringBeforeLast('.'), onClick = { push(Route.LicenseText(f, "licenses/voice/$f", null)) })
            }
        }
        Group(header = stringResource(R.string.licenses_data)) {
            SettingRow("漢語拆字字典 · 開放詞典", subtitle = "CC BY 3.0 · CC BY 4.0",
                onClick = { push(Route.LicenseText("漢語拆字字典", "licenses/LICENSE-chaizi", null)) })
            RowDivider()
            val tatoebaText = stringResource(R.string.attribution_tatoeba)
            SettingRow(stringResource(R.string.licenses_wanxiang), subtitle = "CC BY 4.0", onClick = { push(Route.LicenseText("rime_wanxiang", "rime/LICENSE-wanxiang", null)) })
            RowDivider()
            SettingRow("Tatoeba", subtitle = "CC BY 2.0 FR", onClick = { push(Route.LicenseText("Tatoeba", null, tatoebaText)) })
            RowDivider()
            SettingRow("THUOCL", subtitle = "MIT", onClick = { push(Route.LicenseText("THUOCL", "ext_dicts/LICENSE-THUOCL.txt", null)) })
            RowDivider()
            // 下面几条照 iOS LicensesView「扩展词库」一节（05 12-16 定：文字照 iOS App/Legal 原样搬），顺序也一样。
            // 百科词库：大陆叫「百科词库」，别处叫「维基百科词库」（iOS 看商店地区，安卓看系统地区，和词库页一致）。
            val mainland = cn.enclavekb.enclave.Region.isMainland
            val baike = stringResource(if (mainland) R.string.dict_baike_cn else R.string.dict_baike_global)
            val baikeText = listOf(
                stringResource(if (mainland) R.string.attribution_wiki_cn else R.string.attribution_wiki_global),
                stringResource(R.string.licenses_as_is),
                "creativecommons.org/licenses/by-sa/4.0",
            ).joinToString("\n\n")
            SettingRow(baike, subtitle = "CC BY-SA 4.0", onClick = { push(Route.LicenseText(baike, null, baikeText)) })
            RowDivider()
            // iOS LicensesView 的 Wikidata 一条：署名、用在哪些词库、CC0 链接（iOS #311 加了品牌、产品和游戏名）。
            val wikidataText = listOf(
                stringResource(R.string.attribution_wikidata),
                stringResource(R.string.licenses_wikidata_scope),
                "creativecommons.org/publicdomain/zero/1.0",
            ).joinToString("\n\n")
            SettingRow("Wikidata", subtitle = "CC0 1.0", onClick = { push(Route.LicenseText("Wikidata", null, wikidataText)) })
            RowDivider()
            // 05：只写这一句，不提任何榜单或点评网站；没有点进去的页。
            SettingRow(stringResource(R.string.licenses_trending), chevron = false)
            RowDivider()
            val gov = stringResource(R.string.licenses_gov)
            val govText = listOf(stringResource(R.string.attribution_gov), stringResource(R.string.licenses_gov_scope)).joinToString("\n\n")
            SettingRow(gov, onClick = { push(Route.LicenseText(gov, null, govText)) })
            RowDivider()
            val osmText = listOf(
                stringResource(R.string.attribution_osm),
                stringResource(R.string.licenses_osm_scope),
                "openstreetmap.org/copyright\nopendatacommons.org/licenses/odbl/1-0",
            ).joinToString("\n\n")
            SettingRow("OpenStreetMap", subtitle = "ODbL 1.0", onClick = { push(Route.LicenseText("OpenStreetMap", null, osmText)) })
        }
        Group(header = stringResource(R.string.licenses_android)) {
            androidComponents.forEachIndexed { i, c ->
                if (i > 0) RowDivider()
                SettingRow(c.name, subtitle = c.license, onClick = { push(Route.LicenseText(c.name, "licenses/${c.asset}", c.copyright)) })
            }
        }
    }
}

private val engineComponents = listOf(
    OpenSourceItem("librime", "Copyright (c) RIME Developers", "BSD 3-Clause", "BSD-3-Clause.txt"),
    OpenSourceItem("librime-lua", "Copyright (c) 2019, Chunhui He", "BSD 3-Clause", "BSD-3-Clause.txt"),
    OpenSourceItem("librime-octagram", "Copyright (c) 2014, RIME Developers", "BSD 3-Clause", "BSD-3-Clause.txt"),
    OpenSourceItem("librime-predict", "Copyright (c) 2023, RIME Developers", "BSD 3-Clause", "BSD-3-Clause.txt"),
    OpenSourceItem("Lua", "Copyright (c) 1994–2024 Lua.org, PUC-Rio.", "MIT", "MIT.txt"),
    OpenSourceItem("OpenCC", "Copyright (c) 2010-2020 Carbo Kuo and contributors", "Apache 2.0", "Apache-2.0.txt"),
    OpenSourceItem("Unicode CLDR", "Copyright © 2004-2024 Unicode, Inc.", "Unicode License v3", "Unicode-3.0.txt"),
    OpenSourceItem("Boost", "Copyright (c) Boost contributors", "Boost 1.0", "BSL-1.0.txt"),
    OpenSourceItem("LevelDB", "Copyright (c) 2011 The LevelDB Authors. All rights reserved.", "BSD 3-Clause", "BSD-3-Clause.txt"),
    OpenSourceItem("marisa-trie", "Copyright (c) 2010-2019, Susumu Yata", "BSD 2-Clause", "BSD-2-Clause.txt"),
    OpenSourceItem("yaml-cpp", "Copyright (c) 2008-2015 Jesse Beder.", "MIT", "MIT.txt"),
)

private val androidComponents = listOf(
    OpenSourceItem("AndroidX, Jetpack Compose", "Copyright The Android Open Source Project", "Apache 2.0", "Apache-2.0.txt"),
    OpenSourceItem("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors", "Apache 2.0", "Apache-2.0.txt"),
)

@Composable
fun LicenseTextScreen(route: Route.LicenseText, onBack: () -> Unit) {
    val context = LocalContext.current
    val body = remember(route) { readAsset(context, route.asset) }
    Page(route.title, onBack) {
        Group {
            SelectionContainer {
                Text(
                    listOfNotNull(route.text, body).joinToString("\n\n"),
                    Modifier.padding(16.dp), fontSize = 12.sp, lineHeight = 17.sp,
                )
            }
        }
    }
}

private fun readAsset(context: Context, path: String?): String? =
    path?.let { runCatching { context.assets.open(it).bufferedReader().use { r -> r.readText() } }.getOrNull() }

/** App 里顶上那个 72dp 的图标（iOS 的 AboutIcon：72pt、圆角 18）；画法和桌面图标同一份，见 scripts/gen-android-icon.py。 */
@Composable
internal fun AppIcon(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.app_icon), null, modifier.size(72.dp).clip(RoundedCornerShape(18.dp)))
}

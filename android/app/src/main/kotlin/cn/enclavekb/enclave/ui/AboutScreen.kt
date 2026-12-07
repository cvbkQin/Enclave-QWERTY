package cn.enclavekb.enclave.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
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

/** 关于（iOS AboutView）：版本、隐私政策、开源许可、署名。 */
@Composable
fun AboutScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val context = LocalContext.current
    Page(stringResource(R.string.about_title), onBack) {
        Group {
            SettingRow(stringResource(R.string.about_version), value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            RowDivider()
            SettingRow(stringResource(R.string.privacy_policy), onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) })
            RowDivider()
            SettingRow(stringResource(R.string.about_licenses), onClick = { push(Route.Licenses) })
        }
        Group(header = stringResource(R.string.about_attribution)) {
            CardText(stringResource(R.string.attribution_wanxiang))
            RowDivider()
            CardText(stringResource(R.string.attribution_sensevoice))
            RowDivider()
            CardText(stringResource(R.string.attribution_thuocl))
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
            SettingRow(stringResource(R.string.licenses_wanxiang), subtitle = "CC BY 4.0", onClick = { push(Route.LicenseText("rime_wanxiang", "rime/LICENSE-wanxiang", null)) })
            RowDivider()
            SettingRow("THUOCL", subtitle = "MIT", onClick = { push(Route.LicenseText("THUOCL", "ext_dicts/LICENSE-THUOCL.txt", null)) })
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

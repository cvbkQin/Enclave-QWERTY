package cn.enclavekb.enclave.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.dicts.RecentUpdate
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.rime.RimeDeployer

/*
 * 热门词库的自动更新提示和词库名后面的小标签（02 定稿 design/android-对齐/词库更新标签 HD1–HD3，
 * iOS App/ExtDictViews.swift 的 RecentUpdateBanner、ExtDictBadge、CapsuleButton，App/CorrectionToggles.swift 的 NewBadge）。
 */

/** 只给 debug 截图用：提示一打开就是展开的（MainActivity 的 enclave.demoDictUpdate=expanded）。 */
var demoRecentExpanded = false

/** 「刚更新」、自动更新提示的绿色：#34C759。 */
private val Green = Color(0xFF34C759)

/** 小标签：胶囊，高 18，左右 6，11sp 半粗（[StatusBadge] small）。 */
@Composable
private fun DictBadge(text: String, light: Pair<Color, Color>, dark: Pair<Color, Color>) {
    val (color, fill) = if (DashColors.dark()) dark else light
    StatusBadge(text, color, fill, small = true)
}

/** 「内置」灰（#6C6C70 / #E5E5EA，深色 #AEAEB2 / #2C2C2E）、「已下载」紫：装着的一直有。 */
@Composable
fun KindBadge(builtin: Boolean) =
    if (builtin) DictBadge(stringResource(R.string.dict_badge_builtin), Color(0xFF6C6C70) to Color(0xFFE5E5EA), Color(0xFFAEAEB2) to Color(0xFF2C2C2E))
    else PurpleBadge(stringResource(R.string.dict_badge_downloaded))

/** 「刚更新」：这次自动更新换过的，离开热门词库页后去掉。绿字（#248A3D，深色 #30D158），#34C759 的 15% 底。 */
@Composable
fun JustUpdatedBadge() = DictBadge(
    stringResource(R.string.dict_badge_just_updated),
    Color(0xFF248A3D) to Green.copy(alpha = 0.15f), Color(0xFF30D158) to Green.copy(alpha = 0.15f),
)

/** 「有更新」：服务器有新版，但没自动下（流量节省、关了自动更新）。和「刚更新」不会同时出现。 */
@Composable
fun HasUpdateBadge() = PurpleBadge(stringResource(R.string.dict_badge_has_update))

/** 「新」：服务器新加、在热门词库页还没看过的（#4A3BD6 / #ECEAFD，深色 #B4A9FF / #2E2766）。 */
@Composable
fun NewBadge() = DictBadge(
    stringResource(R.string.dict_badge_new),
    Color(0xFF4A3BD6) to Color(0xFFECEAFD), Color(0xFFB4A9FF) to Color(0xFF2E2766),
)

/** 紫字浅紫底（#5B4BE8 / #ECEAFD，深色 #8B80F9 / #2E2766）：「已下载」「有更新」。 */
@Composable
private fun PurpleBadge(text: String) =
    DictBadge(text, Color(0xFF5B4BE8) to Color(0xFFECEAFD), Color(0xFF8B80F9) to Color(0xFF2E2766))

/**
 * 「下载」「恢复」浅紫胶囊（iOS CapsuleButton）：高 30，左右 14，15sp 半粗，紫字，#ECEAFD 底（深色 #2E2766）；
 * 不能点时灰字灰底。
 */
@Composable
fun CapsuleButton(title: String, active: Boolean = true, onClick: () -> Unit) {
    val dark = DashColors.dark()
    val fill = if (active) (if (dark) Color(0xFF2E2766) else Color(0xFFECEAFD)) else DashColors.grayFill()
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.height(30.dp).clip(RoundedCornerShape(50)).background(fill)
            .clickable(enabled = active, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * 页面顶上的浅绿提示（HD1–HD2，iOS RecentUpdateBanner）：「12月9日自动更新了 成语、医学」，第二行「已经装进键盘 · 点开看多了哪些词」
 * （还在部署时「正在装进键盘…」）；整张都能点，点开每个词库一行「成语（内置）· 12月9日版　+120 词」。离开这页后不再显示。
 */
@Composable
fun RecentUpdateBanner(recent: RecentUpdate, ext: ExtDictStore.State, lang: String) {
    var expanded by rememberSaveable { mutableStateOf(demoRecentExpanded) }
    val deploy by RimeDeployer.state.collectAsState()
    val status = currentDeploymentStatus(deploy)
    val installing = status == DeploymentStatus.BUSY
    val blocked = status != DeploymentStatus.READY && !installing
    val green = DashColors.greenText()
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val locale = LocalContext.current.resources.configuration.locales[0]
    val separator = if (lang == "en") ", " else "、"
    val names = recent.items.map { recentName(it, ext, lang) }
    val hint = stringResource(if (expanded) R.string.dicts_recent_collapse else R.string.dicts_recent_expand)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Green.copy(alpha = 0.10f))
                .border(1.dp, Green.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                .clickable(onClickLabel = hint, role = Role.Button) { expanded = !expanded }
                .animateContentSize(tween(200))
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(R.drawable.ic_sync), contentDescription = null, tint = green, modifier = Modifier.padding(top = 2.dp).size(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.dicts_recent_title, monthDay(recent.date), names.joinToString(separator)),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                )
                if (expanded) {
                    recent.items.forEachIndexed { i, item ->
                        Row(verticalAlignment = Alignment.Top) {
                            val edition = editionText(item.version)
                            Text(
                                if (item.builtin) stringResource(R.string.dicts_recent_item_builtin, names[i], edition) else "${names[i]} · $edition",
                                Modifier.weight(1f), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (item.added != 0) {
                                val count = java.text.NumberFormat.getIntegerInstance(locale).format(kotlin.math.abs(item.added))
                                Text(
                                    (if (item.added > 0) "+" else "−") + stringResource(R.string.dicts_recent_words, count),
                                    Modifier.padding(start = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = green,
                                )
                            }
                        }
                    }
                    Text(
                        if (blocked) status.label() else stringResource(if (installing) R.string.dicts_recent_installing_expanded else R.string.dicts_recent_done_expanded),
                        fontSize = 13.sp, color = secondary,
                    )
                } else {
                    Text(
                        if (blocked) status.label() else stringResource(if (installing) R.string.dicts_recent_installing else R.string.dicts_recent_done),
                        fontSize = 13.sp, color = secondary,
                    )
                }
            }
            Icon(
                painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                contentDescription = null, tint = secondary, modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** 提示里的词库名：内置的、清单里还有的按 App 语言取，取不到用下载时记下的。 */
@Composable
private fun recentName(item: RecentUpdate.Item, ext: ExtDictStore.State, lang: String): String =
    if (item.builtin) builtinName(item.id)
    else ext.catalog.dicts.firstOrNull { it.id == item.id }?.let { catalogName(it, lang) }
        ?: ext.installed.firstOrNull { it.id == item.id }?.name ?: item.name

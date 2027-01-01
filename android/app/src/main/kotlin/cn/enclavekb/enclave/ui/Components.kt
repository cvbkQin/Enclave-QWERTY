@file:OptIn(ExperimentalMaterial3Api::class)

package cn.enclavekb.enclave.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R

/**
 * 设置页的样子照 iOS 的分组列表（Form / List .insetGrouped）：浅灰底、白色圆角卡片，组标题是灰色小字，组下面一段灰色脚注。
 * 导航栏、返回键、开关用 Material 3 的（系统差异按安卓习惯）。
 */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    /** 大标题上面一行灰字（iOS TabTitle 的 caption，02 对照第 15 条）：首页写日期，键盘写「九宫格 · 中文」，设置写「飞地输入法 版本」。 */
    caption: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    /** 底部提示（左滑删除后的「撤销」）。 */
    snackbarHost: @Composable () -> Unit = {},
    /** 停在顶栏下面、不跟着内容滚动的一段（游戏词库页的搜索框和分类，iOS safeAreaInset(edge: .top)）。 */
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    /** 整页是安卓独有的功能：顶栏标题后面隔 5 放大号的安卓独有角标（[AndroidOnlyMark]），和标题上下居中。 */
    androidOnly: Boolean = false,
    // 内部已有 LazyColumn 的页面由列表负责滚动，其他页面不变。
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        // 有吸顶的一段时标题栏不随滚动变色：标题栏、吸顶那段一直同一个底色，滚动后在吸顶那段下面加细线（02 r4）。
        modifier = if (pinned == null) Modifier.nestedScroll(scroll.nestedScrollConnection) else Modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    if (androidOnly) {
                        // 标题太长时省略标题，角标一直显示全。
                        Row {
                            Text(title, Modifier.weight(1f, fill = false).alignByBaseline(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(5.dp))
                            AndroidOnlyMark(LocalTextStyle.current.fontSize, large = true)
                        }
                    } else if (caption == null) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Column {
                            Text(
                                caption,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.ui_back))
                        }
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                scrollBehavior = if (pinned == null) scroll else null,
            )
        },
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
    ) { padding ->
        if (pinned == null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 24.dp),
                content = content,
            )
        } else {
            val listScroll = rememberScrollState()
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(top = 4.dp, bottom = 4.dp), content = pinned)
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = if (listScroll.value > 0) MaterialTheme.colorScheme.outlineVariant else Color.Transparent,
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(listScroll)
                        .padding(bottom = padding.calculateBottomPadding() + 24.dp),
                    content = content,
                )
            }
        }
    }
}

/** 一组：标题（灰色小字）、白卡片、脚注。 */
@Composable
fun Group(
    header: String? = null,
    footer: String? = null,
    /** 组头后面的灰字（T109 词库分组：组名半粗主文字色 + 「已装 3 个，约 4.5 万词」）。 */
    headerDetail: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    run {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (header != null && headerDetail != null) {
                Row(Modifier.padding(start = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(header, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        headerDetail,
                        Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (header != null) {
                Text(
                    header,
                    Modifier.padding(start = 16.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth(), content = content)
            }
            if (footer != null) {
                Text(
                    footer,
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 一段不在卡片里的文字（页顶说明、空列表的提示）。small：灰色小字（操作步骤、署名这类补充说明）。 */
@Composable
fun Note(text: String, small: Boolean = false) {
    run {
        Text(
            text,
            Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = if (small) 4.dp else 8.dp),
            style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun RowDivider() = HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

/** 一行：标题、副标题（灰色小字）、右边的值或控件。onClick 不为空时整行可点，带右箭头。 */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    @DrawableRes icon: Int? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    chevron: Boolean = true,
    onClick: (() -> Unit)? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    /**
     * 标题后面的小标签（词库的「内置」「刚更新」「新」，iOS ExtDictRow）：标签之间、和标题都隔 6；
     * 有标签时标题只占一行，放不下时标题末尾省略，标签一直显示全（02 词库更新标签 HD1）。
     */
    badges: (@Composable RowScope.() -> Unit)? = null,
    /** 安卓独有功能的入口：标题后面隔 4 放安卓独有角标（[AndroidOnlyMark]，和标题上下居中），排在别的标签前面。 */
    androidOnly: Boolean = false,
    /** 副标题最多几行：普通设置行一行省略（07-10 照 iOS 普通行）；开关行（SwitchRow）整段折行。 */
    subtitleMaxLines: Int = 1,
    trailing: (@Composable () -> Unit)? = null,
) = androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    val valueMax = maxWidth * 0.6f
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            // iOS TintIcon：30×30、圆角 8，底色是这个颜色的 12%，图标用这个颜色（02 差异清单第 19 条）。
            TintIcon(icon, iconColor)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            if (badges != null || androidOnly) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        Modifier.weight(1f, fill = false).then(if (androidOnly) Modifier.alignByBaseline() else Modifier),
                        style = MaterialTheme.typography.bodyLarge, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (androidOnly) {
                        Spacer(Modifier.width(4.dp))
                        AndroidOnlyMark(MaterialTheme.typography.bodyLarge.fontSize)
                    }
                    if (badges != null) {
                        Spacer(Modifier.width(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { badges() }
                    }
                }
            } else {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            }
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis)
            }
        }
        if (value != null) {
            // 值按自己的宽度放，最多占整行六成，超了才省略；标题拿剩下的（02 对照 07-10 第 4 条，iOS 一样）。
            Text(
                value,
                Modifier.padding(start = 8.dp).widthIn(max = valueMax),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyMedium,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.let { Box(Modifier.padding(start = 8.dp)) { it() } }
        if (onClick != null && chevron && trailing == null) {
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
            )
        }
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // 开关行的说明讲的是开了关了会怎样，整段折行显示（iOS 开关行说明折行显示全，02 复查 #254）；普通设置行还是一行省略。
    SettingRow(title = title, subtitle = subtitle, chevron = false, onClick = if (enabled) ({ onChange(!checked) }) else null, subtitleMaxLines = Int.MAX_VALUE) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** 分段选择（iOS 的 segmented Picker）。 */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: @Composable (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                icon = {},
                // 放不下先缩字（最小 10，和底栏一样），还放不下才省略：320dp 宽的屏上「跟着按键变」三段一排。
                label = {
                    BasicText(
                        label(option), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(color = LocalContentColor.current),
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
                    )
                },
            )
        }
    }
}

/** 卡片里一行分段选择，上面可以带一行标题。 */
@Composable
fun SegmentedRow(title: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.bodyLarge)
        content()
    }
}

/** 单选列表里的一行（右边打勾）。 */
@Composable
fun CheckRow(title: String, checked: Boolean, subtitle: String? = null, onClick: () -> Unit) {
    SettingRow(title = title, subtitle = subtitle, chevron = false, onClick = onClick) {
        if (checked) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** 状态小圆点。 */
@Composable
fun Dot(color: Color) = Box(Modifier.size(8.dp).clip(CircleShape).background(color))

/** 卡片里的说明文字。 */
@Composable
fun CardText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = color)
}

/** 卡片里的按钮行（蓝紫色文字，像 iOS 列表里的按钮）。 */
@Composable
fun ActionRow(title: String, destructive: Boolean = false, enabled: Boolean = true, bold: Boolean = false, onClick: () -> Unit) {
    Text(
        title,
        Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = if (bold) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
        color = when {
            // 不能点时用次要色，要看得清（02 意见）。
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
            destructive -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.primary
        },
    )
}

/** 字节数 → 「12.3 MB」。 */
fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    // 不到 1 KB 一律写「1 KB」（照 iOS ExtDictStore.sizeText，12-06 定）。
    else -> "%d KB".format(maxOf(bytes, 1_000) / 1_000)
}

/** 「12,345」。 */
fun countText(n: Int): String = "%,d".format(n)

// MARK: 主按钮（iOS AppComponents.swift PrimaryButtonStyle）

/**
 * 整条紫色主按钮：浅色、深色都是 #5B4BE8 底配白字（02：深色主题的 #8B80F9 底配白字对比度不够），48 高、12 圆角，
 * 按下 80%、不可用时 40% 透明，字不变。首次设置、首页、隐私页、词库页等共用这一个，别各写一份。
 */
@Composable
fun PrimaryButton(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val alpha = if (!enabled) 0.4f else if (pressed) 0.8f else 1f
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(EnclaveColors.purple.copy(alpha = alpha))
            .clickable(interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, color = Color.White, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** 主按钮下面的次要按钮：没有底色，紫色字（深色用主题里的浅紫，对比度够）。 */
@Composable
fun SecondaryButton(title: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
    }
}

/** 小号 Material 按钮要和主按钮一个颜色时用（例如整句模型「有新版本」条里的「更新」）。 */
@Composable
fun primaryButtonColors() = androidx.compose.material3.ButtonDefaults.buttonColors(
    containerColor = EnclaveColors.purple, contentColor = Color.White,
    disabledContainerColor = EnclaveColors.purple.copy(alpha = 0.4f), disabledContentColor = Color.White,
)

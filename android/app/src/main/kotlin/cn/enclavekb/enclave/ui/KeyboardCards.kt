package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.PinyinDisplay
import cn.enclavekb.enclave.settings.Side

/*
 * 键盘页的两种二选一小图卡（iOS SettingsView 的 LayoutCard、PinyinDisplayCard，design/keyboard-settings KS1、KS2）：
 * 上面一张简化的键盘图（浅灰底、白色小键），下面名称和勾选圈；选中的那张紫框。还有「，。」键那一行右边的小菜单。
 */

/** 卡片外面的灰色小标题（和 Group 的组头一样）。 */
@Composable
internal fun CardsHeader(text: String) {
    Text(
        text, Modifier.padding(start = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 二选一的卡片：白底圆角 16，选中紫色 2 的边。 */
@Composable
private fun ChoiceCard(selected: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) { content() }
}

/** 小图的底和键：底 iOS systemGray5，键是页面底色那种白（深色时深灰）。 */
@Composable
private fun Illustration(height: Dp, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(8.dp)).background(DashColors.grayFill()).padding(8.dp),
    ) { content() }
}

@Composable
private fun keyColor() = if (DashColors.dark()) Color(0xFF636366) else Color.White

/** 一排 count 个小键；inset：左右各缩进几个「半键」（全键盘下面几排比上面短）。 */
@Composable
private fun KeyRow(count: Int, modifier: Modifier, inset: Dp = 0.dp) {
    Row(modifier.fillMaxWidth().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(count) { Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(keyColor())) }
    }
}

/** 名称（+ 下面一行灰字）和勾选圈。 */
@Composable
private fun CardTitle(title: String, selected: Boolean, detail: AnnotatedString? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        CheckCircle(selected)
    }
}

/**
 * 中文布局卡：九宫格画 4×4，全键盘画 10、9、7、5 个键。detail：全键盘下面「全拼」或「双拼 · 小鹤」（方案名紫色），
 * 九宫格那张放一行空白，两张一样高；选九宫格时都不写（KS2）。
 */
@Composable
internal fun LayoutCard(layout: KeyboardLayout, selected: Boolean, detail: AnnotatedString?, modifier: Modifier, onClick: () -> Unit) {
    ChoiceCard(selected, modifier, onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Illustration(76.dp) {
                val rows = if (layout == KeyboardLayout.NINE_KEY) listOf(4, 4, 4, 4) else listOf(10, 9, 7, 5)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    rows.forEach { count ->
                        val inset = if (layout == KeyboardLayout.QWERTY && count < 10) (10 - count) * 3 else 0
                        KeyRow(count, Modifier.weight(1f), inset.dp)
                    }
                }
            }
            CardTitle(stringResource(if (layout == KeyboardLayout.NINE_KEY) R.string.layout_nine_short else R.string.layout_qwerty_short), selected, detail)
        }
    }
}

/** 全键盘卡下面那行：「全拼」，或「双拼 · 」+ 紫色方案名。 */
@Composable
internal fun qwertyDetail(schemeShort: String?): AnnotatedString {
    if (schemeShort == null) return AnnotatedString(stringResource(R.string.kb_layout_full_detail))
    val template = stringResource(R.string.kb_layout_double_detail)
    val purple = MaterialTheme.colorScheme.primary
    val at = template.indexOf("%1\$s")
    return buildAnnotatedString {
        if (at < 0) {
            append(template)
            return@buildAnnotatedString
        }
        append(template.substring(0, at))
        withStyle(SpanStyle(color = purple)) { append(schemeShort) }
        append(template.substring(at + 4))
    }
}

/** 拼音显示卡：上方一行画一条紫色窄条在键上面；侧边画左边一列紫色（九宫格选拼音那一列）。下面名称、勾选圈、一句说明。 */
@Composable
internal fun PinyinDisplayCard(display: PinyinDisplay, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    ChoiceCard(selected, modifier, onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Illustration(76.dp) {
                val accent = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (display == PinyinDisplay.ROW) Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(2.dp)).background(accent))
                    if (display == PinyinDisplay.SIDE) {
                        // 左边一列：上面三排是紫色长条（选拼音的那列），最下面一排照常是键。
                        Row(Modifier.fillMaxWidth().weight(3f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(accent))
                            Column(Modifier.weight(4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                repeat(3) { KeyRow(4, Modifier.weight(1f)) }
                            }
                        }
                        KeyRow(5, Modifier.weight(1f))
                    } else {
                        repeat(4) { KeyRow(5, Modifier.weight(1f)) }
                    }
                }
            }
            CardTitle(stringResource(if (display == PinyinDisplay.ROW) R.string.kb_pinyin_row else R.string.kb_pinyin_side), selected)
            Text(
                stringResource(if (display == PinyinDisplay.ROW) R.string.kb_pinyin_row_desc else R.string.kb_pinyin_side_desc),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 两张卡并排，一样高。 */
@Composable
internal fun CardPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        first(Modifier.weight(1f).fillMaxHeight())
        second(Modifier.weight(1f).fillMaxHeight())
    }
}

/** 「，。」键一行（iOS PU2 ③）：标题，下面「点出逗号，上滑出句号」，右边一个小菜单选放空格左边还是右边。 */
@Composable
internal fun QuickPunctRow(side: Side, onChange: (Side) -> Unit) {
    var open by remember { mutableStateOf(false) }
    @Composable
    fun title(s: Side) = stringResource(if (s == Side.LEFT) R.string.kb_left_of_space else R.string.kb_right_of_space)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.kb_quick_punct), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.kb_quick_punct_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            TextButton({ open = true }) {
                Text(title(side), maxLines = 1)
                Spacer(Modifier.width(2.dp))
                Icon(painterResource(R.drawable.ic_unfold), contentDescription = null, modifier = Modifier.size(16.dp))
            }
            DropdownMenu(open, { open = false }) {
                listOf(Side.LEFT, Side.RIGHT).forEach { s ->
                    DropdownMenuItem(
                        text = { Text(title(s)) },
                        onClick = { open = false; onChange(s) },
                        trailingIcon = if (s == side) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null) }) else null,
                    )
                }
            }
        }
    }
}

package cn.enclavekb.enclave.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 卡片页的通用部件（照 iOS App/DashboardKit.swift）：白卡片（深色 #1C1C1E）圆角 16、内边距 16，
 * 卡片头是彩色小图标 + 半粗标题，大数字后面跟灰色单位。先用在词库页（07-6，对照清单第 4 条）。
 */

/** 颜色含义照 iOS DashColor：蓝是输入（键盘、词库），绿是正常或已完成；状态小标签的几种颜色照 iOS GrammarBadge。 */
object DashColors {
    val input = Color(0xFF007AFF)

    @Composable @ReadOnlyComposable
    fun dark() = MaterialTheme.colorScheme.background.luminance() < 0.5f

    /** 绿字：#248A3D，深色 #30D158。 */
    @Composable @ReadOnlyComposable
    fun greenText() = if (dark()) Color(0xFF30D158) else Color(0xFF248A3D)

    /** 橙字：#B86200，深色 #FFB340。 */
    @Composable @ReadOnlyComposable
    fun orangeText() = if (dark()) Color(0xFFFFB340) else Color(0xFFB86200)

    /** 红字：#D70015，深色 #FF6961。 */
    @Composable @ReadOnlyComposable
    fun redText() = if (dark()) Color(0xFFFF6961) else Color(0xFFD70015)

    /** 灰底（iOS systemGray5）：浅色 #E5E5EA，深色 #2C2C2E。 */
    @Composable @ReadOnlyComposable
    fun grayFill() = if (dark()) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
}

/** 一列卡片，左右和分组对齐，卡片之间 12。 */
@Composable
fun DashCards(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** 卡片：白底（深色 #1C1C1E），圆角 16，内边距 16，里面各段间隔 10。 */
@Composable
fun DashCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** 卡片头：彩色小图标 + 半粗标题，同一颜色；右边可放灰色附注。 */
@Composable
fun DashCardHeader(@DrawableRes icon: Int, title: String, color: Color, note: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = color)
        if (note != null) {
            Text(
                note, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 大数字：40 粗体，后面跟灰色单位（「6 万 个单词 · 1.6 MB」「45 %」）。 */
@Composable
fun DashBigNumber(value: String, unit: String? = null, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(value, style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        if (unit != null) {
            Text(
                unit, Modifier.padding(start = 6.dp, bottom = 5.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 列表行图标：圆角 8 的方块，主色 12% 底，主色图标（iOS TintIcon）。 */
@Composable
fun TintIcon(@DrawableRes icon: Int, color: Color, size: Dp = 30.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(size * 0.57f))
    }
}

/** 彩色小标签（iOS GrammarBadge、ExtDictBadge）：胶囊，半粗小字，前面可带图标或转圈。 */
@Composable
fun StatusBadge(text: String, color: Color, fill: Color, @DrawableRes icon: Int? = null, spinning: Boolean = false, small: Boolean = false) {
    Row(
        Modifier.height(if (small) 18.dp else 24.dp).clip(RoundedCornerShape(50)).background(fill).padding(horizontal = if (small) 6.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            spinning -> CircularProgressIndicator(Modifier.size(11.dp), color = color, strokeWidth = 1.5.dp)
            icon != null -> Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
        }
        if (spinning || icon != null) Spacer(Modifier.width(4.dp))
        Text(
            text, color = color, maxLines = 1,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = if (small) 11.sp else 12.5.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}

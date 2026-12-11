package cn.enclavekb.enclave.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import kotlin.math.roundToInt

/*
 * 安卓独有功能的角标：经典的绿色安卓机器人的头（12-11 用户定，T127；02 设计 design/android-对齐/安卓独有角标/ 末尾「定版」一节）。
 *
 * 安卓独有、或只能在安卓上做的功能（iOS 没有、或 iOS 做不了），App 里的入口都标这个，整个 App 只用这一个组件，不另画：
 * - 设置行：SettingRow(androidOnly = true)；
 * - 页面顶栏标题：Page(androidOnly = true)，用大号；
 * - 整页都是安卓独有时，页里介绍文字下面加一行 AndroidOnlyNote(「安卓版独有：原因」)，页里的各行不再一行行标；
 * - 别的地方（首页卡片标题这类）紧跟在标题文字后面放 AndroidOnlyMark，隔 4，和标题文字上下居中（标题加 alignByBaseline，见下面）。
 * 键盘上一律不标（按键位置紧，打字时不该让人多看一眼）。现有的清单在项目文件 research/android/安卓独有功能-清单.md。
 *
 * 12-11 试过整个机器人（F）和只有头（H）两版，用户选了只有头；整个机器人那版已删。
 * 图形取自 Google 发布的 ic_android（res/drawable/ic_android_head.xml 里写了来源），颜色是经典黄绿 #A4C639，浅色深色一样。
 */

/** 头的宽高：按宽（小号 16、大号 19），高照原比例 12:7。 */
private fun markSize(large: Boolean): Pair<Float, Float> {
    val w = if (large) 19f else 16f
    return w to w * 7f / 12f
}

/**
 * 安卓独有角标，紧跟在一行文字后面，放在同一个 Row 里。大号只给页面顶栏标题用。尺寸按 sp 换算，跟着系统字体大小一起变。
 * 读屏读「安卓版独有」；[decorative] 时不读（旁边的字已经说了）。
 *
 * 和文字上下居中（02 定版）：前面那段文字要加 Modifier.alignByBaseline()，[textSize] 是它的字号。
 * 角标的中线对准文字第一行的字身中线，也就是基线往上 0.35 个字号（汉字、假名、大写字母的中线都在这里）。
 * 不用 Row 的 CenterVertically：那是和整段文字的行框居中，行框上下留白不一样，
 * 12-11 截图量过，头会比字高 1–2dp，折成两行时还会跑到两行中间。
 */
@Composable
fun RowScope.AndroidOnlyMark(textSize: TextUnit, large: Boolean = false, decorative: Boolean = false) {
    val (w, h) = markSize(large)
    val density = LocalDensity.current
    val label = stringResource(R.string.android_only)
    val middle = with(density) { ((if (textSize.isSp) textSize else 16.sp).toPx() * GLYPH_MIDDLE).roundToInt() }
    Image(
        painterResource(R.drawable.ic_android_head),
        contentDescription = null,
        modifier = Modifier
            .size(with(density) { w.sp.toDp() }, with(density) { h.sp.toDp() })
            .alignBy { it.measuredHeight / 2 + middle }
            .clearAndSetSemantics { if (!decorative) contentDescription = label },
    )
}

/** 字身中线在基线上面多少个字号。 */
private const val GLYPH_MIDDLE = 0.35f

/**
 * 整页都是安卓独有时，介绍文字下面那一行：小号角标（装饰，不读），隔 6，后面 13sp 灰字「安卓版独有：原因」（AB3 ④）。
 * 紧跟在一段 [Note] 后面：离介绍文字 6、离下面的卡片 18（Note 下边留 8，往上挪 2；自己下边留 8，Group 上边再留 8）。
 * 角标和第一行字上下居中，窄屏折成两行时也是和第一行居中。
 */
@Composable
fun AndroidOnlyNote(text: String) {
    Row(Modifier.fillMaxWidth().offset(y = (-2).dp).padding(start = 32.dp, end = 32.dp, bottom = 8.dp)) {
        AndroidOnlyMark(NoteSize, decorative = true)
        Spacer(Modifier.width(6.dp))
        Text(text, Modifier.alignByBaseline(), fontSize = NoteSize, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val NoteSize = 13.sp

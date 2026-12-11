package cn.enclavekb.enclave.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs

/*
 * 安卓独有功能的角标：经典的绿色安卓机器人（12-11 用户定，T127；02 设计 design/android-对齐/安卓独有角标/ 末尾一节）。
 *
 * 安卓独有、或只能在安卓上做的功能（iOS 没有、或 iOS 做不了），App 里的入口都标这个，整个 App 只用这一个组件，不另画：
 * - 设置行：SettingRow(androidOnly = true)；
 * - 页面顶栏标题：Page(androidOnly = true)，用大号；
 * - 整页都是安卓独有时，页里介绍文字下面加一行 AndroidOnlyNote(「安卓版独有：原因」)，页里的各行不再一行行标；
 * - 别的地方（首页卡片标题这类）紧跟在标题文字后面放 AndroidOnlyMark，隔 4，顶端对齐，像右上角的上标。
 * 键盘上一律不标（按键位置紧，打字时不该让人多看一眼）。现有的清单在项目文件 research/android/安卓独有功能-清单.md。
 *
 * 试验中（12-11）：整个机器人（F，默认）和只有头（H）两版，用测试工具里的开关（截图用 enclave.androidMark=head）比较，定了以后删掉没选的那版。
 * 图形取自 Google 发布的 ic_android（res/drawable/ic_android_robot.xml、ic_android_head.xml 里写了来源），颜色是经典黄绿 #A4C639，浅色深色一样。
 */

/** 现在用哪一版：只有头（H）还是整个机器人（F）。跟着测试工具里的开关变。 */
@Composable
private fun headOnly(): Boolean {
    if (!Prefs.isReady) return false
    val prefs by Prefs.data.collectAsState()
    return prefs[PrefKeys.androidMarkHead.key] ?: PrefKeys.androidMarkHead.default
}

/** 机器人的宽高：整个机器人按高（小号 16、大号 18），宽照原比例 20:24；只有头按宽（小号 16、大号 19），高照原比例 12:7。 */
private fun markSize(head: Boolean, large: Boolean): Pair<Float, Float> =
    if (head) {
        val w = if (large) 19f else 16f
        w to w * 7f / 12f
    } else {
        val h = if (large) 18f else 16f
        h * 20f / 24f to h
    }

/**
 * 安卓独有角标。大号只给页面顶栏标题用。尺寸按 sp 换算，跟着系统字体大小一起变。
 * 读屏读「安卓版独有」；[decorative] 时不读（旁边的字已经说了）。
 */
@Composable
fun AndroidOnlyMark(modifier: Modifier = Modifier, large: Boolean = false, decorative: Boolean = false) {
    val head = headOnly()
    val (w, h) = markSize(head, large)
    val density = LocalDensity.current
    val label = stringResource(R.string.android_only)
    Image(
        painterResource(if (head) R.drawable.ic_android_head else R.drawable.ic_android_robot),
        contentDescription = null,
        modifier = modifier
            .size(with(density) { w.sp.toDp() }, with(density) { h.sp.toDp() })
            .clearAndSetSemantics { if (!decorative) contentDescription = label },
    )
}

/**
 * 整页都是安卓独有时，介绍文字下面那一行：小号角标（装饰，不读），隔 6，后面 13sp 灰字「安卓版独有：原因」（AB3 ④）。
 * 紧跟在一段 [Note] 后面：离介绍文字 6、离下面的卡片 18（Note 下边留 8，往上挪 2；自己下边留 8，Group 上边再留 8）。
 * 窄屏折成两行时角标和第一行居中。
 */
@Composable
fun AndroidOnlyNote(text: String) {
    val density = LocalDensity.current
    val markHeight = markSize(headOnly(), large = false).second
    val top: Dp = with(density) { ((NoteLine - markHeight).coerceAtLeast(0f) / 2).sp.toDp() }
    Row(Modifier.fillMaxWidth().offset(y = (-2).dp).padding(start = 32.dp, end = 32.dp, bottom = 8.dp)) {
        AndroidOnlyMark(Modifier.padding(top = top), decorative = true)
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 13.sp, lineHeight = NoteLine.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val NoteLine = 18f

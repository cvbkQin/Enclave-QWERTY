package cn.enclavekb.enclave.ime.keyboard

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * 键盘配色，照 iOS 的 KeyStyle、Brand、SidePinyinStyle（浅色 / 深色各一份）。
 * 全键盘的功能键灰底、字符键白底，按键底下 1dp 阴影（02 对照 12-07）；九宫格全白；回车键浅紫或实心紫。
 */
@Immutable
data class KeyboardColors(
    val dark: Boolean,
    /** 键盘底色：#D1D3D9 / #2C2C2E（02 对照 12-07）。 */
    val board: Color,
    /** 按键：白 / #474749。 */
    val key: Color,
    /** 全键盘的功能键（shift、⌫、123、☺、中/英、面板底栏）：#ACB1BB / #3A3A3C。九宫格全是白键。 */
    val functionKey: Color,
    /** 按键底下 1dp 的阴影：黑 28% / 黑 50%。 */
    val keyShadow: Color,
    /** 按下的功能键：#B3B8C2 / #6E6E6E。 */
    val pressedKey: Color,
    val text: Color,
    /** 次要文字（系统 secondaryLabel）。 */
    val secondary: Color,
    /** 分隔线（系统 separator）。 */
    val separator: Color,
    /** 品牌紫 #5B4BE8（实心按钮底色）。 */
    val purple: Color,
    /** 紫色用作文字：#5B4BE8 / #B4A9FF。 */
    val purpleText: Color,
    /** 回车、确认的浅紫底：#ECEAFD / #3D3666。 */
    val returnSoft: Color,
    /** 浅紫底上的字：#4A3BD6 / #C4B5FD。 */
    val deepPurple: Color,
    /** 「中/英」：当前那个字、另一个字、斜杠。 */
    val toggleActive: Color,
    val toggleInactive: Color,
    val toggleSlash: Color,
    /** 长按一排的底板、描边、阴影、细线。 */
    val popupBoard: Color,
    val popupBoardStroke: Color,
    val popupShadow: Color,
    val popupDivider: Color,
    /** 十字托盘、托盘上的小按钮、按钮下的暗边、托盘中间的按键名。 */
    val crossTray: Color,
    val crossTrayStroke: Color,
    val crossButton: Color,
    val crossButtonEdge: Color,
    val crossCenterText: Color,
    /** 拼音行底下的细线 #C7C7CC / #3A3A3C。 */
    val pinyinLine: Color,
    /** 侧边拼音列第一项、表情面板选中的分类：#E4E0FC / #2E2766。 */
    val softPurpleFill: Color,
    /** 侧边拼音列的细线 #E2E2E7 / #3A3A3C。 */
    val sideDivider: Color,
    /** 按下时字后面的浅色底：黑 8% / 白 16%。 */
    val pressedFill: Color,
    /** 布局菜单、提示的底：白 / #5C5C60。 */
    val menuFill: Color,
) {
    /** 长按候选的气泡（iOS candidateMenuFill / Text）：浅色模式 #2C2C2E 白字，深色模式 #F2F2F7 黑字。 */
    val candidateMenuFill: Color get() = if (dark) Color(0xFFF2F2F7) else Color(0xFF2C2C2E)
    val candidateMenuText: Color get() = if (dark) Color(0xFF1C1C1E) else Color.White
    /** 撤销条上的 ✓ #34C759（iOS Brand.success）。 */
    val success: Color get() = Color(0xFF34C759)
    /** 候选里常用词的小圆点 #FF9F0A（iOS Brand.warning）。 */
    val warning: Color get() = Color(0xFFFF9F0A)

    companion object {
        val Light = KeyboardColors(
            dark = false,
            board = Color(0xFFD1D3D9),
            key = Color.White,
            functionKey = Color(0xFFACB1BB),
            keyShadow = Color(0x47000000),
            pressedKey = Color(0xFFB3B8C2),
            text = Color.Black,
            secondary = Color(0x993C3C43),
            separator = Color(0x4A3C3C43),
            purple = Color(0xFF5B4BE8),
            purpleText = Color(0xFF5B4BE8),
            returnSoft = Color(0xFFECEAFD),
            deepPurple = Color(0xFF4A3BD6),
            toggleActive = Color(0xFF1C1C1E),
            toggleInactive = Color(0xFFAEAEB2),
            toggleSlash = Color(0xFFC7C7CC),
            popupBoard = Color.White,
            popupBoardStroke = Color(0x2E000000),
            popupShadow = Color(0x4D000000),
            popupDivider = Color(0x213C3C43),
            crossTray = Color(0xFFEEEEF2),
            crossTrayStroke = Color(0x29000000),
            crossButton = Color.White,
            crossButtonEdge = Color(0x24000000),
            crossCenterText = Color(0xFF8A8A8E),
            pinyinLine = Color(0xFFC7C7CC),
            softPurpleFill = Color(0xFFE4E0FC),
            sideDivider = Color(0xFFE2E2E7),
            pressedFill = Color(0x14000000),
            menuFill = Color.White,
        )
        val Dark = KeyboardColors(
            dark = true,
            board = Color(0xFF2C2C2E),
            key = Color(0xFF474749),
            functionKey = Color(0xFF3A3A3C),
            keyShadow = Color(0x80000000),
            pressedKey = Color(0xFF6E6E6E),
            text = Color.White,
            secondary = Color(0x99EBEBF5),
            separator = Color(0x99545458),
            purple = Color(0xFF5B4BE8),
            purpleText = Color(0xFFB4A9FF),
            returnSoft = Color(0xFF3D3666),
            deepPurple = Color(0xFFC4B5FD),
            toggleActive = Color.White,
            toggleInactive = Color(0xFF8C8C8C),
            toggleSlash = Color(0xFF737373),
            popupBoard = Color(0xFF6C6C71),
            popupBoardStroke = Color(0x33FFFFFF),
            popupShadow = Color(0x9E000000),
            popupDivider = Color(0x24FFFFFF),
            crossTray = Color(0xFF5B5B60),
            crossTrayStroke = Color(0x2EFFFFFF),
            crossButton = Color(0xFF7A7A80),
            crossButtonEdge = Color(0x59000000),
            crossCenterText = Color(0xFFC7C7CC),
            pinyinLine = Color(0xFF3A3A3C),
            softPurpleFill = Color(0xFF2E2766),
            sideDivider = Color(0xFF3A3A3C),
            pressedFill = Color(0x29FFFFFF),
            menuFill = Color(0xFF5C5C60),
        )
    }
}

val LocalKeyboardColors = staticCompositionLocalOf { KeyboardColors.Light }

/** 无障碍说明（三语，07-4）：在组合函数里取好字再传进来。 */
fun Modifier.desc(text: String): Modifier = semantics { contentDescription = text }

/** 按键圆角（iOS 8.5pt）。 */
val KeyCorner: Dp = 8.5.dp

/** 按键底下 1dp 的阴影（画在键帽后面、往下错 1dp）。放在 background 前面。 */
fun Modifier.keyShadow(color: Color, corner: Dp = KeyCorner): Modifier = drawBehind {
    val r = corner.toPx()
    drawRoundRect(color, topLeft = Offset(0f, 1.dp.toPx()), size = size, cornerRadius = CornerRadius(r, r))
}

/** 字号按 dp 给（和 iOS 的 pt 一样大），不跟系统字体大小走：键帽放不下大字。 */
@Composable
fun dpSp(value: Float): TextUnit = with(LocalDensity.current) { value.dp.toSp() }

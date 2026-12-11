package cn.enclavekb.enclave.ime.keyboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 键盘上的图标，画法照 iOS 的 SF Symbols（shift、delete.left、return.left、globe、face.smiling…），
 * 24×24 的线条图，自己画，不引 material-icons。颜色用 Icon 的 tint 给。
 */
object KeyIcons {
    private fun icon(name: String, vararg strokes: String, fills: List<String> = emptyList(), width: Float = 1.7f): ImageVector {
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (d in strokes) {
            builder.addPath(
                pathData = addPathNodes(d),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        for (d in fills) builder.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
        return builder.build()
    }

    private const val CIRCLE = "M3 12 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0"
    private const val SHIFT_ARROW = "M12 3.5 L3.5 12 H8 V19.5 H16 V12 H20.5 Z"

    val shift = icon("shift", SHIFT_ARROW)
    val shiftOn = icon("shift.fill", SHIFT_ARROW, fills = listOf(SHIFT_ARROW))
    val capsLock = icon(
        "capslock.fill", "M12 3.5 L3.5 11.5 H8 V15 H16 V11.5 H20.5 Z",
        fills = listOf("M12 3.5 L3.5 11.5 H8 V15 H16 V11.5 H20.5 Z", "M8 18 H16 V20.5 H8 Z"),
    )
    val delete = icon("delete.left", "M8.5 5 H19.5 A2 2 0 0 1 21.5 7 V17 A2 2 0 0 1 19.5 19 H8.5 L2.5 12 Z", "M11.5 9 L17 14.5 M17 9 L11.5 14.5")
    /** 「常用 / 剪贴板」面板（07-9）：锁（像密码）、剪贴板（新复制的）、⇄（常用语显示方式）。 */
    val lock = icon("lock", "M6.5 11 H17.5 A1.5 1.5 0 0 1 19 12.5 V19.5 A1.5 1.5 0 0 1 17.5 21 H6.5 A1.5 1.5 0 0 1 5 19.5 V12.5 A1.5 1.5 0 0 1 6.5 11 Z", "M8.5 11 V7.5 A3.5 3.5 0 0 1 15.5 7.5 V11")
    val clipboard = icon("doc.on.clipboard", "M8 4.5 H6.5 A1.5 1.5 0 0 0 5 6 V19.5 A1.5 1.5 0 0 0 6.5 21 H17.5 A1.5 1.5 0 0 0 19 19.5 V6 A1.5 1.5 0 0 0 17.5 4.5 H16", "M9 3 H15 V6 H9 Z", "M8.5 11 H15.5", "M8.5 15 H13.5")
    val swap = icon("arrow.left.arrow.right", "M4 8 H19", "M15.5 4.5 L19 8 L15.5 11.5", "M20 16 H5", "M8.5 12.5 L5 16 L8.5 19.5", width = 2.4f)
    val returnKey = icon("return.left", "M19.5 5.5 V10.5 A2.5 2.5 0 0 1 17 13 H5", "M9 9 L5 13 L9 17")
    val globe = icon("globe", CIRCLE, "M12 3 C7.5 7.5 7.5 16.5 12 21 C16.5 16.5 16.5 7.5 12 3", "M3 12 H21", "M4.6 7.5 H19.4", "M4.6 16.5 H19.4")
    val smile = icon(
        "face.smiling", CIRCLE, "M8 14.3 Q12 18.3 16 14.3",
        fills = listOf("M7.9 9.8 a1.2 1.2 0 1 0 2.4 0 a1.2 1.2 0 1 0 -2.4 0", "M13.7 9.8 a1.2 1.2 0 1 0 2.4 0 a1.2 1.2 0 1 0 -2.4 0"),
    )
    /** 撤销条上的 ✓（SF checkmark）。 */
    val checkmark = icon("checkmark", "M5 12.5 L10 17.5 L19 6.5", width = 2.6f)
    val chevronDown = icon("chevron.down", "M6 9.5 L12 15.5 L18 9.5", width = 2f)
    val chevronUp = icon("chevron.up", "M6 14.5 L12 8.5 L18 14.5", width = 2f)
    val arrowUp = icon("arrow.up", "M12 20 V4.5", "M5.5 11 L12 4.5 L18.5 11", width = 2.4f)
    val close = icon("xmark", "M6.5 6.5 L17.5 17.5 M17.5 6.5 L6.5 17.5", width = 2f)
    val mic = icon("mic", "M9 6 A3 3 0 0 1 15 6 V11.5 A3 3 0 0 1 9 11.5 Z", "M5.8 11 A6.2 6.2 0 0 0 18.2 11", "M12 17.3 V21 M9 21 H15")
    val hideKeyboard = icon("keyboard.chevron.compact.down", "M3 4.5 H21 V14.5 H3 Z", "M6.5 7.5 H7.5 M10.5 7.5 H11.5 M14.5 7.5 H15.5 M8 11.5 H16", "M9.5 18 L12 20.5 L14.5 18")
    val clock = icon("clock", CIRCLE, "M12 7 V12 L15.5 14")
    val hand = icon(
        "hand.raised",
        "M8 13 V6.5 A1.5 1.5 0 0 1 11 6.5 V11 M11 11 V4.8 A1.5 1.5 0 0 1 14 4.8 V11 M14 11 V6.3 A1.5 1.5 0 0 1 17 6.3 V14 " +
            "A6.5 6.5 0 0 1 10.5 20.5 H10 A6 6 0 0 1 5.2 18 L3.8 14.2 A1.5 1.5 0 0 1 6.5 13 L8 15",
    )
    val paw = icon(
        "pawprint",
        "M12 11.5 C9 11.5 6.5 15.5 6.5 17.5 A2.4 2.4 0 0 0 9.6 19.7 C11.2 19.2 12.8 19.2 14.4 19.7 A2.4 2.4 0 0 0 17.5 17.5 C17.5 15.5 15 11.5 12 11.5 Z",
        "M5.2 9.5 a1.8 2.1 0 1 0 3.6 0 a1.8 2.1 0 1 0 -3.6 0", "M8.8 5.5 a1.8 2.1 0 1 0 3.6 0 a1.8 2.1 0 1 0 -3.6 0",
        "M11.6 5.5 a1.8 2.1 0 1 0 3.6 0 a1.8 2.1 0 1 0 -3.6 0", "M15.2 9.5 a1.8 2.1 0 1 0 3.6 0 a1.8 2.1 0 1 0 -3.6 0",
    )
    val food = icon("fork.knife", "M6.5 3 V8.5 A2.5 2.5 0 0 0 11.5 8.5 V3 M9 3 V21", "M17.5 21 V3 C15.5 4 14.5 7 14.5 12 H17.5")
    val ball = icon(
        "soccerball", CIRCLE, "M12 8.2 L15.6 10.8 L14.2 15 H9.8 L8.4 10.8 Z",
        "M12 8.2 V3.2 M15.6 10.8 L20.6 9.3 M14.2 15 L17.2 19.4 M9.8 15 L6.8 19.4 M8.4 10.8 L3.4 9.3",
    )
    val car = icon("car", "M3.5 16.5 V12.5 L5.8 7 H18.2 L20.5 12.5 V16.5 Z", "M3.5 12.5 H20.5", "M6 16.5 V19 M18 16.5 V19")
    val bulb = icon("lightbulb", "M9 17 C9 14.2 6 12.8 6 9 A6 6 0 0 1 18 9 C18 12.8 15 14.2 15 17 Z", "M9.5 20.5 H14.5")
    val heart = icon("heart", "M12 20 C12 20 3 14.2 3 8.6 A4.6 4.6 0 0 1 12 6.6 A4.6 4.6 0 0 1 21 8.6 C21 14.2 12 20 12 20 Z")
    val flag = icon("flag", "M5.5 21 V3.5", "M5.5 4 H18 L15.8 8.2 L18 12.4 H5.5")

    /** 表情面板分类 id → 底栏图标（iOS EmojiCatalog.symbols）。 */
    fun section(id: String): ImageVector = when (id) {
        "最近" -> clock
        "笑脸" -> smile
        "手势" -> hand
        "动物" -> paw
        "食物" -> food
        "活动" -> ball
        "出行" -> car
        "物品" -> bulb
        "符号" -> heart
        "旗帜" -> flag
        else -> smile
    }
}

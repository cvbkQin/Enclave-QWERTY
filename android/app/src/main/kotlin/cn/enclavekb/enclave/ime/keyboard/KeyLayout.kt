package cn.enclavekb.enclave.ime.keyboard

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 按键排法，照 iOS 的 Keyboard/KeyLayout.swift、KeyStyle.swift（KeyboardMetrics）、KeysPanelData.swift 移植。
// 这一层是纯 Kotlin（不碰安卓 SDK），单位是 dp，坐标原点在按键区左上角。07-5 的动态热区、纠错用这里的按键位置和触摸点。

/** 一块矩形（dp）。 */
data class KRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val maxX: Float get() = x + width
    val maxY: Float get() = y + height
    val midX: Float get() = x + width / 2
    val midY: Float get() = y + height / 2

    fun contains(px: Float, py: Float) = px >= x && px < maxX && py >= y && py < maxY
    fun inset(dx: Float, dy: Float) = KRect(x + dx, y + dy, width - dx * 2, height - dy * 2)
    fun offset(dx: Float, dy: Float) = KRect(x + dx, y + dy, width, height)

    /** 点到矩形的距离的平方，点在里面是 0。 */
    fun distance2(px: Float, py: Float): Float {
        val dx = max(max(x - px, 0f), px - maxX)
        val dy = max(max(y - py, 0f), py - maxY)
        return dx * dx + dy * dy
    }
}

/** 键盘的页：字母、数字符号（123）、更多符号（#+=）、九宫格数字键盘。 */
enum class KeyLayer { LETTERS, NUMBERS, SYMBOLS, DIGITS }

/** 中文布局（设置里的 keyboardLayout）。 */
enum class KeyboardLayoutSetting(val key: String) { QWERTY("qwerty"), NINE_KEY("nineKey") }

/** 九宫格拼音显示在上方一行还是侧边（设置里的 pinyinDisplay，F12）。 */
enum class PinyinDisplay(val key: String) { ROW("row"), SIDE("side") }

/** 「，。」键放在空格哪边（quickPunctSide）。 */
enum class QuickPunctSide(val key: String) { LEFT("left"), RIGHT("right") }

/** 主要语言（设置里的 inputLanguage，iOS InputLanguage）：中文、英文为主、只用英文。 */
enum class InputLanguageSetting(val key: String) { CHINESE("chinese"), ENGLISH_FIRST("englishFirst"), ENGLISH_ONLY("englishOnly") }

/** 一个按键做什么（iOS KeyKind）。 */
sealed interface KeyKind {
    data class Letter(val letter: String) : KeyKind
    data class Symbol(val symbol: String) : KeyKind
    /** 九宫格的数字键（"'" 是分词 / 标点键）。 */
    data class Nine(val digit: String) : KeyKind
    data object Shift : KeyKind
    data object Delete : KeyKind
    data object Space : KeyKind
    data object Return : KeyKind
    data object ToggleChinese : KeyKind
    data object Globe : KeyKind
    /** 九宫格的「^^」：平时打开颜文字，打拼音时是「重输」。 */
    data object Emoticon : KeyKind
    data object Emoji : KeyKind
    /** 九宫格左列的「常用」。 */
    data object QuickWords : KeyKind
    data class Layer(val target: KeyLayer) : KeyKind
    /** 九宫格数字键盘的「.,:」：点一下「.」，往左划「,」、往上划「:」。 */
    data object DigitPunct : KeyKind
    /** 九宫格数字键盘的「更多」：左列换成运算符。 */
    data object DigitsMore : KeyKind
    /** 全键盘空格旁的「，。」键：点一下逗号，往上划句号，长按一排标点。 */
    data class QuickPunct(val chinese: Boolean) : KeyKind

    /** 会打出字符的键：按下时有放大气泡，另一根手指按下时先上屏。 */
    val typesCharacter: Boolean
        get() = this is Letter || this is Symbol || this is Nine || this is DigitPunct || this is QuickPunct

    /** 按住直接往四个方向划就出十字（打拼音时的分词键除外）。 */
    fun flicks(composing: Boolean): Boolean = when (this) {
        is Nine -> !(digit == "'" && composing)
        DigitPunct, is QuickPunct -> true
        else -> false
    }
}

/** 按键和它占的格子。格子之间没有空隙，间隙算在格子里，整片区域都能点中最近的键。 */
data class KeySpec(
    val id: String,
    val kind: KeyKind,
    /** 触摸范围。 */
    val frame: KRect,
    /** 画出来的格子（第二行两端的键触摸范围比画出来的大）。 */
    val visual: KRect = frame,
    val insetX: Float,
    val insetY: Float,
) {
    /** 键帽本身。 */
    val cap: KRect get() = visual.inset(insetX, insetY)
}

data class KeyLayoutResult(
    val keys: List<KeySpec> = emptyList(),
    /** 九宫格打拼音时左列让给拼音列（侧边模式），这块不归触摸层管。 */
    val pinyinColumn: KRect? = null,
    /** 九宫格数字键盘点了「更多」：左列上三格是运算符列表。 */
    val operatorColumn: KRect? = null,
    /** 横屏九宫格中间那块：拼音和候选，不归触摸层管。 */
    val middle: KRect? = null,
) {
    /** 这一点落在不归触摸层管的区域里。 */
    fun isOverlay(x: Float, y: Float): Boolean =
        pinyinColumn?.contains(x, y) == true || operatorColumn?.contains(x, y) == true || middle?.contains(x, y) == true
}

/**
 * 键盘尺寸（iOS KeyboardMetrics 的手机部分，iPad、浮动键盘不移植）。dp 和 iOS 的 pt 一一对应：
 * 竖屏拼音行 36 + 候选栏 44 + 按键 4×54 = 296；横屏 4 + 28 + 38 + 4×38 = 222。
 */
data class KeyboardMetrics(val landscape: Boolean = false) {
    val slotHeight get() = if (landscape) 38f else 54f
    val keyInsetX get() = 3.1f
    val keyInsetY get() = if (landscape) 3f else 5.5f
    val keysHeight get() = slotHeight * 4
    val toggleKeyWidth get() = 42f
    val shiftKeyWidth get() = 45f
    val nineKeyHeight get() = if (landscape) 32f else 46f
    val nineRowGap get() = if (landscape) 6f else 7f
    val nineColumnGap get() = 6f
    val nineSideMargin get() = 7f
    val nineRowPitch get() = nineKeyHeight + nineRowGap
    val nineTopOffset get() = (keysHeight - nineRowPitch * 4) / 2
    val nineKeyInsetX get() = nineColumnGap / 2
    val nineKeyInsetY get() = nineRowGap / 2
    /** 九宫格侧边拼音列每格。 */
    val pinyinCellHeight get() = if (landscape) 36f else 38f
    /** 候选栏上面的拼音行，一直占位。 */
    val pinyinRowHeight get() = if (landscape) 28f else 36f
    /** 候选栏（iOS 的 AI 栏那一行）。 */
    val topRow get() = if (landscape) 38f else 44f
    /** 横屏键盘最上面多留的一截。 */
    val boardTop get() = if (landscape) 4f else 0f
    /** 按键区左右留的边。 */
    val sidePadding get() = 3.7f

    /** 键盘总高（不含导航条）。横屏九宫格没有拼音行和候选栏（都在中间那块里）。 */
    fun height(split: Boolean): Float = if (split) boardTop + keysHeight else boardTop + pinyinRowHeight + topRow + keysHeight

    // 字号（KeyStyle）。
    val letterFont get() = 24f
    val symbolFont get() = 22f
    val nineKeyFont get() = 16f
    val functionFont get() = 17f
    val iconSize get() = 19f
    val toggleFont get() = 14f
    val nineToggleFont get() = 16f
}

/** 长按弹出的一排备选（iOS Shared/AlternatesRow.swift）：默认那格正对按键，左右两串从近到远。 */
data class AlternatesRow(val main: String, val left: List<String>, val right: List<String>) {
    data class Arranged(val options: List<String>, val selected: Int, val minX: Float)

    fun arranged(centerX: Float, cellWidth: Float, containerWidth: Float): Arranged {
        val mainX = centerX - cellWidth / 2
        val roomLeft = max(floor(mainX / cellWidth + 0.001f).toInt(), 0)
        val roomRight = max(floor((containerWidth - mainX - cellWidth) / cellWidth + 0.001f).toInt(), 0)
        var left = left
        var right = right
        if (left.size > roomLeft) {
            right = right + left.drop(roomLeft)
            left = left.take(roomLeft)
        } else if (right.size > roomRight) {
            left = left + right.drop(roomRight)
            right = right.take(roomRight)
        }
        val options = left.reversed() + main + right
        val width = cellWidth * options.size
        val minX = min(max(mainX - cellWidth * left.size, 0f), max(containerWidth - width, 0f))
        return Arranged(options, left.size, minX)
    }

    fun uppercased() = AlternatesRow(main.uppercase(), left.map { it.uppercase() }, right.map { it.uppercase() })

    companion object {
        /** 字母：声调 / 变音朝键盘中间排，数字朝外边排。 */
        fun letter(letter: String, digit: String?, accents: List<String>, onLeftHalf: Boolean): AlternatesRow? {
            if (digit == null && accents.isEmpty()) return null
            val digits = listOfNotNull(digit)
            return if (onLeftHalf) AlternatesRow(letter, digits, accents) else AlternatesRow(letter, accents, digits)
        }

        /** 「，。」键长按（Shared/QuickPunct.swift）。 */
        fun quickPunct(chinese: Boolean) =
            if (chinese) AlternatesRow("，", listOf("？", "！", "、"), listOf("。", "；"))
            else AlternatesRow(",", listOf("?", "!", "'"), listOf(".", ";"))

        val englishComma = AlternatesRow(",", listOf("?", "!"), listOf("'"))
    }
}

/** 「，。」键：点一下、往上划打出的（Shared/QuickPunct.swift）。 */
object QuickPunct {
    fun tap(chinese: Boolean) = if (chinese) "，" else ","
    fun up(chinese: Boolean) = if (chinese) "。" else "."
}

/** 十字的方向。 */
enum class CrossDirection { LEFT, UP, RIGHT, DOWN }

/** 键盘上的状态，决定按键怎么排（iOS KeyLayout.State）。 */
data class KeyLayoutState(
    val layer: KeyLayer = KeyLayer.LETTERS,
    val nineKey: Boolean = false,
    val chineseMode: Boolean = true,
    val needsGlobeKey: Boolean = false,
    val composing: Boolean = false,
    val digitsMore: Boolean = false,
    val pinyinSide: Boolean = false,
    val landscape: Boolean = false,
    val quickPunct: QuickPunctSide? = QuickPunctSide.RIGHT,
    /** 只用英文：中/英键换成「,」，没有「，。」键（iOS KeyLayout）。 */
    val englishOnly: Boolean = false,
)

object KeyLayout {
    val letterRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { row -> row.map { it.toString() } }
    val digits = "1234567890".map { it.toString() }

    val nineKeyLetters = mapOf(
        "'" to "分词", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL",
        "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
    )

    /** 数字键盘「更多」里的运算符。 */
    val operators = listOf("+", "−", "×", "÷", "=", "%")

    fun numberSymbols(chinese: Boolean): List<List<String>> =
        if (chinese) listOf(digits, listOf("-", "/", "：", "；", "（", "）", "¥", "@", "“", "”"), listOf("。", "，", "、", "？", "！", "."))
        else listOf(digits, listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\""), listOf(".", ",", "?", "!", "'"))

    fun moreSymbols(chinese: Boolean): List<List<String>> =
        if (chinese) listOf(
            listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "="),
            listOf("_", "\\", "|", "～", "<", ">", "€", "£", "•", "…"),
            listOf("、", "：", "；", "·", "《", "》", "“", "”"),
        ) else listOf(
            listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "="),
            listOf("_", "\\", "|", "~", "<", ">", "€", "£", "•", "…"),
            listOf("·", "《", "》", "‘", "’"),
        )

    /** 横屏九宫格：按 714 宽排，左列 68 ｜ 8 ｜ 中间 340 ｜ 8 ｜ 右边四列各 68、列距 6。 */
    object LandscapeNine {
        const val DESIGN_WIDTH = 714f
        fun capEdge(m: KeyboardMetrics) = m.nineSideMargin - m.sidePadding
        fun scale(m: KeyboardMetrics, width: Float) = max(width - capEdge(m) * 2, 1f) / DESIGN_WIDTH

        fun cap(m: KeyboardMetrics, col: Int, cols: Int, width: Float): Pair<Float, Float> {
            val s = scale(m, width)
            if (col == 0) return capEdge(m) to 68 * s
            val x = 424 + 74 * (col - 1)
            return (capEdge(m) + x * s) to (68f * cols + 6f * (cols - 1)) * s
        }

        fun middle(m: KeyboardMetrics, width: Float): KRect {
            val s = scale(m, width)
            val inset = m.nineKeyInsetY
            return KRect(capEdge(m) + 76 * s, m.nineTopOffset + inset, 340 * s, m.nineRowPitch * 4 - inset * 2)
        }
    }

    fun build(state: KeyLayoutState, width: Float, m: KeyboardMetrics = KeyboardMetrics(state.landscape)): KeyLayoutResult {
        if (state.layer == KeyLayer.LETTERS && state.nineKey) return nineKey(state, width, m)
        if (state.layer == KeyLayer.DIGITS) return digitPad(state, width, m)
        val unit = width / 10
        val slot = m.slotHeight
        // 竖屏系统键盘的 Shift 和删除键比 1.5 格窄，和字母之间空出一段；横屏照系统铺满 1.5 格（LN2）。
        val wideKey = if (state.landscape) unit * 1.5f else m.shiftKeyWidth + m.keyInsetX * 2
        val keys = ArrayList<KeySpec>()

        fun add(id: String, kind: KeyKind, x: Float, row: Int, w: Float, visualX: Float? = null, visualWidth: Float? = null) {
            val y = row * slot
            keys += KeySpec(id, kind, KRect(x, y, w, slot), KRect(visualX ?: x, y, visualWidth ?: w, slot), m.keyInsetX, m.keyInsetY)
        }

        if (state.layer == KeyLayer.LETTERS) {
            letterRows[0].forEachIndexed { i, l -> add(l, KeyKind.Letter(l), i * unit, 0, unit) }
            // 第二行两边各缩进半格，缩进的地方也算最边上的键。
            val second = letterRows[1]
            second.forEachIndexed { i, l ->
                val first = i == 0
                val last = i == second.size - 1
                val x = if (first) 0f else unit / 2 + i * unit
                val w = unit + if (first || last) unit / 2 else 0f
                add(l, KeyKind.Letter(l), x, 1, w, visualX = unit / 2 + i * unit, visualWidth = unit)
            }
            add("shift", KeyKind.Shift, 0f, 2, unit * 1.5f, visualWidth = wideKey)
            letterRows[2].forEachIndexed { i, l -> add(l, KeyKind.Letter(l), unit * 1.5f + i * unit, 2, unit) }
            add("delete", KeyKind.Delete, unit * 8.5f, 2, unit * 1.5f, visualX = width - wideKey, visualWidth = wideKey)
        } else {
            val rows = if (state.layer == KeyLayer.NUMBERS) numberSymbols(state.chineseMode) else moreSymbols(state.chineseMode)
            for (row in 0..1) rows[row].forEachIndexed { i, s -> add("s$row-$i", KeyKind.Symbol(s), i * unit, row, unit) }
            add("layer2", KeyKind.Layer(if (state.layer == KeyLayer.NUMBERS) KeyLayer.SYMBOLS else KeyLayer.NUMBERS), 0f, 2, unit * 1.5f, visualWidth = wideKey)
            val w = unit * 7 / rows[2].size
            rows[2].forEachIndexed { i, s -> add("s2-$i", KeyKind.Symbol(s), unit * 1.5f + i * w, 2, w) }
            add("delete", KeyKind.Delete, unit * 8.5f, 2, unit * 1.5f, visualX = width - wideKey, visualWidth = wideKey)
        }

        // 横屏照系统：123、表情、中/英各 1.25 格，回车 2 格，空格占剩下的。
        val returnWidth = unit * if (state.landscape) 2f else 2.5f
        val toggle = if (state.landscape) unit * 1.25f else m.toggleKeyWidth + m.keyInsetX * 2
        // 中文的数字和符号页：底栏是「拼音」、中/英、空格、换行，不放表情。
        if (state.layer != KeyLayer.LETTERS && (state.chineseMode || state.nineKey)) {
            val back = unit * 2.4f
            var x = 0f
            add("layer", KeyKind.Layer(KeyLayer.LETTERS), x, 3, back)
            x += back
            if (state.needsGlobeKey) {
                add("globe", KeyKind.Globe, x, 3, unit * 1.25f)
                x += unit * 1.25f
            }
            add("chinese", KeyKind.ToggleChinese, x, 3, toggle)
            x += toggle
            add("space", KeyKind.Space, x, 3, width - returnWidth - x)
            add("return", KeyKind.Return, width - returnWidth, 3, returnWidth)
            return KeyLayoutResult(keys)
        }

        // 底栏：123、（地球）、表情、中/英、空格、换行。
        val side = unit * 1.25f
        var x = 0f
        add("layer", KeyKind.Layer(if (state.layer == KeyLayer.LETTERS) KeyLayer.NUMBERS else KeyLayer.LETTERS), x, 3, side)
        x += side
        if (state.needsGlobeKey) add("globe", KeyKind.Globe, x, 3, side) else add("emoji", KeyKind.Emoji, x, 3, side)
        x += side
        if (state.englishOnly) add("comma", KeyKind.Symbol(","), x, 3, toggle) else add("chinese", KeyKind.ToggleChinese, x, 3, toggle)
        x += toggle
        // 「，。」键：宽一格，只从空格里让出来。
        val punct = if (state.layer == KeyLayer.LETTERS && !state.englishOnly) state.quickPunct else null
        val punctKind = KeyKind.QuickPunct(state.chineseMode)
        if (punct == QuickPunctSide.LEFT) {
            add("quickPunct", punctKind, x, 3, unit)
            x += unit
        }
        val spaceEnd = width - returnWidth - if (punct == QuickPunctSide.RIGHT) unit else 0f
        add("space", KeyKind.Space, x, 3, spaceEnd - x)
        if (punct == QuickPunctSide.RIGHT) add("quickPunct", punctKind, spaceEnd, 3, unit)
        add("return", KeyKind.Return, width - returnWidth, 3, returnWidth)
        return KeyLayoutResult(keys)
    }

    /** 九宫格第 col 列起、占 cols 列的触摸范围（左边、宽）。 */
    private fun columnSpan(state: KeyLayoutState, m: KeyboardMetrics, col: Int, cols: Int, edge: Float, column: Float, width: Float): Pair<Float, Float> {
        if (!state.landscape) return (edge + col * column) to column * cols
        val (capX, capWidth) = LandscapeNine.cap(m, col, cols, width)
        val inset = m.nineKeyInsetX
        return (capX - inset) to (capWidth + inset * 2)
    }

    /**
     * 九宫格，五列：
     * 123   ,。?!  ABC   DEF   删除
     * #@¥   GHI   JKL   MNO   ^^（打拼音时是重输）
     * 常用  PQRS  TUV   WXYZ  换行
     * 😀    中/英 空格（两格）   （换行占两行）
     */
    private fun nineKey(state: KeyLayoutState, width: Float, m: KeyboardMetrics): KeyLayoutResult {
        val slot = m.nineRowPitch
        val top = m.nineTopOffset
        val edge = m.nineSideMargin - m.sidePadding - m.nineKeyInsetX
        val column = (width - edge * 2) / 5
        val keys = ArrayList<KeySpec>()
        fun add(id: String, kind: KeyKind, col: Int, row: Int, cols: Int = 1, rows: Int = 1) {
            val (x, w) = columnSpan(state, m, col, cols, edge, column, width)
            keys += KeySpec(id, kind, KRect(x, top + row * slot, w, slot * rows), insetX = m.nineKeyInsetX, insetY = m.nineKeyInsetY)
        }
        val grid = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))
        for (row in 0..2) for (col in 0..2) {
            val digit = grid[row][col]
            add("n$digit", KeyKind.Nine(if (digit == "1") "'" else digit), col + 1, row)
        }
        var pinyinColumn: KRect? = null
        if (state.composing && state.pinyinSide) {
            val (x, w) = columnSpan(state, m, 0, 1, edge, column, width)
            pinyinColumn = KRect(x, top, w, slot * 3)
        } else {
            add("layer", KeyKind.Layer(KeyLayer.DIGITS), 0, 0)
            add("symbols", KeyKind.Layer(KeyLayer.NUMBERS), 0, 1)
            add("quickWords", KeyKind.QuickWords, 0, 2)
        }
        add(if (state.needsGlobeKey) "globe" else "emoji", if (state.needsGlobeKey) KeyKind.Globe else KeyKind.Emoji, 0, 3)
        add("chinese", KeyKind.ToggleChinese, 1, 3)
        add("space", KeyKind.Space, 2, 3, cols = 2)
        add("delete", KeyKind.Delete, 4, 0)
        add("emoticon", KeyKind.Emoticon, 4, 1)
        add("return", KeyKind.Return, 4, 2, rows = 2)
        return KeyLayoutResult(keys, pinyinColumn = pinyinColumn, middle = if (state.landscape) LandscapeNine.middle(m, width) else null)
    }

    /**
     * 九宫格数字键盘：
     * 拼音  1  2  3  删除
     * #@¥  4  5  6  更多
     * 中/英 7  8  9  换行
     * 😀   .,: 0 空格 （换行占两行）
     */
    private fun digitPad(state: KeyLayoutState, width: Float, m: KeyboardMetrics): KeyLayoutResult {
        val slot = m.nineRowPitch
        val top = m.nineTopOffset
        val edge = m.nineSideMargin - m.sidePadding - m.nineKeyInsetX
        val column = (width - edge * 2) / 5
        val keys = ArrayList<KeySpec>()
        fun add(id: String, kind: KeyKind, col: Int, row: Int, rows: Int = 1) {
            val (x, w) = columnSpan(state, m, col, 1, edge, column, width)
            keys += KeySpec(id, kind, KRect(x, top + row * slot, w, slot * rows), insetX = m.nineKeyInsetX, insetY = m.nineKeyInsetY)
        }
        for (row in 0..2) for (col in 0..2) {
            val digit = (row * 3 + col + 1).toString()
            add("d$digit", KeyKind.Symbol(digit), col + 1, row)
        }
        var operatorColumn: KRect? = null
        if (state.digitsMore) {
            val (x, w) = columnSpan(state, m, 0, 1, edge, column, width)
            operatorColumn = KRect(x, top, w, slot * 3)
        } else {
            add("layer", KeyKind.Layer(KeyLayer.LETTERS), 0, 0)
            add("symbols", KeyKind.Layer(KeyLayer.NUMBERS), 0, 1)
            add("chinese", KeyKind.ToggleChinese, 0, 2)
        }
        add(if (state.needsGlobeKey) "globe" else "emoji", if (state.needsGlobeKey) KeyKind.Globe else KeyKind.Emoji, 0, 3)
        add("dot", KeyKind.DigitPunct, 1, 3)
        add("d0", KeyKind.Symbol("0"), 2, 3)
        add("space", KeyKind.Space, 3, 3)
        add("delete", KeyKind.Delete, 4, 0)
        add("more", KeyKind.DigitsMore, 4, 1)
        add("return", KeyKind.Return, 4, 2, rows = 2)
        return KeyLayoutResult(keys, operatorColumn = operatorColumn, middle = if (state.landscape) LandscapeNine.middle(m, width) else null)
    }

    /** 九宫格十字：标点键左「，」上「。」右「？」下「！」；字母键 DEF 是左 D 上 E 右 F，四字母键第四个在下。 */
    fun cross(kind: KeyKind, chinese: Boolean): Map<CrossDirection, String>? {
        if (kind == KeyKind.DigitPunct) return mapOf(CrossDirection.LEFT to ",", CrossDirection.UP to ":")
        if (kind is KeyKind.QuickPunct) return mapOf(CrossDirection.UP to QuickPunct.up(kind.chinese))
        if (kind !is KeyKind.Nine) return null
        val options = if (kind.digit == "'") {
            if (chinese) listOf("，", "。", "？", "！") else listOf(",", ".", "?", "!")
        } else {
            nineKeyLetters[kind.digit]?.map { it.toString() } ?: return null
        }
        return CrossDirection.entries.zip(options).toMap()
    }

    /** 每个字母的声调 / 变音，从近到远。 */
    private val accents = mapOf(
        "a" to listOf("ā", "á", "ǎ", "à"), "e" to listOf("ē", "é", "ě", "è", "ê"), "i" to listOf("ī", "í", "ǐ", "ì"),
        "o" to listOf("ō", "ó", "ǒ", "ò"), "u" to listOf("ū", "ú", "ǔ", "ù", "ü"), "v" to listOf("ü", "ǖ", "ǘ", "ǚ", "ǜ"),
        "n" to listOf("ñ"), "c" to listOf("ç"), "s" to listOf("ß"),
    )

    /** 全键盘长按弹出的备选：字母第一行带数字，元音带声调和变音。 */
    fun alternates(key: KeySpec, containerWidth: Float): AlternatesRow? = when (val kind = key.kind) {
        is KeyKind.Letter -> {
            val index = letterRows[0].indexOf(kind.letter)
            AlternatesRow.letter(kind.letter, digits.getOrNull(index), accents[kind.letter] ?: emptyList(), key.cap.midX < containerWidth / 2)
        }
        is KeyKind.QuickPunct -> AlternatesRow.quickPunct(kind.chinese)
        else -> null
    }
}

/** 长按弹出的一排备选的位置（iOS AlternatesPopup）：每格 34×48，按键正上方。 */
data class AlternatesPopup(
    val key: KeySpec,
    val options: List<String>,
    val selected: Int,
    val minX: Float,
    val cellWidth: Float = CELL_WIDTH,
) {
    val frame: KRect get() = KRect(minX, key.cap.y - HEIGHT - 4, cellWidth * options.size, HEIGHT)

    fun index(atX: Float): Int = floor((atX - minX) / cellWidth).toInt().coerceIn(0, options.size - 1)

    companion object {
        const val CELL_WIDTH = 34f
        const val HEIGHT = 48f

        fun parts(key: KeySpec, row: AlternatesRow, containerWidth: Float): AlternatesPopup {
            val width = minOf(CELL_WIDTH, (key.cap.midX - 4f) / 5.5f, (containerWidth - key.cap.midX - 4f) / 2.5f)
                .coerceAtLeast(1f)
            val options = row.left.reversed() + row.main + row.right + "拆"
            return AlternatesPopup(key, options, row.left.size, key.cap.midX - width * (row.left.size + 0.5f), width)
        }

        fun make(key: KeySpec, row: AlternatesRow, containerWidth: Float): AlternatesPopup {
            val arranged = row.arranged(key.cap.midX, CELL_WIDTH, containerWidth)
            return AlternatesPopup(key, arranged.options, arranged.selected, arranged.minX)
        }
    }
}

/**
 * 九宫格长按 / 划出来的十字（iOS CrossPopup）：中间是按下的键，四周最多四个选项，手指偏向哪边选哪边，滑回中间松手取消。
 * topLimit：托盘最高能到哪（按键区坐标，负数是伸到候选栏里）。
 */
data class CrossPopup(
    val key: KeySpec,
    val options: Map<CrossDirection, String>,
    val containerWidth: Float,
    val origin: Pair<Float, Float>?,
    val selected: CrossDirection? = null,
    val nineKeyHeight: Float = 46f,
    val sidePadding: Float = 3.7f,
    val topLimit: Float = -44f,
) {
    val cellWidth: Float get() = if (key.kind is KeyKind.QuickPunct) (nineKeyHeight * 0.86f).roundToInt().toFloat() else (key.cap.width * 0.75f).roundToInt().toFloat()
    val cellHeight: Float get() = if (key.kind is KeyKind.QuickPunct) cellWidth else (key.cap.height * 0.86f).roundToInt().toFloat()

    fun reach(direction: CrossDirection): Float {
        if (options[direction] == null) return 0f
        return (if (direction == CrossDirection.LEFT || direction == CrossDirection.RIGHT) cellWidth else cellHeight) + GAP
    }

    val center: KRect
        get() {
            val margin = 4 - sidePadding
            var x = key.cap.midX - cellWidth / 2
            x = min(x, containerWidth - margin - TRAY_PADDING - reach(CrossDirection.RIGHT) - cellWidth)
            x = max(x, margin + TRAY_PADDING + reach(CrossDirection.LEFT))
            var y = key.cap.midY - cellHeight / 2
            y = max(y, topLimit + 2 + TRAY_PADDING + reach(CrossDirection.UP))
            return KRect(x, y, cellWidth, cellHeight)
        }

    fun frame(direction: CrossDirection): KRect {
        val c = center
        return when (direction) {
            CrossDirection.LEFT -> c.offset(-(c.width + GAP), 0f)
            CrossDirection.RIGHT -> c.offset(c.width + GAP, 0f)
            CrossDirection.UP -> c.offset(0f, -(c.height + GAP))
            CrossDirection.DOWN -> c.offset(0f, c.height + GAP)
        }
    }

    /** 离按下的位置不到 14 算在中间（取消），再远按偏得更多的方向算。 */
    fun direction(px: Float, py: Float): CrossDirection? {
        val (sx, sy) = origin ?: (key.cap.midX to key.cap.midY)
        val dx = px - sx
        val dy = py - sy
        if (hypot(dx, dy) <= 14f) return null
        val d = if (abs(dx) >= abs(dy)) (if (dx < 0) CrossDirection.LEFT else CrossDirection.RIGHT) else (if (dy < 0) CrossDirection.UP else CrossDirection.DOWN)
        return d.takeIf { options[it] != null }
    }

    companion object {
        const val GAP = 4f
        const val TRAY_PADDING = 4f
    }
}

/** 长按「中/英」的布局菜单（iOS LayoutMenuPopup）：九宫格 / 全键盘、拼音在上方一行 / 侧边，手指滑到哪项选哪项。 */
data class LayoutMenuPopup(
    val key: KeySpec,
    val containerWidth: Float,
    val currentLayout: KeyboardLayoutSetting,
    val currentDisplay: PinyinDisplay,
    val hover: Int? = null,
    val topLimit: Float = -44f,
) {
    val frame: KRect
        get() {
            val x = min(max(key.cap.x, 4f), max(containerWidth - WIDTH - 4, 0f))
            return KRect(x, max(key.cap.y - HEIGHT - 6, topLimit), WIDTH, HEIGHT)
        }

    fun rowFrame(index: Int): KRect {
        val groupOffset = if (index >= 2) DIVIDER + TITLE else 0f
        return KRect(frame.x + PADDING, frame.y + PADDING + TITLE + index * ROW + groupOffset, WIDTH - PADDING * 2, ROW)
    }

    fun option(px: Float, py: Float): Int? = (0 until 4).firstOrNull { rowFrame(it).inset(-12f, 0f).contains(px, py) }

    fun isChecked(index: Int): Boolean {
        val h = hover
        return if (index < 2) {
            if (h != null && h < 2) h == index else OPTIONS_LAYOUT[index] == currentLayout
        } else {
            if (h != null && h >= 2) h == index else OPTIONS_DISPLAY[index - 2] == currentDisplay
        }
    }

    companion object {
        const val WIDTH = 168f
        const val TITLE = 26f
        const val ROW = 36f
        const val PADDING = 6f
        const val DIVIDER = 9f
        const val HEIGHT = PADDING * 2 + TITLE * 2 + DIVIDER + ROW * 4
        val OPTIONS_LAYOUT = listOf(KeyboardLayoutSetting.NINE_KEY, KeyboardLayoutSetting.QWERTY)
        val OPTIONS_DISPLAY = listOf(PinyinDisplay.ROW, PinyinDisplay.SIDE)
    }
}

/** 选拼音用的音节（iOS Keyboard/PinyinSyllables.swift，音节表是 Shared/Correction/PinyinTable.swift）。 */
object PinyinSyllables {
    private val finalsByInitial = mapOf(
        "" to "a ai an ang ao e ei en eng er o ou",
        "b" to "a ai an ang ao ei en eng i ian iao ie in ing o u",
        "p" to "a ai an ang ao ei en eng i ian iao ie in ing o ou u",
        "m" to "a ai an ang ao e ei en eng i ian iao ie in ing iu o ou u",
        "f" to "a an ang ei en eng o ou u",
        "d" to "a ai an ang ao e ei en eng i ia ian iao ie ing iu ong ou u uan ui un uo",
        "t" to "a ai an ang ao e ei eng i ian iao ie ing ong ou u uan ui un uo",
        "n" to "a ai an ang ao e ei en eng i ian iang iao ie in ing iu ong ou u uan un uo v ve",
        "l" to "a ai an ang ao e ei eng i ia ian iang iao ie in ing iu o ong ou u uan un uo v ve",
        "g" to "a ai an ang ao e ei en eng ong ou u ua uai uan uang ui un uo",
        "k" to "a ai an ang ao e ei en eng ong ou u ua uai uan uang ui un uo",
        "h" to "a ai an ang ao e ei en eng ong ou u ua uai uan uang ui un uo",
        "j" to "i ia ian iang iao ie in ing iong iu u uan ue un",
        "q" to "i ia ian iang iao ie in ing iong iu u uan ue un",
        "x" to "i ia ian iang iao ie in ing iong iu u uan ue un",
        "zh" to "a ai an ang ao e ei en eng i ong ou u ua uai uan uang ui un uo",
        "ch" to "a ai an ang ao e en eng i ong ou u ua uai uan uang ui un uo",
        "sh" to "a ai an ang ao e ei en eng i ou u ua uai uan uang ui un uo",
        "r" to "an ang ao e en eng i ong ou u ua uan ui un uo",
        "z" to "a ai an ang ao e ei en eng i ong ou u uan ui un uo",
        "c" to "a ai an ang ao e en eng i ong ou u uan ui un uo",
        "s" to "a ai an ang ao e en eng i ong ou u uan ui un uo",
        "y" to "a an ang ao e i in ing o ong ou u uan ue un",
        "w" to "a ai an ang ei en eng o u",
    )

    /** 全部音节，外加单独的 zh/ch/sh（简拼时用）。 */
    val all: List<String> = listOf("zh", "ch", "sh") + finalsByInitial.flatMap { (initial, finals) -> finals.split(" ").map { initial + it } }

    fun digits(syllable: String): String = syllable.map { letter ->
        KeyLayout.nineKeyLetters.entries.firstOrNull { it.key != "'" && it.value.lowercase().contains(letter) }?.key?.first() ?: letter
    }.joinToString("")

    private val byDigits: Map<String, List<String>> by lazy { all.groupBy(::digits) }
    private val full: Set<String> = all.toSet() - setOf("zh", "ch", "sh")

    /** 这串数字开头能拼出的音节，长的在前；最后补上第一个数字键上的单个字母。 */
    fun options(forDigits: String): List<String> {
        val first = forDigits.firstOrNull() ?: return emptyList()
        val result = ArrayList<String>()
        for (length in min(forDigits.length, 6) downTo 2) result += (byDigits[forDigits.take(length)] ?: emptyList()).sorted()
        val letters = KeyLayout.nineKeyLetters[first.toString()]?.lowercase()?.map { it.toString() } ?: emptyList()
        return result + letters
    }

    /** 全键盘：一串字母切成整音节的几种切法（xian → xian、xi'an），音节少的在前，最多 limit 种。 */
    fun segmentations(letters: String, limit: Int = 6): List<String> {
        val results = ArrayList<List<String>>()
        fun walk(start: Int, path: List<String>) {
            if (results.size >= limit * 4) return
            if (start == letters.length) {
                results += path
                return
            }
            for (end in min(letters.length, start + 6) downTo start + 1) {
                val piece = letters.substring(start, end)
                if (piece in full) walk(end, path + piece)
            }
        }
        walk(0, emptyList())
        return results.sortedBy { it.size }.take(limit).map { it.joinToString("'") }
    }
}

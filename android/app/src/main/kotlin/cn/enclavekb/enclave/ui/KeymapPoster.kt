package cn.enclavekb.enclave.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.core.content.FileProvider
import cn.enclavekb.enclave.R
import java.io.File
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin as SchemeRules

/**
 * 分享出去的双拼键位图（iOS DoublePinyinKeymapPoster，设计稿 SP8，对照清单第 14 条）：竖图，宽 600 点按 2 倍出图 = 1200 像素，
 * 跟着当前方案和深浅色。标题、说明、整张键位（键上灰字是韵母，紫色粗体是 zh / ch / sh）、零声母 12 格、「记住这几条」、页脚。
 * 不在屏幕上画，直接用 Canvas 画成位图，写进缓存目录 share/ 下的 PNG，用系统分享面板发出去（存文件、打印、发给别人）；
 * 和 iOS 一样不申请存储或相册权限。文字都走界面语言（context 是换过语言的 Activity）。
 */
object KeymapPoster {
    private const val WIDTH = 600f
    private const val PAD_H = 32f
    private const val PAD_V = 36f
    private const val SCALE = 2f
    private const val INNER = WIDTH - PAD_H * 2
    private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val RETROFLEX = setOf("zh", "ch", "sh")

    /** 颜色照 iOS（页面、键、键盘底、正文、灰字、紫色、格子描边）。 */
    private class Colors(dark: Boolean) {
        val page = if (dark) 0xFF121212.toInt() else 0xFFFAFAFC.toInt()
        val keyFill = if (dark) 0xFF474747.toInt() else 0xFFFFFFFF.toInt()
        val board = if (dark) 0xFF2B2B2B.toInt() else 0xFFE3E3E8.toInt()
        val text = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val sub = if (dark) 0xFF9E9E9E.toInt() else 0xFF737373.toInt()
        val purple = if (dark) 0xFFB4A9FF.toInt() else 0xFF5B4BE8.toInt()
        val stroke = if (dark) 0xFF404040.toInt() else 0xFFE0E0E0.toInt()
    }

    /** 画好、存成 PNG（文件名就是分享出去看到的名字：「小鹤双拼键位图.png」），返回文件。在后台线程调。 */
    fun write(context: Context, rules: SchemeRules, title: String, dark: Boolean): File {
        val bitmap = render(context, rules, title, dark)
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // 上次分享的图不留着
        val file = File(dir, context.getString(R.string.dp_keymap_file, title).replace('/', '-') + ".png")
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    /** 弹系统分享面板。在主线程调。 */
    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".share", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // 分享面板上方的缩略图靠 ClipData（安卓 10 起）。
        send.clipData = ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.dp_share_keymap)))
    }

    /** 画成位图：宽 1200 像素，高按内容。 */
    fun render(context: Context, rules: SchemeRules, title: String, dark: Boolean): Bitmap {
        val c = Colors(dark)
        val heavy = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 800, false) else Typeface.DEFAULT_BOLD
        val separator = context.getString(R.string.dp_list_separator).let { if (it == ",") ", " else it }

        fun bold(text: String): CharSequence = SpannableStringBuilder(text).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(c.text), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        /** 「aa 啊、ee 鹅」「ad=ai、aj=an」：按键加粗、正文色，后面的字原样（不以 = 开头的前面空一格）。 */
        fun codes(items: List<Pair<String, String>>): CharSequence = SpannableStringBuilder().apply {
            items.forEachIndexed { i, (keys, rest) ->
                if (i > 0) append(separator)
                append(bold(keys))
                append(if (rest.startsWith("=")) rest else " $rest")
            }
        }

        /** 「ni + hc」。 */
        fun example(syllables: List<String>): CharSequence = bold(syllables.mapNotNull(rules::code).joinToString(" + "))

        val blocks = mutableListOf<Block>()
        blocks += TextBlock(layout(context.getString(R.string.dp_poster_title, title), 30f, c.text, INNER, heavy), after = 8f)
        blocks += TextBlock(layout(context.getString(R.string.dp_poster_subtitle), 12.5f, c.sub, INNER), after = 22f)
        blocks += KeyboardBlock(rules, c, after = 22f)
        blocks += TextBlock(layout(context.getString(R.string.dp_zero_title), 15f, c.text, INNER, Typeface.DEFAULT_BOLD), after = 10f)
        blocks += ZeroGridBlock(rules, c, after = 22f)
        blocks += TextBlock(layout(context.getString(R.string.dp_poster_remember), 15f, c.text, INNER, Typeface.DEFAULT_BOLD), after = 6f)
        val alternates = rules.zeroInitialExamples.flatMap { e -> e.alternates.map { it to "=" + e.syllable } }
        val bullets = listOf<CharSequence>(
            context.getString(R.string.dp_poster_b1),
            fill(context.getString(R.string.dp_poster_b2), codes(listOf("aa" to "啊", "ee" to "鹅", "oo" to "哦")), codes(listOf("ah" to "昂", "eg" to "鞥"))),
            fill(context.getString(R.string.dp_zero_alternates), codes(alternates)),
            fill(context.getString(R.string.dp_poster_b4), codes(listOf("jv" to "=ju"))),
            fill(context.getString(R.string.dp_poster_b5), example(listOf("ni", "hao")), example(listOf("shuang", "pin"))),
        )
        bullets.forEachIndexed { i, b ->
            blocks += TextBlock(layout(SpannableStringBuilder("· ").append(b), 13f, c.sub, INNER), after = if (i == bullets.lastIndex) 22f else 6f)
        }
        blocks += RuleBlock(c.stroke, after = 22f)
        blocks += FooterBlock(
            layout(context.getString(R.string.dp_poster_footer_left), 11.5f, c.sub, INNER / 2),
            layout(context.getString(R.string.dp_poster_footer_right), 11.5f, c.sub, INNER / 2, align = Layout.Alignment.ALIGN_OPPOSITE),
        )

        val height = PAD_V * 2 + blocks.sumOf { (it.height + it.after).toDouble() }.toFloat()
        val bitmap = Bitmap.createBitmap((WIDTH * SCALE).toInt(), (height * SCALE).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(SCALE, SCALE)
        canvas.drawColor(c.page)
        var y = PAD_V
        for (block in blocks) {
            canvas.save()
            canvas.translate(PAD_H, y)
            block.draw(canvas)
            canvas.restore()
            y += block.height + block.after
        }
        return bitmap
    }

    /** 模板里的 %1$s、%2$s 换成带样式的文字（句子整句放在一条字符串里，标点、空格跟着语言走）。 */
    private fun fill(template: String, vararg args: CharSequence): CharSequence {
        val out = SpannableStringBuilder(template)
        args.forEachIndexed { i, arg ->
            val token = "%${i + 1}\$s"
            val at = out.indexOf(token)
            if (at >= 0) out.replace(at, at + token.length, arg)
        }
        return out
    }

    private fun layout(
        text: CharSequence,
        size: Float,
        color: Int,
        width: Float,
        typeface: Typeface = Typeface.DEFAULT,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
    ): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            this.typeface = typeface
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt())
            .setAlignment(align)
            .setIncludePad(false)
            .build()
    }

    /** 竖着排的一块：自己的高度，和下一块的间距。画的时候原点在这块的左上角。 */
    private abstract class Block(val after: Float) {
        abstract val height: Float
        abstract fun draw(canvas: Canvas)
    }

    private class TextBlock(private val layout: StaticLayout, after: Float) : Block(after) {
        override val height = layout.height.toFloat()
        override fun draw(canvas: Canvas) = layout.draw(canvas)
    }

    private class RuleBlock(private val color: Int, after: Float) : Block(after) {
        override val height = 1f
        override fun draw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, INNER, 1f, Paint().also { it.color = color })
        }
    }

    /** 页脚：左边「飞地输入法 · 双拼」，右边靠右「设置 › 键盘 › 双拼方案」。 */
    private class FooterBlock(private val left: StaticLayout, private val right: StaticLayout) : Block(0f) {
        override val height = maxOf(left.height, right.height).toFloat()
        override fun draw(canvas: Canvas) {
            left.draw(canvas)
            canvas.save()
            canvas.translate(INNER / 2, 0f)
            right.draw(canvas)
            canvas.restore()
        }
    }

    /** 整张键位：灰底圆角 14、内边距 8，三排键居中，键宽 47（放不下就缩）、高 64，键上小字是这个键的韵母，紫色粗体是 zh / ch / sh。 */
    private class KeyboardBlock(private val rules: SchemeRules, private val c: Colors, after: Float) : Block(after) {
        private val keyHeight = 64f
        override val height = 8f * 2 + keyHeight * 3 + 7f * 2
        override fun draw(canvas: Canvas) {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            fill.color = c.board
            canvas.drawRoundRect(RectF(0f, 0f, INNER, height), 14f, 14f, fill)
            val keyWidth = minOf(47f, (INNER - 16f - 9 * 6f) / 10)
            val hintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f; textAlign = Paint.Align.CENTER }
            val letterPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; textAlign = Paint.Align.CENTER; color = c.text }
            ROWS.forEachIndexed { r, row ->
                val rowWidth = row.length * keyWidth + (row.length - 1) * 6f
                var x = (INNER - rowWidth) / 2
                val top = 8f + r * (keyHeight + 7f)
                for (letter in row) {
                    fill.color = c.keyFill
                    canvas.drawRoundRect(RectF(x, top, x + keyWidth, top + keyHeight), 7f, 7f, fill)
                    val cx = x + keyWidth / 2
                    var lineY = top + 5f
                    for (line in rules.keyHints[letter].orEmpty()) {
                        val initial = line in RETROFLEX
                        hintPaint.color = if (initial) c.purple else c.sub
                        hintPaint.typeface = if (initial) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        val metrics = hintPaint.fontMetrics
                        lineY -= metrics.ascent
                        canvas.drawText(line, cx, lineY, hintPaint)
                        lineY += metrics.descent
                    }
                    canvas.drawText(letter.toString(), cx, top + keyHeight - 6f - letterPaint.fontMetrics.descent, letterPaint)
                    x += keyWidth + 6f
                }
            }
        }
    }

    /** 零声母格子：6 列，每格上面一个字（18）、下面紫色粗体等宽编码（13），键色底、细描边、圆角 8。 */
    private class ZeroGridBlock(rules: SchemeRules, private val c: Colors, after: Float) : Block(after) {
        private val examples = rules.zeroInitialExamples
        private val cellHeight = 9f + 18f * 1.2f + 3f + 13f * 1.2f + 9f
        private val rows = (examples.size + 5) / 6
        override val height = rows * cellHeight + maxOf(rows - 1, 0) * 7f
        override fun draw(canvas: Canvas) {
            val cellWidth = (INNER - 5 * 7f) / 6
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.keyFill }
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = c.stroke }
            val charPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f; textAlign = Paint.Align.CENTER; color = c.text }
            val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 13f
                textAlign = Paint.Align.CENTER
                color = c.purple
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            examples.forEachIndexed { i, e ->
                val x = (i % 6) * (cellWidth + 7f)
                val y = (i / 6) * (cellHeight + 7f)
                val rect = RectF(x, y, x + cellWidth, y + cellHeight)
                canvas.drawRoundRect(rect, 8f, 8f, fill)
                rect.inset(0.5f, 0.5f)
                canvas.drawRoundRect(rect, 7.5f, 7.5f, stroke)
                val cx = x + cellWidth / 2
                canvas.drawText(e.example, cx, y + 9f - charPaint.fontMetrics.ascent, charPaint)
                canvas.drawText(e.code, cx, y + 9f + 18f * 1.2f + 3f - codePaint.fontMetrics.ascent, codePaint)
            }
        }
    }
}

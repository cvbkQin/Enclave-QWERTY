package cn.enclavekb.enclave.ime.keyboard

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 整页候选的排法（iOS KeysView.swift 的 CandidateRows）：每格最小 64；长词按字宽占两三格甚至整行，不截断。
 * 一行排不下就换行，换行前那一行按比例撑满。textWidth：量字宽（dp，含左右留白），测试里可以换成按字数算。
 */
object CandidateRows {
    const val FONT_SIZE = 20f
    const val PADDING = 6f

    data class Cell(val index: Int, val word: String, val width: Float)
    data class Row(val id: Int, val cells: List<Cell>)

    fun rows(words: List<String>, width: Float, minimumCell: Float = 64f, textWidth: (String) -> Float): List<Row> {
        if (width <= 0) return emptyList()
        val columns = max(1, (width / minimumCell).toInt())
        val unit = width / columns
        val rows = ArrayList<Row>()
        val pending = ArrayList<Triple<Int, String, Int>>()
        var used = 0
        fun flush(stretch: Boolean) {
            if (pending.isEmpty()) return
            val scale = if (stretch) columns.toFloat() / used else 1f
            rows += Row(pending[0].first, pending.map { Cell(it.first, it.second, floor(it.third * unit * scale)) })
            pending.clear()
            used = 0
        }
        words.forEachIndexed { index, word ->
            val span = min(columns, max(1, ceil(textWidth(word) / unit).toInt()))
            if (used + span > columns) flush(stretch = true)
            pending += Triple(index, word, span)
            used += span
        }
        flush(stretch = false)
        return rows
    }
}

package com.taalika.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.taalika.engine.Taal

/**
 * Shows the theka as a grid of matras grouped by vibhag, with sam (X), khali (0) and tali
 * marks, highlighting the matra being played.
 */
class BeatView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    var taal: Taal? = null
        set(v) { field = v; requestLayout(); invalidate() }

    var current: Int = -1
        set(v) { if (field != v) { field = v; invalidate() } }

    private val d = resources.displayMetrics.density
    private val maxCells = 6
    private val gap = 6 * d
    private val markH = 16 * d
    private val cellH = 52 * d
    private val rowGap = 10 * d

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A2A2E.toInt() }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF9933.toInt() }
    private val samPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF9933.toInt(); style = Paint.Style.STROKE; strokeWidth = 2 * d
    }
    private val bolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEDEDED.toInt(); textAlign = Paint.Align.CENTER; textSize = 15 * d
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8A8A90.toInt(); textAlign = Paint.Align.LEFT; textSize = 10 * d
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT; textSize = 13 * d; typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()

    /** Rows of vibhag indices, packed greedily so a vibhag never splits across rows. */
    private fun rows(t: Taal): List<List<Int>> {
        val rows = mutableListOf<MutableList<Int>>()
        var used = maxCells
        for ((i, size) in t.vibhags.withIndex()) {
            if (used + size > maxCells) { rows += mutableListOf<Int>(); used = 0 }
            rows.last() += i
            used += size
        }
        return rows
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val n = taal?.let { rows(it).size } ?: 1
        val h = (n * (markH + cellH) + (n - 1) * rowGap + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val t = taal ?: return
        val avail = width - paddingLeft - paddingRight
        // Extra gap between vibhags inside a row.
        val cellW = (avail - gap * (maxCells - 1) - gap * 2) / maxCells
        val vibhagStart = IntArray(t.vibhags.size)
        for (i in 1 until t.vibhags.size) vibhagStart[i] = vibhagStart[i - 1] + t.vibhags[i - 1]

        var y = paddingTop.toFloat()
        for (row in rows(t)) {
            var x = paddingLeft.toFloat()
            for (v in row) {
                val mark = t.marks[v]
                markPaint.color = when (mark) {
                    "X" -> 0xFFFF9933.toInt()
                    "0" -> 0xFF5AB0FF.toInt()
                    else -> 0xFFBDBDBD.toInt()
                }
                canvas.drawText(mark, x + 2 * d, y + markH - 4 * d, markPaint)
                for (k in 0 until t.vibhags[v]) {
                    val m = vibhagStart[v] + k
                    rect.set(x, y + markH, x + cellW, y + markH + cellH)
                    canvas.drawRoundRect(rect, 8 * d, 8 * d, if (m == current) activePaint else cellPaint)
                    if (m == 0) canvas.drawRoundRect(rect, 8 * d, 8 * d, samPaint)
                    canvas.drawText((m + 1).toString(), x + 5 * d, y + markH + 12 * d, numPaint)
                    drawBol(canvas, t.label(m), rect, m == current)
                    x += cellW + gap
                }
                x += gap
            }
            y += markH + cellH + rowGap
        }
    }

    private fun drawBol(canvas: Canvas, text: String, r: RectF, active: Boolean) {
        bolPaint.color = if (active) 0xFF1A1A1A.toInt() else 0xFFEDEDED.toInt()
        bolPaint.textSize = 15 * d
        val maxW = r.width() - 6 * d
        val w = bolPaint.measureText(text)
        if (w > maxW) bolPaint.textSize *= maxW / w
        val fm = bolPaint.fontMetrics
        canvas.drawText(text, r.centerX(), r.centerY() + 5 * d - (fm.ascent + fm.descent) / 2, bolPaint)
    }
}

package com.yesha.timefloat.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/**
 * 可信度卡：一张烟色玻璃，两行 —— 三源互差、本机墙钟偏差。
 * 每行左边一枚小圆徽（✓ / ! / …），文字和徽都按可信度着色。
 * 窄屏放不下时文字先缩到 11sp，再不够才截断 —— 不会把卡片撑破。
 */
class TrustCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val OK = 0
        const val WARN = 1
        const val DANGER = 2
        const val MUTED = 3
    }

    private class Row(var text: String, var tone: Int) {
        var size = 0f
        var shown = ""
    }

    private val d = resources.displayMetrics.density
    private val sp = { v: Float ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    }
    private val baseSize = sp(13f)
    private val minSize = sp(11f)
    private val rows = arrayOf(Row("", MUTED), Row("", MUTED))

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()

    init {
        background = Glass.smoked(this, 22f)
        isFocusable = true
    }

    fun setRows(cross: String, crossTone: Int, skew: String, skewTone: Int) {
        val a = rows[0]
        val b = rows[1]
        if (a.text == cross && a.tone == crossTone && b.text == skew && b.tone == skewTone) return
        a.text = cross
        a.tone = crossTone
        a.size = 0f
        b.text = skew
        b.tone = skewTone
        b.size = 0f
        contentDescription = cross + "；" + skew
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize((300f * d).toInt(), widthMeasureSpec), (70f * d).toInt())
    }

    private fun toneColor(tone: Int): Int = when (tone) {
        OK -> Palette.OK
        WARN -> Palette.WARN
        DANGER -> Palette.DANGER
        else -> Palette.T3
    }

    private fun fit(row: Row, avail: Float) {
        var size = baseSize
        textPaint.textSize = size
        var text = row.text
        while (textPaint.measureText(text) > avail && size > minSize) {
            size -= .5f * d
            textPaint.textSize = size
        }
        if (textPaint.measureText(text) > avail) {
            while (text.length > 1 && textPaint.measureText(text + "…") > avail) {
                text = text.substring(0, text.length - 1)
            }
            text += "…"
        }
        row.size = size
        row.shown = text
    }

    override fun onDraw(canvas: Canvas) {
        val avail = width - (14f * 2f + 18f + 9f) * d
        if (avail <= 0f) return
        for (i in 0..1) {
            val row = rows[i]
            if (row.size <= 0f) fit(row, avail)
            val cy = (13f + 9f + i * 26f) * d
            val cx = (14f + 9f) * d
            val tone = toneColor(row.tone)
            badgePaint.color = if (row.tone == MUTED) Palette.white(.12f) else Palette.mix(tone, alpha = .22f)
            canvas.drawCircle(cx, cy, 9f * d, badgePaint)
            when (row.tone) {
                OK -> {
                    iconPaint.color = tone
                    canvas.drawPath(Icons.check(11f * d, cx, cy, path), iconPaint)
                }
                MUTED -> {
                    dotPaint.color = tone
                    for (k in -1..1) canvas.drawCircle(cx + k * 3.2f * d, cy, .9f * d, dotPaint)
                }
                else -> {
                    iconPaint.color = tone
                    canvas.drawLine(cx, cy - 3.6f * d, cx, cy + .8f * d, iconPaint)
                    dotPaint.color = tone
                    canvas.drawCircle(cx, cy + 3.6f * d, .9f * d, dotPaint)
                }
            }
            textPaint.textSize = row.size
            textPaint.color = tone
            val fm = textPaint.fontMetrics
            canvas.drawText(row.shown, cx + 18f * d, cy - (fm.ascent + fm.descent) / 2f, textPaint)
        }
    }
}

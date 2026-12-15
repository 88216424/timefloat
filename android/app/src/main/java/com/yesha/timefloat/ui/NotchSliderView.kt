package com.yesha.timefloat.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 档位滑块：五档（字号 70/85/100/120/140，不透明度 60/70/80/90/100）。
 * 拖动时滑块变宽；松手停在最近的一档，滑块用弹簧滑过去。
 */
class NotchSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onChange: ((Int) -> Unit)? = null

    var tint: Int = Palette.SRC_TB
        set(value) {
            field = value
            invalidate()
        }

    private var values = intArrayOf(70, 85, 100, 120, 140)
    private var index = 2
    private var pos = 2f
    private var wide = 0f
    private var dragging = false

    private val d = resources.displayMetrics.density
    private val sp = { v: Float ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val labelOnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12f)
        typeface = Typeface.create("monospace", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.white(.14f) }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.alpha(Palette.T2, .55f) }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80000000.toInt() }
    private val shadowFilter = BlurMaskFilter(6f * d, BlurMaskFilter.Blur.NORMAL)
    private val rect = RectF()
    private val shadow = RectF()

    private var posAnim: ValueAnimator? = null
    private var wideAnim: ValueAnimator? = null

    init {
        isFocusable = true
    }

    /** 档位表 + 当前值；value 不在表里就取最接近的一档 */
    fun setSteps(steps: IntArray, value: Int, animate: Boolean) {
        values = steps
        val i = steps.indices.minByOrNull { abs(steps[it] - value) } ?: 0
        setIndex(i, animate, false)
    }

    fun value(): Int = values[index]

    private fun step(): Float = (width - 40f * d) / (values.size - 1).coerceAtLeast(1)

    private fun setIndex(next: Int, animate: Boolean, notify: Boolean) {
        val changed = next != index
        index = next
        if (changed && notify) {
            onChange?.invoke(values[next])
            // API 36 起标了过时（建议用 AndroidX 的 live region），这里没有 AndroidX，仍用它播报
            @Suppress("DEPRECATION")
            announceForAccessibility(values[next].toString() + "%")
        }
        posAnim?.cancel()
        if (!animate) {
            pos = index.toFloat()
            invalidate()
            return
        }
        posAnim = ValueAnimator.ofFloat(pos, index.toFloat()).apply {
            duration = 450L
            interpolator = Anim.spring
            addUpdateListener {
                pos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateWide(on: Boolean) {
        wideAnim?.cancel()
        wideAnim = ValueAnimator.ofFloat(wide, if (on) 1f else 0f).apply {
            duration = 300L
            interpolator = Anim.spring
            addUpdateListener {
                wide = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun pick(x: Float) {
        val raw = (x - 20f * d) / step()
        // 过了中点再多一点才换档，拖到边界时不会来回抖
        if (abs(raw - index) <= .6f) return
        setIndex(raw.roundToInt().coerceIn(0, values.size - 1), true, true)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize((300f * d).toInt(), widthMeasureSpec), (58f * d).toInt())
    }

    override fun onDetachedFromWindow() {
        posAnim?.cancel()
        wideAnim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val top = 24f * d
        val h = 34f * d
        val r = h / 2f
        val step = step()

        // 档位标签：当前档用源色加粗并上移 2dp
        for (i in values.indices) {
            val on = i == index
            val p = if (on) labelOnPaint else labelPaint
            p.color = if (on) tint else Palette.T3
            val fm = p.fontMetrics
            val base = (20f * d - (fm.descent - fm.ascent)) / 2f - fm.ascent - if (on) 2f * d else 0f
            canvas.drawText(values[i].toString(), 20f * d + i * step, base, p)
        }

        rect.set(0f, top, w, top + h)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        // 已选部分：源色，深浅跟进度走 —— 进度越短越淡，拉满时就是源色本身（和下面的开关、主按钮同色）
        // 弹簧过冲时不让圆钮和已选部分探出轨道两端（画到视图边界外会被裁掉）
        val p = pos.coerceIn(0f, (values.size - 1).toFloat())
        val prog = if (values.size > 1) p / (values.size - 1) else 1f
        rect.set(0f, top, 20f * d + p * step + 17f * d, top + h)
        fillPaint.color = Palette.alpha(tint, Anim.lerp(.4f, 1f, prog))
        canvas.drawRoundRect(rect, r, r, fillPaint)
        for (i in values.indices) {
            canvas.drawCircle(20f * d + i * step, top + h / 2f, 2f * d, dotPaint)
        }

        // 滑块：拖动时变宽并略缩
        val tw = (34f + 10f * wide) * d
        // 左沿 = 档位位置 + 3dp，圆钮中心正好落在刻度数字上（数字在 20dp + i * step）
        val tx = p * step + 3f * d - 5f * d * wide
        rect.set(tx, top + 3f * d, tx + tw, top + 3f * d + 28f * d)
        val s = 1f - .04f * wide
        canvas.save()
        canvas.scale(s, s, rect.centerX(), rect.centerY())
        shadow.set(rect)
        shadow.offset(0f, 4f * d)
        shadowPaint.maskFilter = shadowFilter
        canvas.drawRoundRect(shadow, 14f * d, 14f * d, shadowPaint)
        canvas.drawRoundRect(rect, 14f * d, 14f * d, thumbPaint)
        canvas.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (e.y < 12f * d) return false
                dragging = true
                animateWide(true)
                parent?.requestDisallowInterceptTouchEvent(true)
                pick(e.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) pick(e.x)
                return dragging
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    animateWide(false)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                animateWide(false)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    /** 读屏软件的双击：点的是轨道本身，没有位置可算 */
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount != 0) return true
        val next = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MINUS -> index - 1
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS -> index + 1
            else -> return super.onKeyDown(keyCode, event)
        }
        if (next in values.indices) setIndex(next, true, true)
        return true
    }
}

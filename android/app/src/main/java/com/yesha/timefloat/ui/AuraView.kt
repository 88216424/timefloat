package com.yesha.timefloat.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * 源色光晕：玻璃下面要有东西才显得出材质。
 * 三团柔光集中在下半屏（玻璃控件所在处）和右上角校时钮后面，时钟数字背后保持纯黑。
 * 移动极慢（26 秒一个来回），每 100ms 才重画一次，几乎不耗电。
 */
class AuraView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var src = Palette.SRC_TB
    private var accent = Palette.ACCENT_TB
    private var curSrc = src
    private var curAccent = accent
    private var colorAnim: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val startedAt = SystemClock.uptimeMillis()
    private val density = resources.displayMetrics.density

    private val slowTick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 100L)
        }
    }

    /** 换源时光晕跟着换色（600ms） */
    fun setSource(srcColor: Int, accentColor: Int) {
        if (srcColor == src && accentColor == accent) return
        val fromSrc = curSrc
        val fromAccent = curAccent
        src = srcColor
        accent = accentColor
        colorAnim?.cancel()
        colorAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600L
            addUpdateListener {
                val t = it.animatedFraction
                curSrc = ArgbEvaluator().evaluate(t, fromSrc, src) as Int
                curAccent = ArgbEvaluator().evaluate(t, fromAccent, accent) as Int
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(slowTick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(slowTick)
        colorAnim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // 26 秒去、26 秒回，ease-in-out
        val p = ((SystemClock.uptimeMillis() - startedAt) % 52_000L) / 26_000f
        val t = if (p > 1f) 2f - p else p
        val e = t * t * (3f - 2f * t)
        val dx = Anim.lerp(-14f, 16f, e) * density
        val dy = Anim.lerp(10f, -12f, e) * density
        // 位置按 390×844 的设计稿换算成比例；尺寸是"椭圆宽高 + 80dp 模糊半径"
        blob(canvas, w * .46f + dx, h * .66f + dy, w * (440f / 390f), h * (320f / 844f), curSrc, .28f)
        blob(canvas, w * .06f - dx, h * .94f - dy, w * (320f / 390f), h * (280f / 844f), curAccent, .2f)
        blob(canvas, w * .94f + dx * .6f, h * .09f + dy * .6f, w * (240f / 390f), h * (220f / 844f), curSrc, .16f)
    }

    private fun blob(canvas: Canvas, cx: Float, cy: Float, rw: Float, rh: Float, color: Int, alpha: Float) {
        val radius = rw / 2f + 80f * density
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(1f, rh / rw)
        paint.shader = RadialGradient(
            0f, 0f, radius,
            Palette.mix(color, alpha = alpha), Palette.mix(color, alpha = 0f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, 0f, radius, paint)
        canvas.restore()
    }
}

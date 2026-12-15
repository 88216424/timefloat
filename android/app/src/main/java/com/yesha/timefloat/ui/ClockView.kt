package com.yesha.timefloat.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.yesha.timefloat.util.Fmt

/**
 * 主时钟：源名一行、时:分 小字、秒.毫秒 大字（毫秒用当前源的颜色）。
 * 时钟是内容层，不做玻璃。
 *
 * 秒字号按屏宽收 —— 原型实测 "58.312" 的字宽是 3.276em：min(96dp, (屏宽dp - 44dp) / 3.276)；
 * 再按本机字形实际量一次，放不下就等比缩小，保证 6 个字符永远完整显示。
 */
class ClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val sp = { v: Float ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    }
    private val monoBold: Typeface = Typeface.create("monospace", Typeface.BOLD)

    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(13f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = .04f
    }
    private val hmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(28f)
        typeface = monoBold
        letterSpacing = .02f
    }
    private val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = monoBold
        letterSpacing = -.04f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val digit = Rect()

    private var srcColor = Palette.SRC_TB
    private var name = ""
    private var dotColor = Palette.OK

    private var hm = "--:--"
    private var sec = "--"
    private var ms = ".---"
    private var showMs = true
    private var down = true

    private var secSize = 0f
    private var secDigitTop = 0f
    private var secDigitHeight = 0f

    private var flash = 1f
    private var flashAnim: ValueAnimator? = null
    private var pulseAnim: ValueAnimator? = null
    private var pulse = 1f

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** 换源：名字与颜色跟着换，时钟闪一下提示"换源了" */
    fun setSource(name: String, color: Int, animate: Boolean) {
        this.name = name
        srcColor = color
        if (animate) {
            flashAnim?.cancel()
            flashAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = PathInterpolatorCompat(.2f, .7f, .3f, 1f)
                addUpdateListener {
                    flash = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            flash = 1f
        }
        invalidate()
    }

    fun setDot(color: Int) {
        if (dotColor != color) {
            dotColor = color
            invalidate()
        }
    }

    /** 校时中：状态点呼吸（1 秒一个来回） */
    fun setSyncing(on: Boolean) {
        if (on && pulseAnim == null) {
            pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = Anim.inOut
                addUpdateListener {
                    val e = it.animatedValue as Float
                    pulse = 1f - .7f * (1f - kotlin.math.abs(2f * e - 1f))
                    invalidate()
                }
                start()
            }
        } else if (!on && pulseAnim != null) {
            pulseAnim?.cancel()
            pulseAnim = null
            pulse = 1f
            invalidate()
        }
    }

    /** utcMs == null = 这一路还没校上：只给占位符，变淡 */
    fun setTime(utcMs: Long?, showMs: Boolean) {
        val text = if (utcMs == null) null else Fmt.hms(utcMs)
        val newHm = text?.substring(0, 5) ?: "--:--"
        val newSec = text?.substring(6, 8) ?: "--"
        val newMs = text?.substring(8, 12) ?: ".---"
        val newDown = utcMs == null
        if (newHm == hm && newSec == sec && newMs == ms && showMs == this.showMs && newDown == down) return
        val secondChanged = newSec != sec || newDown != down
        hm = newHm
        sec = newSec
        ms = newMs
        this.showMs = showMs
        down = newDown
        invalidate()
        // 读屏软件只念到秒：秒变了才更新描述，不跟着 30fps 刷
        if (secondChanged) {
            contentDescription = name + " " + (text?.substring(0, 8) ?: "还没校上")
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        secSize = 0f
    }

    override fun onDetachedFromWindow() {
        flashAnim?.cancel()
        flashAnim = null
        pulseAnim?.cancel()
        pulseAnim = null
        super.onDetachedFromWindow()
    }

    private fun fitSecSize(w: Float, h: Float, nameHeight: Float, hmHeight: Float) {
        val want = minOf(96f * d, ((w + 36f * d) / d - 44f) / 3.276f * d)
        val availH = h - (nameHeight + 14f * d + hmHeight + 6f * d)
        var size = minOf(want, availH)
        if (size < 8f * d) size = 8f * d
        secPaint.textSize = size
        val measured = secPaint.measureText("58.312")
        if (measured > w && measured > 0f) {
            size *= w / measured
            secPaint.textSize = size
        }
        secPaint.getTextBounds("0", 0, 1, digit)
        secDigitTop = digit.top.toFloat()
        secDigitHeight = (digit.bottom - digit.top).toFloat()
        secSize = size
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val nm = namePaint.fontMetrics
        val h1 = nm.descent - nm.ascent
        val h2 = hmPaint.textSize
        if (secSize <= 0f) fitSecSize(w, h, h1, h2)
        val h3 = secSize

        val a = Anim.lerp(.2f, 1f, flash)
        val dim = if (down) .45f else 1f

        var top = (h - (h1 + 14f * d + h2 + 6f * d + h3)) / 2f

        // 源名：状态点 + 名字
        val nameW = namePaint.measureText(name)
        val x0 = (w - (15f * d + nameW)) / 2f
        dotPaint.color = Palette.alpha(dotColor, a * pulse)
        canvas.drawCircle(x0 + 4f * d, top + h1 / 2f, 4f * d, dotPaint)
        namePaint.color = Palette.alpha(srcColor, a)
        canvas.drawText(name, x0 + 15f * d, top - nm.ascent, namePaint)
        top += h1 + 14f * d

        // 时:分
        hmPaint.getTextBounds("0", 0, 1, digit)
        val hmDigitH = (digit.bottom - digit.top).toFloat()
        val hmW = hmPaint.measureText(hm)
        hmPaint.color = Palette.alpha(Palette.T2, a * dim)
        canvas.drawText(hm, (w - hmW) / 2f, top + (h2 - hmDigitH) / 2f - digit.top, hmPaint)
        top += h2 + 6f * d

        // 秒.毫秒
        val base = top + (h3 - secDigitHeight) / 2f - secDigitTop
        val sw = secPaint.measureText(sec)
        val mw = if (showMs) secPaint.measureText(ms) else 0f
        val sx = (w - sw - mw) / 2f
        secPaint.color = Palette.alpha(Palette.T1, a * dim)
        canvas.drawText(sec, sx, base, secPaint)
        if (showMs) {
            secPaint.color = Palette.alpha(srcColor, a * dim)
            canvas.drawText(ms, sx + sw, base, secPaint)
        }
    }
}

/** 原型里区块淡入用的曲线：cubic-bezier(.2,.7,.3,1) */
internal fun PathInterpolatorCompat(x1: Float, y1: Float, x2: Float, y2: Float) =
    android.view.animation.PathInterpolator(x1, y1, x2, y2)

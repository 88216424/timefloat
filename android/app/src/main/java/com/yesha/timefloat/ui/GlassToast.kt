package com.yesha.timefloat.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.PathInterpolator

/**
 * 轻提示：一枚玻璃胶囊，出现在屏幕上方空白处（不压底部主按钮）。
 * 第一次出现从上方弹入；已经在显示时换内容只原地弹一下；点一下提前收起；2.2 秒后自动收起。
 */
class GlassToast @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Type { OK, HINT, ERROR }

    /** 「提示」类型用的颜色：默认警示黄，调用方一般传当前源色 */
    var tone: Int = Palette.WARN

    private val d = resources.displayMetrics.density
    private val sp = { v: Float ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(15f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = .01f
        color = Palette.T1
    }
    private val iconFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
    }
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * 16f * d / 20f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val enterEase = PathInterpolator(.3f, 1.45f, .5f, 1f)
    private val exitEase = PathInterpolator(.4f, 0f, 1f, 1f)

    private var text = ""
    private var type = Type.OK
    private var iconScale = 1f
    private var anim: ValueAnimator? = null
    private val hideLater = Runnable { hide() }

    init {
        background = Glass.toast(this, 23f)
        visibility = GONE
        // 不拦截触摸：它盖在标题栏上方时，下面的校时钮照样能点
        isClickable = false
    }

    fun show(msg: String, type: Type) {
        val showing = visibility == VISIBLE
        text = msg
        this.type = type
        // 文字长度变了要重新量宽：否则显示期间换一条更长的文字，胶囊不变宽、字被截成"…"
        requestLayout()
        removeCallbacks(hideLater)
        anim?.cancel()
        contentDescription = msg
        visibility = VISIBLE
        if (showing) {
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300L
                interpolator = enterEase
                addUpdateListener {
                    val t = it.animatedFraction
                    val bump = if (t < .4f) t / .4f else (1f - t) / .6f
                    val s = 1f + .05f * bump
                    scaleX = s
                    scaleY = s
                    iconScale = Anim.lerp(.4f, 1f, Anim.clamp(t * 300f / 320f))
                    invalidate()
                }
                start()
            }
        } else {
            alpha = 0f
            translationY = -20f * d
            scaleX = .9f
            scaleY = .9f
            iconScale = 1f
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 440L
                interpolator = enterEase
                addUpdateListener {
                    val t = it.animatedValue as Float
                    alpha = Anim.clamp(t)
                    translationY = (1f - t) * -20f * d
                    val s = .9f + .1f * t
                    scaleX = s
                    scaleY = s
                    invalidate()
                }
                start()
            }
        }
        postDelayed(hideLater, 2200L)
        // API 36 起标了过时（建议用 AndroidX 的 live region），这里没有 AndroidX，仍用它播报
        @Suppress("DEPRECATION")
        announceForAccessibility(msg)
    }

    fun hide() {
        removeCallbacks(hideLater)
        if (visibility != VISIBLE) return
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = exitEase
            addUpdateListener {
                val t = it.animatedValue as Float
                alpha = 1f - t
                translationY = -10f * d * t
                val s = 1f - .04f * t
                scaleX = s
                scaleY = s
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = GONE
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideLater)
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fixed = (8f + 30f + 10f + 18f) * d
        val textW = textPaint.measureText(text)
        var w = fixed + textW
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            w = w.coerceAtMost(MeasureSpec.getSize(widthMeasureSpec).toFloat())
        }
        setMeasuredDimension(resolveSize(w.toInt(), widthMeasureSpec), (46f * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val cx = (8f + 15f) * d
        val cy = h / 2f
        val toneColor = when (type) {
            Type.OK -> Palette.OK
            Type.HINT -> tone
            Type.ERROR -> Palette.DANGER
        }
        iconFill.color = Palette.mix(toneColor, alpha = .24f)
        canvas.drawCircle(cx, cy, 15f * d, iconFill)
        iconRing.color = Palette.mix(toneColor, alpha = .55f)
        canvas.drawCircle(cx, cy, 15f * d - d / 2f, iconRing)
        iconStroke.color = toneColor
        canvas.save()
        canvas.scale(iconScale, iconScale, cx, cy)
        val p = when (type) {
            Type.OK -> Icons.check(16f * d, cx, cy, path)
            Type.HINT -> Icons.arrow(16f * d, cx, cy, path)
            Type.ERROR -> Icons.alert(16f * d, cx, cy, path)
        }
        canvas.drawPath(p, iconStroke)
        canvas.restore()

        // 放不下就截断
        var shown = text
        val maxText = width - (8f + 30f + 10f + 18f) * d
        if (maxText > 0f && textPaint.measureText(shown) > maxText) {
            while (shown.length > 1 && textPaint.measureText(shown + "…") > maxText) {
                shown = shown.substring(0, shown.length - 1)
            }
            shown += "…"
        }
        val fm = textPaint.fontMetrics
        canvas.drawText(shown, (8f + 30f + 10f) * d, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }
}

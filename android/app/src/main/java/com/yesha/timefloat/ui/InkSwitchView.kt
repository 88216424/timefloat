package com.yesha.timefloat.ui

import android.animation.Animator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * 墨水开关：打开时源色从滑块处晕开，滑块挤一下，三滴墨向右上 / 正上 / 左上溅出去。
 * 尺寸按原型的 em 换算（1em = 6.6dp）。
 */
class InkSwitchView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onToggle: ((Boolean) -> Unit)? = null

    var tint: Int = Palette.SRC_TB
        set(value) {
            field = value
            invalidate()
        }

    var isOn = false
        private set

    private val em = 6.6f * resources.displayMetrics.density
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.white(.14f) }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80000000.toInt() }
    private val knobShadow = BlurMaskFilter(1.2f * em, BlurMaskFilter.Blur.NORMAL)
    private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val drop = Path()
    private val rect = RectF()

    private val fillOn = PathInterpolator(.2f, .75f, .25f, 1f)
    private val fillOff = PathInterpolator(.5f, 0f, .3f, 1f)
    private val squishEase = PathInterpolator(.3f, .7f, .4f, 1f)
    private val splashEase = PathInterpolator(.2f, .8f, .3f, 1f)

    // ---- 动画量（单位：em 或 0..1）----
    private var knob = 0f
    private var squishX = 1f
    private var squishY = 1f
    private var fillR = 0f
    private var fillCx = 2.3f
    private var dropScale = 1f
    private val splash = floatArrayOf(-1f, -1f, -1f)
    private val anims = ArrayList<Animator>()

    init {
        isClickable = false
    }

    fun setOn(on: Boolean, animate: Boolean) {
        if (on == isOn) return
        isOn = on
        for (a in anims) a.cancel()
        anims.clear()
        if (!animate) {
            knob = if (on) 1f else 0f
            fillR = if (on) 8f else 0f
            fillCx = if (on) 6.1f else 2.3f
            dropScale = if (on) 0f else 1f
            squishX = 1f
            squishY = 1f
            splash[0] = -1f
            splash[1] = -1f
            splash[2] = -1f
            invalidate()
            return
        }

        play(ValueAnimator.ofFloat(knob, if (on) 1f else 0f).apply {
            duration = 520L
            interpolator = Anim.spring
            addUpdateListener {
                knob = it.animatedValue as Float
                invalidate()
            }
        })
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            addUpdateListener {
                val t = it.animatedFraction
                squishX = keyed(1f, 1.3f, .94f, 1f, t, squishEase)
                squishY = keyed(1f, .84f, 1.06f, 1f, t, squishEase)
                invalidate()
            }
        })
        if (on) {
            play(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 640L
                addUpdateListener {
                    val t = it.animatedFraction
                    fillCx = Anim.lerp(2.3f, 6.1f, t)
                    fillR = if (t < .18f) Anim.lerp(0f, 1.4f, fillOn.getInterpolation(t / .18f))
                    else Anim.lerp(1.4f, 8f, fillOn.getInterpolation((t - .18f) / .82f))
                    invalidate()
                }
            })
            // 打开：滑块里的墨滴马上收掉
            play(ValueAnimator.ofFloat(dropScale, 0f).apply {
                duration = 220L
                interpolator = Anim.spring
                addUpdateListener {
                    dropScale = it.animatedValue as Float
                    invalidate()
                }
            })
            for (i in 0..2) {
                play(ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 460L
                    startDelay = (40 + i * 30).toLong()
                    addUpdateListener {
                        splash[i] = it.animatedFraction
                        invalidate()
                    }
                })
            }
        } else {
            play(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 460L
                addUpdateListener {
                    val t = it.animatedFraction
                    fillCx = Anim.lerp(6.1f, 2.3f, t)
                    fillR = if (t < .7f) Anim.lerp(8f, 1.8f, fillOff.getInterpolation(t / .7f))
                    else Anim.lerp(1.8f, 0f, fillOff.getInterpolation((t - .7f) / .3f))
                    invalidate()
                }
            })
            // 关上：墨滴稍等一下再弹回来
            play(ValueAnimator.ofFloat(dropScale, 1f).apply {
                duration = 420L
                startDelay = 260L
                interpolator = Anim.spring
                addUpdateListener {
                    dropScale = it.animatedValue as Float
                    invalidate()
                }
            })
        }
        invalidate()
    }

    fun toggle() {
        setOn(!isOn, true)
        onToggle?.invoke(isOn)
    }

    private fun play(a: ValueAnimator) {
        anims.add(a)
        a.start()
    }

    /** 四个关键帧、分段套同一条曲线 */
    private fun keyed(a: Float, b: Float, c: Float, e: Float, t: Float, ease: Interpolator): Float {
        val from: Float
        val to: Float
        val k: Float
        when {
            t < .32f -> {
                from = a; to = b; k = ease.getInterpolation(t / .32f)
            }
            t < .68f -> {
                from = b; to = c; k = ease.getInterpolation((t - .32f) / .36f)
            }
            else -> {
                from = c; to = e; k = ease.getInterpolation((t - .68f) / .32f)
            }
        }
        return from + (to - from) * k
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((8.4f * em).toInt(), widthMeasureSpec),
            resolveSize((4.6f * em).toInt(), heightMeasureSpec)
        )
    }

    override fun onDetachedFromWindow() {
        for (a in anims) a.cancel()
        anims.clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        val cy = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, railPaint)

        // 源色填充：一个以滑块处为圆心的圆，从轨道里"晕"出来
        if (fillR > .01f) {
            clip.reset()
            clip.addCircle(fillCx * em, cy, fillR * em, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            fillPaint.color = tint
            canvas.drawRoundRect(rect, r, r, fillPaint)
            canvas.restore()
        }

        // 三滴飞溅的墨
        dropPaint.color = tint
        for (i in 0..2) {
            val p = splash[i]
            if (p < 0f || p >= 1f) continue
            val angle = Math.toRadians((-60 + i * 60).toDouble())
            val tx = (cos(angle) * (2.2 + i * .4)).toFloat()
            val ty = (sin(angle) * 1.4).toFloat()
            val ox: Float
            val oy: Float
            val scale: Float
            val alpha: Float
            if (p < .55f) {
                val k = splashEase.getInterpolation(p / .55f)
                ox = tx * k
                oy = ty * k
                scale = Anim.lerp(1f, .9f, k)
                alpha = 1f
            } else {
                val k = splashEase.getInterpolation((p - .55f) / .45f)
                ox = tx * (1f + .25f * k)
                oy = ty * (1f + .25f * k)
                scale = Anim.lerp(.9f, 0f, k)
                alpha = 1f - k
            }
            dropPaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(2.3f * em + ox * em, cy + oy * em, .25f * em * scale, dropPaint)
        }

        // 滑块（带挤压）+ 里面的墨滴
        val kx = (.5f + 1.8f + knob * 3.8f) * em
        val kr = 1.8f * em
        canvas.save()
        canvas.scale(squishX, squishY, kx, cy)
        shadowPaint.maskFilter = knobShadow
        canvas.drawCircle(kx, cy + .5f * em, kr, shadowPaint)
        canvas.drawCircle(kx, cy, kr, knobPaint)
        if (dropScale > .01f) {
            val size = 1.2f * em
            val half = size / 2f
            drop.reset()
            drop.arcTo(kx - half, cy - .58f * size, kx + half, cy + .58f * size, 180f, 180f, true)
            drop.arcTo(kx - half, cy - .42f * size, kx + half, cy + .42f * size, 0f, 180f, false)
            drop.close()
            canvas.save()
            canvas.scale(dropScale, dropScale, kx, cy)
            dropPaint.alpha = 255
            canvas.drawPath(drop, dropPaint)
            canvas.restore()
        }
        canvas.restore()
    }
}

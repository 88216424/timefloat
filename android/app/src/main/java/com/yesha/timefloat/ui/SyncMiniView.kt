package com.yesha.timefloat.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import kotlin.math.abs

/**
 * 右上角的校时钮：一枚小玻璃圆钮，里面是会转的刷新箭头。
 * 空闲 = 灰；校时中 = 源色并旋转；校时完成 = 绿，1.7 秒后回到空闲。
 * 下拉发起校时期间它变淡（正忙，点它不会再发起一次）。
 */
class SyncMiniView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class State { IDLE, LOADING, DONE }

    var onSync: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = android.graphics.Path()

    private var state = State.IDLE
    private var busy = false
    private var srcColor = Palette.SRC_TB
    private var angle = 0f
    private var press = 0f
    private var spinAnim: ValueAnimator? = null
    private var pressAnim: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    private val doneReset = Runnable {
        if (state == State.DONE) setState(State.IDLE)
    }

    init {
        background = Glass.thin(this, 18f)
        isClickable = true
    }

    fun setSource(color: Int) {
        srcColor = color
        if (state == State.LOADING) invalidate()
    }

    fun setBusy(value: Boolean) {
        if (busy != value) {
            busy = value
            invalidate()
        }
    }

    fun setState(next: State) {
        if (state == next) return
        state = next
        removeCallbacks(doneReset)
        spinAnim?.cancel()
        spinAnim = null
        when (next) {
            State.LOADING -> {
                spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
                    duration = 700L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        angle = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
            State.DONE -> {
                // 把当前这一圈转完再停，不让箭头突然跳回 0°
                val to = if (angle > 0f) 360f else 0f
                if (to > angle) {
                    spinAnim = ValueAnimator.ofFloat(angle, to).apply {
                        duration = ((to - angle) / 360f * 700f).toLong().coerceAtLeast(1L)
                        interpolator = LinearInterpolator()
                        addUpdateListener {
                            angle = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
                postDelayed(doneReset, 1700L)
            }
            State.IDLE -> angle = 0f
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (36f * d).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(doneReset)
        spinAnim?.cancel()
        spinAnim = null
        pressAnim?.cancel()
        pressAnim = null
        super.onDetachedFromWindow()
    }

    private fun animatePress(on: Boolean) {
        pressAnim?.cancel()
        pressAnim = ValueAnimator.ofFloat(press, if (on) 1f else 0f).apply {
            duration = if (on) 45L else 250L
            interpolator = Anim.press
            addUpdateListener {
                press = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun draw(canvas: Canvas) {
        val s = 1f - .12f * press
        canvas.save()
        canvas.scale(s, s, width / 2f, height / 2f)
        super.draw(canvas)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        iconPaint.color = when (state) {
            State.LOADING -> srcColor
            State.DONE -> Palette.OK
            State.IDLE -> Palette.T2
        }
        iconPaint.alpha = if (busy) 115 else 255
        canvas.save()
        canvas.rotate(angle, cx, cy)
        canvas.drawPath(Icons.refresh(20f * d, cx, cy, path), iconPaint)
        canvas.restore()
    }

    /** 手指轻点、键盘回车、读屏软件的双击都走这里 */
    override fun performClick(): Boolean {
        super.performClick()
        onSync?.invoke()
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                moved = false
                animatePress(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) moved = true
                return true
            }
            MotionEvent.ACTION_UP -> {
                animatePress(false)
                if (!moved) performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                animatePress(false)
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}

/**
 * 下拉校时的指示：一枚小玻璃圆钮，藏在内容下移后露出的空隙里。
 * 随下拉距离出现并转到位；拉过阈值箭头变源色（松手就校时）；校时中一直转。
 */
class PullIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = android.graphics.Path()

    private var srcColor = Palette.SRC_TB
    private var ready = false
    private var loading = false
    private var base = 0f
    private var spin = 0f
    private var spinAnim: ValueAnimator? = null

    init {
        background = Glass.thin(this, 18f, .42f)
        visibility = GONE
    }

    fun setSource(color: Int) {
        srcColor = color
        if (ready || loading) invalidate()
    }

    /** p = 下拉进度 0..1（1 = 拉到 56dp） */
    fun setProgress(p: Float, ready: Boolean) {
        base = (p - .8f) * 270f
        this.ready = ready
        invalidate()
    }

    fun setLoading(on: Boolean) {
        if (loading == on) return
        loading = on
        spinAnim?.cancel()
        spinAnim = null
        if (on) {
            spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    spin = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            spin = 0f
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (36f * d).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDetachedFromWindow() {
        spinAnim?.cancel()
        spinAnim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        iconPaint.color = if (ready || loading) srcColor else Palette.T1
        canvas.save()
        canvas.rotate(base + spin, cx, cy)
        canvas.drawPath(Icons.refresh(20f * d, cx, cy, path), iconPaint)
        canvas.restore()
    }
}

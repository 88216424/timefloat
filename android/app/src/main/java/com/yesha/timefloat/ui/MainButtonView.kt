package com.yesha.timefloat.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * 主按钮：一个按钮两种状态。
 *  · 启动 / 授权 = 带源色（或警示色）的玻璃胶囊，点一下就启动；
 *  · 滑动收起 = 玻璃轨道 + 红色玻璃珠，要滑到 88% 以上才收 —— 轻点、拖到一半松手、往回拖都只是弹回。
 *    抢购时手滑不能把悬浮窗收掉，所以只看距离，不看速度。
 */
class MainButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { START, AUTH, SLIDE }

    var onStart: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onHint: (() -> Unit)? = null

    var mode = Mode.START
        private set

    private var srcColor = Palette.SRC_TB
    private var startText = ""
    private var slideText = ""

    private val d = resources.displayMetrics.density
    private val knobSize = 42f * d
    private val pad = 8f * d
    private val end = .88f

    private var knobX = 0f
    private var knobScale = 0f
    private var swap = 0f
    private var done = 0f
    private var press = 0f
    private var hintT = 0f

    private var dragging = false
    private var moved = false
    private var downX = 0f
    private var knobAtDown = 0f
    private var tapOnTrack = false
    private var pressOn = false
    private var fromTouch = false

    private var backAnim: ValueAnimator? = null
    private var modeAnim: ValueAnimator? = null
    private var doneAnim: ValueAnimator? = null
    private var pressAnim: ValueAnimator? = null
    private var hintAnim: ValueAnimator? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 17f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Palette.T1
    }

    // 渐变与模糊滤镜都预分配 / 走缓存：滑动态的提示动画每帧都在重画，输入没变就不该重新建对象
    private val startFill = GradientCache()
    private val startRim = GradientCache()
    private val trackFill = GradientCache()
    private val trackRim = GradientCache()
    private val doneFill = GradientCache()
    private val doneRim = GradientCache()
    private val redFill = GradientCache()
    private val beadFill = GradientCache()
    private val beadRim = GradientCache()
    private val glowMain = BlurMaskFilter(34f * d, BlurMaskFilter.Blur.NORMAL)
    private val glowDone = BlurMaskFilter(28f * d, BlurMaskFilter.Blur.NORMAL)
    private val glowBead = BlurMaskFilter(14f * d, BlurMaskFilter.Blur.NORMAL)

    private val rect = RectF()
    private val tmp = RectF()
    private val trackPath = Path()
    private val checkPath = Path()
    private val checkDst = Path()
    private val checkMeasure = PathMeasure(checkPath, false)

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize((300f * d).toInt(), widthMeasureSpec), (58f * d).toInt())
    }

    fun setSource(color: Int) {
        if (srcColor != color) {
            srcColor = color
            invalidate()
        }
    }

    fun setTexts(start: String, slide: String) {
        startText = start
        slideText = slide
        invalidate()
    }

    /** 切状态：文案上下换位，停止钮出现 / 藏起 */
    fun setMode(next: Mode, animate: Boolean) {
        if (next == mode) return
        mode = next
        modeAnim?.cancel()
        backAnim?.cancel()
        val toKnob = if (next == Mode.SLIDE) 1f else 0f
        val toSwap = if (next == Mode.SLIDE) 1f else 0f
        if (next == Mode.SLIDE) knobX = 0f
        if (!animate) {
            knobScale = toKnob
            swap = toSwap
            invalidate()
            updateHint()
            return
        }
        val fromKnob = knobScale
        val fromSwap = swap
        modeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450L
            interpolator = Anim.spring
            addUpdateListener {
                val t = it.animatedValue as Float
                knobScale = fromKnob + (toKnob - fromKnob) * t
                swap = fromSwap + (toSwap - fromSwap) * t
                invalidate()
            }
            start()
        }
        updateHint()
    }

    /** 滑到底并收起之后的复位：红圆松开，回到启动态 */
    fun reset() {
        doneAnim?.cancel()
        knobX = 0f
        if (done <= 0f) return
        doneAnim = ValueAnimator.ofFloat(done, 0f).apply {
            duration = 450L
            interpolator = Anim.spring
            addUpdateListener {
                done = (it.animatedValue as Float).coerceAtLeast(0f)
                invalidate()
            }
            start()
        }
    }

    private fun max(): Float = (width - knobSize - 2f * pad).coerceAtLeast(0f)

    private fun updateHint() {
        val need = mode == Mode.SLIDE && !dragging && done <= 0f && isAttachedToWindow
        if (need && hintAnim == null) {
            hintAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600L
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener {
                    hintT = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else if (!need && hintAnim != null) {
            hintAnim?.cancel()
            hintAnim = null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateHint()
    }

    override fun onDetachedFromWindow() {
        hintAnim?.cancel()
        hintAnim = null
        backAnim?.cancel()
        modeAnim?.cancel()
        doneAnim?.cancel()
        pressAnim?.cancel()
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ 绘制

    private fun glass(
        canvas: Canvas, r: Float, top: Int, bottom: Int, rim: Int, a: Float,
        fill: GradientCache, rimCache: GradientCache,
        glow: Int = 0, glowFilter: BlurMaskFilter? = null, glowDy: Float = 0f
    ) {
        if (a <= 0f) return
        if (glowFilter != null) {
            glowPaint.color = Palette.alpha(glow, a)
            glowPaint.maskFilter = glowFilter
            tmp.set(rect)
            tmp.offset(0f, glowDy)
            canvas.drawRoundRect(tmp, r, r, glowPaint)
        }
        fillPaint.shader = fill.get(
            GradientCache.VERTICAL, rect.left, rect.top, rect.right, rect.bottom,
            Palette.alpha(top, a), Palette.alpha(bottom, a)
        )
        canvas.drawRoundRect(rect, r, r, fillPaint)
        rimPaint.shader = rimCache.get(
            GradientCache.DIAGONAL, rect.left, rect.top, rect.right, rect.bottom,
            Palette.alpha(rim, a), Palette.alpha(rim, .16f * a),
            Palette.alpha(rim, .06f * a), Palette.alpha(rim, .45f * a)
        )
        tmp.set(rect)
        tmp.inset(d / 2f, d / 2f)
        canvas.drawRoundRect(tmp, r - d / 2f, r - d / 2f, rimPaint)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val full = width.toFloat()
        if (h <= 0f || full <= 0f) return
        val w = Anim.lerp(h, full, 1f - done.coerceIn(0f, 1f))
        val left = (full - w) / 2f
        val r = h / 2f
        rect.set(left, 0f, left + w, h)
        val m = max()
        val p = if (m > 0f) Anim.clamp(knobX / m) else 0f

        // 启动态按下去整体缩一点；滑动态不缩
        val s = 1f - .03f * press * (1f - swap)
        canvas.save()
        canvas.translate(full / 2f, h / 2f)
        canvas.scale(s, s)
        canvas.translate(-full / 2f, -h / 2f)

        // 背景：启动 / 授权色玻璃 ↔ 滑动轨道 ↔ 收拢后的红圆
        if (swap < 1f) {
            val c = if (mode == Mode.AUTH) Palette.WARN else srcColor
            glass(
                canvas, r, Palette.mix(c, white = .04f), Palette.alpha(c, .72f), Palette.white(.9f),
                (1f - swap) * (1f - done), startFill, startRim,
                Palette.alpha(c, .34f), glowMain, 14f * d
            )
        }
        if (swap > 0f && done < 1f) {
            glass(canvas, r, Palette.white(.13f), Palette.white(.04f), Palette.white(.45f), swap * (1f - done), trackFill, trackRim)
        }
        if (done > 0f) {
            glass(
                canvas, r, 0xFFFF665B.toInt(), 0xFFE5332A.toInt(), Palette.white(.14f), done, doneFill, doneRim,
                Palette.alpha(Palette.DANGER, .5f), glowDone, 10f * d
            )
        }

        // 红色填充：跟着停止钮走
        val knobCx = Anim.lerp(rect.left + pad + knobSize / 2f + knobX, rect.right - pad - knobSize / 2f, done)
        val knobCy = h / 2f
        val fillA = swap * (1f - done)
        if (fillA > 0f && knobX > 0f) {
            canvas.save()
            trackPath.reset()
            trackPath.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.clipPath(trackPath)
            redPaint.shader = redFill.get(
                GradientCache.HORIZONTAL, rect.left, 0f, rect.left + pad + knobSize + knobX, h,
                Palette.alpha(Palette.DANGER, .55f * fillA), Palette.alpha(Palette.DANGER, .26f * fillA)
            )
            canvas.drawRect(rect.left, 0f, rect.left + pad + knobSize + knobX, h, redPaint)
            canvas.restore()
        }

        // 停止钮：红色玻璃珠；收拢后放大成整个红圆
        val kScale = knobScale * (if (dragging) .94f else 1f) * Anim.lerp(1f, 1.38f, done)
        if (kScale > 0f) {
            val kr = knobSize / 2f * kScale
            tmp.set(knobCx - kr, knobCy - kr, knobCx + kr, knobCy + kr)
            val bead = 1f - done
            if (bead > 0f) {
                glowPaint.color = Palette.alpha(Palette.DANGER, .5f * bead)
                glowPaint.maskFilter = glowBead
                canvas.drawCircle(knobCx, knobCy + 4f * d, kr, glowPaint)
                fillPaint.shader = beadFill.get(
                    GradientCache.VERTICAL, tmp.left, tmp.top, tmp.right, tmp.bottom,
                    Palette.alpha(0xFFFF8177.toInt(), bead), Palette.alpha(0xFFE5332A.toInt(), bead)
                )
                canvas.drawCircle(knobCx, knobCy, kr, fillPaint)
                rimPaint.shader = beadRim.get(
                    GradientCache.DIAGONAL, tmp.left, tmp.top, tmp.right, tmp.bottom,
                    Palette.white(.95f * bead), Palette.white(.15f * bead),
                    Palette.white(.06f * bead), Palette.white(.43f * bead)
                )
                canvas.drawCircle(knobCx, knobCy, kr - d / 2f, rimPaint)
            }
            // 白色小方块（停止）
            val stopA = knobScale * (1f - done)
            if (stopA > 0f) {
                val hs = 9f * d * Anim.lerp(1f, .4f, done)
                solidPaint.color = Palette.white(stopA)
                tmp.set(knobCx - hs, knobCy - hs, knobCx + hs, knobCy + hs)
                canvas.drawRoundRect(tmp, 2.2f * d, 2.2f * d, solidPaint)
            }
            // 勾：滑到底后画出来
            if (done > 0f) {
                checkPath.reset()
                checkPath.moveTo(knobCx - 7f * d, knobCy + 0.5f * d)
                checkPath.lineTo(knobCx - 2.5f * d, knobCy + 4.5f * d)
                checkPath.lineTo(knobCx + 7f * d, knobCy - 4.5f * d)
                checkDst.reset()
                checkMeasure.setPath(checkPath, false)
                checkMeasure.getSegment(0f, checkMeasure.length * Anim.clamp(done), checkDst, true)
                canvas.drawPath(checkDst, checkPaint)
            }
        }

        // 文案：启动态在中间；滑动提示在滑块到达前淡出
        if (swap < 1f && done < 1f) {
            drawStartLabel(canvas, rect.centerX(), knobCy, (1f - swap) * (1f - done))
        }
        if (swap > 0f && done < 1f) {
            drawSlideLabel(canvas, rect.centerX(), knobCy, swap * (1f - done) * Anim.clamp(1f - p * 4.5f), p)
        }
        canvas.restore()
    }

    private fun drawStartLabel(canvas: Canvas, cx: Float, cy: Float, a: Float) {
        if (a <= 0f || startText.isEmpty()) return
        val icon = 20f * d
        val gapW = 8f * d
        val tw = textPaint.measureText(startText)
        val x0 = cx - (icon + gapW + tw) / 2f
        val fm = textPaint.fontMetrics
        val base = cy - (fm.ascent + fm.descent) / 2f
        iconPaint.color = Palette.alpha(0xFF0A0A0A.toInt(), a)
        // 画中画图标：外框 + 右下角小窗
        tmp.set(x0 + 2.5f * d, cy - 5.5f * d, x0 + 17.5f * d, cy + 5.5f * d)
        canvas.drawRoundRect(tmp, 2.6f * d, 2.6f * d, iconPaint)
        solidPaint.color = Palette.alpha(0xFF0A0A0A.toInt(), a)
        tmp.set(x0 + 10.2f * d, cy - 0.4f * d, x0 + 15.8f * d, cy + 3.8f * d)
        canvas.drawRoundRect(tmp, 1.1f * d, 1.1f * d, solidPaint)
        textPaint.color = Palette.alpha(0xFF0A0A0A.toInt(), a)
        canvas.drawText(startText, x0 + icon + gapW, base, textPaint)
    }

    private fun drawSlideLabel(canvas: Canvas, cx: Float, cy: Float, a: Float, p: Float) {
        if (a <= 0f || slideText.isEmpty()) return
        val tw = textPaint.measureText(slideText)
        val chev = 8f * d
        val gapW = 3f * d
        val lead = 2f * d
        val total = tw + lead + 3f * chev + 2f * gapW
        val x0 = cx - total / 2f
        val fm = textPaint.fontMetrics
        val base = cy - (fm.ascent + fm.descent) / 2f
        textPaint.color = Palette.white(a)
        canvas.drawText(slideText, x0, base, textPaint)
        for (i in 0..2) {
            val ca = if (dragging) {
                Anim.clamp(.35f + p * 2f - i * .38f, .2f, 1f)
            } else {
                val ph = (hintT - i * .1f).let { it - kotlin.math.floor(it) }
                .2f + .8f * (if (ph < .4f) ph / .4f else (1f - ph) / .6f)
            }
            iconPaint.color = Palette.white(a * ca)
            val x = x0 + tw + lead + i * (chev + gapW)
            // 三个">"：两条斜线拼成
            canvas.drawLine(x, cy - 4f * d, x + 4f * d, cy, iconPaint)
            canvas.drawLine(x + 4f * d, cy, x, cy + 4f * d, iconPaint)
        }
    }

    // ------------------------------------------------------------------ 触摸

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

    private fun springBack() {
        backAnim?.cancel()
        backAnim = ValueAnimator.ofFloat(knobX, 0f).apply {
            duration = 450L
            interpolator = Anim.spring
            addUpdateListener {
                knobX = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun confirm() {
        backAnim?.cancel()
        doneAnim?.cancel()
        dragging = false
        updateHint()
        doneAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 550L
            interpolator = Anim.spring
            addUpdateListener {
                done = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        postDelayed({ onStop?.invoke() }, 900L)
    }

    /**
     * "点一下"：手指轻点、键盘回车、读屏软件的双击都走这里。
     * 滑动态下手指轻点只提示怎么用 —— 读屏软件和键盘没有"滑"这个动作，等同确认，直接收起。
     */
    override fun performClick(): Boolean {
        super.performClick()
        if (mode == Mode.SLIDE) {
            if (fromTouch) onHint?.invoke() else confirm()
        } else {
            onStart?.invoke()
        }
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (done > 0f) return false
        val h = height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                moved = false
                // 从主按钮上起手的手势不触发下拉校时
                parent?.requestDisallowInterceptTouchEvent(true)
                if (mode == Mode.SLIDE) {
                    val knobLeft = pad
                    val knobRight = pad + knobSize + knobX
                    val slop = 8f * d
                    if (e.x >= knobLeft - slop && e.x <= knobRight + slop && abs(e.y - h / 2f) <= knobSize / 2f + slop) {
                        backAnim?.cancel()
                        dragging = true
                        knobAtDown = knobX
                        updateHint()
                    } else {
                        tapOnTrack = true
                    }
                    invalidate()
                    return true
                }
                pressOn = true
                animatePress(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    val x = knobAtDown + (e.x - downX)
                    if (abs(x - knobX) > 3f * d) moved = true
                    knobX = if (x < 0f) x * .35f else Anim.rubber(x, max(), 20f * d)
                    invalidate()
                } else if ((pressOn || tapOnTrack) && abs(e.x - downX) > 12f * d) {
                    // 在轨道上拖了一段：不是"轻点"，松手时不弹提示
                    moved = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    dragging = false
                    updateHint()
                    if (knobX >= max() * end) confirm() else springBack()
                    invalidate()
                    return true
                }
                if (tapOnTrack || pressOn) {
                    val wasPress = pressOn
                    tapOnTrack = false
                    pressOn = false
                    if (wasPress) animatePress(false)
                    if (!moved) {
                        fromTouch = true
                        performClick()
                        fromTouch = false
                    }
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    dragging = false
                    updateHint()
                    springBack()
                }
                tapOnTrack = false
                if (pressOn) {
                    pressOn = false
                    animatePress(false)
                }
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    /** 键盘等价路径：启动态回车 / 空格 = 启动；滑动态 = 确认收起 */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount != 0) return true
        if (keyCode != KeyEvent.KEYCODE_ENTER && keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER && keyCode != KeyEvent.KEYCODE_SPACE) {
            return super.onKeyDown(keyCode, event)
        }
        if (done > 0f) return true
        if (mode == Mode.SLIDE) confirm() else performClick()
        return true
    }
}

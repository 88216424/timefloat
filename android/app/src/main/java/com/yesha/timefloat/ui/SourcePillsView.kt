package com.yesha.timefloat.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.yesha.timefloat.R

/**
 * 三枚玻璃胶囊：只看 秒.毫秒，三路差多少一眼可比。
 * 选中的那一枚下面垫一块带源色的底：带弹簧滑到新位置、挤压一下，右上角落勾。
 * 运行中（锁定）不能换源，未选中的两枚变淡。
 */
class SourcePillsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onSelect: ((Int) -> Unit)? = null

    private val ids = arrayOf("bj", "taobao", "jd")
    private val names = arrayOf("北京", "淘宝", "京东")
    private val times = arrayOf("--.---", "--.---", "--.---")
    private val actionIds = intArrayOf(R.id.a11y_pick_bj, R.id.a11y_pick_taobao, R.id.a11y_pick_jd)

    var selected = 1
        private set

    var locked = false
        set(value) {
            if (field != value) {
                field = value
                describe()
                invalidate()
            }
        }

    private var selPos = 1f
    private var selColor = Palette.src(ids[1])
    private var squash = 0f
    private var pressed = -1
    private var clickIndex = -1
    private var selAnim: ValueAnimator? = null
    private var squashAnim: ValueAnimator? = null

    private val d = resources.displayMetrics.density
    private val gap = 8f * d
    // 对号圆徽要探出胶囊上沿 7dp：视图内部给它留出这一截，免得画到边界外被裁掉
    private val top = 10f * d
    private val sp = { v: Float ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    }

    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(15f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowFilter = BlurMaskFilter(24f * d, BlurMaskFilter.Blur.NORMAL)
    private val pillFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
    }
    // 三枚胶囊各一份渐变缓存：30fps 重画时只要尺寸和锁定状态没变，就不重建 Shader
    private val fillCache = arrayOf(GradientCache(), GradientCache(), GradientCache())
    private val rimCache = arrayOf(GradientCache(), GradientCache(), GradientCache())
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Palette.BG
    }
    private val rect = RectF()
    private val checkPath = Path()

    init {
        isClickable = true
        isFocusable = true
        describe()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize((300f * d).toInt(), widthMeasureSpec), ((60f + 10f) * d).toInt())
    }

    fun setTimes(a: String, b: String, c: String) {
        if (times[0] == a && times[1] == b && times[2] == c) return
        times[0] = a
        times[1] = b
        times[2] = c
        invalidate()
    }

    /** 换选中项：滑过去、挤压一下、颜色过渡 300ms */
    fun select(index: Int, animate: Boolean) {
        if (index !in 0..2 || index == selected) return
        selected = index
        describe()
        val from = selPos
        val fromColor = selColor
        val toColor = Palette.src(ids[index])
        selAnim?.cancel()
        squashAnim?.cancel()
        if (!animate) {
            selPos = index.toFloat()
            selColor = toColor
            squash = 0f
            invalidate()
            return
        }
        selAnim = ValueAnimator.ofFloat(from, index.toFloat()).apply {
            duration = 500L
            interpolator = Anim.spring
            addUpdateListener {
                selPos = it.animatedValue as Float
                selColor = ArgbEvaluator().evaluate(Anim.clamp(it.animatedFraction * 500f / 300f), fromColor, toColor) as Int
                invalidate()
            }
            start()
        }
        squashAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 500L
            interpolator = Anim.ease
            addUpdateListener {
                squash = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        selAnim?.cancel()
        squashAnim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = (width - 2f * gap) / 3f
        val h = height.toFloat() - top
        if (w <= 0f || h <= 0f) return
        val r = h / 2f
        canvas.save()
        canvas.translate(0f, top)

        // 选源底：实色（源色 + 深底），垫在玻璃胶囊下面
        val sx = Anim.clamp(selPos, 0f, 2f) * (w + gap)
        val peak = if (squash < .4f) squash / .4f else (1f - squash) / .6f
        canvas.save()
        canvas.translate(sx + w / 2f, h / 2f)
        canvas.scale(1f + .07f * peak, 1f - .07f * peak)
        canvas.translate(-(sx + w / 2f), -h / 2f)
        rect.set(sx, 0f, sx + w, h)
        glowPaint.color = Palette.alpha(selColor, .3f)
        glowPaint.maskFilter = glowFilter
        rect.offset(0f, 8f * d)
        canvas.drawRoundRect(rect, r, r, glowPaint)
        rect.offset(0f, -8f * d)
        basePaint.color = Palette.mix(selColor, black = .7f)
        canvas.drawRoundRect(rect, r, r, basePaint)
        canvas.restore()

        // 三枚胶囊
        for (i in 0..2) {
            val x = i * (w + gap)
            val a = if (locked && i != selected) .4f else 1f
            val s = if (i == pressed) .96f else 1f
            canvas.save()
            canvas.translate(x + w / 2f, h / 2f)
            canvas.scale(s, s)
            canvas.translate(-(x + w / 2f), -h / 2f)
            rect.set(x, 0f, x + w, h)
            pillFill.shader = fillCache[i].get(
                GradientCache.VERTICAL, x, 0f, x + w, h,
                Palette.white(.12f * a), Palette.white(.04f * a)
            )
            canvas.drawRoundRect(rect, r, r, pillFill)
            pillRim.shader = rimCache[i].get(
                GradientCache.DIAGONAL, x, 0f, x + w, h,
                Palette.white(.34f * a), Palette.white(.06f * a),
                Palette.white(.02f * a), Palette.white(.15f * a)
            )
            rect.inset(d / 2f, d / 2f)
            canvas.drawRoundRect(rect, r - d / 2f, r - d / 2f, pillRim)

            val isSel = i == selected
            namePaint.color = if (isSel) Palette.mix(Palette.src(ids[i]), white = .55f) else Palette.white(.78f * a)
            val nm = namePaint.fontMetrics
            canvas.drawText(names[i], x + w / 2f, h / 2f - 9.75f * d - (nm.ascent + nm.descent) / 2f, namePaint)
            timePaint.color = Palette.white(a)
            val tm = timePaint.fontMetrics
            canvas.drawText(times[i], x + w / 2f, h / 2f + 8.5f * d - (tm.ascent + tm.descent) / 2f, timePaint)
            canvas.restore()
        }

        // 右上角的勾（跟着选源底走）
        val bx = sx + w - 2f * d
        val by = 2f * d
        badgePaint.color = selColor
        canvas.drawCircle(bx, by, 9f * d, badgePaint)
        checkPath.reset()
        checkPath.moveTo(bx - 3.2f * d, by + 0.2f * d)
        checkPath.lineTo(bx - 0.8f * d, by + 2.6f * d)
        checkPath.lineTo(bx + 3.4f * d, by - 2.6f * d)
        canvas.drawPath(checkPath, checkPaint)
        canvas.restore()
    }

    private fun indexAt(x: Float): Int {
        val w = (width - 2f * gap) / 3f
        if (w <= 0f) return -1
        val i = (x / (w + gap)).toInt()
        return if (i in 0..2) i else -1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = indexAt(e.x)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val hit = indexAt(e.x)
                val was = pressed
                pressed = -1
                invalidate()
                if (hit >= 0 && hit == was) {
                    clickIndex = hit
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    /** 读屏软件和键盘的"点一下"走这里：clickIndex 记着点的是哪一枚 */
    override fun performClick(): Boolean {
        super.performClick()
        if (clickIndex >= 0) onSelect?.invoke(clickIndex)
        return true
    }

    /** 方向键 / 回车：没有手指坐标时也能换源 */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount != 0) return true
        val next = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> selected - 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> selected + 1
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> selected
            else -> return super.onKeyDown(keyCode, event)
        }
        if (next !in 0..2) return true
        clickIndex = next
        performClick()
        return true
    }

    /** 读屏软件：三枚胶囊各挂一个动作（"操作"菜单里选），不依赖手指坐标 */
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!locked) {
            for (i in 0..2) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(actionIds[i], names[i]))
            }
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val i = actionIds.indexOf(action)
        if (i >= 0) {
            clickIndex = i
            performClick()
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun describe() {
        contentDescription = "选择时间源，当前：" + names[selected] + (if (locked) "，已锁定" else "")
    }
}

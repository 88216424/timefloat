package com.yesha.timefloat.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import com.yesha.timefloat.R
import kotlin.math.abs

/**
 * 一屏的根布局：光晕 + 内容 + 下拉指示 + 提示条 + 遮罩 + 底部抽屉，全部叠在一起。
 *
 * 下拉校时：内容整体下移，露出的空隙里出现会转的指示；拉过 45dp（或 28dp 以上且甩得够快）
 * 松手就校时，校时期间停在 44dp 一直转，结束后弹回。往回拉不会触发。
 * 内容装得下时不会滚动；横屏装不下时内容可以滚，滚到顶才能下拉。
 */
class PullLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    /** 下拉过了阈值并松手。返回 true = 确实发起了校时 */
    var onPullSync: (() -> Boolean)? = null

    /** 抽屉打开 / 关闭（调用方据此接管或放开返回键） */
    var onSheetChanged: ((Boolean) -> Unit)? = null

    var isSheetOpen = false
        private set

    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private lateinit var content: ScrollView
    private lateinit var indicator: PullIndicatorView
    private lateinit var toast: View
    private lateinit var scrim: View
    private lateinit var sheet: View

    private var insetTop = 0
    private var insetBottom = 0
    private var insetLeft = 0
    private var insetRight = 0

    private var y = 0f
    private var loading = false

    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var origin = 0f
    private var tracker: VelocityTracker? = null
    private var pullAnim: ValueAnimator? = null
    private var sheetAnim: ValueAnimator? = null

    override fun onFinishInflate() {
        super.onFinishInflate()
        content = findViewById(R.id.cContent)
        indicator = findViewById(R.id.cPull)
        toast = findViewById(R.id.cToast)
        scrim = findViewById(R.id.cScrim)
        sheet = findViewById(R.id.cSheet)
        scrim.setBackgroundColor(0x80000000.toInt())
        scrim.setOnClickListener { closeSheet() }
    }

    /** 系统栏 / 挖孔的边距：内容、抽屉都要避开 */
    fun setInsets(top: Int, bottom: Int, left: Int, right: Int) {
        if (top == insetTop && bottom == insetBottom && left == insetLeft && right == insetRight) return
        insetTop = top
        insetBottom = bottom
        insetLeft = left
        insetRight = right
        val inner = content.getChildAt(0)
        inner.setPadding(
            insetLeft + (18f * d).toInt(), insetTop + (6f * d).toInt(),
            insetRight + (18f * d).toInt(), insetBottom + (30f * d).toInt()
        )
        sheet.setPadding(
            insetLeft + (18f * d).toInt(), (8f * d).toInt(),
            insetRight + (18f * d).toInt(), insetBottom + (34f * d).toInt()
        )
        requestLayout()
    }

    fun setSourceColor(color: Int) = indicator.setSource(color)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val exactW = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val exactH = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        // 宽屏（平板 / 折叠屏 / 横屏）上不让内容无限拉宽：最宽 480dp，居中
        val inner = content.getChildAt(0)
        val innerLp = inner.layoutParams as FrameLayout.LayoutParams
        val maxContent = (480f * d).toInt()
        innerLp.width = if (w - inner.paddingLeft - inner.paddingRight > maxContent) maxContent
        else FrameLayout.LayoutParams.MATCH_PARENT
        innerLp.gravity = Gravity.CENTER_HORIZONTAL
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            when (c) {
                indicator -> c.measure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST)
                )
                toast -> c.measure(
                    MeasureSpec.makeMeasureSpec((w - 32f * d).toInt(), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST)
                )
                sheet -> {
                    // 宽屏上抽屉里的滑块不跟着拉满整屏：内容同样最宽 480dp，抽屉整体居中
                    val sheetW = minOf(w, maxContent + sheet.paddingLeft + sheet.paddingRight)
                    c.measure(
                        MeasureSpec.makeMeasureSpec(sheetW, MeasureSpec.EXACTLY),
                        // 最多到状态栏下沿：横屏时抽屉和屏幕一样高，不能钻到状态栏底下
                        MeasureSpec.makeMeasureSpec((h - insetTop).coerceAtLeast(0), MeasureSpec.AT_MOST)
                    )
                }
                else -> c.measure(exactW, exactH)
            }
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            when (c) {
                indicator -> {
                    val left = (w - c.measuredWidth) / 2
                    val top = insetTop + (5f * d).toInt()
                    c.layout(left, top, left + c.measuredWidth, top + c.measuredHeight)
                }
                toast -> {
                    val left = (w - c.measuredWidth) / 2
                    // 压在标题栏上方：矮屏上时钟的源名行紧贴标题栏下方，放下面会叠在一起
                    val top = insetTop + (2f * d).toInt()
                    c.layout(left, top, left + c.measuredWidth, top + c.measuredHeight)
                }
                sheet -> {
                    val left = (w - c.measuredWidth) / 2
                    c.layout(left, h - c.measuredHeight, left + c.measuredWidth, h)
                }
                else -> c.layout(0, 0, w, h)
            }
        }
    }

    // ------------------------------------------------------------------ 下拉校时

    private fun canPull(): Boolean = !loading && !isSheetOpen && content.scrollY == 0

    private fun beginDrag(ev: MotionEvent) {
        dragging = true
        origin = ev.y - y
        pullAnim?.cancel()
        pullAnim = null
    }

    private fun track(ev: MotionEvent) {
        if (tracker == null) tracker = VelocityTracker.obtain()
        tracker?.addMovement(ev)
    }

    private fun endGesture() {
        tracker?.recycle()
        tracker = null
    }

    private fun setPull(v: Float) {
        y = v
        content.translationY = v
        val dp = v / d
        val o = Anim.clamp(dp / 30f)
        indicator.visibility = if (o > 0f || loading) VISIBLE else GONE
        indicator.alpha = if (loading) 1f else o
        val s = if (loading) 1f else .6f + .4f * o
        indicator.scaleX = s
        indicator.scaleY = s
        indicator.setProgress(Anim.clamp(dp / 56f), dp > 45f)
    }

    private fun animatePull(to: Float) {
        pullAnim?.cancel()
        pullAnim = ValueAnimator.ofFloat(y, to).apply {
            duration = 450L
            interpolator = Anim.spring
            addUpdateListener { setPull(it.animatedValue as Float) }
            start()
        }
    }

    /** 下拉发起的校时：停在 44dp 一直转，结束后弹回 */
    fun setLoading(on: Boolean) {
        if (loading == on) return
        loading = on
        indicator.setLoading(on)
        animatePull(if (on) 44f * d else 0f)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                endGesture()
                track(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                track(ev)
                if (!dragging && canPull()) {
                    val dy = ev.y - downY
                    if (dy > slop && dy > abs(ev.x - downX)) {
                        beginDrag(ev)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                endGesture()
            }
        }
        return false
    }

    // 根布局只认下拉手势，没有"点一下"的动作可做（读屏用户用右上角的校时钮），所以不实现 performClick
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                track(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                track(ev)
                if (!dragging && canPull()) {
                    val dy = ev.y - downY
                    if (dy > slop && dy > abs(ev.x - downX)) beginDrag(ev)
                }
                if (dragging) {
                    val raw = ev.y - origin
                    setPull(if (raw <= 0f) raw * .35f else Anim.rubber(raw, 46f * d, 22f * d))
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    track(ev)
                    val vy = tracker?.let {
                        it.computeCurrentVelocity(1000)
                        it.yVelocity
                    } ?: 0f
                    val yDp = y / d
                    if ((yDp > 45f || (yDp > 28f && vy / d > 420f)) && onPullSync?.invoke() == true) {
                        setLoading(true)
                    } else {
                        animatePull(0f)
                    }
                }
                endGesture()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    animatePull(0f)
                }
                endGesture()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    // ------------------------------------------------------------------ 底部抽屉

    fun openSheet() {
        if (isSheetOpen) return
        isSheetOpen = true
        sheet.visibility = VISIBLE
        scrim.visibility = VISIBLE
        if (sheet.translationY == 0f) sheet.translationY = sheet.height.toFloat()
        animateSheet(0f)
        onSheetChanged?.invoke(true)
    }

    fun closeSheet() {
        if (!isSheetOpen) return
        isSheetOpen = false
        animateSheet(1f)
        onSheetChanged?.invoke(false)
    }

    /** to = 收起的比例：0 = 完全展开，1 = 完全收到屏幕外 */
    private fun animateSheet(to: Float) {
        val h = sheet.height.toFloat().coerceAtLeast(1f)
        // 先把引用清掉再取消：被取消的动画也会回调 onAnimationEnd，不能让它按"已关闭"把抽屉藏掉
        val old = sheetAnim
        sheetAnim = null
        old?.cancel()
        sheetAnim = ValueAnimator.ofFloat(sheet.translationY / h, to).apply {
            duration = 320L
            interpolator = Anim.sheet
            addUpdateListener {
                val p = it.animatedValue as Float
                sheet.translationY = p * h
                scrim.alpha = 1f - p
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === sheetAnim && !isSheetOpen) {
                        sheet.visibility = INVISIBLE
                        scrim.visibility = GONE
                    }
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        pullAnim?.cancel()
        sheetAnim?.cancel()
        endGesture()
        super.onDetachedFromWindow()
    }
}

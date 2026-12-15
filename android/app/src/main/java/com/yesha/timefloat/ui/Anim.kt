package com.yesha.timefloat.ui

import android.view.animation.PathInterpolator
import kotlin.math.exp

/**
 * 动效曲线：直接用原型 CSS 里的 cubic-bezier，换算成 PathInterpolator 后两端的节奏一致。
 *  · spring 带一点过冲（选中框滑到位、开关、按钮形变）
 *  · ease  快出慢收（入场、区块淡入）
 *  · sheet 抽屉：300ms 左右、无回弹
 */
object Anim {
    val spring = PathInterpolator(.3f, 1.45f, .5f, 1f)
    val ease = PathInterpolator(.16f, 1f, .3f, 1f)
    val press = PathInterpolator(.2f, .8f, .2f, 1f)
    val sheet = PathInterpolator(.32f, .72f, 0f, 1f)
    val inOut = PathInterpolator(.42f, 0f, .58f, 1f)

    /** 橡皮筋：超过 max 之后越拉越费劲（与原型 interaction.js 的 rubberBand 同式） */
    fun rubber(v: Float, max: Float, constant: Float): Float =
        if (v <= max) v else max + (1f - exp(-(v - max) / constant)) * constant

    fun clamp(v: Float, lo: Float = 0f, hi: Float = 1f): Float = v.coerceIn(lo, hi)
    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

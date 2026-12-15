package com.yesha.timefloat.ui

import android.graphics.Color

/**
 * 方案 C「一屏」的调色板：纯黑底、三路源色、玻璃用的白度。
 * 与 iOS 端的 Palette 一一对应；原型里散在 CSS 变量中的颜色都收在这里。
 */
object Palette {
    const val BG = 0xFF000000.toInt()
    const val T1 = 0xFFFFFFFF.toInt()
    const val T2 = 0xFFA1A1AA.toInt()
    const val T3 = 0xFF6E6E76.toInt()
    const val OK = 0xFF30D158.toInt()
    const val WARN = 0xFFFFD60A.toInt()
    const val DANGER = 0xFFFF453A.toInt()

    // 三路源色：北京 / 淘宝 / 京东
    const val SRC_BJ = 0xFF34C759.toInt()
    const val SRC_TB = 0xFFFF8A45.toInt()
    const val SRC_JD = 0xFFFF6B61.toInt()

    // 光晕第二团用的陪衬色（每个源一种，冷暖搭配）
    const val ACCENT_BJ = 0xFF0A84FF.toInt()
    const val ACCENT_TB = 0xFFFF2D92.toInt()
    const val ACCENT_JD = 0xFFFF9F0A.toInt()

    fun src(id: String): Int = when (id) {
        "bj" -> SRC_BJ
        "taobao" -> SRC_TB
        "jd" -> SRC_JD
        else -> T1
    }

    fun accent(id: String): Int = when (id) {
        "bj" -> ACCENT_BJ
        "taobao" -> ACCENT_TB
        "jd" -> ACCENT_JD
        else -> T1
    }

    /** 纯白，透明度 0..1 */
    fun white(alpha: Float): Int =
        Color.argb((255 * alpha).toInt().coerceIn(0, 255), 255, 255, 255)

    /** 给颜色叠白度 / 黑度并设透明度，返回 ARGB */
    fun mix(c: Int, white: Float = 0f, black: Float = 0f, alpha: Float = 1f): Int {
        var r = Color.red(c).toFloat()
        var g = Color.green(c).toFloat()
        var b = Color.blue(c).toFloat()
        if (white > 0f) {
            r += (255f - r) * white
            g += (255f - g) * white
            b += (255f - b) * white
        }
        if (black > 0f) {
            r *= 1f - black
            g *= 1f - black
            b *= 1f - black
        }
        return Color.argb(
            (255 * alpha).toInt().coerceIn(0, 255),
            r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255)
        )
    }

    /** 只改透明度 */
    fun alpha(c: Int, a: Float): Int =
        Color.argb((Color.alpha(c) * a).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
}

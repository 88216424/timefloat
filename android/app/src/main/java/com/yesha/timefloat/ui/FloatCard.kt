package com.yesha.timefloat.ui

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import com.yesha.timefloat.R
import com.yesha.timefloat.time.ServerClock
import com.yesha.timefloat.util.Fmt

/**
 * 悬浮窗卡片（方案 C 的玻璃卡）。
 * 抽屉里的预览和真正的悬浮窗共用同一个布局与这段代码 —— 预览里看到的就是装上去的样子。
 */
class FloatCard(val card: View) {

    private val d = card.resources.displayMetrics.density
    private val dot: View = card.findViewById(R.id.statusDot)
    private val name: TextView = card.findViewById(R.id.tvSourceName)
    private val time: TextView = card.findViewById(R.id.tvBigTime)
    private val ms: TextView = card.findViewById(R.id.tvBigMs)
    private val dotDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL }

    private var srcColor = Palette.SRC_TB
    private var lastName: String? = null
    private var lastBase: String? = null
    private var lastFrac: String? = null
    private var lastDown: Boolean? = null
    private var lastDot = Int.MIN_VALUE

    init {
        card.background = Glass.floatCard(card, 26f).apply {
            glow = 0x99000000.toInt()
            glowRadiusPx = 12f * d
            glowDyPx = 8f * d
        }
        dot.background = dotDrawable
    }

    /**
     * 外观：字号（scale = 1 对应时间 40dp、源名 13dp）、哪一路、是否显示毫秒。
     * availWidthPx = 屏幕宽度；大字按它自适应，放不下就等比缩小，12 个字符永远完整显示。
     */
    fun setLook(scale: Float, srcId: String, showMs: Boolean, availWidthPx: Int) {
        srcColor = Palette.src(srcId)
        name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f * scale)
        name.setTextColor(srcColor)
        // 毫秒位平时只在"校上 / 没校上"切换时才换色；换源后要立刻跟着换
        if (lastDown == false) ms.setTextColor(srcColor)
        var px = 40f * scale * d
        time.paint.textSize = px
        ms.paint.textSize = px
        val worst = time.paint.measureText("00:00:00") + ms.paint.measureText(".000")
        val avail = availWidthPx * .94f - 52f * d
        if (worst > avail && worst > 0f) px *= avail / worst
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        ms.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        // 关掉毫秒时把毫秒位藏起来但保留宽度，卡片宽度不跳动
        val vis = if (showMs) View.VISIBLE else View.INVISIBLE
        if (ms.visibility != vis) ms.visibility = vis
    }

    fun setName(text: String) {
        if (text != lastName) {
            name.text = text
            lastName = text
        }
    }

    fun setDot(color: Int) {
        if (color != lastDot) {
            dotDrawable.setColor(color)
            lastDot = color
        }
    }

    /** utcMs == null = 还没校上：只给占位符（警示色），不拿本机墙钟冒充 */
    fun setTime(utcMs: Long?, showMs: Boolean) {
        val down = utcMs == null
        val base: String
        val frac: String
        if (down) {
            base = "--:--:--"
            frac = ".---"
        } else {
            val s = Fmt.hms(utcMs)
            base = s.substring(0, 8)
            frac = s.substring(8)
        }
        if (base != lastBase) {
            time.text = base
            lastBase = base
        }
        if (frac != lastFrac) {
            ms.text = frac
            lastFrac = frac
        }
        if (down != lastDown) {
            time.setTextColor(if (down) Palette.WARN else Palette.T1)
            ms.setTextColor(if (down) Palette.WARN else srcColor)
            lastDown = down
        }
        val vis = if (showMs) View.VISIBLE else View.INVISIBLE
        if (ms.visibility != vis) ms.visibility = vis
    }

    companion object {
        /** 状态点：绿 = 新鲜，黄 = 偏旧 / 正在校时 / 上轮失败，红 = 从未校上 */
        fun dotColor(c: ServerClock): Int = when {
            c.utcMsOrNull() == null -> if (c.state == ServerClock.State.SYNCING) Palette.WARN else Palette.DANGER
            c.isStale() || c.error.isNotBlank() -> Palette.WARN
            else -> Palette.OK
        }
    }
}

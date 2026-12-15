package com.yesha.timefloat.ui

import android.graphics.Path
import android.graphics.RectF

/**
 * 界面里用到的线性图标，全部按原型里的 SVG path 换算。
 * size 是图标盒子的边长（px），cx / cy 是盒子中心。
 */
object Icons {

    /**
     * 刷新：M16 10a6 6 0 1 1-1.8-4.3M16 4v3.5h-3.5
     * （20×20 盒子；圆心 10,10、半径 6，从 0° 顺时针转 314.3°，末尾接箭头）
     */
    fun refresh(size: Float, cx: Float, cy: Float, out: Path): Path {
        val k = size / 20f
        out.reset()
        out.addArc(RectF(cx - 6f * k, cy - 6f * k, cx + 6f * k, cy + 6f * k), 0f, 314.3f)
        out.moveTo(cx + 6f * k, cy - 6f * k)
        out.lineTo(cx + 6f * k, cy - 2.5f * k)
        out.lineTo(cx + 2.5f * k, cy - 2.5f * k)
        return out
    }

    /** 勾：M5 12.5l4.5 4.5L19 7.5（24×24） */
    fun check(size: Float, cx: Float, cy: Float, out: Path): Path {
        val k = size / 24f
        out.reset()
        out.moveTo(cx - 7f * k, cy + .5f * k)
        out.lineTo(cx - 2.5f * k, cy + 5f * k)
        out.lineTo(cx + 7f * k, cy - 4.5f * k)
        return out
    }

    /** 提示条「提示」用的箭头：M4.5 10h11m-4.5-4.5L15.5 10 11 14.5（20×20） */
    fun arrow(size: Float, cx: Float, cy: Float, out: Path): Path {
        val k = size / 20f
        out.reset()
        out.moveTo(cx - 5.5f * k, cy)
        out.lineTo(cx + 5.5f * k, cy)
        out.moveTo(cx + 1f * k, cy - 4.5f * k)
        out.lineTo(cx + 5.5f * k, cy)
        out.lineTo(cx + 1f * k, cy + 4.5f * k)
        return out
    }

    /** 提示条「错误」用的感叹号：M10 4.8v6.4M10 14.3v.4（20×20） */
    fun alert(size: Float, cx: Float, cy: Float, out: Path): Path {
        val k = size / 20f
        out.reset()
        out.moveTo(cx, cy - 5.2f * k)
        out.lineTo(cx, cy + 1.2f * k)
        out.moveTo(cx, cy + 4.3f * k)
        out.lineTo(cx, cy + 4.7f * k)
        return out
    }
}

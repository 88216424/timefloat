package com.yesha.timefloat.util

import java.util.Locale

/**
 * 时间格式化。全部手写整数运算：
 *  - 不用 SimpleDateFormat（有线程安全问题，而且每 33ms 调一次开销大）
 *  - 结果固定宽度，抢购时数字跳动不会左右抖
 */
object Fmt {

    const val TZ_BEIJING_OFFSET_MS = 8L * 3600_000L
    private const val DAY_MS = 86_400_000L

    /** UTC 毫秒 -> 北京时间 HH:mm:ss.SSS */
    fun hms(utcMs: Long): String {
        var ms = utcMs + TZ_BEIJING_OFFSET_MS
        ms = ((ms % DAY_MS) + DAY_MS) % DAY_MS
        val h = ms / 3_600_000L
        val mi = (ms % 3_600_000L) / 60_000L
        val s = (ms % 60_000L) / 1000L
        val f = ms % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, mi, s, f)
    }

    /** 只要到秒（关掉毫秒显示时用） */
    fun hms8(utcMs: Long): String = hms(utcMs).substring(0, 8)

    /** 偏差显示，带正负号 */
    fun delta(ms: Long): String = if (ms >= 0) String.format(Locale.US, "+%d", ms) else ms.toString()
}

package com.yesha.timefloat.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * 网络状态判断。用于给出「手机没网」这种一眼能看懂的提示，
 * 而不是让用户盯着"校时中"猜。
 */
// 存的是 applicationContext：进程级单例，生命周期和进程一样长，不会泄漏。
// lint 只看得到"静态字段里放了 Context"，认不出这一点，所以在这里标注说明。
@SuppressLint("StaticFieldLeak")
object Net {
    @Volatile
    private var app: Context? = null

    fun init(ctx: Context) {
        if (app == null) app = ctx.applicationContext
    }

    fun online(): Boolean {
        val c = app ?: return true
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val n = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(n) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            true
        }
    }
}

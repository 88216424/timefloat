package com.yesha.timefloat

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.yesha.timefloat.net.Net
import com.yesha.timefloat.time.TimeHub
import com.yesha.timefloat.ui.FloatCard
import kotlin.math.abs

/**
 * 悬浮窗服务：**只显示一路时间**（北京 / 淘宝 / 京东 三选一）。
 *
 * 选哪一路是在主界面启动悬浮窗之前点好的，窗口起来之后不再提供切换，
 * 免得抢购时手滑点到别的源上。
 *
 * "时间一定是对的"是这么落地的：
 *  · 该源没有成功校时过 → 大字位显示 --:--:--.---（而不是拿本机墙钟冒充，
 *    本机墙钟实测可能快 600 多毫秒，拿来抢购就是害人）；
 *  · 每轮校时都做连续性校验，单次坏样本不会把钟面带偏（见 ServerClock.apply）；
 *  · 状态点用颜色区分可信度：绿 = 新鲜，黄 = 偏旧 / 上轮失败，红 = 从未校上。
 */
class FloatService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var acquired = false

    private var card: FloatCard? = null

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false

    private var rev = -1
    private var alphaPct = 90
    private var textScale = 100
    private var locked = false
    private var showMs = true
    private var srcId = "taobao"

    private val ticker = object : Runnable {
        override fun run() {
            render()
            // 不显示毫秒时没必要 30fps 空转刷新（省电），降到 4fps 足够
            handler.postDelayed(this, if (showMs) Config.UI_TICK_MS else Config.UI_TICK_MS_SLOW)
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        Net.init(this)
        createChannel()
        startForegroundCompat(buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        alive = true
        startForegroundCompat(buildNotification())
        // ★ 不能在这里提前 return：那会跳过 applyPrefs/attachView/acquire/ticker，
        //   万一视图还没建好（比如上次因无悬浮窗权限 stopSelf 了），服务就会停在
        //   "通知在、没有悬浮窗、自动校时也没开"的僵尸态。下面这段初始化本身是幂等的。
        if (intent?.action == ACTION_SYNC) {
            TimeHub.instance.forceRefresh()
        }
        applyPrefs(force = true)
        if (root == null) attachView()
        if (!acquired) {
            TimeHub.instance.acquire()
            acquired = true
        }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive = false
        handler.removeCallbacks(ticker)
        detachView()
        if (acquired) {
            TimeHub.instance.release()
            acquired = false
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ 视图

    // 悬浮窗的根视图直接交给 WindowManager，布局参数由 addView(view, lp) 给出，
    // 所以 inflate 时不需要父容器（lint 的 InflateParams 在这里是误报）
    @SuppressLint("InflateParams")
    private fun attachView() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val view = LayoutInflater.from(this).inflate(R.layout.float_clock, null)
        root = view
        card = FloatCard(view.findViewById(R.id.card))

        view.findViewById<TextView>(R.id.btnSync).setOnClickListener {
            TimeHub.instance.forceRefresh()
            vibrate(28)
        }
        view.findViewById<TextView>(R.id.btnClose).setOnClickListener { stopSelf() }

        // 卡片本身没有"点按"动作（只有拖动和长按），可点的操作在两个按钮上；
        // lint 建议的 performClick 在这里没有对应的行为
        @SuppressLint("ClickableViewAccessibility")
        view.setOnTouchListener { _, e -> onCardTouch(e) }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(Config.K_POS_X, 20)
            y = prefs.getInt(Config.K_POS_Y, 220)
        }
        params = lp

        try {
            wm.addView(view, lp)
        } catch (_: Throwable) {
            root = null
            card = null
            stopSelf()
            return
        }
        applyPrefs(force = true)
    }

    private fun detachView() {
        val v = root ?: return
        try {
            wm.removeView(v)
        } catch (_: Throwable) {
        }
        root = null
        card = null
        params = null
    }

    private fun onCardTouch(e: MotionEvent): Boolean {
        val lp = params ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX
                downRawY = e.rawY
                startX = lp.x
                startY = lp.y
                moved = false
                handler.postDelayed(longPress, 700)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = (e.rawX - downRawX).toInt()
                val dy = (e.rawY - downRawY).toInt()
                // 手指多少会抖：超过 8px 才算"动了"。原来一有 MOVE 就取消长按，真机上长按校时几乎触发不了
                if (abs(dx) > 8 || abs(dy) > 8) {
                    moved = true
                    handler.removeCallbacks(longPress)
                }
                if (locked || !moved) return true
                lp.x = startX + dx
                lp.y = startY + dy
                root?.let { wm.updateViewLayout(it, lp) }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                if (moved) clampAndSave(lp)
                return true
            }
        }
        return false
    }

    private val longPress = Runnable {
        if (!moved) {
            TimeHub.instance.forceRefresh()
            vibrate(28)
        }
    }

    private fun clampAndSave(lp: WindowManager.LayoutParams) {
        val v = root ?: return
        val dm = resources.displayMetrics
        val w = if (v.width > 0) v.width else v.measuredWidth
        val h = if (v.height > 0) v.height else v.measuredHeight
        lp.x = lp.x.coerceIn(-w / 3, (dm.widthPixels - w * 2 / 3).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        root?.let { wm.updateViewLayout(it, lp) }
        prefs.edit().putInt(Config.K_POS_X, lp.x).putInt(Config.K_POS_Y, lp.y).apply()
    }

    // ------------------------------------------------------------------ 设置热加载

    private fun applyPrefs(force: Boolean = false) {
        val cur = prefs.getInt(Config.K_REV, 0)
        if (!force && cur == rev) return
        rev = cur
        alphaPct = prefs.getInt(Config.K_ALPHA, 90)
        textScale = prefs.getInt(Config.K_TEXT_SCALE, 100)
        locked = prefs.getBoolean(Config.K_LOCK, false)
        showMs = prefs.getBoolean(Config.K_SHOW_MS, true)
        srcId = prefs.getString(Config.K_FLOAT_SRC, TimeHub.instance.selectedId) ?: "taobao"
        TimeHub.instance.selectedId = srcId

        params?.alpha = (alphaPct.coerceIn(20, 100) / 100f)
        root?.let { params?.let { lp -> wm.updateViewLayout(it, lp) } }

        // 字号用 dp 而不是 sp：sp 会跟着系统字体大小一起放大，
        // 用户把系统字体调大之后 12 位毫秒时间会撑出屏幕被裁掉，"毫秒就看不见了"
        card?.setLook(textScale.coerceIn(60, 200) / 100f, srcId, showMs, resources.displayMetrics.widthPixels)
        card?.setName(com.yesha.timefloat.time.ServerClock.fullName(srcId))
    }

    // ------------------------------------------------------------------ 渲染

    private fun render() {
        if (root == null) return
        val hub = TimeHub.instance
        applyPrefs()
        val clock = hub.selected()
        val c = card ?: return
        c.setTime(clock.utcMsOrNull(), showMs)
        c.setDot(FloatCard.dotColor(clock))
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 横竖屏切换 / 分屏变化：字号要按新屏宽重算，位置也要保证还在屏幕内
        applyPrefs(force = true)
        // ★ 必须 post 到下一帧再夹。此刻视图的 width/height 还是转屏前的旧值，
        //   直接算会把错误坐标写回 prefs，导致悬浮窗跑到屏幕外。
        root?.post { params?.let { clampAndSave(it) } }
    }

    private fun vibrate(ms: Long) {
        try {
            val v = getSystemService(Vibrator::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION") v.vibrate(ms)
            }
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------------ 通知

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(Config.CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    Config.CHANNEL_ID,
                    getString(R.string.notice_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.setShowBadge(false)
                ch.enableVibration(false)
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val sync = PendingIntent.getService(
            this, 2, Intent(this, FloatService::class.java).setAction(ACTION_SYNC),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, Config.CHANNEL_ID)
        else
            @Suppress("DEPRECATION") Notification.Builder(this)

        builder.setSmallIcon(R.drawable.ic_stat_clock)
            .setContentTitle(getString(R.string.notice_title))
            .setContentText(getString(R.string.notice_text))
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.btn_refresh), sync).build())
        return builder.build()
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Config.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Config.NOTIF_ID, n)
        }
    }

    companion object {
        const val ACTION_SYNC = "com.yesha.timefloat.SYNC"

        @Volatile
        private var alive = false

        fun isRunning(ctx: Context): Boolean = alive

        fun hasOverlayPermission(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

        fun start(ctx: Context) {
            val intent = Intent(ctx, FloatService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
            else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, FloatService::class.java))
        }
    }
}

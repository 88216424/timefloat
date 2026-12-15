package com.yesha.timefloat

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.yesha.timefloat.net.Net
import com.yesha.timefloat.time.ServerClock
import com.yesha.timefloat.time.TimeHub
import com.yesha.timefloat.ui.AuraView
import com.yesha.timefloat.ui.ClockView
import com.yesha.timefloat.ui.FloatCard
import com.yesha.timefloat.ui.Glass
import com.yesha.timefloat.ui.GlassToast
import com.yesha.timefloat.ui.InkSwitchView
import com.yesha.timefloat.ui.MainButtonView
import com.yesha.timefloat.ui.NotchSliderView
import com.yesha.timefloat.ui.Palette
import com.yesha.timefloat.ui.PullLayout
import com.yesha.timefloat.ui.SourcePillsView
import com.yesha.timefloat.ui.SyncMiniView
import com.yesha.timefloat.ui.TrustCardView
import com.yesha.timefloat.util.Fmt
import com.yesha.timefloat.util.Mono
import kotlin.math.abs

/**
 * 主界面（方案 C「一屏」）：看三路时间、**在启动悬浮窗之前**选好悬浮窗要显示哪一路，然后启动悬浮窗。
 * 悬浮窗起来之后不再提供切换入口，避免抢购时手滑点错源；外观收进底部抽屉。
 */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var root: PullLayout
    private lateinit var aura: AuraView
    private lateinit var syncMini: SyncMiniView
    private lateinit var clock: ClockView
    private lateinit var pills: SourcePillsView
    private lateinit var trust: TrustCardView
    private lateinit var mainBtn: MainButtonView
    private lateinit var toast: GlassToast
    private lateinit var lookSum: TextView
    private lateinit var sheetDone: TextView
    private lateinit var scaleOut: TextView
    private lateinit var alphaOut: TextView
    private lateinit var notchScale: NotchSliderView
    private lateinit var notchAlpha: NotchSliderView
    private lateinit var swMs: InkSwitchView
    private lateinit var swLock: InkSwitchView
    private lateinit var rowMs: View
    private lateinit var rowLock: View
    private lateinit var preview: FloatCard
    private lateinit var previewHolder: ViewGroup
    private lateinit var previewRoot: View

    private var attached = false
    private var running = false
    private var ignoreRunUntil = 0L

    private var syncing = false
    private var syncSource = ""
    private var syncStartedAt = 0L

    private var alphaPct = 90
    private var scalePct = 100
    private var showMs = true
    private var locked = false

    private var lastSlowAt = 0L

    /** API 33+ 抽屉开着时接管的返回回调；用 Any 存，免得旧系统加载类时找不到它 */
    private var backCallback: Any? = null

    private val ticker = object : Runnable {
        override fun run() {
            renderFast()
            val now = Mono.ms()
            if (now - lastSlowAt >= 500L) {
                lastSlowAt = now
                renderSlow()
            }
            // 不显示毫秒时没必要 30fps，降到 4fps 省电
            handler.postDelayed(this, if (showMs) Config.UI_TICK_MS else Config.UI_TICK_MS_SLOW)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        Net.init(this)

        root = findViewById(R.id.cRoot)
        aura = findViewById(R.id.cAura)
        syncMini = findViewById(R.id.cSync)
        clock = findViewById(R.id.cClock)
        pills = findViewById(R.id.cPills)
        trust = findViewById(R.id.cTrust)
        mainBtn = findViewById(R.id.cMain)
        toast = findViewById(R.id.cToast)
        lookSum = findViewById(R.id.cLookSum)
        sheetDone = findViewById(R.id.cSheetDone)
        scaleOut = findViewById(R.id.cScaleOut)
        alphaOut = findViewById(R.id.cAlphaOut)
        notchScale = findViewById(R.id.cNotchScale)
        notchAlpha = findViewById(R.id.cNotchAlpha)
        swMs = findViewById(R.id.cSwMs)
        swLock = findViewById(R.id.cSwLock)
        rowMs = findViewById(R.id.cRowMs)
        rowLock = findViewById(R.id.cRowLock)

        val d = resources.displayMetrics.density
        val look = findViewById<View>(R.id.cLook)
        look.background = Glass.thin(look, 26f, .3f)
        val sheet = findViewById<View>(R.id.cSheet)
        sheet.background = Glass.sheet(sheet, 28f)
        findViewById<View>(R.id.cGrab).background = GradientDrawable().apply {
            cornerRadius = 3f * d
            setColor(0x38FFFFFF)
        }
        findViewById<View>(R.id.cDividerMs).setBackgroundColor(0x1AFFFFFF)
        findViewById<View>(R.id.cDividerLock).setBackgroundColor(0x1AFFFFFF)

        findViewById<TextView>(R.id.cBrand).setTextColor(Palette.T1)
        lookSum.setTextColor(Palette.T3)
        findViewById<TextView>(R.id.cHint).setTextColor(Palette.T3)
        findViewById<TextView>(R.id.cSheetTitle).setTextColor(Palette.T1)
        findViewById<TextView>(R.id.cScaleLabel).setTextColor(Palette.T2)
        findViewById<TextView>(R.id.cAlphaLabel).setTextColor(Palette.T2)
        scaleOut.setTextColor(Palette.T1)
        alphaOut.setTextColor(Palette.T1)
        for (id in intArrayOf(R.id.cRowMs, R.id.cRowLock)) {
            val row = findViewById<ViewGroup>(id)
            (row.getChildAt(0) as TextView).setTextColor(Palette.T2)
        }

        // 抽屉里的预览：和真正的悬浮窗同一个布局、同一段渲染代码
        val holder = findViewById<ViewGroup>(R.id.cPreview)
        holder.background = PreviewBackdrop(16f * d)
        previewHolder = holder
        previewRoot = LayoutInflater.from(this).inflate(R.layout.float_clock, holder, false)
        holder.addView(
            previewRoot,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
        )
        preview = FloatCard(previewRoot.findViewById(R.id.card))
        holder.post { fitPreview() }

        pills.onSelect = { pickSource(IDS[it]) }
        syncMini.onSync = { sync(SOURCE_BUTTON) }
        root.onPullSync = { sync(SOURCE_PULL) }
        root.onSheetChanged = { open ->
            updateBackHandler()
            // 抽屉第一次打开时预览卡片还没缩放过（之前只有外观变化后才会重算）
            if (open) previewHolder.post { fitPreview() }
        }
        mainBtn.onStart = { startFloat() }
        mainBtn.onStop = { stopFloat() }
        mainBtn.onHint = { toast.show(getString(R.string.toast_slide_hint), GlassToast.Type.HINT) }
        look.setOnClickListener { root.openSheet() }
        sheetDone.setOnClickListener { root.closeSheet() }
        notchScale.onChange = { v ->
            scalePct = v
            onLookChanged()
        }
        notchAlpha.onChange = { v ->
            alphaPct = v
            onLookChanged()
        }
        rowMs.setOnClickListener { swMs.toggle() }
        rowLock.setOnClickListener { swLock.toggle() }
        swMs.onToggle = { on ->
            showMs = on
            onLookChanged()
        }
        swLock.onToggle = { on ->
            locked = on
            onLookChanged()
        }

        loadPrefs()
        notchScale.setSteps(SCALE_STEPS, scalePct, false)
        notchAlpha.setSteps(ALPHA_STEPS, alphaPct, false)
        swMs.setOn(showMs, false)
        swLock.setOn(locked, false)
        applySource(animate = false)
        applyRunState(animate = false)
        applyInsets()
    }

    // ------------------------------------------------------------------ 外观（改完即时生效，250ms 后落盘）

    private val saveHandler = Handler(Looper.getMainLooper())
    private var savePending = false
    private val saveRunnable = Runnable {
        // ★ 必须复位：否则防抖跑完后标志还是 true，之后任何 flush 都会白写一次 prefs
        //   并让 K_REV +1，悬浮窗跟着白热重载一次
        savePending = false
        saveAppearance()
    }

    private fun onLookChanged() {
        applyLook()
        savePending = true
        saveHandler.removeCallbacks(saveRunnable)
        saveHandler.postDelayed(saveRunnable, 250)
    }

    private fun flushSaveAppearance() {
        saveHandler.removeCallbacks(saveRunnable)
        if (savePending) {
            savePending = false
            saveAppearance()
        }
    }

    private fun saveAppearance() {
        prefs.edit()
            .putInt(Config.K_ALPHA, alphaPct)
            .putInt(Config.K_TEXT_SCALE, scalePct)
            .putBoolean(Config.K_SHOW_MS, showMs)
            .putBoolean(Config.K_LOCK, locked)
            .putInt(Config.K_REV, prefs.getInt(Config.K_REV, 0) + 1)
            .apply()
    }

    private fun applyLook() {
        val id = TimeHub.instance.selectedId
        scaleOut.text = getString(R.string.pct, scalePct)
        alphaOut.text = getString(R.string.pct, alphaPct)
        lookSum.text = getString(
            R.string.look_summary, alphaPct, scalePct,
            getString(if (showMs) R.string.sum_ms_on else R.string.sum_ms_off),
            getString(if (locked) R.string.sum_lock_on else R.string.sum_lock_off)
        )
        rowMs.contentDescription = getString(R.string.sec_ms) + "：" + (if (showMs) "开" else "关")
        rowLock.contentDescription = getString(R.string.sec_lock) + "：" + (if (locked) "开" else "关")
        preview.setName(ServerClock.fullName(id))
        preview.setLook(scalePct / 100f, id, showMs, resources.displayMetrics.widthPixels)
        preview.card.alpha = alphaPct / 100f
        // 字号变了卡片宽度跟着变，等布局走完再按新宽度缩放
        previewHolder.post { fitPreview() }
    }

    /** 预览卡片比预览框宽时整体等比缩小，让它完整落在框里（真悬浮窗不缩，它按屏宽自适应） */
    private fun fitPreview() {
        val avail = previewHolder.width - (16f * resources.displayMetrics.density).toInt()
        val natural = previewRoot.width
        if (avail <= 0 || natural <= 0) return
        val k = minOf(1f, avail.toFloat() / natural)
        previewRoot.scaleX = k
        previewRoot.scaleY = k
    }

    private fun loadPrefs() {
        val rawAlpha = prefs.getInt(Config.K_ALPHA, 90)
        val rawScale = prefs.getInt(Config.K_TEXT_SCALE, 100)
        alphaPct = nearest(rawAlpha, ALPHA_STEPS)
        scalePct = nearest(rawScale, SCALE_STEPS)
        showMs = prefs.getBoolean(Config.K_SHOW_MS, true)
        locked = prefs.getBoolean(Config.K_LOCK, false)
        TimeHub.instance.selectedId = prefs.getString(Config.K_FLOAT_SRC, "taobao") ?: "taobao"
        // 旧版本存的是连续值（比如 94 / 160），现在是五档：先把档位对齐写回去，
        // 预览、摘要、悬浮窗三处看到的才是同一个数
        if (rawAlpha != alphaPct || rawScale != scalePct) {
            prefs.edit().putInt(Config.K_ALPHA, alphaPct).putInt(Config.K_TEXT_SCALE, scalePct).apply()
        }
    }

    private fun nearest(v: Int, steps: IntArray): Int =
        steps.indices.minByOrNull { abs(steps[it] - v) }?.let { steps[it] } ?: v

    // ------------------------------------------------------------------ 生命周期

    override fun onResume() {
        super.onResume()
        if (!attached) {
            TimeHub.instance.acquire()
            attached = true
        }
        if (TimeHub.instance.clocks.any { it.utcMsOrNull() == null }) {
            TimeHub.instance.refreshAll()
        }
        val auth = FloatService.hasOverlayPermission(this)
        val wasAuthMode = mainBtn.mode == MainButtonView.Mode.AUTH
        running = FloatService.isRunning(this)
        ignoreRunUntil = 0L
        applyRunState(animate = true)
        if (auth && wasAuthMode) {
            toast.show(getString(R.string.toast_auth_ok), GlassToast.Type.OK)
        }
        renderFast()
        renderSlow()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        flushSaveAppearance()
        if (attached) {
            TimeHub.instance.release()
            attached = false
        }
        super.onPause()
    }

    /**
     * 返回键先关抽屉。API 33 起手势返回不再走这里，改由上面的 OnBackInvokedCallback 接管；
     * 更早的系统没有那个回调，只能在这里拦。
     */
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (root.isSheetOpen) root.closeSheet() else super.onBackPressed()
    }

    /** 抽屉开着时接管返回：注册系统的 OnBackInvokedCallback（手势返回和返回键都认），关了就注销 */
    private fun updateBackHandler() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val dispatcher = onBackInvokedDispatcher
        val cur = backCallback
        if (root.isSheetOpen) {
            if (cur == null) {
                val cb = OnBackInvokedCallback { root.closeSheet() }
                dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
                backCallback = cb
            }
        } else if (cur != null) {
            dispatcher.unregisterOnBackInvokedCallback(cur as OnBackInvokedCallback)
            backCallback = null
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backCallback != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback as OnBackInvokedCallback)
            backCallback = null
        }
        super.onDestroy()
    }

    /** 系统栏 / 挖孔的边距交给根布局：API 35 起窗口默认铺满全屏，内容要自己避开 */
    @Suppress("DEPRECATION")
    private fun applyInsets() {
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                root.setInsets(i.top, i.bottom, i.left, i.right)
            } else {
                root.setInsets(
                    insets.systemWindowInsetTop, insets.systemWindowInsetBottom,
                    insets.systemWindowInsetLeft, insets.systemWindowInsetRight
                )
            }
            insets
        }
        root.requestApplyInsets()
    }

    // ------------------------------------------------------------------ 交互

    /** 选悬浮窗显示哪一路 —— 只在启动悬浮窗之前有意义 */
    private fun pickSource(id: String) {
        // ★ 需求就是"启动悬浮窗之前选好，开着的时候不要切换"：
        //   抢购时误触一下就换了显示源，看到的就不是你要抢的那家时间了。
        if (running) {
            toast.show(getString(R.string.toast_busy), GlassToast.Type.ERROR)
            return
        }
        if (TimeHub.instance.selectedId == id) return
        prefs.edit()
            .putString(Config.K_FLOAT_SRC, id)
            .putInt(Config.K_REV, prefs.getInt(Config.K_REV, 0) + 1)
            .apply()
        TimeHub.instance.selectedId = id
        applySource(animate = true)
        renderFast()
        renderSlow()
    }

    private fun requestOverlay() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        } catch (_: android.content.ActivityNotFoundException) {
            // 个别系统没有这个设置页：别崩，告诉用户去哪儿开
            toast.show(getString(R.string.toast_overlay_manual), GlassToast.Type.ERROR)
        }
    }

    private fun startFloat() {
        if (!FloatService.hasOverlayPermission(this)) {
            requestOverlay()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
        FloatService.start(this)
        // 服务是异步起来的：先按"已启动"把按钮切到滑动态，150ms 后再和服务的真实状态对一次
        ignoreRunUntil = Mono.ms() + 1500L
        running = true
        applyRunState(animate = true)
        toast.show(
            getString(R.string.toast_started, ServerClock.displayName(TimeHub.instance.selectedId)),
            GlassToast.Type.OK
        )
        handler.postDelayed({ reconcileRun() }, 150L)
    }

    private fun stopFloat() {
        FloatService.stop(this)
        ignoreRunUntil = Mono.ms() + 1500L
        running = false
        mainBtn.reset()
        applyRunState(animate = true)
        toast.show(getString(R.string.toast_stopped), GlassToast.Type.OK)
        handler.postDelayed({ reconcileRun() }, 150L)
    }

    /** 悬浮窗可能从通知或它自己的关闭按钮被停掉：和服务的真实状态对一次 */
    private fun reconcileRun() {
        if (Mono.ms() < ignoreRunUntil) return
        val now = FloatService.isRunning(this)
        if (now != running) {
            running = now
            applyRunState(animate = true)
        }
    }

    /** 发起校时。返回 false = 已经在校时了，不重复发起 */
    private fun sync(source: String): Boolean {
        if (syncing) return false
        syncing = true
        syncSource = source
        syncStartedAt = Mono.ms()
        TimeHub.instance.forceRefresh()
        clock.setSyncing(true)
        // 点按钮发起：只转按钮；下拉发起：只转顶部空隙里的指示器，按钮变淡表示正忙。
        // 两处同时转一样的圈会显得重复。
        if (source == SOURCE_PULL) syncMini.setBusy(true) else syncMini.setState(SyncMiniView.State.LOADING)
        return true
    }

    private fun checkSyncDone() {
        // 至少转满 0.5 秒，别一闪而过
        if (Mono.ms() - syncStartedAt < 500L) return
        if (TimeHub.instance.clocks.any { it.syncingSinceMono > 0 }) return
        syncing = false
        clock.setSyncing(false)
        if (syncSource == SOURCE_PULL) {
            root.setLoading(false)
            syncMini.setBusy(false)
        }
        syncMini.setState(SyncMiniView.State.DONE)
        // 有源没校上时不能报"已重新校时"：界面上还挂着占位符
        val missing = TimeHub.instance.clocks.count { it.utcMsOrNull() == null }
        if (missing == 0) {
            toast.show(getString(R.string.toast_synced), GlassToast.Type.OK)
        } else {
            toast.show(getString(R.string.toast_sync_partial, missing), GlassToast.Type.ERROR)
        }
    }

    private fun applySource(animate: Boolean) {
        val id = TimeHub.instance.selectedId
        val color = Palette.src(id)
        pills.select(IDS.indexOf(id).coerceAtLeast(0), animate)
        clock.setSource(ServerClock.fullName(id), color, animate)
        aura.setSource(color, Palette.accent(id))
        mainBtn.setSource(color)
        syncMini.setSource(color)
        root.setSourceColor(color)
        toast.tone = color
        sheetDone.setTextColor(color)
        notchScale.tint = color
        notchAlpha.tint = color
        swMs.tint = color
        swLock.tint = color
        applyLook()
    }

    private fun applyRunState(animate: Boolean) {
        pills.locked = running
        val auth = FloatService.hasOverlayPermission(this)
        mainBtn.setTexts(
            getString(if (auth) R.string.main_start else R.string.main_auth),
            getString(R.string.main_slide)
        )
        mainBtn.setMode(
            when {
                running -> MainButtonView.Mode.SLIDE
                !auth -> MainButtonView.Mode.AUTH
                else -> MainButtonView.Mode.START
            },
            animate
        )
    }

    // ------------------------------------------------------------------ 渲染

    /** 每帧都要更新的：主时钟、三枚胶囊的时间、抽屉开着时的预览 */
    private fun renderFast() {
        val hub = TimeHub.instance
        val t = hub.selected().utcMsOrNull()
        clock.setTime(t, showMs)
        if (root.isSheetOpen) preview.setTime(t, showMs)
        pills.setTimes(secOf(hub.beijing), secOf(hub.taobao), secOf(hub.jd))
    }

    /** 每 500ms 更新一次就够的：可信度、状态点、服务状态、校时是否结束 */
    private fun renderSlow() {
        val hub = TimeHub.instance
        reconcileRun()
        if (syncing) checkSyncDone()

        val cross = hub.crossCheck()
        val crossText = when (cross.level) {
            0 -> cross.text + " · " + getString(R.string.cross_ok)
            1 -> cross.text + " · " + getString(R.string.cross_warn)
            2 -> cross.text + " · " + getString(R.string.cross_danger)
            else -> cross.text
        }
        val crossTone = when (cross.level) {
            0 -> TrustCardView.OK
            1 -> TrustCardView.WARN
            2 -> TrustCardView.DANGER
            else -> TrustCardView.MUTED
        }

        // ★ 本机墙钟 vs「当前选中的那一路服务器」——不是写死北京时间
        //   fast > 0 表示本机墙钟比该服务器快
        val sel = hub.selected()
        val skewText: String
        val skewTone: Int
        if (sel.utcMsOrNull() == null) {
            skewText = getString(R.string.skew_unknown, sel.label)
            skewTone = TrustCardView.WARN
        } else {
            val fast = sel.localWallFastMs()
            skewText = getString(
                if (fast >= 0) R.string.skew_fast else R.string.skew_slow,
                sel.label, abs(fast)
            )
            skewTone = when {
                abs(fast) <= 50 -> TrustCardView.OK
                abs(fast) <= 200 -> TrustCardView.WARN
                else -> TrustCardView.DANGER
            }
        }
        trust.setRows(crossText, crossTone, skewText, skewTone)
        clock.setDot(FloatCard.dotColor(sel))
    }

    /** 胶囊上只显示 秒.毫秒 */
    private fun secOf(c: ServerClock): String {
        val t = c.utcMsOrNull() ?: return "--.---"
        val s = Fmt.hms(t)
        return if (showMs) s.substring(6) else s.substring(6, 8)
    }

    companion object {
        private val IDS = arrayOf("bj", "taobao", "jd")
        private val SCALE_STEPS = intArrayOf(70, 85, 100, 120, 140)
        private val ALPHA_STEPS = intArrayOf(60, 70, 80, 90, 100)
        private const val SOURCE_BUTTON = "button"
        private const val SOURCE_PULL = "pull"
    }
}

/**
 * 抽屉里预览区的背景：左上角一团冷光（原型：radial-gradient(120% 90% at 20% 0%, #2B3140, #171A22 55%, #0D0F14)），
 * 四角是圆的。
 */
private class PreviewBackdrop(radiusPx: Float) : Drawable() {

    private val radius = radiusPx
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val colors = intArrayOf(0xFF2B3140.toInt(), 0xFF171A22.toInt(), 0xFF0D0F14.toInt())
    private val stops = floatArrayOf(0f, 55f / 120f, 1f)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val rw = b.width() * 1.2f
        val rh = b.height() * .9f
        rect.set(b)
        path.reset()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        canvas.translate(b.left + b.width() * .2f, b.top.toFloat())
        canvas.scale(1f, rh / rw)
        paint.shader = RadialGradient(0f, 0f, rw, colors, stops, Shader.TileMode.CLAMP)
        canvas.drawCircle(0f, 0f, rw, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    // Drawable.getOpacity 从 API 29 起标了过时，但它是抽象方法，仍然必须实现
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

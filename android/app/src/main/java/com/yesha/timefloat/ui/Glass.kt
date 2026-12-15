package com.yesha.timefloat.ui

import android.annotation.SuppressLint
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View

/**
 * 画布里的渐变：输入没变就复用上一次的 Shader。
 * onDraw 里每帧 new LinearGradient 既会被 lint 记成 DrawAllocation，静止时也确实白扔对象；
 * 只有颜色 / 尺寸真的变了（动画中）才重建。
 */
class GradientCache {

    private var shader: LinearGradient? = null
    private var kind = -1
    private var l = 0f
    private var t = 0f
    private var r = 0f
    private var b = 0f
    private var c0 = 0
    private var c1 = 0
    private var c2 = 0
    private var c3 = 0

    /** kind：VERTICAL / HORIZONTAL（两色）/ DIAGONAL（四色，高光描边用） */
    @SuppressLint("DrawAllocation")
    fun get(kind: Int, l: Float, t: Float, r: Float, b: Float, c0: Int, c1: Int, c2: Int = c1, c3: Int = c1): Shader {
        val s = shader
        if (s != null && this.kind == kind && this.l == l && this.t == t && this.r == r && this.b == b &&
            this.c0 == c0 && this.c1 == c1 && this.c2 == c2 && this.c3 == c3
        ) {
            return s
        }
        val made = when (kind) {
            DIAGONAL -> LinearGradient(l, t, r, b, intArrayOf(c0, c1, c2, c3), STOPS, Shader.TileMode.CLAMP)
            HORIZONTAL -> LinearGradient(l, t, r, b, c0, c1, Shader.TileMode.CLAMP)
            else -> LinearGradient(l, t, l, b, c0, c1, Shader.TileMode.CLAMP)
        }
        shader = made
        this.kind = kind
        this.l = l
        this.t = t
        this.r = r
        this.b = b
        this.c0 = c0
        this.c1 = c1
        this.c2 = c2
        this.c3 = c3
        return made
    }

    companion object {
        const val VERTICAL = 0
        const val HORIZONTAL = 1
        const val DIAGONAL = 2

        /** 高光描边的四个色标：左上最亮，中段几乎消失，右下再亮一点 */
        private val STOPS = floatArrayOf(0f, .34f, .6f, 1f)
    }
}

/**
 * 液态玻璃的底：半透明渐变填充 + 左上亮、右下暗的高光描边 + 可选的柔光。
 *
 * 浏览器原型里还有 backdrop-filter 模糊和 SVG 位移折射，原生没有对应物；
 * 这里保留"材质感"的部分（填充、高光描边、柔光），模糊只在悬浮窗上用系统的窗口模糊。
 */
class GlassDrawable(
    var fillTop: Int,
    var fillBottom: Int,
    var rim: Int,
    var radiusPx: Float,
    var strokePx: Float,
    var glow: Int = 0,
    var glowRadiusPx: Float = 0f,
    var glowDyPx: Float = 0f
) : Drawable() {

    /** true = 只有上面两个角是圆角（底部抽屉用） */
    var topOnly: Boolean = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillCache = GradientCache()
    private val rimCache = GradientCache()
    private var glowFilter: BlurMaskFilter? = null
    private var glowFilterRadius = -1f
    private val rect = RectF()
    private val tmp = RectF()
    private val path = Path()
    private val radii = FloatArray(8)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        rect.set(b)
        if (glowRadiusPx > 0f && Color.alpha(glow) > 0) {
            if (glowFilterRadius != glowRadiusPx) {
                glowFilter = BlurMaskFilter(glowRadiusPx, BlurMaskFilter.Blur.NORMAL)
                glowFilterRadius = glowRadiusPx
            }
            glowPaint.color = glow
            glowPaint.maskFilter = glowFilter
            tmp.set(rect)
            tmp.offset(0f, glowDyPx)
            canvas.drawRoundRect(tmp, radiusPx, radiusPx, glowPaint)
        }
        fill.shader = fillCache.get(
            GradientCache.VERTICAL, b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            fillTop, fillBottom
        )
        shape(rect, 0f)
        canvas.drawPath(path, fill)
        // 描边：左上最亮，中段几乎消失，右下再亮一点 —— 读起来像有厚度的玻璃边
        stroke.shader = rimCache.get(
            GradientCache.DIAGONAL, b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            rim, Palette.alpha(rim, .16f), Palette.alpha(rim, .06f), Palette.alpha(rim, .45f)
        )
        val inset = strokePx / 2f
        tmp.set(rect)
        tmp.inset(inset, inset)
        shape(tmp, inset)
        canvas.drawPath(path, stroke)
    }

    private fun shape(target: RectF, inset: Float) {
        val r = (radiusPx - inset).coerceAtLeast(0f)
        path.reset()
        if (topOnly) {
            radii[0] = r; radii[1] = r
            radii[2] = r; radii[3] = r
            radii[4] = 0f; radii[5] = 0f
            radii[6] = 0f; radii[7] = 0f
            path.addRoundRect(target, radii, Path.Direction.CW)
        } else {
            path.addRoundRect(target, r, r, Path.Direction.CW)
        }
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        stroke.alpha = alpha
        glowPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        stroke.colorFilter = colorFilter
    }

    // Drawable.getOpacity 从 API 29 起标了过时，但它是抽象方法，仍然必须实现
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** 常用玻璃配方。尺寸单位是 dp，由调用处按自己的圆角传入。 */
object Glass {
    fun dp(v: View, value: Float): Float = value * v.resources.displayMetrics.density

    /** 小控件（选源胶囊、校时钮、下拉指示、外观入口）：薄玻璃 */
    fun thin(v: View, radiusDp: Float, rimAlpha: Float = .34f): GlassDrawable = GlassDrawable(
        Palette.white(.12f), Palette.white(.04f), Palette.white(rimAlpha),
        dp(v, radiusDp), dp(v, 1f)
    )

    /** 可信度卡：烟色玻璃，深色底上红绿字才读得清 */
    fun smoked(v: View, radiusDp: Float): GlassDrawable = GlassDrawable(
        Palette.mix(0xFF303034.toInt(), alpha = .62f), Palette.mix(0xFF18181A.toInt(), alpha = .62f),
        Palette.white(.28f), dp(v, radiusDp), dp(v, 1f)
    )

    /**
     * 底部抽屉：一整块深色厚玻璃，只有上面两个角是圆的。
     * 原型里它是 62% 不透明 + 36px 背景模糊；原生没有背景模糊，半透明会把主界面的字全透出来，所以做成近乎不透明。
     */
    fun sheet(v: View, radiusDp: Float): GlassDrawable = GlassDrawable(
        Palette.mix(0xFF424248.toInt(), alpha = .97f), Palette.mix(0xFF1E1E21.toInt(), alpha = .97f),
        Palette.white(.4f), dp(v, radiusDp), dp(v, 1f)
    ).apply { topOnly = true }

    /**
     * 轻提示：玻璃胶囊，但近乎不透明。
     * 它压在标题栏上（矮屏上时钟的源名行紧贴标题栏下方），半透明的话背后的字会透出来和提示文字搅在一起。
     */
    fun toast(v: View, radiusDp: Float): GlassDrawable = GlassDrawable(
        Palette.mix(0xFF4A4A50.toInt(), alpha = .96f), Palette.mix(0xFF2A2A2E.toInt(), alpha = .96f),
        Palette.white(.6f), dp(v, radiusDp), dp(v, 1f)
    )

    /** 悬浮窗卡片 */
    fun floatCard(v: View, radiusDp: Float): GlassDrawable = GlassDrawable(
        Palette.mix(0xFF28282C.toInt(), alpha = .74f), Palette.mix(0xFF121214.toInt(), alpha = .7f),
        Palette.white(.5f), dp(v, radiusDp), dp(v, 1f)
    )
}

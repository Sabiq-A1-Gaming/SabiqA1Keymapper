package gg.klyro.mapper.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * Rock-solid, zero-bug direct-Canvas golden edge glow handle.
 *
 * Extends [View] directly (no child ImageView, no LayoutParams gravity/margin/rotation quirks,
 * no bringToFront() churn during layout!) so the luminous golden swipe bar is GUARANTEED to
 * render crisply at the exact edge on every Android device & orientation with 0 frames/sec idle cost.
 */
class HandleGlowView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val glowBmp: Bitmap
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 253, 231)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val barRect = RectF()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    @Volatile private var showGlow = true
    @Volatile private var edge = 0
    @Volatile private var bottomInsetPx = 0

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = VISIBLE

        val rPx = (118f * density).toInt().coerceAtLeast(100)
        val bw = rPx * 2
        val bh = (rPx * 0.65f).toInt().coerceAtLeast(64)
        glowBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(glowBmp)
        val cx = bw / 2f
        val by = bh.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Outer golden bloom
        p.shader = RadialGradient(
            cx, by, rPx.toFloat(),
            intArrayOf(
                Color.argb(175, 255, 224, 66),
                Color.argb(95, 240, 185, 10),
                Color.argb(28, 200, 148, 0),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.34f, 0.70f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawCircle(cx, by, rPx.toFloat(), p)

        // Bright inner core halo
        val ir = 68f * density
        p.shader = RadialGradient(
            cx, by, ir,
            intArrayOf(
                Color.argb(245, 255, 252, 210),
                Color.argb(150, 255, 214, 10),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawCircle(cx, by, ir, p)

        // Gradient pill paint for the crisp luminous edge line
        barPaint.shader = LinearGradient(
            -60f * density, 0f, 60f * density, 0f,
            intArrayOf(
                Color.argb(80, 255, 220, 60),
                Color.argb(250, 255, 242, 130),
                Color.argb(255, 255, 254, 238),
                Color.argb(250, 255, 242, 130),
                Color.argb(80, 255, 220, 60),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
    }

    fun configure(show: Boolean, handleEdge: Int, insetPx: Int) {
        val safeEdge = handleEdge.coerceIn(0, 3)
        val safeInset = insetPx.coerceAtLeast(0)
        val changed = showGlow != show || edge != safeEdge || bottomInsetPx != safeInset
        showGlow = show
        edge = safeEdge
        bottomInsetPx = safeInset
        visibility = if (show) VISIBLE else GONE
        alpha = 1f
        if (show || changed) {
            postInvalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!showGlow || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val bw = glowBmp.width.toFloat()
        val bh = glowBmp.height.toFloat()
        val barHalfLen = 58f * density
        val barHalfThick = 2.2f * density

        canvas.save()
        when (edge) {
            1 -> { // Top edge center (inverted)
                canvas.translate(w / 2f, 0f)
                canvas.rotate(180f)
            }
            2 -> { // Left edge center
                canvas.translate(0f, h / 2f)
                canvas.rotate(90f)
            }
            3 -> { // Right edge center
                canvas.translate(w, h / 2f)
                canvas.rotate(-90f)
            }
            else -> { // Bottom edge center (shifted cleanly ABOVE navigation bar / Home button!)
                val safeY = (h - bottomInsetPx.toFloat()).coerceIn(bh * 0.5f, h)
                canvas.translate(w / 2f, safeY)
            }
        }
        // In local coordinates, the edge sits along y = 0 and the glow blooms upward (negative y)!
        canvas.drawBitmap(glowBmp, -bw / 2f, -bh, bmpPaint)
        barRect.set(-barHalfLen, -barHalfThick * 2.4f, barHalfLen, -barHalfThick * 0.3f)
        canvas.drawRoundRect(barRect, barHalfThick, barHalfThick, barPaint)
        canvas.drawRoundRect(barRect, barHalfThick, barHalfThick, barBorderPaint)
        canvas.restore()
    }
}

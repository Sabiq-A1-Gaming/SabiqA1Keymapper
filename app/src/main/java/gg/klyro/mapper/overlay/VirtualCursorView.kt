package gg.klyro.mapper.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.ceil

/**
 * ZERO-DELAY GPU-composited custom cursor sprite (Feature #5: Custom Cursor Pack + Size & Color Picker!).
 *
 * Styles:
 *  - `0`: Android Black (Material You tailless rounded black pointer — default)
 *  - `1`: Windows Classic White (sharp white arrow with crisp black outline)
 *  - `2`: Minecraft Crosshair (pixel-crisp BedWars diamond/plus cursor)
 *  - `3`: Sabiq A1 Gold (signature neon gold rounded pointer with obsidian rim)
 *
 * Pre-renders ONCE into a single hardware-backed [Bitmap], then slides via pure RenderThread
 * `translationX`/`translationY` (ZERO `onDraw()`, ZERO `invalidate()`, ZERO Compose recomposition!).
 */
class VirtualCursorView(context: Context) : FrameLayout(context) {

    private val sprite: ImageView
    @Volatile private var cx = 0f
    @Volatile private var cy = 0f
    @Volatile private var cursorShown = false
    private var curStyle = -1
    private var curSize = -1f
    private var curTint = -1L
    private var hotspotOffset = 0f

    init {
        isClickable = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE

        sprite = ImageView(context).apply {
            isClickable = false
            isFocusable = false
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        addView(sprite, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        applyAppearance(cursorStyle = 0, sizeMult = 1.0f, tintArgb = 0L)
    }

    fun applyAppearance(cursorStyle: Int, sizeMult: Float, tintArgb: Long) {
        val st = cursorStyle.coerceIn(0, 3)
        val sz = sizeMult.coerceIn(0.7f, 1.8f)
        if (curStyle == st && curSize == sz && curTint == tintArgb) return
        curStyle = st
        curSize = sz
        curTint = tintArgb

        val s = resources.displayMetrics.density * 1.05f * sz
        val pad = ceil(4.5f * s).toInt()
        val bw: Int
        val bh: Int
        val bmp: Bitmap
        val offsetX: Float
        val offsetY: Float

        val customFill = if (tintArgb != 0L) tintArgb.toInt() else null

        if (st == 2) {
            // Minecraft / BedWars pixel crosshair (centered hotspot!)
            val half = ceil(10f * s).toInt()
            bw = half * 2
            bh = half * 2
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val mid = bw / 2f
            val arm = 7.5f * s
            val gap = 2.0f * s
            val fillCol = customFill ?: Color.WHITE
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(200, 0, 0, 0)
                strokeWidth = 3.2f * s
                strokeCap = Paint.Cap.SQUARE
            }
            val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillCol
                strokeWidth = 1.5f * s
                strokeCap = Paint.Cap.SQUARE
            }
            for (p in arrayOf(outline, fg)) {
                c.drawLine(mid - arm, mid, mid - gap, mid, p)
                c.drawLine(mid + gap, mid, mid + arm, mid, p)
                c.drawLine(mid, mid - arm, mid, mid - gap, p)
                c.drawLine(mid, mid + gap, mid, mid + arm, p)
            }
            c.drawCircle(mid, mid, 1.1f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillCol })
            offsetX = mid
            offsetY = mid
        } else {
            bw = ceil(16f * s).toInt() + pad * 2
            bh = ceil(19f * s).toInt() + pad * 2
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)

            val arrow = if (st == 1) {
                // Windows Classic sharp arrow
                Path().apply {
                    moveTo(1.0f * s, 1.0f * s)
                    lineTo(1.0f * s, 16.5f * s)
                    lineTo(4.9f * s, 12.8f * s)
                    lineTo(7.4f * s, 18.0f * s)
                    lineTo(9.4f * s, 17.0f * s)
                    lineTo(7.0f * s, 11.9f * s)
                    lineTo(12.2f * s, 11.9f * s)
                    close()
                }
            } else {
                // Material You tailless rounded pointer (Android Black & Sabiq Gold)
                Path().apply {
                    moveTo(1.2f * s, 1.0f * s)
                    cubicTo(1.6f * s, 0.7f * s, 2.3f * s, 0.8f * s, 2.9f * s, 1.2f * s)
                    lineTo(13.2f * s, 7.6f * s)
                    cubicTo(14.8f * s, 8.6f * s, 14.5f * s, 10.6f * s, 12.6f * s, 11.1f * s)
                    cubicTo(9.4f * s, 11.9f * s, 7.4f * s, 13.7f * s, 6.2f * s, 16.4f * s)
                    cubicTo(5.4f * s, 18.1f * s, 3.0f * s, 17.9f * s, 2.5f * s, 16.0f * s)
                    lineTo(0.8f * s, 2.9f * s)
                    cubicTo(0.6f * s, 2.0f * s, 0.8f * s, 1.3f * s, 1.2f * s, 1.0f * s)
                    close()
                }
            }

            val (defaultFill, defaultOutline) = when (st) {
                1 -> Color.WHITE to Color.parseColor("#0A0A0A")
                3 -> Color.parseColor("#FFD60A") to Color.parseColor("#0B101D")
                else -> Color.parseColor("#0A0A0A") to Color.WHITE
            }
            val fillCol = customFill ?: defaultFill
            val lum = 0.299 * Color.red(fillCol) + 0.587 * Color.green(fillCol) + 0.114 * Color.blue(fillCol)
            val outlineCol = if (customFill != null) {
                if (lum > 155) Color.parseColor("#0B101D") else Color.WHITE
            } else defaultOutline

            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(75, 0, 0, 0)
                style = Paint.Style.STROKE
                strokeWidth = 3.6f * s
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = outlineCol
                style = Paint.Style.STROKE
                strokeWidth = if (st == 1) 2.1f * s else 2.6f * s
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillCol
                style = Paint.Style.FILL
            }

            c.save()
            c.translate(pad.toFloat() - 1.1f * s, pad.toFloat() - 1.0f * s)
            c.save()
            c.translate(0f, 0.8f * s)
            c.drawPath(arrow, shadowPaint)
            c.restore()
            c.drawPath(arrow, outlinePaint)
            c.drawPath(arrow, fillPaint)
            c.restore()
            offsetX = pad.toFloat()
            offsetY = pad.toFloat()
        }

        hotspotOffset = offsetX
        hotspotOffsetY = offsetY
        sprite.setImageBitmap(bmp)
        sprite.layoutParams = LayoutParams(bw, bh)
        sprite.pivotX = offsetX
        sprite.pivotY = offsetY
        sprite.translationX = cx - hotspotOffset
        sprite.translationY = cy - hotspotOffsetY
        sprite.visibility = VISIBLE
        sprite.requestLayout()
        sprite.invalidate()
        requestLayout()
        invalidate()
    }

    private var hotspotOffsetY = 0f

    fun updatePos(x: Float, y: Float) {
        if (cx == x && cy == y) return
        cx = x
        cy = y
        sprite.translationX = x - hotspotOffset
        sprite.translationY = y - hotspotOffsetY
    }

    fun setShown(show: Boolean) {
        if (cursorShown == show) return
        cursorShown = show
        visibility = if (show) VISIBLE else GONE
        if (show) {
            sprite.visibility = VISIBLE
            sprite.translationX = cx - hotspotOffset
            sprite.translationY = cy - hotspotOffsetY
            sprite.invalidate()
        }
    }
}

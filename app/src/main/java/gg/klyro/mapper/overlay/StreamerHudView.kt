package gg.klyro.mapper.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.View
import gg.klyro.mapper.mapping.MouseButton

/**
 * Feature #2: Movable ultra-lightweight native Streamer Overlay Key-Press Visualizer.
 *
 * Lives outside Jetpack Compose and ONLY calls `postInvalidate()` on an actual key/mouse state change
 * (0 CPU/GPU cost while idle, 0 impact on cursor smoothness!). Supports normalized `(xFrac, yFrac)`
 * positioning saved persistently across sessions, plus a glowing edit highlight while repositioning.
 */
class StreamerHudView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 11, 16, 29) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
    }
    private val moveBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD60A")
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
    }
    private val keyOffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(195, 26, 34, 52) }
    private val keyOnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD60A") }
    private val keyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
    }
    private val textOffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255)
        textSize = 9.5f * d
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val textOnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B101D")
        textSize = 9.5f * d
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 255, 214, 10)
        textSize = 7.5f * d
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val rect = RectF()

    private val pad = 7f * d
    private val gap = 4f * d
    private val kw = 24f * d
    private val kh = 21f * d
    val panelW: Float = pad * 2 + kw * 3 + gap * 2 + 8f * d + 26f * d + gap + 26f * d
    val panelH: Float = pad * 2 + kh * 3 + gap * 2 + 11f * d

    @Volatile private var wDown = false
    @Volatile private var aDown = false
    @Volatile private var sDown = false
    @Volatile private var dDown = false
    @Volatile private var shiftDown = false
    @Volatile private var spaceDown = false
    @Volatile private var lmbDown = false
    @Volatile private var rmbDown = false
    @Volatile private var wheelDir = 0
    @Volatile private var hudEnabled = false
    @Volatile private var moveHighlight = false
    @Volatile private var xFrac = 0.015f
    @Volatile private var yFrac = 0.14f

    private val clearWheel = Runnable {
        if (wheelDir != 0) {
            wheelDir = 0
            postInvalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun setPosition(fx: Float, fy: Float) {
        val nx = fx.coerceIn(0f, 1f)
        val ny = fy.coerceIn(0f, 1f)
        if (xFrac == nx && yFrac == ny) return
        xFrac = nx
        yFrac = ny
        if (hudEnabled || moveHighlight) postInvalidate()
    }

    fun setMoveHighlight(active: Boolean) {
        if (moveHighlight == active) return
        moveHighlight = active
        visibility = if (hudEnabled || moveHighlight) VISIBLE else GONE
        postInvalidate()
    }

    fun setHudEnabled(enabled: Boolean) {
        if (hudEnabled == enabled) return
        hudEnabled = enabled
        visibility = if (hudEnabled || moveHighlight) VISIBLE else GONE
        if (hudEnabled) postInvalidate()
    }

    fun onKey(keyCode: Int, down: Boolean) {
        if (!hudEnabled) return
        val changed = when (keyCode) {
            KeyEvent.KEYCODE_W -> (wDown != down).also { wDown = down }
            KeyEvent.KEYCODE_A -> (aDown != down).also { aDown = down }
            KeyEvent.KEYCODE_S -> (sDown != down).also { sDown = down }
            KeyEvent.KEYCODE_D -> (dDown != down).also { dDown = down }
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> (shiftDown != down).also { shiftDown = down }
            KeyEvent.KEYCODE_SPACE -> (spaceDown != down).also { spaceDown = down }
            else -> false
        }
        if (changed) postInvalidate()
    }

    fun onMouse(button: MouseButton, down: Boolean) {
        if (!hudEnabled) return
        val changed = when (button) {
            MouseButton.Left -> (lmbDown != down).also { lmbDown = down }
            MouseButton.Right -> (rmbDown != down).also { rmbDown = down }
            else -> false
        }
        if (changed) postInvalidate()
    }

    fun onWheel(dir: Int) {
        if (!hudEnabled || dir == 0) return
        wheelDir = if (dir > 0) 1 else -1
        removeCallbacks(clearWheel)
        postDelayed(clearWheel, 160L)
        postInvalidate()
    }

    private fun drawCap(c: Canvas, x: Float, y: Float, w: Float, h: Float, label: String, on: Boolean) {
        rect.set(x, y, x + w, y + h)
        val r = 5f * d
        c.drawRoundRect(rect, r, r, if (on) keyOnPaint else keyOffPaint)
        c.drawRoundRect(rect, r, r, keyBorderPaint)
        val tp = if (on) textOnPaint else textOffPaint
        val ty = y + h / 2f - (tp.descent() + tp.ascent()) / 2f
        c.drawText(label, x + w / 2f, ty, tp)
    }

    override fun onDraw(canvas: Canvas) {
        if (!hudEnabled && !moveHighlight) return
        val maxOx = (width - panelW).coerceAtLeast(0f)
        val maxOy = (height - panelH).coerceAtLeast(0f)
        val ox = (xFrac * maxOx).coerceIn(0f, maxOx)
        val oy = (yFrac * maxOy).coerceIn(0f, maxOy)

        rect.set(ox, oy, ox + panelW, oy + panelH)
        canvas.drawRoundRect(rect, 11f * d, 11f * d, bgPaint)
        canvas.drawRoundRect(rect, 11f * d, 11f * d, if (moveHighlight) moveBorderPaint else borderPaint)

        // Row 1: W + LMB + RMB
        val row1Y = oy + pad
        drawCap(canvas, ox + pad + kw + gap, row1Y, kw, kh, "W", wDown)
        val mouseX = ox + pad + kw * 3 + gap * 2 + 8f * d
        drawCap(canvas, mouseX, row1Y, 26f * d, kh, "L", lmbDown)
        drawCap(canvas, mouseX + 26f * d + gap, row1Y, 26f * d, kh, "R", rmbDown)

        // Row 2: A S D + Wheel indicator
        val row2Y = row1Y + kh + gap
        drawCap(canvas, ox + pad, row2Y, kw, kh, "A", aDown)
        drawCap(canvas, ox + pad + kw + gap, row2Y, kw, kh, "S", sDown)
        drawCap(canvas, ox + pad + (kw + gap) * 2, row2Y, kw, kh, "D", dDown)
        val whlLbl = when (wheelDir) {
            1 -> "▲"
            -1 -> "▼"
            else -> "●"
        }
        drawCap(canvas, mouseX, row2Y, 26f * d * 2 + gap, kh, "SCR $whlLbl", wheelDir != 0)

        // Row 3: Shift + Space
        val row3Y = row2Y + kh + gap
        val shW = kw * 1.45f
        val spW = panelW - pad * 2 - shW - gap
        drawCap(canvas, ox + pad, row3Y, shW, kh, "SHIFT", shiftDown)
        drawCap(canvas, ox + pad + shW + gap, row3Y, spW, kh, "SPACE", spaceDown)

        val badgeText = if (moveHighlight) "DRAG TO MOVE" else "SABIQ A1 · LIVE K+M"
        canvas.drawText(badgeText, ox + panelW / 2f, row3Y + kh + 9.5f * d, badgePaint)
    }
}

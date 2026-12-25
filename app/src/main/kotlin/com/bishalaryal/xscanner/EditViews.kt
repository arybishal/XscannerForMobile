package com.bishalaryal.xscanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import kotlin.math.max
import kotlin.math.min

/**
 * The ONE page editor canvas. A single preview shows the whole page with the
 * crop handles always visible on it — there is no separate preview, crop or
 * edit screen. The same view is used inline on the Pages screen and
 * full-screen (zoom mode), so both behave identically:
 *  - drag a corner/edge handle, or drag inside the box, to crop/move crop
 *  - pinch to zoom (1–6x), drag outside the box to pan when zoomed,
 *    double-tap to toggle zoom
 *  - at 100% zoom, dragging outside the crop box scrolls the page instead
 * Crop fractions are reported in DISPLAYED-image space (0..1 insets); the
 * caller maps them to stored crop values for the page rotation. The bitmap
 * is the page rendered with rotation/deskew/brightness/contrast/grayscale
 * applied but crop ignored, so the dimmed area outside the box is exactly
 * what will be cut off. Resize scale below 100% is shown as margins
 * (visualScale); above 100% the preview stays full-size and the scale is
 * applied on export.
 */
class EditorView(ctx: Context, private val accent: Int,
                 private val hintColor: Int,
                 dl: Float, dt: Float, dr: Float, db: Float,
                 private val visualScale: Float = 1f,
                 private val onDone: () -> Unit = {},
                 private val onChange: (Float, Float, Float, Float) -> Unit) : View(ctx) {
    private var bmp: Bitmap? = null
    private var l = dl; private var t = dt; private var r = dr; private var b = db
    private var zoom = 1f
    private var offX = 0f; private var offY = 0f
    private var dragMode = 0 // 0 none 1 TL 2 TR 3 BL 4 BR 5 L 6 R 7 T 8 B 9 move-crop
    private var cropChanged = false
    private var lastX = 0f; private var lastY = 0f
    private val density = resources.displayMetrics.density
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val linePaint = Paint().apply {
        color = accent; style = Paint.Style.STROKE; strokeWidth = 2.5f * density
    }
    private val gridPaint = Paint().apply {
        color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val handlePaint = Paint().apply { color = accent; style = Paint.Style.FILL }
    private val handleRing = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = hintColor; textSize = 13f * density; textAlign = Paint.Align.CENTER
    }

    private var fade = 1f
    private var zoomAnimator: ValueAnimator? = null
    fun setBitmap(b: Bitmap) {
        val first = bmp == null
        bmp = b
        if (first && ValueAnimator.areAnimatorsEnabled()) {
            // Page fades in smoothly instead of popping when decoded.
            fade = 0f
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260; interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            }.start()
        } else fade = 1f
        invalidate()
    }
    /** Glide zoom/pan to a target (double-tap, Reset zoom). */
    private fun animateZoomTo(targetZoom: Float, targetX: Float, targetY: Float) {
        zoomAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            zoom = targetZoom; offX = targetX; offY = targetY; invalidate(); return
        }
        val z0 = zoom; val x0 = offX; val y0 = offY
        zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280; interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener {
                val f = it.animatedFraction
                zoom = z0 + (targetZoom - z0) * f
                offX = x0 + (targetX - x0) * f
                offY = y0 + (targetY - y0) * f
                invalidate()
            }
        }.also { it.start() }
    }
    fun resetZoom() = animateZoomTo(1f, 0f, 0f)

    private val scaler = ScaleGestureDetector(ctx,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                zoomAnimator?.cancel()
                val old = zoom
                zoom = (zoom * d.scaleFactor).coerceIn(1f, 6f)
                if (zoom == 1f) { offX = 0f; offY = 0f }
                else {
                    // Keep the pinch focal point fixed on the page.
                    val f = zoom / old
                    val cx = width / 2f; val cy = height / 2f
                    offX = d.focusX - cx - (d.focusX - cx - offX) * f
                    offY = d.focusY - cy - (d.focusY - cy - offY) * f
                }
                invalidate(); return true
            }
        })
    private val gestures = GestureDetector(ctx,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (zoom > 1f) resetZoom()
                else {
                    val z = 2.5f
                    val cx = width / 2f; val cy = height / 2f
                    animateZoomTo(z, e.x - cx - (e.x - cx) * z,
                        e.y - cy - (e.y - cy) * z)
                }
                return true
            }
        })

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = if (MeasureSpec.getMode(hSpec) == MeasureSpec.UNSPECIFIED)
            (420 * density).toInt() else MeasureSpec.getSize(hSpec)
        setMeasuredDimension(w, h)
    }

    /** Where the page is drawn: fit, shrunk for resize <100%, then zoom+pan. */
    private fun imgRect(): RectF? {
        val b = bmp ?: return null
        val fit = min(width.toFloat() / b.width, height.toFloat() / b.height) *
            visualScale.coerceIn(0.5f, 1f)
        val dw = b.width * fit * zoom; val dh = b.height * fit * zoom
        // Clamp pan so the page cannot be lost off-screen.
        val maxX = max(0f, (dw - width) / 2); val maxY = max(0f, (dh - height) / 2)
        offX = offX.coerceIn(-maxX, maxX); offY = offY.coerceIn(-maxY, maxY)
        return RectF((width - dw) / 2 + offX, (height - dh) / 2 + offY,
            (width + dw) / 2 + offX, (height + dh) / 2 + offY)
    }
    private fun cropRect(img: RectF) = RectF(
        img.left + l * img.width(), img.top + t * img.height(),
        img.right - r * img.width(), img.bottom - b * img.height())

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bmp
        val img = imgRect()
        if (b == null || img == null) {
            canvas.drawText("Loading page\u2026", width / 2f, height / 2f, hintPaint)
            return
        }
        imgPaint.alpha = (fade * 255).toInt().coerceIn(0, 255)
        canvas.drawBitmap(b, null, img, imgPaint)
        val c = cropRect(img)
        // dim outside crop (clipped to the visible canvas)
        canvas.drawRect(img.left, img.top, img.right, c.top, dimPaint)
        canvas.drawRect(img.left, c.bottom, img.right, img.bottom, dimPaint)
        canvas.drawRect(img.left, c.top, c.left, c.bottom, dimPaint)
        canvas.drawRect(c.right, c.top, img.right, c.bottom, dimPaint)
        // rule-of-thirds grid
        for (i in 1..2) {
            val gx = c.left + c.width() * i / 3f
            val gy = c.top + c.height() * i / 3f
            canvas.drawLine(gx, c.top, gx, c.bottom, gridPaint)
            canvas.drawLine(c.left, gy, c.right, gy, gridPaint)
        }
        canvas.drawRect(c, linePaint)
        val hr = 11f * density
        listOf(c.left to c.top, c.right to c.top, c.left to c.bottom, c.right to c.bottom,
               (c.left + c.right) / 2 to c.top, (c.left + c.right) / 2 to c.bottom,
               c.left to (c.top + c.bottom) / 2, c.right to (c.top + c.bottom) / 2)
            .forEach { (x, y) ->
                canvas.drawCircle(x, y, hr, handleRing)
                canvas.drawCircle(x, y, hr * 0.72f, handlePaint)
            }
    }

    private fun scrollParent(): ScrollView? {
        var p = parent
        while (p != null) {
            if (p is ScrollView) return p
            p = p.parent
        }
        return null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (bmp == null) return false
        scaler.onTouchEvent(e)
        gestures.onTouchEvent(e)
        val img = imgRect() ?: return true
        val c = cropRect(img)
        val grab = 34f * density
        fun near(x: Float, y: Float) =
            kotlin.math.abs(e.x - x) <= grab && kotlin.math.abs(e.y - y) <= grab
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = when {
                    near(c.left, c.top) -> 1
                    near(c.right, c.top) -> 2
                    near(c.left, c.bottom) -> 3
                    near(c.right, c.bottom) -> 4
                    kotlin.math.abs(e.x - c.left) <= grab && e.y in c.top..c.bottom -> 5
                    kotlin.math.abs(e.x - c.right) <= grab && e.y in c.top..c.bottom -> 6
                    kotlin.math.abs(e.y - c.top) <= grab && e.x in c.left..c.right -> 7
                    kotlin.math.abs(e.y - c.bottom) <= grab && e.x in c.left..c.right -> 8
                    c.contains(e.x, e.y) -> 9
                    else -> 0
                }
                cropChanged = false
                lastX = e.x; lastY = e.y
                // Capture the gesture: pinch-zoom, crop drag and pan are
                // handled here; a plain drag outside the box at 100% zoom
                // is forwarded to the page scroll below.
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Second finger: pinch takes over from any crop drag.
                dragMode = 0
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dxPx = e.x - lastX; val dyPx = e.y - lastY
                if (!scaler.isInProgress && e.pointerCount == 1) {
                    if (dragMode != 0) {
                        val dx = dxPx / max(1f, img.width())
                        val dy = dyPx / max(1f, img.height())
                        val minSize = 0.12f // keep at least 12% of the page
                        when (dragMode) {
                            1 -> { l += dx; t += dy }
                            2 -> { r -= dx; t += dy }
                            3 -> { l += dx; b -= dy }
                            4 -> { r -= dx; b -= dy }
                            5 -> l += dx
                            6 -> r -= dx
                            7 -> t += dy
                            8 -> b -= dy
                            9 -> {
                                val mx = dx.coerceIn(-l, r); val my = dy.coerceIn(-t, b)
                                l += mx; r -= mx; t += my; b -= my
                            }
                        }
                        l = l.coerceIn(0f, 1f - minSize - r); r = r.coerceIn(0f, 1f - minSize - l)
                        t = t.coerceIn(0f, 1f - minSize - b); b = b.coerceIn(0f, 1f - minSize - t)
                        cropChanged = true
                        onChange(l, t, r, b)
                        invalidate()
                    } else if (zoom > 1f) {
                        offX += dxPx; offY += dyPx; invalidate()
                    } else {
                        // Not cropping/zooming: let the finger scroll the page.
                        scrollParent()?.scrollBy(0, -dyPx.toInt())
                    }
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val changed = cropChanged && dragMode != 0
                dragMode = 0; cropChanged = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
                // Only a real crop change re-renders (a tap/double-tap zoom
                // must not rebuild the editor and lose the zoom).
                if (changed) onDone()
            }
        }
        return true
    }
    override fun onDetachedFromWindow() {
        zoomAnimator?.cancel(); zoomAnimator = null
        super.onDetachedFromWindow()
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

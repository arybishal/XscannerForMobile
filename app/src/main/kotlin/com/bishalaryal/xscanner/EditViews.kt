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
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Crop editor: shows the (uncropped) page, dims everything outside the crop
 * rectangle, and lets the user drag the 4 corners, 4 edges, or the whole
 * rectangle. Fractions are reported in DISPLAYED-image space (0..1 insets);
 * the caller maps them to stored crop values for the page rotation.
 */
class CropView(ctx: Context, private val bmp: Bitmap,
               dl: Float, dt: Float, dr: Float, db: Float,
               private val accent: Int,
               private val onDone: () -> Unit = {},
               private val onChange: (Float, Float, Float, Float) -> Unit) : View(ctx) {
    private var l = dl; private var t = dt; private var r = dr; private var b = db
    private val imgRect = RectF()
    private var dragMode = 0 // 0 none 1 TL 2 TR 3 BL 4 BR 5 L 6 R 7 T 8 B 9 move
    private var lastX = 0f; private var lastY = 0f
    private val density = resources.displayMetrics.density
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

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = (w.toFloat() * bmp.height / max(1, bmp.width)).toInt()
            .coerceIn((180 * density).toInt(), (460 * density).toInt())
        setMeasuredDimension(w, h)
    }

    private fun layoutImage() {
        val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val dw = bmp.width * scale; val dh = bmp.height * scale
        imgRect.set((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2)
    }
    private fun cropRect() = RectF(
        imgRect.left + l * imgRect.width(), imgRect.top + t * imgRect.height(),
        imgRect.right - r * imgRect.width(), imgRect.bottom - b * imgRect.height())

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        layoutImage()
        canvas.drawBitmap(bmp, null, imgRect, Paint(Paint.FILTER_BITMAP_FLAG))
        val c = cropRect()
        // dim outside crop
        canvas.drawRect(imgRect.left, imgRect.top, imgRect.right, c.top, dimPaint)
        canvas.drawRect(imgRect.left, c.bottom, imgRect.right, imgRect.bottom, dimPaint)
        canvas.drawRect(imgRect.left, c.top, c.left, c.bottom, dimPaint)
        canvas.drawRect(c.right, c.top, imgRect.right, c.bottom, dimPaint)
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

    override fun onTouchEvent(e: MotionEvent): Boolean {
        layoutImage()
        val c = cropRect()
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
                lastX = e.x; lastY = e.y
                if (dragMode != 0) parent?.requestDisallowInterceptTouchEvent(true)
                return dragMode != 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode == 0) return false
                val dx = (e.x - lastX) / max(1f, imgRect.width())
                val dy = (e.y - lastY) / max(1f, imgRect.height())
                lastX = e.x; lastY = e.y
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
                onChange(l, t, r, b)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragMode != 0; dragMode = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                if (was) { performClick(); onDone() }
                return was
            }
        }
        return super.onTouchEvent(e)
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

/** Full-screen page preview: pinch to zoom, drag to pan, double-tap to toggle. */
class ZoomImageView(ctx: Context, private val bmp: Bitmap) : View(ctx) {
    private var scale = 1f
    private var offX = 0f; private var offY = 0f
    private var lastX = 0f; private var lastY = 0f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scaler = ScaleGestureDetector(ctx,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val old = scale
                scale = (scale * d.scaleFactor).coerceIn(1f, 6f)
                if (scale == 1f) { offX = 0f; offY = 0f }
                else {
                    val f = scale / old
                    offX = d.focusX - (d.focusX - offX) * f
                    offY = d.focusY - (d.focusY - offY) * f
                }
                invalidate(); return true
            }
        })
    private val gestures = GestureDetector(ctx,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (scale > 1f) { scale = 1f; offX = 0f; offY = 0f }
                else {
                    scale = 2.5f
                    offX = e.x - (e.x - width / 2f) * scale
                    offY = e.y - (e.y - height / 2f) * scale
                }
                invalidate(); return true
            }
        })

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val base = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val dw = bmp.width * base * scale; val dh = bmp.height * base * scale
        // clamp pan so the page cannot be lost off-screen
        val maxX = max(0f, (dw - width) / 2); val maxY = max(0f, (dh - height) / 2)
        offX = offX.coerceIn(-maxX, maxX); offY = offY.coerceIn(-maxY, maxY)
        val dst = RectF((width - dw) / 2 + offX, (height - dh) / 2 + offY,
                        (width + dw) / 2 + offX, (height + dh) / 2 + offY)
        canvas.drawBitmap(bmp, null, dst, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        gestures.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y }
            MotionEvent.ACTION_MOVE -> {
                if (!scaler.isInProgress && e.pointerCount == 1 && scale > 1f) {
                    offX += e.x - lastX; offY += e.y - lastY; invalidate()
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> performClick()
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

package com.bishalaryal.xscanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Page annotation (v0.6.0), our own implementation: draw / erase
 * (cover brush) strokes, placed signature and text items that can be
 * dragged and resized, all previewed over the page and flattened into
 * the page bitmap only on Apply. Coordinates are normalized to the
 * page image (0..1) so flattening is resolution-independent and the
 * page dimensions never change. Cancel/undo happen before Apply.
 */
class AnnotateView(ctx: Context, private val page: Bitmap,
                   private val accent: Int) : View(ctx) {
    data class Stroke(val pts: MutableList<FloatArray>, val color: Int,
                      val widthFrac: Float, val erase: Boolean)
    data class Placed(val kind: String, var cx: Float, var cy: Float,
                      var wFrac: Float, val bitmap: Bitmap? = null,
                      val text: String = "", val color: Int = Color.BLACK,
                      val textFrac: Float = 0.045f)

    var tool = "Draw"            // Draw | Erase | Sign | Text
    var penColor: Int = Color.parseColor("#111113")
    var penWidthFrac = 0.006f    // of page width
    val strokes = mutableListOf<Stroke>()
    val items = mutableListOf<Placed>()
    private val undoStack = mutableListOf<Any>()  // Stroke or Placed
    private var current: Stroke? = null
    private var dragItem: Placed? = null
    private var resizing = false
    private val density = resources.displayMetrics.density

    fun addItem(item: Placed) { items.add(item); undoStack.add(item); invalidate() }
    fun undo() {
        val last = undoStack.removeLastOrNull() ?: return
        when (last) {
            is Stroke -> strokes.remove(last)
            is Placed -> items.remove(last)
        }
        invalidate()
    }
    fun hasMarks() = strokes.isNotEmpty() || items.isNotEmpty()

    private fun imgRect(): RectF {
        val scale = min(width.toFloat() / page.width, height.toFloat() / page.height)
        val dw = page.width * scale; val dh = page.height * scale
        return RectF((width - dw) / 2, (height - dh) / 2,
            (width + dw) / 2, (height + dh) / 2)
    }
    private fun itemRect(item: Placed, r: RectF): RectF {
        val wPx = item.wFrac * r.width()
        val hPx = when {
            item.bitmap != null -> wPx * item.bitmap.height / max(1, item.bitmap.width)
            else -> item.textFrac * r.height() * 1.5f
        }
        val cx = r.left + item.cx * r.width(); val cy = r.top + item.cy * r.height()
        return RectF(cx - wPx / 2, cy - hPx / 2, cx + wPx / 2, cy + hPx / 2)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = imgRect()
        canvas.drawBitmap(page, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
        drawMarks(canvas, r)
        // Selection outline + resize handle on the newest placed item.
        items.lastOrNull()?.let { item ->
            val ir = itemRect(item, r)
            canvas.drawRect(ir, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent; style = Paint.Style.STROKE
                strokeWidth = 1.6f * density })
            canvas.drawCircle(ir.right, ir.bottom, 9f * density,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
            canvas.drawCircle(ir.right, ir.bottom, 4f * density,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        }
    }

    private fun drawMarks(canvas: Canvas, r: RectF) {
        for (s in strokes) {
            if (s.pts.isEmpty()) continue
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (s.erase) Color.WHITE else s.color
                style = Paint.Style.STROKE
                strokeWidth = max(1f, s.widthFrac * r.width())
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }
            val path = Path()
            s.pts.forEachIndexed { i, p ->
                val x = r.left + p[0] * r.width(); val y = r.top + p[1] * r.height()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (s.pts.size == 1) {
                val p = s.pts[0]
                canvas.drawCircle(r.left + p[0] * r.width(),
                    r.top + p[1] * r.height(), paint.strokeWidth / 2, paint)
            } else canvas.drawPath(path, paint)
        }
        for (item in items) {
            val ir = itemRect(item, r)
            if (item.bitmap != null) {
                canvas.drawBitmap(item.bitmap, null, ir,
                    Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = item.color
                    textSize = max(8f, item.textFrac * r.height())
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(item.text, ir.centerX(),
                    ir.centerY() + paint.textSize * 0.35f, paint)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = imgRect()
        val nx = ((e.x - r.left) / max(1f, r.width())).coerceIn(0f, 1f)
        val ny = ((e.y - r.top) / max(1f, r.height())).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val last = items.lastOrNull()
                if (last != null && (tool == "Sign" || tool == "Text")) {
                    val ir = itemRect(last, r)
                    if (hypot(e.x - ir.right, e.y - ir.bottom) < 34f * density) {
                        dragItem = last; resizing = true; return true
                    }
                    if (ir.contains(e.x, e.y)) {
                        dragItem = last; resizing = false; return true
                    }
                }
                if (tool == "Draw" || tool == "Erase") {
                    val s = Stroke(mutableListOf(floatArrayOf(nx, ny)), penColor,
                        if (tool == "Erase") penWidthFrac * 6f else penWidthFrac,
                        tool == "Erase")
                    strokes.add(s); undoStack.add(s); current = s; invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val item = dragItem
                if (item != null) {
                    if (resizing) {
                        val cxPx = r.left + item.cx * r.width()
                        item.wFrac = ((e.x - cxPx) * 2f / max(1f, r.width()))
                            .coerceIn(0.06f, 0.98f)
                    } else {
                        item.cx = nx.coerceIn(0.03f, 0.97f)
                        item.cy = ny.coerceIn(0.03f, 0.97f)
                    }
                    invalidate(); return true
                }
                current?.let { it.pts.add(floatArrayOf(nx, ny)); invalidate() }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current = null; dragItem = null; resizing = false
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick(); return true
            }
        }
        return super.onTouchEvent(e)
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    /** Flatten marks into a copy of the page at its exact dimensions. */
    fun flatten(): Bitmap {
        val out = Bitmap.createBitmap(page.width, page.height,
            Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(page, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        drawMarks(canvas, RectF(0f, 0f, page.width.toFloat(), page.height.toFloat()))
        return out
    }
}

/** Signature pad: freehand ink on transparency, clear + reuse. */
class SignaturePadView(ctx: Context, private val ink: Int) : View(ctx) {
    private val strokes = mutableListOf<MutableList<FloatArray>>()
    private var current: MutableList<FloatArray>? = null
    private val density = resources.displayMetrics.density
    val isEmpty get() = strokes.all { it.isEmpty() }

    fun clearPad() { strokes.clear(); current = null; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.WHITE)
        val guide = Paint().apply { color = Color.parseColor("#D8D8DC")
            strokeWidth = 1.4f * density }
        canvas.drawLine(width * 0.06f, height * 0.78f,
            width * 0.94f, height * 0.78f, guide)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            if (s.isEmpty()) continue
            val path = Path()
            s.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(p[0] * width, p[1] * height)
                else path.lineTo(p[0] * width, p[1] * height)
            }
            if (s.size == 1) canvas.drawCircle(s[0][0] * width,
                s[0][1] * height, paint.strokeWidth / 2, paint)
            else canvas.drawPath(path, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val nx = (e.x / max(1, width)).coerceIn(0f, 1f)
        val ny = (e.y / max(1, height)).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                current = mutableListOf(floatArrayOf(nx, ny))
                strokes.add(current!!); invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                current?.add(floatArrayOf(nx, ny)); invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current = null
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick(); return true
            }
        }
        return super.onTouchEvent(e)
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    /** Transparent-background signature bitmap for placing/saving. */
    fun toBitmap(w: Int = 1000, h: Int = 400): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; style = Paint.Style.STROKE
            strokeWidth = max(3f, w * 0.006f)
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            if (s.isEmpty()) continue
            val path = Path()
            s.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(p[0] * w, p[1] * h)
                else path.lineTo(p[0] * w, p[1] * h)
            }
            if (s.size == 1) canvas.drawCircle(s[0][0] * w, s[0][1] * h,
                paint.strokeWidth / 2, paint)
            else canvas.drawPath(path, paint)
        }
        return out
    }
}

object Annotate {
    /** Diagonal watermark flattened into a copy; page dims unchanged. */
    fun watermark(page: Bitmap, text: String, opacity: Float): Bitmap {
        val out = Bitmap.createBitmap(page.width, page.height,
            Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(page, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        if (text.isBlank()) return out
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111113")
            alpha = (opacity.coerceIn(0.05f, 0.9f) * 255).toInt()
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        // Fit the text across ~85% of the page diagonal width.
        paint.textSize = page.width * 0.14f
        val measured = paint.measureText(text)
        if (measured > 0) paint.textSize =
            paint.textSize * (page.width * 0.85f / measured)
        paint.textSize = paint.textSize.coerceIn(18f, page.width * 0.22f)
        canvas.save()
        canvas.translate(page.width / 2f, page.height / 2f)
        canvas.rotate(-32f)
        val step = paint.textSize * 3.2f
        var y = -step
        while (y <= step * 1.01f) {
            canvas.drawText(text, 0f, y + paint.textSize * 0.35f, paint)
            y += step
        }
        canvas.restore()
        return out
    }
}

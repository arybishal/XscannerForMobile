package com.bishalaryal.xscanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Android glue for camera scan: EXIF-correct decode, corner detection
 * on a downscaled copy, perspective warp + filter into a session page.
 * All heavy pixel work lives in DocProcess (pure Kotlin, JVM-tested).
 */
object CameraScan {
    fun captureDir(ctx: Context): File =
        File(ctx.cacheDir, "capture").apply { mkdirs() }

    /** Delete stale capture temp files (never session pages). */
    fun cleanupCaptures(ctx: Context, keep: File? = null) {
        try {
            captureDir(ctx).listFiles()?.forEach {
                if (keep == null || it.absolutePath != keep.absolutePath) it.delete()
            }
        } catch (_: Throwable) { /* hygiene only */ }
    }

    private fun exifOrientation(ctx: Context, file: File?, uri: Uri?): Int = try {
        when {
            file != null -> ExifInterface(file.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL)
            uri != null -> ctx.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            else -> ExifInterface.ORIENTATION_NORMAL
        }
    } catch (_: Throwable) { ExifInterface.ORIENTATION_NORMAL }

    /**
     * Decode a photo with EXIF rotation baked in, sampled so the long
     * edge is about [maxDim]. Returns null on corrupt/too-large input.
     * Retries at half size on OOM instead of crashing.
     */
    fun decodeOriented(ctx: Context, file: File?, uri: Uri?, maxDim: Int): Bitmap? {
        var cap = maxDim.coerceIn(200, 6000)
        repeat(3) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                when {
                    file != null -> BitmapFactory.decodeFile(file.absolutePath, bounds)
                    uri != null -> ctx.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds) }
                    else -> return null
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= cap)
                    sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                var bmp = when {
                    file != null -> BitmapFactory.decodeFile(file.absolutePath, opts)
                    else -> ctx.contentResolver.openInputStream(uri!!)?.use {
                        BitmapFactory.decodeStream(it, null, opts) }
                } ?: return null
                // Exact cap after sampling (sample steps are powers of 2).
                val (tw, th) = DocProcess.scaledDims(bmp.width, bmp.height, cap)
                if (tw != bmp.width || th != bmp.height) {
                    val scaled = Bitmap.createScaledBitmap(bmp, tw, th, true)
                    if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
                }
                val (deg, flip) = DocProcess.exifTransform(
                    exifOrientation(ctx, file, uri))
                if (deg != 0 || flip) {
                    val m = Matrix()
                    if (flip) m.postScale(-1f, 1f)
                    if (deg != 0) m.postRotate(deg.toFloat())
                    val rotated = Bitmap.createBitmap(bmp, 0, 0,
                        bmp.width, bmp.height, m, true)
                    if (rotated !== bmp) { bmp.recycle(); bmp = rotated }
                }
                return bmp
            } catch (_: OutOfMemoryError) {
                System.gc(); cap /= 2
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    /** Copy a picked image URI into a private temp file (EXIF kept). */
    fun copyToCapture(ctx: Context, uri: Uri): File? { return try {
        val out = File(captureDir(ctx),
            "import_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}.jpg")
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { input.copyTo(it) }
        } ?: return null
        if (out.length() == 0L) { out.delete(); null } else out
    } catch (_: Throwable) { null } }

    private fun pixelsOf(bmp: Bitmap): IntArray {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return px
    }
    private fun bitmapOf(px: IntArray, w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)

    /** Auto-detect document corners on a preview; null = use defaults. */
    fun detectCorners(preview: Bitmap): FloatArray? = try {
        val (w, h) = DocProcess.scaledDims(preview.width, preview.height, 480)
        val small = if (w == preview.width && h == preview.height) preview
            else Bitmap.createScaledBitmap(preview, w, h, true)
        try {
            DocProcess.detectQuad(
                DocProcess.toGray(pixelsOf(small)), small.width, small.height)
        } finally { if (small !== preview) small.recycle() }
    } catch (_: Throwable) { null }

    /**
     * Warp + filter a preview bitmap for the Filter screen (small, fast).
     * Long edge capped at [maxDim]; page aspect from [pageSize].
     */
    fun previewProcessed(preview: Bitmap, corners: FloatArray, filter: String,
                         pageSize: String, maxDim: Int = 900): Bitmap? = try {
        val (ow, oh) = DocProcess.outputDims(
            corners, preview.width, preview.height, pageSize, maxDim)
        val warped = DocProcess.warp(
            pixelsOf(preview), preview.width, preview.height, corners, ow, oh)
        bitmapOf(DocProcess.applyFilter(warped, ow, oh, filter), ow, oh)
    } catch (_: Throwable) { null }

    /**
     * Final page: decode the original at quality resolution, warp to
     * the page aspect, apply the filter, save as a session page JPEG
     * (atomic write). Quality controls stored resolution + JPEG quality.
     */
    /** Auto page (batch / ID mode): detect corners, warp, filter. */
    fun processAutoToPage(ctx: Context, src: File, filter: String,
                          quality: String, pageSize: String,
                          source: String): PageItem? {
        val preview = decodeOriented(ctx, src, null, 1400)
        val corners = preview?.let { detectCorners(it) }
            ?: DocProcess.defaultCorners()
        preview?.recycle()
        return processToPage(ctx, src, corners, filter, quality, pageSize, source)
    }

    /** Compose ID front+back page files onto one A4 portrait page. */
    fun composeIdCard(ctx: Context, front: PageItem, back: PageItem,
                      quality: String): PageItem? {
        val fb = Store.renderPage(front, 1600) ?: return null
        val bb = Store.renderPage(back, 1600) ?: run { fb.recycle(); return null }
        return try {
            val w = 1654; val h = 2339  // A4 at 200dpi
            val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(canvasBmp); canvas.drawColor(Color.WHITE)
            val rects = DocProcess.idCardLayout()
            listOf(fb, bb).forEachIndexed { i, bmp ->
                val r = rects[i]
                val dst = android.graphics.RectF(r[0] * w, r[1] * h, r[2] * w, r[3] * h)
                canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
                val border = Paint().apply { color = Color.parseColor("#D8D8DC")
                    style = Paint.Style.STROKE; strokeWidth = 2f }
                canvas.drawRect(dst, border)
            }
            val label = Paint().apply { color = Color.parseColor("#6E6E73")
                textSize = 34f; isAntiAlias = true }
            canvas.drawText("Front", rects[0][0] * w, rects[0][1] * h - 18f, label)
            canvas.drawText("Back", rects[1][0] * w, rects[1][1] * h - 18f, label)
            Store.addBitmapPage(ctx, canvasBmp, quality, "Camera")
                .also { canvasBmp.recycle() }
        } catch (_: Throwable) { null } finally { fb.recycle(); bb.recycle() }
    }


    /** Warp+filter an in-memory bitmap into a session page. */
    fun bitmapToPage(ctx: Context, bmp: Bitmap, corners: FloatArray,
                     filter: String, quality: String, pageSize: String,
                     source: String): PageItem? = try {
        val (ow, oh) = DocProcess.outputDims(corners, bmp.width, bmp.height,
            pageSize, Store.qualityMaxDim(quality))
        val warped = DocProcess.warp(pixelsOf(bmp), bmp.width, bmp.height,
            corners, ow, oh)
        val out = bitmapOf(DocProcess.applyFilter(warped, ow, oh, filter), ow, oh)
        try { Store.addBitmapPage(ctx, out, quality, source) }
        finally { out.recycle() }
    } catch (_: Throwable) { null }

    /**
     * Book mode: one spread photo -> left and right pages. The centre
     * gutter strip is trimmed, then each half goes through the normal
     * edge-detect + corners + filter pipeline (auto corners; if a half
     * has no clear edges the full half is used, never a dead end).
     */
    fun processBookToPages(ctx: Context, src: File, filter: String,
                           quality: String, pageSize: String): List<PageItem> {
        val bmp = decodeOriented(ctx, src, null, Store.qualityMaxDim(quality))
            ?: return emptyList()
        try {
            val rects = DocProcess.bookRects(bmp.width, bmp.height)
            val out = mutableListOf<PageItem>()
            for (rect in rects) {
                val half = Bitmap.createBitmap(bmp, rect[0], rect[1],
                    rect[2] - rect[0], rect[3] - rect[1])
                try {
                    val corners = detectCorners(half)
                        ?: floatArrayOf(0.01f, 0.01f, 0.99f, 0.01f,
                            0.99f, 0.99f, 0.01f, 0.99f)
                    bitmapToPage(ctx, half, corners, filter, quality,
                        pageSize, "Camera")?.let { out.add(it) }
                } finally { if (half !== bmp) half.recycle() }
            }
            return out
        } catch (_: Throwable) { return emptyList() }
        finally { bmp.recycle() }
    }

    fun processToPage(ctx: Context, src: File, corners: FloatArray,
                      filter: String, quality: String, pageSize: String,
                      source: String): PageItem? {
        val maxDim = Store.qualityMaxDim(quality)
        val bmp = decodeOriented(ctx, src, null, maxDim) ?: return null
        try {
            val (ow, oh) = DocProcess.outputDims(
                corners, bmp.width, bmp.height, pageSize, maxDim)
            val warped = DocProcess.warp(
                pixelsOf(bmp), bmp.width, bmp.height, corners, ow, oh)
            val filtered = DocProcess.applyFilter(warped, ow, oh, filter)
            val out = bitmapOf(filtered, ow, oh)
            try {
                return Store.addBitmapPage(ctx, out, quality, source)
            } finally { out.recycle() }
        } catch (_: Throwable) {
            return null
        } finally { bmp.recycle() }
    }
}

/**
 * Photo with a draggable blue quad (approved mockup): 4 corner dots,
 * manual drag always works. Corners normalized 0..1, TL/TR/BR/BL.
 */
class CornerView(
    ctx: Context,
    private val accent: Int,
    initial: FloatArray,
    private val onChange: (FloatArray) -> Unit
) : View(ctx) {
    var bitmap: Bitmap? = null
        set(v) { field = v; invalidate() }
    val corners: FloatArray = initial.copyOf(8)
    private var dragIndex = -1
    private var grabDX = 0f; private var grabDY = 0f // finger-to-corner offset
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val quadPath = android.graphics.Path()
    private val density = resources.displayMetrics.density
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent; style = Paint.Style.STROKE
        strokeWidth = 2.5f * density; strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent; style = Paint.Style.FILL; alpha = 36
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.FILL
    }
    private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent; style = Paint.Style.STROKE; strokeWidth = 3f * density
    }

    /** Display rect of the bitmap (fit-center inside the view). */
    private fun imageRect(): FloatArray {
        val bmp = bitmap ?: return floatArrayOf(0f, 0f, width.toFloat(), height.toFloat())
        val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val dw = bmp.width * scale; val dh = bmp.height * scale
        val l = (width - dw) / 2f; val t = (height - dh) / 2f
        return floatArrayOf(l, t, l + dw, t + dh)
    }
    private fun pointPx(i: Int, r: FloatArray): Pair<Float, Float> =
        (r[0] + corners[i * 2] * (r[2] - r[0])) to
            (r[1] + corners[i * 2 + 1] * (r[3] - r[1]))

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap?.takeUnless { it.isRecycled } ?: return
        val r = imageRect()
        canvas.drawBitmap(bmp, null,
            android.graphics.RectF(r[0], r[1], r[2], r[3]), imgPaint)
        val path = quadPath; path.reset()
        for (i in 0 until 4) {
            val (x, y) = pointPx(i, r)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, linePaint)
        val dotR = 11f * density
        for (i in 0 until 4) {
            val (x, y) = pointPx(i, r)
            canvas.drawCircle(x, y, dotR, dotFill)
            canvas.drawCircle(x, y, dotR, dotStroke)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = imageRect()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1; var bestD = 56f * density
                for (i in 0 until 4) {
                    val (x, y) = pointPx(i, r)
                    val d = kotlin.math.hypot(e.x - x, e.y - y)
                    if (d < bestD) { bestD = d; best = i }
                }
                dragIndex = best
                if (best >= 0) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    // Keep the grab offset: corner must NOT snap to the
                    // finger centre on touch-down (that jump read as jitter).
                    val (cx, cy) = pointPx(best, r)
                    grabDX = cx - e.x; grabDY = cy - e.y
                }
                return best >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragIndex >= 0) { moveCorner(e, r); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragIndex >= 0) {
                    dragIndex = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    performClick(); return true
                }
            }
        }
        return super.onTouchEvent(e)
    }
    private fun moveCorner(e: MotionEvent, r: FloatArray) {
        val nx = ((e.x + grabDX - r[0]) / max(1f, r[2] - r[0])).coerceIn(0f, 1f)
        val ny = ((e.y + grabDY - r[1]) / max(1f, r[3] - r[1])).coerceIn(0f, 1f)
        corners[dragIndex * 2] = nx; corners[dragIndex * 2 + 1] = ny
        invalidate(); onChange(corners)
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

package com.bishalaryal.xscanner

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class PageItem(
    var id: String,
    var file: String,
    var rotation: Int = 0,          // 0/90/180/270
    var cropL: Float = 0f, var cropT: Float = 0f,
    var cropR: Float = 0f, var cropB: Float = 0f,   // fractions 0..0.45
    var brightness: Int = 0,        // -100..100
    var contrast: Int = 0,          // -100..100
    var grayscale: Boolean = false,
    var deskew: Float = 0f,         // fine straighten angle, degrees -10..10
    var scale: Float = 1f           // resize/output scale 0.5..1.5
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("file", file); put("rotation", rotation)
        put("cropL", cropL.toDouble()); put("cropT", cropT.toDouble())
        put("cropR", cropR.toDouble()); put("cropB", cropB.toDouble())
        put("brightness", brightness); put("contrast", contrast); put("grayscale", grayscale)
        put("deskew", deskew.toDouble()); put("scale", scale.toDouble())
    }
    companion object {
        fun fromJson(o: JSONObject) = PageItem(
            o.optString("id"), o.optString("file"), o.optInt("rotation"),
            o.optDouble("cropL").toFloat(), o.optDouble("cropT").toFloat(),
            o.optDouble("cropR").toFloat(), o.optDouble("cropB").toFloat(),
            o.optInt("brightness"), o.optInt("contrast"), o.optBoolean("grayscale"),
            o.optDouble("deskew").toFloat(), o.optDouble("scale", 1.0).toFloat())
    }
}

object Store {
    fun sessionDir(ctx: Context): File = File(ctx.filesDir, "session").apply { mkdirs() }
    fun exportDir(ctx: Context): File = File(ctx.filesDir, "exports").apply { mkdirs() }

    fun saveSession(ctx: Context, pages: List<PageItem>) {
        val arr = JSONArray(); pages.forEach { arr.put(it.toJson()) }
        File(ctx.filesDir, "session.json").writeText(arr.toString())
    }
    fun loadSession(ctx: Context): MutableList<PageItem> {
        val f = File(ctx.filesDir, "session.json")
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText()); val out = mutableListOf<PageItem>()
            for (i in 0 until arr.length()) {
                val p = PageItem.fromJson(arr.getJSONObject(i))
                if (File(p.file).exists()) out.add(p)
            }
            out
        } catch (_: Exception) { mutableListOf() }
    }

    fun addPageBytes(ctx: Context, bytes: ByteArray, contentType: String): PageItem {
        val id = System.currentTimeMillis().toString() + "_" + (Math.random() * 10000).toInt()
        val ct = contentType.lowercase()
        val outFile: File
        if ("pdf" in ct) {
            // Render first PDF page to JPEG so it can be edited like other pages.
            val tmp = File(sessionDir(ctx), "tmp_$id.pdf"); tmp.writeBytes(bytes)
            val bmp = renderPdfFirstPage(tmp)
            tmp.delete()
            outFile = File(sessionDir(ctx), "page_$id.jpg")
            FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bmp.recycle()
        } else {
            val ext = if ("png" in ct) "png" else "jpg"
            outFile = File(sessionDir(ctx), "page_$id.$ext")
            outFile.writeBytes(bytes)
        }
        return PageItem(id, outFile.absolutePath)
    }

    fun addImported(ctx: Context, uri: Uri): PageItem? {
        val id = System.currentTimeMillis().toString() + "_" + (Math.random() * 10000).toInt()
        val out = File(sessionDir(ctx), "page_$id.jpg")
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                val bmp = BitmapFactory.decodeStream(input) ?: return null
                FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            } ?: return null
            PageItem(id, out.absolutePath)
        } catch (_: Exception) { null }
    }

    private fun renderPdfFirstPage(pdf: File): Bitmap {
        val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(fd)
        val page = renderer.openPage(0)
        val scale = 2480f / max(1, page.width)
        val bmp = Bitmap.createBitmap(2480, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        page.close(); renderer.close(); fd.close()
        return bmp
    }

    /** Decode with edits applied. maxDim caps memory for previews and export. */
    fun renderPage(p: PageItem, maxDim: Int, ignoreCrop: Boolean = false): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(p.file, opts)
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / (sample * 2) >= maxDim) sample *= 2
        var bmp = BitmapFactory.decodeFile(p.file, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        // crop
        val cl = if (ignoreCrop) 0f else p.cropL; val ct = if (ignoreCrop) 0f else p.cropT
        val cr = if (ignoreCrop) 0f else p.cropR; val cb = if (ignoreCrop) 0f else p.cropB
        val l = (bmp.width * cl).toInt(); val t = (bmp.height * ct).toInt()
        val w = (bmp.width * (1 - cl - cr)).toInt().coerceAtLeast(1)
        val h = (bmp.height * (1 - ct - cb)).toInt().coerceAtLeast(1)
        if (l > 0 || t > 0 || w < bmp.width || h < bmp.height) {
            val c = Bitmap.createBitmap(bmp, l.coerceIn(0, bmp.width - 1), t.coerceIn(0, bmp.height - 1),
                min(w, bmp.width - l), min(h, bmp.height - t))
            if (c !== bmp) { bmp.recycle(); bmp = c }
        }
        // rotate (90-degree steps) + deskew (fine straighten angle), flattened on white
        val angle = p.rotation + p.deskew
        if (angle % 360f != 0f) {
            val m = Matrix().apply { postRotate(angle) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) {
                val flat = Bitmap.createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888)
                val fc = Canvas(flat); fc.drawColor(Color.WHITE); fc.drawBitmap(r, 0f, 0f, null)
                bmp.recycle(); r.recycle(); bmp = flat
            }
        }
        // brightness / contrast / grayscale
        if (p.brightness != 0 || p.contrast != 0 || p.grayscale) {
            val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val cm = ColorMatrix()
            if (p.grayscale) cm.setSaturation(0f)
            val cScale = 1f + p.contrast / 100f
            val translate = (-0.5f * cScale + 0.5f + p.brightness / 255f) * 255f
            val bc = ColorMatrix(floatArrayOf(
                cScale, 0f, 0f, 0f, translate,
                0f, cScale, 0f, 0f, translate,
                0f, 0f, cScale, 0f, translate,
                0f, 0f, 0f, 1f, 0f))
            cm.postConcat(bc)
            canvas.drawBitmap(bmp, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
            bmp.recycle(); bmp = out
        }
        // resize / output scale (skipped for the crop editor's base image)
        if (!ignoreCrop && p.scale != 1f) {
            val sw = (bmp.width * p.scale).toInt().coerceAtLeast(1)
            val sh = (bmp.height * p.scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bmp, sw, sh, true)
            if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
        }
        return bmp
    }

    fun exportPdf(ctx: Context, pages: List<PageItem>, name: String): File {
        val doc = PdfDocument()
        pages.forEachIndexed { i, p ->
            val bmp = renderPage(p, 3500) ?: return@forEachIndexed
            val landscape = bmp.width > bmp.height
            val pw = if (landscape) 842 else 595
            val ph = if (landscape) 595 else 842
            val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
            page.canvas.drawColor(Color.WHITE)
            val scale = min(pw.toFloat() / bmp.width, ph.toFloat() / bmp.height) * p.scale
            val dw = bmp.width * scale; val dh = bmp.height * scale
            val dst = RectF((pw - dw) / 2, (ph - dh) / 2, (pw + dw) / 2, (ph + dh) / 2)
            page.canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(page)
            bmp.recycle()
        }
        val out = File(exportDir(ctx), name)
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
        return out
    }

    fun exportImages(ctx: Context, pages: List<PageItem>, base: String, png: Boolean): List<File> {
        val files = mutableListOf<File>()
        pages.forEachIndexed { i, p ->
            val bmp = renderPage(p, 4500) ?: return@forEachIndexed
            val out = File(exportDir(ctx), "${base}_page${i + 1}.${if (png) "png" else "jpg"}")
            FileOutputStream(out).use {
                bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
            }
            bmp.recycle(); files.add(out)
        }
        return files
    }

    /** Copy to public Downloads (MediaStore on Android 10+, app folder before). Returns display path. */
    fun saveToDownloads(ctx: Context, src: File, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, src.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Xscanner")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Could not create file in Downloads")
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            } ?: throw Exception("Could not write to Downloads")
            return "Downloads/Xscanner/${src.name}"
        }
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Xscanner").apply { mkdirs() }
        val dst = File(dir, src.name); src.copyTo(dst, overwrite = true)
        return dst.absolutePath
    }

    // ---- history ----
    data class HistoryEntry(val time: Long, val scanner: String, val pages: Int,
                            val format: String, val file: String)
    fun addHistory(ctx: Context, e: HistoryEntry) {
        val list = loadHistory(ctx).toMutableList(); list.add(0, e)
        val arr = JSONArray()
        list.take(100).forEach {
            arr.put(JSONObject().apply {
                put("time", it.time); put("scanner", it.scanner); put("pages", it.pages)
                put("format", it.format); put("file", it.file)
            })
        }
        File(ctx.filesDir, "history.json").writeText(arr.toString())
    }
    fun loadHistory(ctx: Context): List<HistoryEntry> {
        val f = File(ctx.filesDir, "history.json"); if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText()); val out = mutableListOf<HistoryEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(HistoryEntry(o.optLong("time"), o.optString("scanner"),
                    o.optInt("pages"), o.optString("format"), o.optString("file")))
            }
            out
        } catch (_: Exception) { emptyList() }
    }
    fun clearHistory(ctx: Context) { File(ctx.filesDir, "history.json").delete() }
    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    fun humanTime(t: Long): String = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US).format(Date(t))
}

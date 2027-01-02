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
import java.io.ByteArrayOutputStream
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
    var scale: Float = 1f,          // resize/output scale 0.5..1.5
    var source: String = ""         // "" printer | Camera | Gallery (v0.4.0)
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("file", file); put("rotation", rotation)
        put("cropL", cropL.toDouble()); put("cropT", cropT.toDouble())
        put("cropR", cropR.toDouble()); put("cropB", cropB.toDouble())
        put("brightness", brightness); put("contrast", contrast); put("grayscale", grayscale)
        put("deskew", deskew.toDouble()); put("scale", scale.toDouble())
        put("source", source)
    }
    companion object {
        fun fromJson(o: JSONObject) = PageItem(
            o.optString("id"), o.optString("file"), o.optInt("rotation"),
            o.optDouble("cropL").toFloat(), o.optDouble("cropT").toFloat(),
            o.optDouble("cropR").toFloat(), o.optDouble("cropB").toFloat(),
            o.optInt("brightness"), o.optInt("contrast"), o.optBoolean("grayscale"),
            o.optDouble("deskew").toFloat(), o.optDouble("scale", 1.0).toFloat(),
            o.optString("source"))
    }
}

object Store {
    fun sessionDir(ctx: Context): File = File(ctx.filesDir, "session").apply { mkdirs() }
    fun exportDir(ctx: Context): File = File(ctx.filesDir, "exports").apply { mkdirs() }

    /** Atomic write: tmp file + fsync + rename, so a crash/power loss
     *  mid-write can never corrupt the previous good draft. */
    fun atomicWrite(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync()
        }
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }
    @Synchronized fun saveSession(ctx: Context, pages: List<PageItem>) {
        val arr = JSONArray(); pages.forEach { arr.put(it.toJson()) }
        atomicWrite(File(ctx.filesDir, "session.json"), arr.toString())
    }
    /** Hygiene: stale temp/share copies and unreferenced old exports.
     *  Never touches current draft pages or history-referenced files. */
    fun cleanupTemp(ctx: Context) {
        try {
            val now = System.currentTimeMillis()
            sessionDir(ctx).listFiles()?.forEach {
                if (it.name.startsWith("tmp_") || it.name.endsWith(".tmp")) it.delete() }
            File(ctx.cacheDir, "shared").listFiles()?.forEach {
                if (now - it.lastModified() > 24L * 3600 * 1000) it.delete() }
            val keep = loadHistory(ctx).map { File(it.file).name }.toSet()
            exportDir(ctx).listFiles()?.forEach {
                if (it.name !in keep && now - it.lastModified() > 7L * 24 * 3600 * 1000)
                    it.delete() }
            listOf("session.json.tmp", "history.json.tmp").forEach {
                File(ctx.filesDir, it).delete() }
        } catch (_: Throwable) { /* cleanup must never block launch */ }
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
            val tmp = File(sessionDir(ctx), "tmp_$id.pdf")
            try {
                tmp.writeBytes(bytes)
                val bmp = renderPdfFirstPage(tmp)
                outFile = File(sessionDir(ctx), "page_$id.jpg")
                val part = File(sessionDir(ctx), "page_$id.jpg.tmp")
                FileOutputStream(part).use {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, it); it.fd.sync() }
                bmp.recycle()
                if (!part.renameTo(outFile)) { part.copyTo(outFile, true); part.delete() }
            } finally { tmp.delete() }
        } else {
            val ext = if ("png" in ct) "png" else "jpg"
            outFile = File(sessionDir(ctx), "page_$id.$ext")
            val part = File(sessionDir(ctx), "page_$id.$ext.tmp")
            FileOutputStream(part).use { it.write(bytes); it.flush(); it.fd.sync() }
            if (!part.renameTo(outFile)) { part.copyTo(outFile, true); part.delete() }
        }
        return PageItem(id, outFile.absolutePath)
    }

    /** Save an already-processed bitmap (camera scan) as a session page. */
    fun addBitmapPage(ctx: Context, bmp: Bitmap, quality: String,
                      source: String): PageItem {
        val id = System.currentTimeMillis().toString() + "_" + (Math.random() * 10000).toInt()
        val outFile = File(sessionDir(ctx), "page_$id.jpg")
        val part = File(sessionDir(ctx), "page_$id.jpg.tmp")
        FileOutputStream(part).use {
            bmp.compress(Bitmap.CompressFormat.JPEG, qualityJpeg(quality), it)
            it.fd.sync()
        }
        if (!part.renameTo(outFile)) { part.copyTo(outFile, true); part.delete() }
        return PageItem(id, outFile.absolutePath, source = source)
    }

    /** Import every page (capped) of a picked PDF as session pages. */
    fun importPdfPages(ctx: Context, uri: Uri, cap: Int = 50): List<PageItem> {
        val tmp = File(sessionDir(ctx), "tmp_import_${System.currentTimeMillis()}.pdf")
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { input.copyTo(it) } } ?: return emptyList()
            if (tmp.length() == 0L) return emptyList()
            val fd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(fd)
            try {
                val count = DocProcess.pdfImportCount(renderer.pageCount, cap)
                val out = mutableListOf<PageItem>()
                for (i in 0 until count) {
                    val page = renderer.openPage(i)
                    try {
                        val scale = min(2000f / max(1, page.width),
                            2800f / max(1, page.height))
                        val w = (page.width * scale).toInt().coerceIn(1, 2000)
                        val h = (page.height * scale).toInt().coerceIn(1, 2800)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out.add(addBitmapPage(ctx, bmp, "Balanced", "Import"))
                        bmp.recycle()
                    } finally { page.close() }
                }
                out
            } finally { renderer.close(); fd.close() }
        } catch (_: Throwable) { emptyList() } finally { tmp.delete() }
    }

    fun addImported(ctx: Context, uri: Uri): PageItem? {
        // EXIF rotation baked in (camera photos are often stored sideways),
        // sampled decode so a full-res photo cannot OOM the app.
        val bmp = CameraScan.decodeOriented(ctx, null, uri, 3500) ?: return null
        return try {
            addBitmapPage(ctx, bmp, "High", "Gallery")
        } catch (_: Throwable) { null } finally { bmp.recycle() }
    }

    private fun renderPdfFirstPage(pdf: File): Bitmap {
        val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(fd)
        try {
            val page = renderer.openPage(0)
            try {
                val scale = min(2480f / max(1, page.width), 3508f / max(1, page.height))
                val w = (page.width * scale).toInt().coerceIn(1, 2480)
                val h = (page.height * scale).toInt().coerceIn(1, 3508)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bmp
            } finally { page.close() }
        } finally { renderer.close(); fd.close() }
    }

    /**
     * Decode with edits applied. maxDim caps memory for previews and export.
     * NEVER throws: a corrupt/huge page or OOM retries at half size, then
     * quarter, then returns null (placeholder) instead of closing the app.
     * applyScale=false for on-screen previews so Resize 150% cannot inflate
     * a preview bitmap; export keeps the real output scale.
     */
    fun renderPage(p: PageItem, maxDim: Int, ignoreCrop: Boolean = false,
                   applyScale: Boolean = true): Bitmap? {
        var dim = maxDim.coerceIn(64, 6000)
        repeat(3) {
            try {
                return renderPageInternal(p, dim, ignoreCrop, applyScale)
            } catch (_: OutOfMemoryError) {
                System.gc(); dim /= 2
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun renderPageInternal(p: PageItem, maxDim: Int, ignoreCrop: Boolean,
                                   applyScale: Boolean): Bitmap? {
        if (!File(p.file).exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(p.file, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / (sample * 2) >= maxDim) sample *= 2
        // Previews in RGB_565: half the memory of ARGB_8888, plenty for screen.
        val cfg = if (maxDim <= 1600) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        var bmp = BitmapFactory.decodeFile(p.file, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = cfg
        }) ?: return null
        // crop (fractions clamped so a bad saved value can never make
        // createBitmap throw with a zero/negative size)
        fun frac(v: Float) = if (v.isNaN()) 0f else v.coerceIn(0f, 0.9f)
        val cl = if (ignoreCrop) 0f else frac(p.cropL)
        val ct = if (ignoreCrop) 0f else frac(p.cropT)
        val cr = if (ignoreCrop) 0f else frac(p.cropR)
        val cb = if (ignoreCrop) 0f else frac(p.cropB)
        val l = (bmp.width * cl).toInt().coerceIn(0, bmp.width - 1)
        val t = (bmp.height * ct).toInt().coerceIn(0, bmp.height - 1)
        val w = min((bmp.width * (1 - cl - cr)).toInt(), bmp.width - l).coerceAtLeast(1)
        val h = min((bmp.height * (1 - ct - cb)).toInt(), bmp.height - t).coerceAtLeast(1)
        if (l > 0 || t > 0 || w < bmp.width || h < bmp.height) {
            val c = Bitmap.createBitmap(bmp, l, t, w, h)
            if (c !== bmp) { bmp.recycle(); bmp = c }
        }
        // rotate (90-degree steps) + deskew, flattened on white. Drawn
        // directly with a matrix: one output bitmap, not three at peak.
        val angle = p.rotation + (if (p.deskew.isNaN()) 0f else p.deskew.coerceIn(-45f, 45f))
        if (angle % 360f != 0f) {
            val m = Matrix().apply { postRotate(angle) }
            val bounds = RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
            m.mapRect(bounds)
            val ow = bounds.width().toInt().coerceAtLeast(1)
            val oh = bounds.height().toInt().coerceAtLeast(1)
            val flat = Bitmap.createBitmap(ow, oh, bmp.config ?: Bitmap.Config.ARGB_8888)
            val fc = Canvas(flat); fc.drawColor(Color.WHITE)
            val draw = Matrix(m).apply { postTranslate(-bounds.left, -bounds.top) }
            fc.drawBitmap(bmp, draw, Paint(Paint.FILTER_BITMAP_FLAG))
            bmp.recycle(); bmp = flat
        }
        // brightness / contrast / grayscale
        if (p.brightness != 0 || p.contrast != 0 || p.grayscale) {
            val out = Bitmap.createBitmap(bmp.width, bmp.height,
                bmp.config ?: Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val cm = ColorMatrix()
            if (p.grayscale) cm.setSaturation(0f)
            val cScale = 1f + p.contrast.coerceIn(-100, 100) / 100f
            val translate = (-0.5f * cScale + 0.5f +
                p.brightness.coerceIn(-100, 100) / 255f) * 255f
            val bc = ColorMatrix(floatArrayOf(
                cScale, 0f, 0f, 0f, translate,
                0f, cScale, 0f, 0f, translate,
                0f, 0f, cScale, 0f, translate,
                0f, 0f, 0f, 1f, 0f))
            cm.postConcat(bc)
            canvas.drawBitmap(bmp, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
            bmp.recycle(); bmp = out
        }
        // resize / output scale (export only; previews show it via padding)
        val scaleF = if (p.scale.isNaN()) 1f else p.scale.coerceIn(0.5f, 1.5f)
        if (applyScale && !ignoreCrop && scaleF != 1f) {
            val sw = (bmp.width * scaleF).toInt().coerceAtLeast(1)
            val sh = (bmp.height * scaleF).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bmp, sw, sh, true)
            if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
        }
        return bmp
    }

    /** Compression presets: Small / Balanced / High. */
    fun qualityMaxDim(q: String) = when (q) { "Small" -> 1600; "High" -> 3500; else -> 2500 }
    fun qualityJpeg(q: String) = when (q) { "Small" -> 70; "High" -> 95; else -> 85 }
    /** Rough pre-export estimate from source page files. */
    fun estimateBytes(pages: List<PageItem>, quality: String): Long {
        val src = pages.sumOf { File(it.file).length() }
        val factor = when (quality) { "Small" -> 0.35; "High" -> 1.1; else -> 0.65 }
        return (src * factor).toLong() + 20_000L
    }
    fun humanSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    }
    fun exportPdf(ctx: Context, pages: List<PageItem>, name: String,
                  quality: String = "Balanced",
                  pageWidth300: Int = 2480, pageHeight300: Int = 3508): File {
        val doc = PdfDocument()
        pages.forEachIndexed { i, p ->
            val bmp = renderPage(p, qualityMaxDim(quality)) ?: return@forEachIndexed
            // PDF page size follows the scan size (1/300" -> points),
            // swapped when the page image is landscape.
            var pw = (pageWidth300 * 72 / 300).coerceIn(72, 2000)
            var ph = (pageHeight300 * 72 / 300).coerceIn(72, 2000)
            if (bmp.width > bmp.height && pw < ph) { val t = pw; pw = ph; ph = t }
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

    fun exportImages(ctx: Context, pages: List<PageItem>, base: String, png: Boolean,
                     quality: String = "Balanced"): List<File> {
        val files = mutableListOf<File>()
        pages.forEachIndexed { i, p ->
            val bmp = renderPage(p, qualityMaxDim(quality) + 500) ?: return@forEachIndexed
            val out = File(exportDir(ctx), "${base}_page${i + 1}.${if (png) "png" else "jpg"}")
            FileOutputStream(out).use {
                bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    qualityJpeg(quality), it)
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
                            val format: String, val file: String, val name: String = "",
                            val folder: String = "", val tags: List<String> = emptyList())
    fun saveHistory(ctx: Context, list: List<HistoryEntry>) {
        val arr = JSONArray()
        list.take(100).forEach {
            arr.put(JSONObject().apply {
                put("time", it.time); put("scanner", it.scanner); put("pages", it.pages)
                put("format", it.format); put("file", it.file); put("name", it.name)
                put("folder", it.folder)
                put("tags", JSONArray(it.tags))
            })
        }
        atomicWrite(File(ctx.filesDir, "history.json"), arr.toString())
    }
    fun addHistory(ctx: Context, e: HistoryEntry) {
        val list = loadHistory(ctx).toMutableList(); list.add(0, e)
        saveHistory(ctx, list)
    }
    fun renameHistory(ctx: Context, entry: HistoryEntry, newName: String) {
        saveHistory(ctx, loadHistory(ctx).map {
            if (it.time == entry.time && it.file == entry.file)
                it.copy(name = newName) else it })
    }
    fun deleteHistory(ctx: Context, entry: HistoryEntry) {
        saveHistory(ctx, loadHistory(ctx).filterNot {
            it.time == entry.time && it.file == entry.file })
        val f = File(entry.file)
        // Only delete files inside our own export dir.
        if (f.parentFile?.absolutePath == exportDir(ctx).absolutePath) f.delete()
    }
    /** Small thumbnail bitmap for a history file (PDF page 1 or image). */
    fun historyThumb(entry: HistoryEntry, maxDim: Int = 240): Bitmap? {
        val f = File(entry.file); if (!f.exists()) return null
        return try {
            if (entry.format == "PDF") renderPdfFirstPage(f)
            else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, opts)
                var sample = 1
                while (max(opts.outWidth, opts.outHeight) / (sample * 2) >= maxDim) sample *= 2
                BitmapFactory.decodeFile(f.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample })
            }
        } catch (_: Throwable) { null }
    }
    fun loadHistory(ctx: Context): List<HistoryEntry> {
        val f = File(ctx.filesDir, "history.json"); if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText()); val out = mutableListOf<HistoryEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                // Old entries have no folder/tags keys: opt* defaults
                // migrate them safely to Unfiled with no tags.
                val tagArr = o.optJSONArray("tags")
                val tags = if (tagArr == null) emptyList() else
                    (0 until tagArr.length()).map { tagArr.optString(it) }
                        .filter { it.isNotBlank() }
                out.add(HistoryEntry(o.optLong("time"), o.optString("scanner"),
                    o.optInt("pages"), o.optString("format"), o.optString("file"),
                    o.optString("name"), o.optString("folder"), tags))
            }
            out
        } catch (_: Exception) { emptyList() }
    }
    fun clearHistory(ctx: Context) {
        loadHistory(ctx).forEach { e ->
            val f = File(e.file)
            if (f.parentFile?.absolutePath == exportDir(ctx).absolutePath) f.delete()
        }
        File(ctx.filesDir, "history.json").delete()
    }

    /** Replace one history entry (folder/tags/rename) in place. */
    fun updateHistory(ctx: Context, entry: HistoryEntry,
                      transform: (HistoryEntry) -> HistoryEntry) {
        saveHistory(ctx, loadHistory(ctx).map {
            if (it.time == entry.time && it.file == entry.file)
                transform(it) else it })
    }

    // ---- folders (v0.6.0) ----
    fun loadFolders(ctx: Context): List<String> {
        val f = File(ctx.filesDir, "folders.json"); if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { arr.optString(it) }
                .filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        } catch (_: Exception) { emptyList() }
    }
    fun saveFolders(ctx: Context, folders: List<String>) {
        atomicWrite(File(ctx.filesDir, "folders.json"),
            JSONArray(folders.distinctBy { it.lowercase() }).toString())
    }
    fun createFolder(ctx: Context, name: String): Boolean {
        val clean = name.trim().take(48)
        if (clean.isBlank() || clean.equals("Unfiled", true)) return false
        val folders = loadFolders(ctx)
        if (folders.any { it.equals(clean, true) }) return false
        saveFolders(ctx, folders + clean); return true
    }
    fun renameFolder(ctx: Context, old: String, new: String): Boolean {
        val clean = new.trim().take(48)
        if (clean.isBlank() || clean.equals("Unfiled", true)) return false
        val folders = loadFolders(ctx)
        if (folders.any { it.equals(clean, true) && !it.equals(old, true) })
            return false
        saveFolders(ctx, folders.map { if (it.equals(old, true)) clean else it })
        saveHistory(ctx, loadHistory(ctx).map {
            if (it.folder.equals(old, true)) it.copy(folder = clean) else it })
        return true
    }
    /** Delete a folder; its documents become Unfiled, never deleted. */
    fun deleteFolder(ctx: Context, name: String) {
        saveFolders(ctx, loadFolders(ctx).filterNot { it.equals(name, true) })
        saveHistory(ctx, loadHistory(ctx).map {
            if (it.folder.equals(name, true)) it.copy(folder = "") else it })
    }
    fun allTags(ctx: Context): List<String> =
        loadHistory(ctx).flatMap { it.tags }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

    // ---- saved signature (v0.6.0, app-private) ----
    fun saveSignature(ctx: Context, bmp: Bitmap) {
        val f = File(ctx.filesDir, "signature.png")
        val tmp = File(ctx.filesDir, "signature.png.tmp")
        FileOutputStream(tmp).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.fd.sync() }
        if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
    }
    fun loadSignature(ctx: Context): Bitmap? {
        val f = File(ctx.filesDir, "signature.png"); if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) }
            catch (_: Throwable) { null }
    }
    fun clearSignature(ctx: Context) {
        File(ctx.filesDir, "signature.png").delete()
    }

    /** Replace a page's image with a flattened bitmap (annotate/filter/
     *  watermark). Returns a fresh PageItem with edits reset; the old
     *  file is removed only when no other page still references it. */
    fun replacePageBitmap(ctx: Context, pages: List<PageItem>, index: Int,
                          bmp: Bitmap, quality: String): PageItem {
        val old = pages[index]
        val fresh = addBitmapPage(ctx, bmp, quality, old.source)
        val kept = fresh.copy(id = old.id)
        if (pages.none { it !== old && it.file == old.file })
            File(old.file).delete()
        return kept
    }

    // ---- v0.6.0 exports: long image, gallery, Word ----
    /** One tall image with every page stacked vertically. */
    fun exportLongImage(ctx: Context, pages: List<PageItem>, base: String,
                        png: Boolean, quality: String = "Balanced"): File {
        val bitmaps = pages.mapNotNull { renderPage(it, qualityMaxDim(quality)) }
        require(bitmaps.isNotEmpty()) { "No pages could be rendered" }
        try {
            val sizes = bitmaps.map { it.width to it.height }
            val (w, h, heights) = DocProcess.stitchLayout(sizes,
                targetW = min(1600, sizes.maxOf { it.first }))
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(out); canvas.drawColor(Color.WHITE)
                var y = 0
                bitmaps.forEachIndexed { i, bmp ->
                    canvas.drawBitmap(bmp, null,
                        RectF(0f, y.toFloat(), w.toFloat(),
                            (y + heights[i]).toFloat()),
                        Paint(Paint.FILTER_BITMAP_FLAG))
                    y += heights[i] + 16
                }
                val file = File(exportDir(ctx),
                    base + "_long." + if (png) "png" else "jpg")
                FileOutputStream(file).use {
                    out.compress(if (png) Bitmap.CompressFormat.PNG
                        else Bitmap.CompressFormat.JPEG, qualityJpeg(quality), it) }
                return file
            } finally { out.recycle() }
        } finally { bitmaps.forEach { if (!it.isRecycled) it.recycle() } }
    }

    /** Save image files into the gallery (Pictures/Xscanner) via
     *  MediaStore — no storage permission on Android 10+. Older
     *  versions fall back to the app Downloads folder. Returns count. */
    fun saveImagesToGallery(ctx: Context, files: List<File>,
                            png: Boolean): Int {
        var saved = 0
        files.forEach { f ->
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
                    put(MediaStore.Images.Media.MIME_TYPE,
                        if (png) "image/png" else "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/Xscanner")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    try {
                        ctx.contentResolver.openOutputStream(uri)?.use { out ->
                            f.inputStream().use { it.copyTo(out) } }
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        ctx.contentResolver.update(uri, values, null, null)
                        saved++
                    } catch (_: Throwable) {
                        try { ctx.contentResolver.delete(uri, null, null) }
                        catch (_: Throwable) {}
                    }
                }
            } else {
                try { saveToDownloads(ctx, f,
                    if (png) "image/png" else "image/jpeg"); saved++ }
                catch (_: Throwable) {}
            }
        }
        return saved
    }

    /** Image-based Word .docx (our own OOXML writer, no OCR text). */
    fun exportDocx(ctx: Context, pages: List<PageItem>, base: String,
                   quality: String = "Balanced"): File {
        val images = mutableListOf<Docx.PageImage>()
        pages.forEach { p ->
            val bmp = renderPage(p, qualityMaxDim(quality)) ?: return@forEach
            try {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, qualityJpeg(quality), bos)
                images.add(Docx.PageImage(bos.toByteArray(), bmp.width, bmp.height))
            } finally { bmp.recycle() }
        }
        require(images.isNotEmpty()) { "No pages could be rendered" }
        val file = File(exportDir(ctx), base + ".docx")
        file.writeBytes(Docx.build(base, images))
        return file
    }

    /** JPEG bytes + size for one rendered page (OCR exports). */
    private fun pageJpeg(p: PageItem, quality: String): Docx.PageImage? {
        val bmp = renderPage(p, qualityMaxDim(quality)) ?: return null
        return try {
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, qualityJpeg(quality), bos)
            Docx.PageImage(bos.toByteArray(), bmp.width, bmp.height)
        } finally { bmp.recycle() }
    }

    /**
     * Searchable PDF: page pictures + invisible OCR text layer
     * (SearchablePdf). [ocrPages] must align with [pages]; pages with
     * no OCR lines still export as a plain picture page.
     */
    fun exportSearchablePdf(ctx: Context, pages: List<PageItem>,
                            ocrPages: List<OcrText.Page>, base: String,
                            quality: String = "Balanced"): File {
        val images = pages.mapIndexed { i, p ->
            val img = pageJpeg(p, quality)
                ?: throw Exception("Page ${i + 1} could not be rendered")
            SearchablePdf.PageImage(img.jpeg, img.widthPx, img.heightPx,
                ocrPages.getOrNull(i)?.lines ?: emptyList())
        }
        require(images.isNotEmpty()) { "No pages" }
        val file = File(exportDir(ctx), base + "_searchable.pdf")
        file.writeBytes(SearchablePdf.build(images, base))
        return file
    }

    /** Word .docx with real OCR text paragraphs (+ optional pictures). */
    fun exportDocxText(ctx: Context, pages: List<PageItem>,
                       pageTexts: List<String>, base: String,
                       quality: String = "Balanced",
                       includeImages: Boolean = true): File {
        require(pageTexts.isNotEmpty()) { "No OCR text yet" }
        val images: List<Docx.PageImage?> = if (includeImages)
            pages.map { pageJpeg(it, quality) } else emptyList()
        val file = File(exportDir(ctx), base + ".docx")
        file.writeBytes(Docx.buildWithText(base, pageTexts, images,
            includeImages))
        return file
    }

    /** Plain-text OCR result as a .txt file in the export dir. */
    fun exportTxt(ctx: Context, text: String, base: String): File {
        val file = File(exportDir(ctx), base + ".txt")
        file.writeText(text, Charsets.UTF_8)
        return file
    }

    /** Safe editable filename: strip path/illegal chars, keep it short. */
    fun safeFileName(raw: String, fallback: String): String {
        val clean = raw.trim().replace(Regex("[\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ").trim('.', ' ')
        return (if (clean.isBlank()) fallback else clean).take(80)
    }
    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    fun humanTime(t: Long): String = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US).format(Date(t))
}

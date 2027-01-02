package com.bishalaryal.xscanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * On-device OCR via ML Kit Text Recognition v2 with BUNDLED models
 * (Latin + Devanagari). No Play Services model download, no network,
 * no account: the models ship inside the APK and work offline.
 *
 * Blocking calls — always run from a background thread. Cancellation is
 * cooperative between pages (a single ML Kit pass cannot be aborted).
 */
object OcrEngine {
    enum class Lang(val label: String) {
        LATIN("English"),
        DEVANAGARI("Nepali · Hindi"),
        BOTH("Both")
    }

    class OcrException(message: String) : Exception(message)

    /** Downscale very large pages; OCR gains nothing past ~3000px. */
    fun prepare(bitmap: Bitmap, maxDim: Int = 3000): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxDim) return bitmap
        val scale = maxDim.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun recognizer(lang: Lang): TextRecognizer = when (lang) {
        Lang.DEVANAGARI -> TextRecognition.getClient(
            DevanagariTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private fun recognizeOnce(bitmap: Bitmap, lang: Lang): OcrText.Page {
        val client = try {
            recognizer(lang)
        } catch (e: Throwable) {
            throw OcrException(
                "The ${lang.label} text model could not start on this " +
                    "phone (${e.message ?: "unknown error"}).")
        }
        try {
            val latch = CountDownLatch(1)
            var result: OcrText.Page? = null
            var failure: Throwable? = null
            client.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    val w = bitmap.width.toFloat().coerceAtLeast(1f)
                    val h = bitmap.height.toFloat().coerceAtLeast(1f)
                    val lines = mutableListOf<OcrText.Line>()
                    for (block in text.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox
                            val t = line.text.trim()
                            if (t.isEmpty()) continue
                            if (box == null) {
                                lines.add(OcrText.Line(t, 0.08f, 0.06f,
                                    0.92f, 0.10f))
                            } else {
                                lines.add(OcrText.Line(
                                    t,
                                    (box.left / w).coerceIn(0f, 1f),
                                    (box.top / h).coerceIn(0f, 1f),
                                    (box.right / w).coerceIn(0f, 1f),
                                    (box.bottom / h).coerceIn(0f, 1f)))
                            }
                        }
                    }
                    result = OcrText.Page(OcrText.sortLines(lines))
                    latch.countDown()
                }
                .addOnFailureListener { e ->
                    failure = e; latch.countDown()
                }
            if (!latch.await(120, TimeUnit.SECONDS))
                throw OcrException(
                    "Text recognition timed out on this page. " +
                        "Try a smaller/clearer page.")
            failure?.let {
                throw OcrException(
                    "Text recognition failed (${it.message ?: "model error"}). " +
                        "The page image itself is unchanged.")
            }
            return result ?: OcrText.Page(emptyList())
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }

    /** Recognize one page bitmap in the chosen language(s). */
    fun recognize(bitmap: Bitmap, lang: Lang): OcrText.Page {
        val prepared = prepare(bitmap)
        try {
            return when (lang) {
                Lang.LATIN -> recognizeOnce(prepared, Lang.LATIN)
                Lang.DEVANAGARI -> recognizeOnce(prepared, Lang.DEVANAGARI)
                Lang.BOTH -> OcrText.mergePages(
                    recognizeOnce(prepared, Lang.LATIN),
                    recognizeOnce(prepared, Lang.DEVANAGARI))
            }
        } finally {
            if (prepared !== bitmap && !prepared.isRecycled)
                prepared.recycle()
        }
    }
}

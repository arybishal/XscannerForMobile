package com.bishalaryal.xscanner

import kotlin.math.abs

/** Synthetic-image tests for camera-scan processing (JVM, no Android). */
object DocProcessTest {
    private var passed = 0; private var failed = 0
    private fun check(name: String, cond: Boolean, detail: String = "") {
        if (cond) { passed++; println("PASS $name") }
        else { failed++; println("FAIL $name $detail") }
    }
    private fun argb(r: Int, g: Int, b: Int) =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun pointInQuad(x: Float, y: Float, q: List<DocProcess.Pt>): Boolean {
        var inside = false; var j = q.lastIndex
        for (i in q.indices) {
            val xi = q[i].x; val yi = q[i].y; val xj = q[j].x; val yj = q[j].y
            if ((yi > y) != (yj > y) &&
                x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Tilted white document with dark text lines on a dark desk. */
    private fun syntheticDoc(w: Int, h: Int): Pair<IntArray, List<DocProcess.Pt>> {
        val quad = listOf(
            DocProcess.Pt(w * 0.22f, h * 0.14f), DocProcess.Pt(w * 0.84f, h * 0.06f),
            DocProcess.Pt(w * 0.90f, h * 0.88f), DocProcess.Pt(w * 0.16f, h * 0.94f))
        val px = IntArray(w * h) { argb(52, 48, 44) }
        for (y in 0 until h) for (x in 0 until w) {
            if (pointInQuad(x.toFloat(), y.toFloat(), quad)) {
                // text lines inside the page
                val line = (y / 14) % 2 == 0 && x > w * 0.30f && x < w * 0.78f &&
                    y > h * 0.25f && y < h * 0.75f
                px[y * w + x] = if (line) argb(30, 30, 30) else argb(242, 240, 235)
            }
        }
        return px to quad
    }

    @JvmStatic fun main(args: Array<String>) {
        val w = 400; val h = 300
        val (px, quad) = syntheticDoc(w, h)

        // 1. Edge/quad detection finds the tilted document.
        val found = DocProcess.detectQuad(DocProcess.toGray(px), w, h)
        check("detect quad found", found != null)
        if (found != null) {
            var maxErr = 0f
            for (i in 0 until 4) {
                val ex = abs(found[i * 2] * w - quad[i].x)
                val ey = abs(found[i * 2 + 1] * h - quad[i].y)
                maxErr = maxOf(maxErr, ex, ey)
            }
            check("detect corners close", maxErr < 28f, "maxErr=$maxErr")
            check("detect convex+area", DocProcess.isConvex(
                (0 until 4).map { DocProcess.Pt(found[it * 2], found[it * 2 + 1]) }))
        }
        // 2. Flat image -> no quad (manual fallback path).
        val flat = IntArray(w * h) { argb(120, 120, 120) }
        check("flat image no quad",
            DocProcess.detectQuad(DocProcess.toGray(flat), w, h) == null)
        // 3. Default corners sane.
        val dc = DocProcess.defaultCorners()
        check("default corners", dc.size == 8 && dc[0] in 0f..0.2f && dc[4] in 0.8f..1f)

        // 4. Perspective warp: dims + centre is paper, corner text straightened.
        val corners = floatArrayOf(
            quad[0].x / w, quad[0].y / h, quad[1].x / w, quad[1].y / h,
            quad[2].x / w, quad[2].y / h, quad[3].x / w, quad[3].y / h)
        val warped = DocProcess.warp(px, w, h, corners, 210, 297)
        check("warp size", warped.size == 210 * 297)
        val centre = DocProcess.luminance(warped[40 * 210 + 105])
        check("warp top area is paper", centre > 180, "lum=$centre")
        val outside = DocProcess.warp(px, w, h,
            floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), 50, 50)
        check("warp full frame", outside.size == 2500)

        // 5. Filters.
        val gray = DocProcess.applyFilter(px, w, h, "Grayscale")
        val gp = gray[h / 2 * w + w / 2]
        check("grayscale channels equal",
            ((gp shr 16) and 0xFF) == ((gp shr 8) and 0xFF) &&
            ((gp shr 8) and 0xFF) == (gp and 0xFF))
        // B&W under a shadow gradient: left dark, right bright, text both sides.
        val sw = 200; val sh = 120
        val shadow = IntArray(sw * sh) { i ->
            val x = i % sw; val y = i / sw
            val bg = 110 + x * 130 / sw
            val text = (y / 10) % 2 == 0 && x in 20..180
            if (text) argb(bg - 70, bg - 70, bg - 70) else argb(bg, bg, bg)
        }
        val bw = DocProcess.applyFilter(shadow, sw, sh, "B&W")
        val bwVals = bw.map { it and 0xFF }.toSet()
        check("bw only black/white", bwVals.all { it == 0 || it == 255 }, "$bwVals")
        val leftText = bw[5 * sw + 40] and 0xFF
        val leftBg = bw[15 * sw + 40] and 0xFF
        check("bw shadow side text kept", leftText == 0 && leftBg == 255,
            "text=$leftText bg=$leftBg")
        val enh = DocProcess.applyFilter(px, w, h, "Enhanced")
        check("enhanced whitens paper",
            DocProcess.luminance(enh[40 * w + w / 2]) >=
                DocProcess.luminance(px[40 * w + w / 2]))
        check("original unchanged",
            DocProcess.applyFilter(px, w, h, "Original") === px)

        // 6. EXIF orientation mapping.
        check("exif rotate90", DocProcess.exifTransform(6) == (90 to false))
        check("exif rotate270", DocProcess.exifTransform(8) == (270 to false))
        check("exif flip", DocProcess.exifTransform(2) == (0 to true))
        check("exif normal", DocProcess.exifTransform(1) == (0 to false))
        check("exif unknown", DocProcess.exifTransform(99) == (0 to false))

        // 7. Quality / page sizing.
        check("scaledDims caps", DocProcess.scaledDims(4000, 3000, 1600) == (1600 to 1200))
        check("scaledDims keeps small", DocProcess.scaledDims(800, 600, 1600) == (800 to 600))
        val a4 = DocProcess.outputDims(corners, 3000, 2250, "A4", 2500)
        check("output A4 aspect", abs(a4.first.toFloat() / a4.second - 210f / 297f) < 0.01f, "$a4")
        check("output capped by quality", maxOf(a4.first, a4.second) <= 2500, "$a4")
        val small = DocProcess.outputDims(corners, 3000, 2250, "A4", 1600)
        check("small quality smaller", maxOf(small.first, small.second) <= 1600, "$small")
        val id = DocProcess.outputDims(corners, 3000, 2250, "ID card", 2500)
        check("ID card landscape", id.first > id.second, "$id")
        check("pageSize300 A4", DocProcess.pageSize300("A4") == (2480 to 3508))
        // No upscale beyond source quad.
        val tiny = DocProcess.outputDims(corners, 800, 600, "A4", 3500)
        check("no big upscale", maxOf(tiny.first, tiny.second) < 900, "$tiny")

        // 8. Geometry helpers.
        val ordered = DocProcess.orderQuad(listOf(
            DocProcess.Pt(90f, 90f), DocProcess.Pt(10f, 10f),
            DocProcess.Pt(10f, 90f), DocProcess.Pt(90f, 10f)))
        check("orderQuad TL first", ordered[0] == DocProcess.Pt(10f, 10f) &&
            ordered[2] == DocProcess.Pt(90f, 90f))
        check("homography identity-ish",
            DocProcess.homography(ordered, ordered) != null)

        // 9. v0.5.0: Home search, ID-card layout, PDF import cap.
        check("search blank matches", DocProcess.matchesQuery("Scan 1", ""))
        check("search substring ci", DocProcess.matchesQuery("HP Scan", "hp"))
        check("search no match", !DocProcess.matchesQuery("HP Scan", "xyz"))
        val layout = DocProcess.idCardLayout()
        check("id layout two rects", layout.size == 2)
        check("id layout in bounds", layout.all {
            it[0] >= 0f && it[1] >= 0f && it[2] <= 1f && it[3] <= 1f && it[2] > it[0] })
        check("id back below front", layout[1][1] > layout[0][3])
        val cardAspect = (layout[0][2] - layout[0][0]) * 210f /
            ((layout[0][3] - layout[0][1]) * 297f)
        check("id card aspect", kotlin.math.abs(cardAspect - 85.6f / 54f) < 0.05f,
            "$cardAspect")
        check("pdf import cap", DocProcess.pdfImportCount(120) == 50 &&
            DocProcess.pdfImportCount(3) == 3 && DocProcess.pdfImportCount(0) == 0)

        println("DocProcess tests: $passed passed, $failed failed")
        if (failed > 0) kotlin.system.exitProcess(1)
    }
}

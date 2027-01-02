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


        // 10. v0.6.0: eleven filters, each produces a sane page.
        check("eleven filters", DocProcess.FILTERS.size == 11 &&
            DocProcess.FILTERS.toSet().size == 11, "${DocProcess.FILTERS}")
        // Shadowed page: left half in shade, text lines both sides.
        val fw = 240; val fh = 180
        val shaded = IntArray(fw * fh) { i ->
            val x = i % fw; val y = i / fw
            val bg = if (x < fw / 2) 150 else 238
            val text = (y / 12) % 2 == 0 && x in 16..fw - 16
            if (text) argb(40, 40, 40) else argb(bg, bg - 4, bg - 12)
        }
        for (f in DocProcess.FILTERS) {
            val outF = DocProcess.applyFilter(shaded, fw, fh, f)
            check("filter $f size+alpha", outF.size == fw * fh &&
                outF.all { (it ushr 24) == 0xFF })
        }
        fun lumAt(px: IntArray, x: Int, y: Int) =
            DocProcess.luminance(px[y * fw + x])
        val magic = DocProcess.applyFilter(shaded, fw, fh, "Magic")
        check("magic lifts shadow side", lumAt(magic, 30, 18) > lumAt(shaded, 30, 18) + 30,
            "magic=${lumAt(magic, 30, 18)} orig=${lumAt(shaded, 30, 18)}")
        check("magic keeps ink dark", lumAt(magic, 60, 6) < 110,
            "ink=${lumAt(magic, 60, 6)}")
        val magicPro = DocProcess.applyFilter(shaded, fw, fh, "Magic Pro")
        check("magic pro lifts shadow side",
            lumAt(magicPro, 30, 18) > lumAt(shaded, 30, 18) + 30)
        val noShadow = DocProcess.applyFilter(shaded, fw, fh, "No Shadow")
        check("no shadow evens sides",
            kotlin.math.abs(lumAt(noShadow, 30, 18) - lumAt(noShadow, fw - 30, 18)) <
                kotlin.math.abs(lumAt(shaded, 30, 18) - lumAt(shaded, fw - 30, 18)),
            "l=${lumAt(noShadow, 30, 18)} r=${lumAt(noShadow, fw - 30, 18)}")
        val light = DocProcess.applyFilter(shaded, fw, fh, "Lighten")
        check("lighten brightens", lumAt(light, 30, 18) > lumAt(shaded, 30, 18))
        val sepia = DocProcess.applyFilter(shaded, fw, fh, "Sepia")
        val sp = sepia[18 * fw + fw - 30]
        check("sepia warm", ((sp shr 16) and 0xFF) > (sp and 0xFF), "$sp")
        val inv = DocProcess.applyFilter(shaded, fw, fh, "Invert")
        check("invert flips", lumAt(inv, fw - 30, 18) < 60 &&
            lumAt(inv, 60, 6) > 180)
        val bwPro = DocProcess.applyFilter(shaded, fw, fh, "B&W Pro")
        check("bw pro only black/white",
            bwPro.map { it and 0xFF }.toSet().all { it == 0 || it == 255 })
        check("bw pro shadow text kept", lumAt(bwPro, 40, 6) == 0 &&
            lumAt(bwPro, 40, 18) == 255,
            "text=${lumAt(bwPro, 40, 6)} bg=${lumAt(bwPro, 40, 18)}")
        // Speckle cleanup: lone black dot in white disappears in B&W Pro.
        val speck = IntArray(120 * 90) { argb(245, 245, 245) }
        speck[45 * 120 + 60] = argb(0, 0, 0)
        val speckOut = DocProcess.applyFilter(speck, 120, 90, "B&W Pro")
        check("bw pro removes speckle", (speckOut[45 * 120 + 60] and 0xFF) == 255)

        // 11. Signature / watermark flatten: dims unchanged, ink lands.
        val pagePx = IntArray(200 * 280) { argb(250, 250, 250) }
        val sig = IntArray(100 * 40) { i ->
            if ((i / 100) in 18..21) (0xFF shl 24) or 0x111113 else 0 }
        val signed = DocProcess.composite(pagePx, 200, 280, sig, 100, 40,
            80, 220, 100, 40)
        check("sign flatten dims", signed.size == pagePx.size)
        check("sign ink placed", DocProcess.luminance(signed[238 * 200 + 120]) < 60)
        check("sign elsewhere clean", DocProcess.luminance(signed[20 * 200 + 20]) > 240)
        val wm = DocProcess.composite(pagePx, 200, 280, sig, 100, 40,
            50, 120, 100, 40, alpha = 0.25f)
        val wmLum = DocProcess.luminance(wm[138 * 200 + 100])
        check("watermark faint", wmLum in 150..245, "lum=$wmLum")
        check("composite clips safely",
            DocProcess.composite(pagePx, 200, 280, sig, 100, 40,
                -50, -20, 100, 40).size == pagePx.size)

        // 12. Long-image stitch layout.
        val stitch = DocProcess.stitchLayout(
            listOf(1000 to 1400, 1000 to 1400, 500 to 700), targetW = 1000)
        check("stitch width", stitch.first == 1000)
        check("stitch height", stitch.second == 1400 + 1400 + 1400 + 32,
            "${stitch.second}")
        check("stitch page heights", stitch.third == listOf(1400, 1400, 1400))
        val tall = DocProcess.stitchLayout(
            List(30) { 1000 to 1400 }, targetW = 1400)
        check("stitch height capped", tall.second <= 20000 + 16 * 29,
            "${tall.second} w=${tall.first}")
        check("stitch empty", DocProcess.stitchLayout(emptyList()).second == 0)

        // 13. Book split.
        val spread = IntArray(400 * 300) { i ->
            if (i % 400 < 200) argb(240, 240, 240) else argb(220, 220, 220) }
        val (left, right) = DocProcess.splitBook(spread, 400, 300)
        check("book halves", left.second in 190..199 && right.second in 190..199,
            "l=${left.second} r=${right.second}")
        check("book left content", DocProcess.luminance(left.first[150 * left.second + 50]) == 240)
        check("book right content", DocProcess.luminance(right.first[150 * right.second + 50]) == 220)
        check("book height kept", left.first.size == left.second * 300)

        // 14. Folders / tags / sort / search logic.
        val docs = listOf(
            DocProcess.LibraryDoc("Invoice March", "Work", listOf("tax", "receipt"),
                3000, 5000, 2),
            DocProcess.LibraryDoc("Passport", "IDs", listOf("travel"),
                1000, 9000, 1),
            DocProcess.LibraryDoc("Notes", "", listOf("school", "tax"),
                2000, 1000, 5),
            DocProcess.LibraryDoc("Invoice April", "Work", emptyList(),
                4000, 3000, 3))
        check("library folder filter",
            DocProcess.filterLibrary(docs, "", "Work", "", "Newest")
                .map { it.name } == listOf("Invoice April", "Invoice March"))
        check("library unfiled",
            DocProcess.filterLibrary(docs, "", "Unfiled", "", "Newest")
                .map { it.name } == listOf("Notes"))
        check("library tag filter",
            DocProcess.filterLibrary(docs, "", "", "tax", "Oldest")
                .map { it.name } == listOf("Notes", "Invoice March"))
        check("library search name+tag+folder",
            DocProcess.filterLibrary(docs, "invoice", "", "", "Newest").size == 2 &&
            DocProcess.filterLibrary(docs, "travel", "", "", "Newest").size == 1 &&
            DocProcess.filterLibrary(docs, "ids", "", "", "Newest").size == 1 &&
            DocProcess.filterLibrary(docs, "zzz", "", "", "Newest").isEmpty())
        check("library sort name",
            DocProcess.filterLibrary(docs, "", "", "", "Name A-Z").first().name == "Invoice April" &&
            DocProcess.filterLibrary(docs, "", "", "", "Name Z-A").first().name == "Passport")
        check("library sort size+pages",
            DocProcess.filterLibrary(docs, "", "", "", "Largest").first().name == "Passport" &&
            DocProcess.filterLibrary(docs, "", "", "", "Smallest").first().name == "Notes" &&
            DocProcess.filterLibrary(docs, "", "", "", "Most pages").first().name == "Notes" &&
            DocProcess.filterLibrary(docs, "", "", "", "Fewest pages").first().name == "Passport")
        check("parse tags", DocProcess.parseTags(" work, Receipts ,work; tax ") ==
            listOf("work", "Receipts", "tax"))
        check("parse tags empty", DocProcess.parseTags("  , ").isEmpty())

        // 15. Auto-capture stability movement.
        val q1 = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        val q2 = floatArrayOf(0.105f, 0.1f, 0.9f, 0.105f, 0.895f, 0.9f, 0.1f, 0.895f)
        val q3 = floatArrayOf(0.3f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        check("quad stable small movement", DocProcess.quadMovement(q1, q2) < 0.02f)
        check("quad moved large", DocProcess.quadMovement(q1, q3) > 0.1f)
        check("quad missing", DocProcess.quadMovement(null, q1) == 1f)

        // 16. Word .docx: zip parts + XML validity.
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3,
            0xFF.toByte(), 0xD9.toByte())
        val docx = Docx.build("Test <Doc> & Co", listOf(
            Docx.PageImage(fakeJpeg, 1000, 1400),
            Docx.PageImage(fakeJpeg, 1400, 1000)))
        val zip = java.util.zip.ZipInputStream(docx.inputStream())
        val parts = mutableMapOf<String, ByteArray>()
        var entry = zip.nextEntry
        while (entry != null) {
            parts[entry.name] = zip.readBytes(); entry = zip.nextEntry
        }
        check("docx parts", parts.keys.containsAll(listOf(
            "[Content_Types].xml", "_rels/.rels", "word/document.xml",
            "word/_rels/document.xml.rels", "word/media/page1.jpeg",
            "word/media/page2.jpeg")), "${parts.keys}")
        val docXml = String(parts["word/document.xml"]!!, Charsets.UTF_8)
        check("docx title escaped", docXml.contains("Test &lt;Doc&gt; &amp; Co"))
        check("docx honest label", docXml.contains("no OCR text"))
        check("docx two images referenced",
            docXml.split("rIdImg").size - 1 == 2)
        // Well-formed XML for every part.
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
        var xmlOk = true
        for ((name, bytes) in parts) {
            if (!name.endsWith(".xml") && !name.endsWith(".rels")) continue
            try {
                factory.newDocumentBuilder().parse(bytes.inputStream())
            } catch (e: Exception) { xmlOk = false; println("XML bad $name: $e") }
        }
        check("docx xml well-formed", xmlOk)
        check("docx image emu fits",
            Docx.imageEmu(4000, 1000).first <= 6_750_000L &&
            Docx.imageEmu(1000, 4000).second <= 9_930_000L)

        // 17. Crop drag (v0.7.1 jitter/crash fix): absolute math.
        val cd1 = DocProcess.cropDrag(6, 0f, 0f, 0f, 0f, -0.2f, 0f)
        check("crop right handle in", kotlin.math.abs(cd1[2] - 0.2f) < 1e-4f, "${cd1.toList()}")
        val cd2 = DocProcess.cropDrag(6, 0f, 0f, 0f, 0f, -2f, 0f)
        check("crop min size clamp", kotlin.math.abs(cd2[2] - 0.88f) < 1e-4f, "${cd2.toList()}")
        val cd3 = DocProcess.cropDrag(1, 0.1f, 0.1f, 0.1f, 0.1f, 0.05f, -0.05f)
        check("crop corner absolute", kotlin.math.abs(cd3[0]-0.15f)<1e-4f && kotlin.math.abs(cd3[1]-0.05f)<1e-4f, "${cd3.toList()}")
        // Same total travel in many small steps == one step (no drift).
        var acc = floatArrayOf(0f,0f,0f,0f)
        repeat(20) { acc = DocProcess.cropDrag(6, 0f,0f,0f,0f, -0.01f*(it+1), 0f) }
        check("crop no accumulation drift", kotlin.math.abs(acc[2]-0.2f)<1e-4f, "${acc.toList()}")
        val cd5 = DocProcess.cropDrag(9, 0.1f,0.1f,0.1f,0.1f, 0.5f, 0f)
        check("crop move clamps", kotlin.math.abs(cd5[0]-0.2f)<1e-4f && cd5[2]==0f, "${cd5.toList()}")
        val cd6 = DocProcess.cropDrag(5, 0f,0f,0.5f,0f, 0.9f, 0f)
        check("crop left vs fixed right", kotlin.math.abs(cd6[0]-0.38f)<1e-4f, "${cd6.toList()}")

        println("DocProcess tests: $passed passed, $failed failed")
        if (failed > 0) kotlin.system.exitProcess(1)
    }
}

package com.bishalaryal.xscanner

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Our own minimal searchable-PDF writer (pure JVM, testable).
 *
 * Each page is the scanned JPEG drawn full-page plus an INVISIBLE text
 * layer (render mode 3) positioned from the OCR bounding boxes, so the
 * PDF looks like the scan but the words can be searched, selected and
 * copied in any reader.
 *
 * Fonts: Latin text uses the built-in Helvetica (WinAnsi). Text outside
 * WinAnsi (Devanagari Nepali/Hindi, etc.) uses a Type0/CID font with a
 * ToUnicode CMap we generate ourselves: every distinct character gets a
 * CID, and the CMap maps it back to its exact Unicode code point, so
 * copy/search returns the real Devanagari even though no font file is
 * embedded (the layer is invisible, so nothing needs to render).
 */
object SearchablePdf {
    data class PageImage(
        val jpeg: ByteArray,
        val widthPx: Int,
        val heightPx: Int,
        val lines: List<OcrText.Line>
    )

    /** WinAnsi (CP1252) printable range we can put in a Helvetica string. */
    fun isWinAnsi(c: Char): Boolean =
        c.code in 0x20..0x7E || c.code in 0xA0..0xFF ||
            c in "€‚ƒ„…†‡ˆ‰Š‹ŒŽ‘’“”•–—˜™š›œžŸ"

    private val winAnsiHigh = mapOf(
        '€' to 0x80, '‚' to 0x82, 'ƒ' to 0x83, '„' to 0x84, '…' to 0x85,
        '†' to 0x86, '‡' to 0x87, 'ˆ' to 0x88, '‰' to 0x89, 'Š' to 0x8A,
        '‹' to 0x8B, 'Œ' to 0x8C, 'Ž' to 0x8E, '‘' to 0x91, '’' to 0x92,
        '“' to 0x93, '”' to 0x94, '•' to 0x95, '–' to 0x96, '—' to 0x97,
        '˜' to 0x98, '™' to 0x99, 'š' to 0x9A, '›' to 0x9B, 'œ' to 0x9C,
        'ž' to 0x9E, 'Ÿ' to 0x9F
    )

    /** Escape a string for a PDF literal ( ... ), WinAnsi bytes. */
    fun escapeLiteral(text: String): String {
        val sb = StringBuilder()
        for (c in text) {
            when {
                c == '(' || c == ')' || c == '\\' -> sb.append('\\').append(c)
                c.code in 0x20..0x7E -> sb.append(c)
                c.code in 0xA0..0xFF || winAnsiHigh.containsKey(c) -> {
                    val b = winAnsiHigh[c] ?: c.code
                    sb.append('\\').append(b.toString(8).padStart(3, '0'))
                }
                else -> sb.append('?')
            }
        }
        return sb.toString()
    }

    private fun fmt(v: Float): String =
        String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
            .ifEmpty { "0" }

    fun build(pages: List<PageImage>, title: String = "Xscanner"): ByteArray {
        require(pages.isNotEmpty()) { "No pages" }
        // Assign a CID to every distinct non-WinAnsi code point.
        val cidOf = LinkedHashMap<Int, Int>()
        for (page in pages) for (line in page.lines) {
            if (line.text.all { isWinAnsi(it) }) continue
            var i = 0
            while (i < line.text.length) {
                val cp = Character.codePointAt(line.text, i)
                if (!cidOf.containsKey(cp)) cidOf[cp] = cidOf.size + 1
                i += Character.charCount(cp)
            }
        }
        val hasUnicode = cidOf.isNotEmpty()

        // Object layout:
        // 1 catalog, 2 pages, 3 Helvetica, [4 unicode Type0, 5 CIDFont,
        // 6 descriptor, 7 ToUnicode], then per page: page, content, image.
        val firstPageObj = if (hasUnicode) 8 else 4
        fun pageObj(i: Int) = firstPageObj + i * 3
        fun contentObj(i: Int) = firstPageObj + i * 3 + 1
        fun imageObj(i: Int) = firstPageObj + i * 3 + 2
        val infoObj = firstPageObj + pages.size * 3
        val objectCount = infoObj + 1

        val out = ByteArrayOutputStream()
        val offsets = LongArray(objectCount)
        fun write(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun beginObj(n: Int) { offsets[n] = out.size().toLong(); write("$n 0 obj\n") }
        fun endObj() = write("\nendobj\n")
        fun streamObj(n: Int, dict: String, data: ByteArray) {
            beginObj(n)
            write("<< $dict /Length ${data.size} >>\nstream\n")
            out.write(data); write("\nendstream"); endObj()
        }

        write("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")

        beginObj(1)
        write("<< /Type /Catalog /Pages 2 0 R >>"); endObj()

        beginObj(2)
        val kids = pages.indices.joinToString(" ") { "${pageObj(it)} 0 R" }
        write("<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>"); endObj()

        beginObj(3)
        write("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica " +
            "/Encoding /WinAnsiEncoding >>"); endObj()

        if (hasUnicode) {
            beginObj(4)
            write("<< /Type /Font /Subtype /Type0 /BaseFont /XscannerUnicode " +
                "/Encoding /Identity-H /DescendantFonts [5 0 R] " +
                "/ToUnicode 7 0 R >>"); endObj()
            beginObj(5)
            write("<< /Type /Font /Subtype /CIDFontType2 " +
                "/BaseFont /XscannerUnicode " +
                "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) " +
                "/Supplement 0 >> /FontDescriptor 6 0 R /DW 1000 >>"); endObj()
            beginObj(6)
            write("<< /Type /FontDescriptor /FontName /XscannerUnicode " +
                "/Flags 4 /FontBBox [0 -200 1000 900] /Ascent 800 " +
                "/Descent -200 /CapHeight 700 /StemV 80 >>"); endObj()
            // ToUnicode CMap: CID -> exact Unicode (UTF-16BE hex).
            val cmap = StringBuilder()
            cmap.append("/CIDInit /ProcSet findresource begin\n")
            cmap.append("12 dict begin\nbegincmap\n")
            cmap.append("/CIDSystemInfo << /Registry (Adobe) " +
                "/Ordering (UCS) /Supplement 0 >> def\n")
            cmap.append("/CMapName /Adobe-Identity-UCS def\n")
            cmap.append("/CMapType 2 def\n")
            cmap.append("1 begincodespacerange\n<0000> <FFFF>\n")
            cmap.append("endcodespacerange\n")
            val entries = cidOf.entries.toList()
            var idx = 0
            while (idx < entries.size) {
                val chunk = entries.subList(idx, minOf(idx + 100, entries.size))
                cmap.append("${chunk.size} beginbfchar\n")
                for ((cp, cid) in chunk) {
                    val utf16 = String(Character.toChars(cp))
                        .toByteArray(Charsets.UTF_16BE)
                        .joinToString("") { "%02X".format(it) }
                    cmap.append("<%04X> <%s>\n".format(cid, utf16))
                }
                cmap.append("endbfchar\n")
                idx += chunk.size
            }
            cmap.append("endcmap\nCMapName currentdict /CMap defineresource pop\n")
            cmap.append("end\nend\n")
            streamObj(7, "", cmap.toString().toByteArray(Charsets.ISO_8859_1))
        }

        pages.forEachIndexed { i, page ->
            // A4-width page, height follows the scan's aspect ratio.
            val pageW = 595f
            val aspect = if (page.widthPx > 0)
                page.heightPx.toFloat() / page.widthPx else 1.414f
            val pageH = (pageW * aspect).coerceIn(200f, 1600f)
            val fonts = if (hasUnicode)
                "/F1 3 0 R /F2 4 0 R" else "/F1 3 0 R"
            beginObj(pageObj(i))
            write("<< /Type /Page /Parent 2 0 R " +
                "/MediaBox [0 0 ${fmt(pageW)} ${fmt(pageH)}] " +
                "/Resources << /XObject << /Im0 ${imageObj(i)} 0 R >> " +
                "/Font << $fonts >> >> " +
                "/Contents ${contentObj(i)} 0 R >>"); endObj()

            val content = StringBuilder()
            content.append("q ${fmt(pageW)} 0 0 ${fmt(pageH)} 0 0 cm " +
                "/Im0 Do Q\n")
            for (line in page.lines) {
                val text = line.text.trim()
                if (text.isEmpty()) continue
                val x = line.left.coerceIn(0f, 1f) * pageW
                val boxW = line.width.coerceIn(0.005f, 1f) * pageW
                val boxH = line.height.coerceIn(0.004f, 0.5f) * pageH
                val fontSize = (boxH * 0.85f).coerceIn(4f, 72f)
                // Baseline sits near the bottom of the OCR box.
                val y = pageH - line.bottom.coerceIn(0f, 1f) * pageH +
                    fontSize * 0.18f
                val unicode = text.any { !isWinAnsi(it) }
                // Horizontal scale so selection hugs the printed words.
                val estWidth = if (unicode)
                    Character.codePointCount(text, 0, text.length) * fontSize
                else text.length * fontSize * 0.5f
                val tz = (boxW / estWidth.coerceAtLeast(1f) * 100f)
                    .coerceIn(15f, 400f)
                content.append("BT 3 Tr /${if (unicode) "F2" else "F1"} " +
                    "${fmt(fontSize)} Tf ${fmt(tz)} Tz " +
                    "1 0 0 1 ${fmt(x)} ${fmt(y)} Tm ")
                if (unicode) {
                    val hex = StringBuilder()
                    var j = 0
                    while (j < text.length) {
                        val cp = Character.codePointAt(text, j)
                        hex.append("%04X".format(cidOf[cp] ?: 0))
                        j += Character.charCount(cp)
                    }
                    content.append("<$hex> Tj ET\n")
                } else {
                    content.append("(${escapeLiteral(text)}) Tj ET\n")
                }
            }
            streamObj(contentObj(i), "",
                content.toString().toByteArray(Charsets.ISO_8859_1))

            streamObj(imageObj(i),
                "/Type /XObject /Subtype /Image /Width ${page.widthPx} " +
                    "/Height ${page.heightPx} /ColorSpace /DeviceRGB " +
                    "/BitsPerComponent 8 /Filter /DCTDecode",
                page.jpeg)
        }

        beginObj(infoObj)
        write("<< /Title (${escapeLiteral(title)}) " +
            "/Producer (Xscanner For Mobile) >>"); endObj()

        val xrefAt = out.size()
        write("xref\n0 $objectCount\n")
        write("0000000000 65535 f \n")
        for (n in 1 until objectCount)
            write("%010d 00000 n \n".format(offsets[n]))
        write("trailer\n<< /Size $objectCount /Root 1 0 R " +
            "/Info $infoObj 0 R >>\nstartxref\n$xrefAt\n%%EOF\n")
        return out.toByteArray()
    }
}

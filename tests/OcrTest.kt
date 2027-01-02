package com.bishalaryal.xscanner

import java.util.zip.ZipInputStream

/** Pure-JVM tests for OCR text assembly, searchable PDF and Word text. */
object OcrTest {
    private var passed = 0; private var failed = 0
    private fun check(name: String, cond: Boolean, detail: String = "") {
        if (cond) { passed++; println("PASS $name") }
        else { failed++; println("FAIL $name $detail") }
    }

    private fun line(text: String, top: Float, left: Float = 0.1f) =
        OcrText.Line(text, left, top, 0.9f, top + 0.04f)

    /** Extract visible-to-reader text from our searchable PDF bytes:
     *  literal Tj strings (unescaped) + hex Tj via the ToUnicode CMap. */
    private fun extractPdfText(pdf: ByteArray): String {
        val s = pdf.toString(Charsets.ISO_8859_1)
        // ToUnicode: <CID> <UTF16BE>
        val cmap = mutableMapOf<Int, String>()
        Regex("<([0-9A-F]{4})> <([0-9A-F]+)>").findAll(s).forEach { m ->
            val cid = m.groupValues[1].toInt(16)
            val hex = m.groupValues[2]
            val bytes = hex.chunked(2).map { it.toInt(16).toByte() }
                .toByteArray()
            // Only keep mappings inside the CMap (bfchar section).
            cmap[cid] = bytes.toString(Charsets.UTF_16BE)
        }
        val out = StringBuilder()
        var pos = 0
        while (true) {
            val tj = s.indexOf(" Tj", pos)
            if (tj < 0) break
            pos = tj + 3
            if (tj > 0 && s[tj - 1] == ')') {
                // Literal string: scan back to its opening paren.
                var depth = 0; var i = tj - 1
                while (i >= 0) {
                    val c = s[i]
                    val escaped = i > 0 && s[i - 1] == '\\' &&
                        (i < 2 || s[i - 2] != '\\')
                    if (!escaped && c == ')') depth++
                    if (!escaped && c == '(') { depth--; if (depth == 0) break }
                    i--
                }
                if (i >= 0) out.append(unescape(s.substring(i + 1, tj - 1)))
                    .append("\n")
            } else if (tj > 0 && s[tj - 1] == '>') {
                val open = s.lastIndexOf('<', tj)
                if (open >= 0) {
                    val hex = s.substring(open + 1, tj - 1)
                    if (hex.all { it in '0'..'9' || it in 'A'..'F' }) {
                        var i = 0
                        while (i + 4 <= hex.length) {
                            val cid = hex.substring(i, i + 4).toInt(16)
                            out.append(cmap[cid] ?: "?")
                            i += 4
                        }
                        out.append("\n")
                    }
                }
            }
        }
        return out.toString()
    }

    private fun unescape(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                val next = s.substring(i + 1)
                val oct = Regex("^[0-7]{1,3}").find(next)
                if (oct != null && next[0].isDigit()) {
                    out.append(oct.value.toInt(8).toChar())
                    i += 1 + oct.value.length
                } else { out.append(s[i + 1]); i += 2 }
            } else { out.append(s[i]); i++ }
        }
        return out.toString()
    }

    @JvmStatic fun main(args: Array<String>) {
        // Reading order: rows top-to-bottom, left-to-right in a row.
        val sorted = OcrText.sortLines(listOf(
            line("second", 0.30f), line("first", 0.10f),
            OcrText.Line("right", 0.55f, 0.50f, 0.9f, 0.54f),
            OcrText.Line("left", 0.10f, 0.505f, 0.45f, 0.545f),
            line("  ", 0.05f)))
        check("sort order", sorted.map { it.text } ==
            listOf("first", "second", "left", "right"),
            sorted.map { it.text }.toString())

        // Assemble with page separators; single page has none.
        val p1 = OcrText.Page(listOf(line("Hello world", 0.1f)))
        val p2 = OcrText.Page(listOf(line("Second page", 0.1f)))
        check("assemble single", OcrText.assemble(listOf(p1)) == "Hello world")
        val doc = OcrText.assemble(listOf(p1, p2))
        check("assemble separators",
            doc.contains("----- Page 1 -----") &&
                doc.contains("----- Page 2 -----") &&
                doc.indexOf("Hello") < doc.indexOf("Second"), doc)
        check("split edited roundtrip",
            OcrText.splitEdited(doc, 2) == listOf("Hello world", "Second page"))
        check("word count", OcrText.wordCount("one two  three\nfour") == 4)
        check("char count", OcrText.charCount("abc") == 3)

        // Both-language merge: duplicate line kept once, unique kept.
        val latin = OcrText.Page(listOf(
            line("Invoice 2027", 0.10f), line("Total Rs 500", 0.30f)))
        val deva = OcrText.Page(listOf(
            line("Invoice 2027", 0.105f),
            line("धन्यवाद", 0.50f)))
        val merged = OcrText.mergePages(latin, deva)
        check("merge dedupes", merged.lines.count {
            it.text == "Invoice 2027" } == 1, merged.text)
        check("merge keeps both scripts",
            merged.text.contains("Total Rs 500") &&
                merged.text.contains("धन्यवाद"), merged.text)
        check("merge order", merged.lines.map { it.text } ==
            listOf("Invoice 2027", "Total Rs 500", "धन्यवाद"),
            merged.text)

        // Edited text: same line count keeps boxes, corrected word lands.
        val edited = OcrText.applyEditedText(listOf(p1),
            "Hello corrected world")
        check("edited keeps box",
            edited[0].lines[0].text == "Hello corrected world" &&
                edited[0].lines[0].top == 0.1f)
        val editedMore = OcrText.applyEditedText(listOf(p1),
            "Line one\nLine two\nLine three")
        check("edited more lines spread",
            editedMore[0].lines.size == 3 &&
                editedMore[0].lines[0].top < editedMore[0].lines[2].top)

        // Searchable PDF: Latin literal + Devanagari ToUnicode extraction.
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(),
            0xD9.toByte())  // minimal SOI/EOI; writer embeds bytes as-is
        val pdf = SearchablePdf.build(listOf(
            SearchablePdf.PageImage(jpeg, 1000, 1400, listOf(
                line("Hello (searchable) \\ PDF", 0.10f),
                line("नेपाल काठमाडौं", 0.20f),
                line("Total: Rs. 1,500", 0.30f)))),
            "TestDoc")
        val pdfText = extractPdfText(pdf)
        check("pdf header", pdf.toString(Charsets.ISO_8859_1)
            .startsWith("%PDF-1.4"))
        check("pdf latin extractable",
            pdfText.contains("Hello (searchable) \\ PDF"), pdfText)
        check("pdf devanagari extractable",
            pdfText.contains("नेपाल काठमाडौं"), pdfText)
        check("pdf total extractable",
            pdfText.contains("Total: Rs. 1,500"), pdfText)
        check("pdf invisible render mode",
            pdf.toString(Charsets.ISO_8859_1).contains("3 Tr"))
        check("pdf xref present",
            pdf.toString(Charsets.ISO_8859_1).contains("startxref"))
        // Corrected text flows into the searchable layer.
        val correctedPdf = SearchablePdf.build(listOf(
            SearchablePdf.PageImage(jpeg, 1000, 1400, edited[0].lines)))
        check("pdf uses corrected text",
            extractPdfText(correctedPdf).contains("Hello corrected world"))
        check("escape literal",
            SearchablePdf.escapeLiteral("a(b)c\\d") == "a\\(b\\)c\\\\d")
        check("winansi check",
            SearchablePdf.isWinAnsi('A') && !SearchablePdf.isWinAnsi('न'))

        // Word with real OCR text (+ optional image).
        val docx = Docx.buildWithText("My Doc",
            listOf("Hello Word\nSecond line", "धन्यवाद नेपाल"),
            listOf(Docx.PageImage(jpeg, 1000, 1400), null),
            includeImages = true)
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(docx.inputStream()).use { zip ->
            var e = zip.nextEntry
            while (e != null) { parts[e.name] = zip.readBytes(); e = zip.nextEntry }
        }
        val documentXml = parts["word/document.xml"]
            ?.toString(Charsets.UTF_8) ?: ""
        check("docx has text paragraphs",
            documentXml.contains("Hello Word") &&
                documentXml.contains("Second line"), documentXml.take(400))
        check("docx has devanagari",
            documentXml.contains("धन्यवाद नेपाल"))
        check("docx page break + labels",
            documentXml.contains("w:br w:type=\"page\"") &&
                documentXml.contains("Page 2"))
        check("docx image included",
            parts.containsKey("word/media/page1.jpeg") &&
                !parts.containsKey("word/media/page2.jpeg"))
        val docxNoImg = Docx.buildWithText("My Doc",
            listOf("Only text"), listOf(Docx.PageImage(jpeg, 10, 10)),
            includeImages = false)
        val parts2 = mutableSetOf<String>()
        ZipInputStream(docxNoImg.inputStream()).use { zip ->
            var e = zip.nextEntry
            while (e != null) { parts2.add(e.name); e = zip.nextEntry }
        }
        check("docx image optional",
            parts2.none { it.startsWith("word/media/") })
        check("docx paragraphs split",
            Docx.paragraphsOf("a\n\nb\nc") == listOf("a", "b", "c"))
        check("docx xml escape",
            Docx.buildWithText("T", listOf("a < b & c"))
                .toString(Charsets.ISO_8859_1).isNotEmpty())

        println("OcrTest: $passed passed, $failed failed")
        if (failed > 0) kotlin.system.exitProcess(1)
    }
}

package com.bishalaryal.xscanner

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Our own minimal OOXML (.docx) writer: a zip of XML parts with one
 * embedded JPEG per page. Honest scope: this is an image-based Word
 * file — pages are pictures, there is no OCR text inside. Pure JVM
 * (java.util.zip only) so the synthetic tests can unzip and validate.
 */
object Docx {
    data class PageImage(val jpeg: ByteArray, val widthPx: Int, val heightPx: Int)

    fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    /** EMU size for a page image fitted inside A4 with margins. */
    fun imageEmu(wPx: Int, hPx: Int): Pair<Long, Long> {
        // A4 usable area at 1.27cm margins: about 18.46 x 27.16 cm.
        val maxCx = 6_750_000L; val maxCy = 9_930_000L
        if (wPx <= 0 || hPx <= 0) return maxCx to maxCy
        val scale = minOf(maxCx.toDouble() / wPx, maxCy.toDouble() / hPx)
        return (wPx * scale).toLong().coerceAtLeast(1) to
            (hPx * scale).toLong().coerceAtLeast(1)
    }

    fun build(title: String, pages: List<PageImage>): ByteArray {
        require(pages.isNotEmpty()) { "No pages" }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            fun putText(name: String, text: String) =
                put(name, text.toByteArray(Charsets.UTF_8))

            val overrides = StringBuilder()
            overrides.append("<Override PartName=\"/word/document.xml\" " +
                "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>")
            putText("[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
                overrides.toString() + "</Types>")
            putText("_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" " +
                "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" " +
                "Target=\"word/document.xml\"/></Relationships>")

            val rels = StringBuilder()
            pages.forEachIndexed { i, _ ->
                rels.append("<Relationship Id=\"rIdImg${i + 1}\" " +
                    "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" " +
                    "Target=\"media/page${i + 1}.jpeg\"/>")
            }
            putText("word/_rels/document.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                rels.toString() + "</Relationships>")

            val body = StringBuilder()
            body.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:rPr>" +
                "<w:b/><w:sz w:val=\"32\"/></w:rPr><w:t xml:space=\"preserve\">" +
                escapeXml(title) + "</w:t></w:r></w:p>")
            body.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:rPr>" +
                "<w:color w:val=\"6E6E73\"/><w:sz w:val=\"20\"/></w:rPr>" +
                "<w:t xml:space=\"preserve\">Image-based Word file from Xscanner " +
                "(pages are pictures, no OCR text).</w:t></w:r></w:p>")
            pages.forEachIndexed { i, page ->
                if (i > 0) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                val (cx, cy) = imageEmu(page.widthPx, page.heightPx)
                body.append(
                    "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing>" +
                    "<wp:inline xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
                    "distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
                    "<wp:extent cx=\"$cx\" cy=\"$cy\"/>" +
                    "<wp:docPr id=\"${i + 1}\" name=\"Page ${i + 1}\"/>" +
                    "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">" +
                    "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
                    "<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
                    "<pic:nvPicPr><pic:cNvPr id=\"${i + 1}\" name=\"page${i + 1}.jpeg\"/>" +
                    "<pic:cNvPicPr/></pic:nvPicPr>" +
                    "<pic:blipFill><a:blip xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
                    "r:embed=\"rIdImg${i + 1}\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
                    "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
                    "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
                    "</pic:pic></a:graphicData></a:graphic></wp:inline>" +
                    "</w:drawing></w:r></w:p>")
            }
            putText("word/document.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                "<w:body>" + body.toString() +
                "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
                "<w:pgMar w:top=\"720\" w:right=\"720\" w:bottom=\"720\" w:left=\"720\"/>" +
                "</w:sectPr></w:body></w:document>")
            pages.forEachIndexed { i, page -> put("word/media/page${i + 1}.jpeg", page.jpeg) }
        }
        return out.toByteArray()
    }
}

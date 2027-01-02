package com.bishalaryal.xscanner

/**
 * Pure OCR text model + assembly (no Android, no ML Kit types) so the
 * JVM tests can cover ordering, the Latin+Devanagari merge, edited-text
 * round-tripping and counts. Coordinates are fractions of the page
 * image (0..1), which is what the searchable-PDF layer positions from.
 */
object OcrText {
    data class Line(
        val text: String,
        val left: Float, val top: Float,
        val right: Float, val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0.001f)
        val height: Float get() = (bottom - top).coerceAtLeast(0.001f)
        val centerY: Float get() = (top + bottom) / 2f
    }

    data class Page(val lines: List<Line>) {
        val text: String get() = lines.joinToString("\n") { it.text }
        val isBlank: Boolean get() = lines.all { it.text.isBlank() }
    }

    const val PAGE_SEPARATOR_PREFIX = "----- Page "

    fun pageSeparator(index: Int): String = "$PAGE_SEPARATOR_PREFIX${index + 1} -----"

    /** Reading order: top-to-bottom, left-to-right within a visual row. */
    fun sortLines(lines: List<Line>): List<Line> {
        val clean = lines.filter { it.text.isNotBlank() }
            .map { it.copy(text = it.text.trim()) }
        // Group into rows: lines whose vertical centres are closer than
        // half the taller line height belong to the same visual row
        // (two-column receipts, ID cards), ordered left-to-right there.
        val byTop = clean.sortedWith(compareBy({ it.centerY }, { it.left }))
        val rows = mutableListOf<MutableList<Line>>()
        for (line in byTop) {
            val row = rows.lastOrNull()
            val anchor = row?.firstOrNull()
            if (anchor != null &&
                kotlin.math.abs(line.centerY - anchor.centerY) <
                0.5f * maxOf(line.height, anchor.height)
            ) row.add(line) else rows.add(mutableListOf(line))
        }
        return rows.flatMap { it.sortedBy { l -> l.left } }
    }

    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun overlapY(a: Line, b: Line): Float {
        val top = maxOf(a.top, b.top); val bottom = minOf(a.bottom, b.bottom)
        if (bottom <= top) return 0f
        return (bottom - top) / minOf(a.height, b.height)
    }

    /**
     * Merge the Latin and Devanagari passes of the SAME page ("Both"
     * language). A line found by both engines at the same place with the
     * same words is kept once (the longer reading wins); lines only one
     * engine saw are kept. Result is in reading order.
     */
    fun mergePages(a: Page, b: Page): Page {
        val out = a.lines.toMutableList()
        for (line in b.lines) {
            val dupIndex = out.indexOfFirst { existing ->
                overlapY(existing, line) > 0.5f &&
                    (normalize(existing.text) == normalize(line.text) ||
                        normalize(existing.text).contains(normalize(line.text)) ||
                        normalize(line.text).contains(normalize(existing.text)))
            }
            if (dupIndex >= 0) {
                if (line.text.length > out[dupIndex].text.length)
                    out[dupIndex] = line
            } else out.add(line)
        }
        return Page(sortLines(out))
    }

    /** Whole-document text with page separators (single page: no separator). */
    fun assemble(pages: List<Page>): String {
        if (pages.isEmpty()) return ""
        if (pages.size == 1) return pages[0].text
        return pages.mapIndexed { i, page ->
            pageSeparator(i) + "\n" + page.text
        }.joinToString("\n\n")
    }

    /** Split edited document text back into per-page texts. */
    fun splitEdited(edited: String, pageCount: Int): List<String> {
        if (pageCount <= 1) return listOf(edited.trim())
        val parts = mutableListOf<String>()
        var current = StringBuilder()
        var seenSeparator = false
        for (raw in edited.lines()) {
            val line = raw.trim()
            if (line.startsWith(PAGE_SEPARATOR_PREFIX) && line.endsWith("-----")) {
                if (seenSeparator || current.isNotBlank())
                    parts.add(current.toString().trim())
                current = StringBuilder(); seenSeparator = true
            } else current.append(raw).append("\n")
        }
        parts.add(current.toString().trim())
        // Pad / trim to the known page count so exports stay aligned.
        while (parts.size < pageCount) parts.add("")
        return parts.take(pageCount)
    }

    /**
     * Apply the user's corrected text to the OCR pages: when a page's
     * line count is unchanged the original bounding boxes are kept (so
     * the searchable layer stays exactly over the printed words); when
     * lines were added/removed, boxes are spread evenly down the page.
     * This is the "change text" path: corrected words land in the
     * searchable PDF and the Word file.
     */
    fun applyEditedText(pages: List<Page>, edited: String): List<Page> {
        if (pages.isEmpty()) return pages
        val texts = splitEdited(edited, pages.size)
        return pages.mapIndexed { i, page ->
            val newLines = texts[i].lines().map { it.trim() }
                .filter { it.isNotEmpty() }
            if (newLines.size == page.lines.size) {
                Page(page.lines.mapIndexed { j, line ->
                    line.copy(text = newLines[j]) })
            } else if (newLines.isEmpty()) {
                Page(emptyList())
            } else {
                val top0 = page.lines.minOfOrNull { it.top } ?: 0.06f
                val bottom0 = page.lines.maxOfOrNull { it.bottom } ?: 0.94f
                val left0 = page.lines.minOfOrNull { it.left } ?: 0.08f
                val right0 = page.lines.maxOfOrNull { it.right } ?: 0.92f
                val step = (bottom0 - top0) / newLines.size
                Page(newLines.mapIndexed { j, text ->
                    Line(text, left0, top0 + step * j, right0,
                        top0 + step * j + step * 0.8f)
                })
            }
        }
    }

    fun wordCount(text: String): Int =
        text.split(Regex("\\s+")).count { it.isNotBlank() }

    fun charCount(text: String): Int = text.length

    /** True when the text needs the Unicode (Devanagari-safe) PDF font. */
    fun needsUnicodeFont(text: String): Boolean =
        text.any { !SearchablePdf.isWinAnsi(it) }
}

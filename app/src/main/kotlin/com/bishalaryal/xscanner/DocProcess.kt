package com.bishalaryal.xscanner

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin document processing for camera scan (no Android imports,
 * so the synthetic-image tests run on the JVM): edge/quad detection,
 * perspective warp, filters, EXIF orientation mapping, quality sizing.
 * Pixels are ARGB ints, row-major. Corners are normalized 0..1 in
 * TL, TR, BR, BL order unless stated otherwise.
 */
object DocProcess {
    /** Absolute crop drag: result depends only on drag-start crop + total
     *  finger travel, never on per-event deltas, so coalesced/dropped
     *  MOVE events cannot accumulate jitter or drift. Returns l,t,r,b. */
    fun cropDrag(mode: Int, sl: Float, st: Float, sr: Float, sb: Float,
                 dx: Float, dy: Float): FloatArray {
        var l = sl; var t = st; var r = sr; var b = sb
        val minSize = 0.12f
        when (mode) {
            1 -> { l += dx; t += dy }
            2 -> { r -= dx; t += dy }
            3 -> { l += dx; b -= dy }
            4 -> { r -= dx; b -= dy }
            5 -> l += dx
            6 -> r -= dx
            7 -> t += dy
            8 -> b -= dy
            9 -> {
                val mx = dx.coerceIn(-sl, sr); val my = dy.coerceIn(-st, sb)
                l += mx; r -= mx; t += my; b -= my
            }
        }
        // Clamp each moving side against the FIXED opposite side from
        // drag start (not the just-mutated value) — no oscillation.
        if (mode in intArrayOf(1,3,5)) l = l.coerceIn(0f, 1f - minSize - sr)
        if (mode in intArrayOf(2,4,6)) r = r.coerceIn(0f, 1f - minSize - sl)
        if (mode in intArrayOf(1,2,7)) t = t.coerceIn(0f, 1f - minSize - sb)
        if (mode in intArrayOf(3,4,8)) b = b.coerceIn(0f, 1f - minSize - st)
        return floatArrayOf(l, t, r, b)
    }

    data class Pt(val x: Float, val y: Float)

    // ---------- basic pixel helpers ----------
    fun luminance(argb: Int): Int {
        val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
    fun toGray(pixels: IntArray): IntArray = IntArray(pixels.size) { luminance(pixels[it]) }

    fun boxBlur(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (radius <= 0 || w <= 0 || h <= 0) return src.copyOf()
        val tmp = IntArray(src.size); val out = IntArray(src.size)
        for (y in 0 until h) {
            var sum = 0; val row = y * w
            for (x in -radius..radius) sum += src[row + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / (2 * radius + 1)
                sum -= src[row + (x - radius).coerceIn(0, w - 1)]
                sum += src[row + (x + radius + 1).coerceIn(0, w - 1)]
            }
        }
        for (x in 0 until w) {
            var sum = 0
            for (y in -radius..radius) sum += tmp[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / (2 * radius + 1)
                sum -= tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                sum += tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
            }
        }
        return out
    }

    /** Otsu threshold over a 0..255 histogram; -1 when the image is flat. */
    fun otsu(values: IntArray): Int {
        val hist = LongArray(256)
        for (v in values) hist[v.coerceIn(0, 255)]++
        val total = values.size.toLong(); if (total == 0L) return -1
        var sumAll = 0.0; for (i in 0..255) sumAll += i * hist[i].toDouble()
        var sumB = 0.0; var wB = 0L; var best = -1.0; var bestT = -1
        for (t in 0..255) {
            wB += hist[t]; if (wB == 0L) continue
            val wF = total - wB; if (wF == 0L) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB; val mF = (sumAll - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; bestT = t }
        }
        return bestT
    }

    // ---------- quad geometry ----------
    fun quadArea(q: List<Pt>): Float {
        var a = 0f
        for (i in q.indices) {
            val p = q[i]; val n = q[(i + 1) % q.size]
            a += p.x * n.y - n.x * p.y
        }
        return abs(a) / 2f
    }
    fun isConvex(q: List<Pt>): Boolean {
        if (q.size != 4) return false
        var sign = 0
        for (i in 0 until 4) {
            val a = q[i]; val b = q[(i + 1) % 4]; val c = q[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-6f) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }
    /** Order 4 points TL, TR, BR, BL (image coordinates, y down). */
    fun orderQuad(pts: List<Pt>): List<Pt> {
        require(pts.size == 4)
        val bySum = pts.sortedBy { it.x + it.y }
        val tl = bySum.first(); val br = bySum.last()
        val rest = pts.filter { it !== tl && it !== br }
        val tr = rest.maxByOrNull { it.x - it.y } ?: rest[0]
        val bl = rest.first { it !== tr }
        return listOf(tl, tr, br, bl)
    }
    fun defaultCorners(inset: Float = 0.06f): FloatArray = floatArrayOf(
        inset, inset, 1f - inset, inset, 1f - inset, 1f - inset, inset, 1f - inset)

    private fun convexHull(points: List<Pt>): List<Pt> {
        if (points.size < 3) return points
        val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        fun cross(o: Pt, a: Pt, b: Pt) =
            (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val lower = mutableListOf<Pt>()
        for (p in sorted) {
            while (lower.size >= 2 &&
                cross(lower[lower.size - 2], lower.last(), p) <= 0f)
                lower.removeAt(lower.lastIndex)
            lower.add(p)
        }
        val upper = mutableListOf<Pt>()
        for (p in sorted.asReversed()) {
            while (upper.size >= 2 &&
                cross(upper[upper.size - 2], upper.last(), p) <= 0f)
                upper.removeAt(upper.lastIndex)
            upper.add(p)
        }
        return (lower.dropLast(1) + upper.dropLast(1))
    }

    /** Douglas-Peucker on a closed polygon; grows epsilon until <= 4 pts. */
    private fun approxQuad(hull: List<Pt>): List<Pt>? {
        if (hull.size < 4) return null
        if (hull.size == 4) return hull
        val perim = (0 until hull.size).sumOf { i ->
            val a = hull[i]; val b = hull[(i + 1) % hull.size]
            sqrt(((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)).toDouble())
        }.toFloat()
        var eps = perim * 0.01f
        repeat(24) {
            val approx = simplifyClosed(hull, eps)
            if (approx.size == 4) return approx
            if (approx.size < 4) return null
            eps *= 1.35f
        }
        return null
    }
    private fun simplifyClosed(poly: List<Pt>, eps: Float): List<Pt> {
        // Split the ring at the two farthest-apart points, simplify chains.
        var ai = 0; var bi = poly.size / 2; var best = -1f
        for (i in poly.indices) for (j in i + 1 until poly.size) {
            val dx = poly[i].x - poly[j].x; val dy = poly[i].y - poly[j].y
            val d = dx * dx + dy * dy
            if (d > best) { best = d; ai = i; bi = j }
        }
        fun chain(from: Int, to: Int): List<Pt> {
            val out = mutableListOf<Pt>(); var i = from
            while (true) { out.add(poly[i]); if (i == to) break; i = (i + 1) % poly.size }
            return out
        }
        fun dp(pts: List<Pt>): List<Pt> {
            if (pts.size <= 2) return pts
            val a = pts.first(); val b = pts.last()
            val dx = b.x - a.x; val dy = b.y - a.y
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
            var maxD = 0f; var maxI = -1
            for (i in 1 until pts.lastIndex) {
                val d = abs(dy * pts[i].x - dx * pts[i].y + b.x * a.y - b.y * a.x) / len
                if (d > maxD) { maxD = d; maxI = i }
            }
            if (maxD <= eps || maxI < 0) return listOf(a, b)
            val left = dp(pts.subList(0, maxI + 1))
            val right = dp(pts.subList(maxI, pts.size))
            return left.dropLast(1) + right
        }
        val c1 = dp(chain(ai, bi)); val c2 = dp(chain(bi, ai))
        return c1.dropLast(1) + c2.dropLast(1)
    }

    private fun validQuad(q: List<Pt>, w: Int, h: Int): Boolean {
        if (q.size != 4 || !isConvex(q)) return false
        val areaFrac = quadArea(q) / (w.toFloat() * h)
        if (areaFrac < 0.12f || areaFrac > 0.985f) return false
        // A quad glued to all four frame edges is the frame, not paper.
        val touchL = q.count { it.x <= 2f }; val touchR = q.count { it.x >= w - 3f }
        val touchT = q.count { it.y <= 2f }; val touchB = q.count { it.y >= h - 3f }
        if (touchL >= 2 && touchR >= 2 && touchT >= 2 && touchB >= 2) return false
        return true
    }

    /**
     * Detect the document quad in a grayscale image (downscaled copy).
     * Tries bright-paper segmentation first, then strong edges.
     * Returns normalized corners TL,TR,BR,BL, or null (caller falls
     * back to manual corners — detection failure is never a dead end).
     */
    fun detectQuad(grayIn: IntArray, w: Int, h: Int): FloatArray? {
        if (w < 40 || h < 40 || grayIn.size < w * h) return null
        val gray = boxBlur(grayIn, w, h, 2)
        // 1) Bright paper: Otsu split, largest bright component hull.
        val t = otsu(gray)
        if (t in 20..245) {
            val mask = BooleanArray(w * h) { gray[it] > t }
            val comp = largestComponent(mask, w, h)
            if (comp != null) {
                val hull = convexHull(comp)
                val quad = approxQuad(hull)?.let { orderQuad(it) }
                if (quad != null && validQuad(quad, w, h))
                    return normalize(quad, w, h)
            }
        }
        // 2) Edges: Sobel magnitude, strong-edge points hull.
        val mag = IntArray(w * h)
        var maxMag = 1
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = -gray[i - w - 1] - 2 * gray[i - 1] - gray[i + w - 1] +
                gray[i - w + 1] + 2 * gray[i + 1] + gray[i + w + 1]
            val gy = -gray[i - w - 1] - 2 * gray[i - w] - gray[i - w + 1] +
                gray[i + w - 1] + 2 * gray[i + w] + gray[i + w + 1]
            val m = abs(gx) + abs(gy); mag[i] = m; if (m > maxMag) maxMag = m
        }
        val edgeT = max(120, maxMag / 4)
        val pts = mutableListOf<Pt>()
        for (y in 0 until h step 2) for (x in 0 until w step 2)
            if (mag[y * w + x] >= edgeT) pts.add(Pt(x.toFloat(), y.toFloat()))
        if (pts.size >= 40) {
            val quad = approxQuad(convexHull(pts))?.let { orderQuad(it) }
            if (quad != null && validQuad(quad, w, h))
                return normalize(quad, w, h)
        }
        return null
    }
    private fun normalize(q: List<Pt>, w: Int, h: Int): FloatArray {
        val out = FloatArray(8)
        q.forEachIndexed { i, p ->
            out[i * 2] = (p.x / w).coerceIn(0f, 1f)
            out[i * 2 + 1] = (p.y / h).coerceIn(0f, 1f)
        }
        return out
    }
    /** Boundary-ish sample points of the largest true component. */
    private fun largestComponent(mask: BooleanArray, w: Int, h: Int): List<Pt>? {
        val seen = BooleanArray(w * h)
        var best: List<Pt>? = null; var bestSize = 0
        val stack = ArrayDeque<Int>()
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var size = 0; val boundary = mutableListOf<Pt>()
            stack.clear(); stack.add(start); seen[start] = true
            while (stack.isNotEmpty()) {
                val i = stack.removeLast(); size++
                val x = i % w; val y = i / w
                var edge = false
                if (x > 0) { if (mask[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack.add(i - 1) } else if (!mask[i - 1]) edge = true } else edge = true
                if (x < w - 1) { if (mask[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack.add(i + 1) } else if (!mask[i + 1]) edge = true } else edge = true
                if (y > 0) { if (mask[i - w] && !seen[i - w]) { seen[i - w] = true; stack.add(i - w) } else if (!mask[i - w]) edge = true } else edge = true
                if (y < h - 1) { if (mask[i + w] && !seen[i + w]) { seen[i + w] = true; stack.add(i + w) } else if (!mask[i + w]) edge = true } else edge = true
                if (edge && (x % 2 == 0 || y % 2 == 0)) boundary.add(Pt(x.toFloat(), y.toFloat()))
            }
            if (size > bestSize) { bestSize = size; best = boundary }
        }
        // Paper should cover a real share of the frame, not a lamp glare.
        if (bestSize < w * h * 0.10) return null
        return best
    }

    // ---------- perspective warp ----------
    /** Homography mapping src quad -> dst quad (4 points each), 3x3 row-major. */
    fun homography(src: List<Pt>, dst: List<Pt>): DoubleArray? {
        // Solve 8x8 linear system (Gaussian elimination with pivoting).
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val (x, y) = src[i]; val (u, v) = dst[i]
            a[i * 2] = doubleArrayOf(x.toDouble(), y.toDouble(), 1.0, 0.0, 0.0, 0.0,
                -u.toDouble() * x, -u.toDouble() * y, u.toDouble())
            a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x.toDouble(), y.toDouble(), 1.0,
                -v.toDouble() * x, -v.toDouble() * y, v.toDouble())
        }
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-12) return null
            if (pivot != col) { val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp }
            val d = a[col][col]
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col] / d
                if (f == 0.0) continue
                for (c in col until 9) a[r][c] -= f * a[col][c]
            }
        }
        return DoubleArray(9) { i -> if (i < 8) a[i][8] / a[i][i] else 1.0 }
    }

    /**
     * Warp the quad region of [pixels] into an outW x outH rectangle
     * (bilinear). Corners normalized TL,TR,BR,BL. White outside source.
     */
    fun warp(pixels: IntArray, w: Int, h: Int, corners: FloatArray,
             outW: Int, outH: Int): IntArray {
        val src = (0 until 4).map {
            Pt(corners[it * 2] * (w - 1), corners[it * 2 + 1] * (h - 1)) }
        val dst = listOf(Pt(0f, 0f), Pt(outW - 1f, 0f),
            Pt(outW - 1f, outH - 1f), Pt(0f, outH - 1f))
        val inv = homography(dst, src) ?: return IntArray(outW * outH) { 0xFFFFFFFF.toInt() }
        val out = IntArray(outW * outH)
        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                val den = inv[6] * ox + inv[7] * oy + inv[8]
                val sx = ((inv[0] * ox + inv[1] * oy + inv[2]) / den).toFloat()
                val sy = ((inv[3] * ox + inv[4] * oy + inv[5]) / den).toFloat()
                out[oy * outW + ox] = bilinear(pixels, w, h, sx, sy)
            }
        }
        return out
    }
    private fun bilinear(p: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        if (x < 0f || y < 0f || x > w - 1 || y > h - 1) return 0xFFFFFFFF.toInt()
        val x0 = x.toInt().coerceIn(0, w - 1); val y0 = y.toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
        val fx = x - x0; val fy = y - y0
        fun ch(shift: Int): Int {
            val c00 = (p[y0 * w + x0] shr shift) and 0xFF
            val c10 = (p[y0 * w + x1] shr shift) and 0xFF
            val c01 = (p[y1 * w + x0] shr shift) and 0xFF
            val c11 = (p[y1 * w + x1] shr shift) and 0xFF
            val top = c00 + (c10 - c00) * fx; val bot = c01 + (c11 - c01) * fx
            return (top + (bot - top) * fy).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    // ---------- filters (v0.6.0: eleven, our own implementations) ----------
    val FILTERS = listOf("Original", "Enhanced", "Magic", "Magic Pro",
        "No Shadow", "Lighten", "Grayscale", "B&W", "B&W Pro", "Sepia", "Invert")
    fun applyFilter(pixels: IntArray, w: Int, h: Int, filter: String): IntArray {
        if (pixels.isEmpty() || w <= 0 || h <= 0) return pixels
        return when (filter) {
            "Grayscale" -> IntArray(pixels.size) {
                val g = luminance(pixels[it])
                (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
            "B&W" -> adaptiveBw(pixels, w, h)
            "B&W Pro" -> bwPro(pixels, w, h)
            "Enhanced" -> enhanced(pixels)
            "Magic" -> magic(pixels, w, h, pro = false)
            "Magic Pro" -> magic(pixels, w, h, pro = true)
            "No Shadow" -> flattenLight(pixels, w, h, 0.85f, 248f)
            "Lighten" -> lighten(pixels)
            "Sepia" -> sepia(pixels)
            "Invert" -> IntArray(pixels.size) {
                val px = pixels[it]
                (0xFF shl 24) or ((255 - ((px shr 16) and 0xFF)) shl 16) or
                    ((255 - ((px shr 8) and 0xFF)) shl 8) or (255 - (px and 0xFF)) }
            else -> pixels
        }
    }

    private fun pack(r: Float, g: Float, b: Float): Int =
        (0xFF shl 24) or (r.toInt().coerceIn(0, 255) shl 16) or
            (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)

    /**
     * Illumination flattening: estimate the slow background light with a
     * large-radius blur of luminance, then scale every channel by
     * target/background. Shadows and vignetting lift toward white while
     * ink (much darker than its local background) stays dark. One gray
     * array + one blurred array + output: bounded, O(n) sliding blur.
     */
    fun flattenLight(pixels: IntArray, w: Int, h: Int,
                     strength: Float, target: Float): IntArray {
        val radius = (max(w, h) / 24).coerceIn(8, 80)
        val bg = boxBlur(toGray(pixels), w, h, radius)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val local = max(bg[i], 24).toFloat()
            val gain = 1f + (target / local - 1f) * strength
            val px = pixels[i]
            out[i] = pack(((px shr 16) and 0xFF) * gain,
                ((px shr 8) and 0xFF) * gain, (px and 0xFF) * gain)
        }
        return out
    }

    /** Magic: flatten light, stretch contrast, mild saturation.
     *  Magic Pro adds a stronger flatten, more saturation and an
     *  unsharp pass so text edges read crisper. */
    fun magic(pixels: IntArray, w: Int, h: Int, pro: Boolean): IntArray {
        var img = flattenLight(pixels, w, h, if (pro) 0.95f else 0.8f, 252f)
        img = enhanced(img)
        val sat = if (pro) 1.28f else 1.12f
        for (i in img.indices) {
            val px = img[i]
            val r = ((px shr 16) and 0xFF).toFloat()
            val g = ((px shr 8) and 0xFF).toFloat()
            val b = (px and 0xFF).toFloat()
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            img[i] = pack(lum + (r - lum) * sat, lum + (g - lum) * sat,
                lum + (b - lum) * sat)
        }
        if (pro) img = unsharp(img, w, h, 0.7f)
        return img
    }

    /** Unsharp mask on luminance detail, added back to every channel. */
    fun unsharp(pixels: IntArray, w: Int, h: Int, amount: Float): IntArray {
        val blur = boxBlur(toGray(pixels), w, h, 2)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val px = pixels[i]
            val detail = (luminance(px) - blur[i]) * amount
            out[i] = pack(((px shr 16) and 0xFF) + detail,
                ((px shr 8) and 0xFF) + detail, (px and 0xFF) + detail)
        }
        return out
    }

    /** Gentle gamma lift: shadows open up, highlights barely move. */
    fun lighten(pixels: IntArray): IntArray {
        val lut = IntArray(256) {
            (255.0 * Math.pow(it / 255.0, 0.62)).toInt().coerceIn(0, 255) }
        return IntArray(pixels.size) {
            val px = pixels[it]
            (0xFF shl 24) or (lut[(px shr 16) and 0xFF] shl 16) or
                (lut[(px shr 8) and 0xFF] shl 8) or lut[px and 0xFF] }
    }

    fun sepia(pixels: IntArray): IntArray = IntArray(pixels.size) {
        val px = pixels[it]
        val r = ((px shr 16) and 0xFF).toFloat()
        val g = ((px shr 8) and 0xFF).toFloat()
        val b = (px and 0xFF).toFloat()
        pack(0.393f * r + 0.769f * g + 0.189f * b,
            0.349f * r + 0.686f * g + 0.168f * b,
            0.272f * r + 0.534f * g + 0.131f * b) }

    /** B&W Pro: tighter adaptive window, then isolated-speckle cleanup
     *  (a lone black pixel in white, or lone white hole in black, flips). */
    fun bwPro(pixels: IntArray, w: Int, h: Int): IntArray {
        val bw = adaptiveBw(pixels, w, h, winDiv = 28, offset = 9)
        if (w < 3 || h < 3) return bw
        val src = bw.copyOf()
        fun black(i: Int) = (src[i] and 0xFF) == 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            var neighbours = 0
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                if (black(i + dy * w + dx)) neighbours++
            }
            if (black(i) && neighbours == 0)
                bw[i] = (0xFF shl 24) or 0xFFFFFF
            else if (!black(i) && neighbours == 8)
                bw[i] = (0xFF shl 24)
        }
        return bw
    }

    /** Contrast stretch (2%/98% percentile) + mild saturation + white lift. */
    fun enhanced(pixels: IntArray): IntArray {
        val gray = toGray(pixels)
        val hist = LongArray(256); for (g in gray) hist[g]++
        val total = pixels.size.toLong()
        fun pct(p: Double): Int {
            var acc = 0L; val target = (total * p).toLong()
            for (i in 0..255) { acc += hist[i]; if (acc >= target) return i }
            return 255
        }
        val lo = pct(0.02); val hi = max(pct(0.98), lo + 20)
        val scale = 255f / (hi - lo)
        return IntArray(pixels.size) { i ->
            val px = pixels[i]
            var r = (((px shr 16) and 0xFF) - lo) * scale
            var g = (((px shr 8) and 0xFF) - lo) * scale
            var b = ((px and 0xFF) - lo) * scale
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            r = lum + (r - lum) * 1.15f; g = lum + (g - lum) * 1.15f
            b = lum + (b - lum) * 1.15f
            (0xFF shl 24) or (r.toInt().coerceIn(0, 255) shl 16) or
                (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)
        }
    }

    /** Adaptive threshold via integral image — clean B&W under shadows. */
    fun adaptiveBw(pixels: IntArray, w: Int, h: Int,
                   winDiv: Int = 16, offset: Int = 12): IntArray {
        val gray = toGray(pixels)
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            for (x in 0 until w) {
                rowSum += gray[y * w + x]
                integral[(y + 1) * (w + 1) + x + 1] =
                    integral[y * (w + 1) + x + 1] + rowSum
            }
        }
        val win = (max(w, h) / winDiv.coerceAtLeast(4)).coerceIn(15, 201) or 1
        val half = win / 2
        val out = IntArray(pixels.size)
        for (y in 0 until h) {
            val y0 = max(0, y - half); val y1 = min(h, y + half + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - half); val x1 = min(w, x + half + 1)
                val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] -
                    integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
                val mean = sum / ((x1 - x0) * (y1 - y0))
                val v = if (gray[y * w + x] < mean - offset) 0 else 255
                out[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return out
    }

    // ---------- sizing / EXIF ----------
    /** Page aspect (w/h) for the camera page-size chips. */
    fun pageAspect(size: String): Float = when (size) {
        "Letter" -> 215.9f / 279.4f
        "ID card" -> 85.6f / 54f          // landscape
        else -> 210f / 297f               // A4
    }
    /** PDF page size in 1/300 inch for the camera page-size chips. */
    fun pageSize300(size: String): Pair<Int, Int> = when (size) {
        "Letter" -> 2550 to 3300
        "ID card" -> 1011 to 638
        else -> 2480 to 3508
    }
    /**
     * Output pixel dims for a warped page: page aspect, long edge capped
     * by quality and by the source quad's own size (never upscale much).
     */
    fun outputDims(corners: FloatArray, srcW: Int, srcH: Int,
                   size: String, qualityMaxDim: Int): Pair<Int, Int> {
        fun dist(a: Int, b: Int): Float {
            val dx = (corners[a * 2] - corners[b * 2]) * srcW
            val dy = (corners[a * 2 + 1] - corners[b * 2 + 1]) * srcH
            return sqrt(dx * dx + dy * dy)
        }
        val quadW = max(dist(0, 1), dist(3, 2))
        val quadH = max(dist(0, 3), dist(1, 2))
        val aspect = pageAspect(size)
        var longEdge = min(qualityMaxDim.toFloat(), max(quadW, quadH) * 1.05f)
        longEdge = longEdge.coerceAtLeast(400f)
        return if (aspect <= 1f) {
            val hgt = longEdge.toInt(); max(1, (hgt * aspect).toInt()) to hgt
        } else {
            val wid = longEdge.toInt(); wid to max(1, (wid / aspect).toInt())
        }
    }
    /** Downscale dims keeping aspect; returns input when already small. */
    fun scaledDims(w: Int, h: Int, maxDim: Int): Pair<Int, Int> {
        val m = max(w, h); if (m <= maxDim || m <= 0) return w to h
        val s = maxDim.toFloat() / m
        return max(1, (w * s).toInt()) to max(1, (h * s).toInt())
    }
    /**
     * EXIF orientation -> (rotation degrees clockwise, flip horizontal).
     * Values are android.media.ExifInterface ORIENTATION_* constants.
     */
    /** Home search: case-insensitive substring, blank query matches all. */
    fun matchesQuery(name: String, query: String): Boolean {
        val q = query.trim().lowercase()
        return q.isEmpty() || name.lowercase().contains(q)
    }
    /** ID-card compose layout on an A4 portrait canvas: front rect
     *  then back rect as [l,t,r,b] fractions, card aspect 85.6x54. */
    fun idCardLayout(): List<FloatArray> {
        val cardAspect = 85.6f / 54f
        val w = 0.86f; val h = w / cardAspect * (210f / 297f)
        val l = (1f - w) / 2f
        return listOf(
            floatArrayOf(l, 0.08f, l + w, 0.08f + h),
            floatArrayOf(l, 0.16f + h, l + w, 0.16f + 2 * h))
    }
    /** Cap imported PDF pages so a huge file cannot flood the session. */
    fun pdfImportCount(total: Int, cap: Int = 50): Int =
        total.coerceIn(0, cap)

    fun exifTransform(orientation: Int): Pair<Int, Boolean> = when (orientation) {
        2 -> 0 to true        // FLIP_HORIZONTAL
        3 -> 180 to false     // ROTATE_180
        4 -> 180 to true      // FLIP_VERTICAL
        5 -> 90 to true       // TRANSPOSE
        6 -> 90 to false      // ROTATE_90
        7 -> 270 to true      // TRANSVERSE
        8 -> 270 to false     // ROTATE_270
        else -> 0 to false
    }

    // ---------- v0.6.0 pure helpers: stitch, book, overlay, library ----------
    /** Long-image layout: every page scaled to [targetW], stacked with
     *  [gap] px between; total height capped by shrinking the width.
     *  Returns (width, height, scaled page heights). */
    fun stitchLayout(sizes: List<Pair<Int, Int>>, targetW: Int = 1400,
                     gap: Int = 16, maxH: Int = 20000): Triple<Int, Int, List<Int>> {
        if (sizes.isEmpty()) return Triple(0, 0, emptyList())
        var w = targetW.coerceIn(200, 2400)
        fun heights(width: Int) = sizes.map {
            max(1, (it.second.toFloat() * width / max(1, it.first)).toInt()) }
        var hs = heights(w)
        var total = hs.sum() + gap * (sizes.size - 1)
        if (total > maxH) {
            w = max(200, (w.toFloat() * maxH / total).toInt())
            hs = heights(w); total = hs.sum() + gap * (sizes.size - 1)
        }
        return Triple(w, total, hs)
    }

    /** Book spread split rects [l,t,r,b] in pixels: left page, right
     *  page, trimming a small centre gutter shadow strip. */
    fun bookRects(w: Int, h: Int): List<IntArray> {
        val gutter = max(1, w / 100)
        val mid = w / 2
        return listOf(
            intArrayOf(0, 0, max(1, mid - gutter), h),
            intArrayOf(min(w - 1, mid + gutter), 0, w, h))
    }
    /** Split spread pixels into (left, lw, right, rw); height unchanged. */
    fun splitBook(pixels: IntArray, w: Int, h: Int):
            Pair<Pair<IntArray, Int>, Pair<IntArray, Int>> {
        val (l, r) = bookRects(w, h)
        fun crop(rect: IntArray): Pair<IntArray, Int> {
            val cw = rect[2] - rect[0]
            val out = IntArray(cw * h)
            for (y in 0 until h)
                System.arraycopy(pixels, y * w + rect[0], out, y * cw, cw)
            return out to cw
        }
        return crop(l) to crop(r)
    }

    /** Largest corner movement between two normalized quads (auto-capture
     *  stability); 1f when either quad is missing/invalid. */
    fun quadMovement(a: FloatArray?, b: FloatArray?): Float {
        if (a == null || b == null || a.size < 8 || b.size < 8) return 1f
        var m = 0f
        for (i in 0 until 4) {
            val dx = a[i * 2] - b[i * 2]; val dy = a[i * 2 + 1] - b[i * 2 + 1]
            m = max(m, sqrt(dx * dx + dy * dy))
        }
        return m
    }

    /**
     * Alpha-composite [overlay] (ARGB, may be transparent) scaled into
     * the rect (dx,dy,dw,dh) of [base]; [alpha] 0..1 extra opacity.
     * Returns a new array the same size as base — signature/watermark
     * flattening never changes page dimensions.
     */
    fun composite(base: IntArray, bw: Int, bh: Int,
                  overlay: IntArray, ow: Int, oh: Int,
                  dx: Int, dy: Int, dw: Int, dh: Int,
                  alpha: Float = 1f): IntArray {
        val out = base.copyOf()
        if (ow <= 0 || oh <= 0 || dw <= 0 || dh <= 0) return out
        val aMul = alpha.coerceIn(0f, 1f)
        for (y in 0 until dh) {
            val ty = dy + y; if (ty < 0 || ty >= bh) continue
            val sy = (y.toLong() * oh / dh).toInt().coerceIn(0, oh - 1)
            for (x in 0 until dw) {
                val tx = dx + x; if (tx < 0 || tx >= bw) continue
                val sx = (x.toLong() * ow / dw).toInt().coerceIn(0, ow - 1)
                val src = overlay[sy * ow + sx]
                val sa = ((src ushr 24) and 0xFF) / 255f * aMul
                if (sa <= 0f) continue
                val i = ty * bw + tx; val dst = out[i]
                fun mix(shift: Int): Int {
                    val s = (src shr shift) and 0xFF
                    val d = (dst shr shift) and 0xFF
                    return (s * sa + d * (1f - sa)).toInt().coerceIn(0, 255)
                }
                out[i] = (0xFF shl 24) or (mix(16) shl 16) or
                    (mix(8) shl 8) or mix(0)
            }
        }
        return out
    }

    // Library organisation (folders/tags/sort/search), pure + tested.
    data class LibraryDoc(val name: String, val folder: String,
                          val tags: List<String>, val time: Long,
                          val size: Long, val pages: Int, val id: String = "")
    val SORTS = listOf("Newest", "Oldest", "Name A-Z", "Name Z-A",
        "Largest", "Smallest", "Most pages", "Fewest pages")
    /** folder "" = all, "Unfiled" = no folder; tag "" = all tags. */
    fun filterLibrary(docs: List<LibraryDoc>, query: String,
                      folder: String, tag: String, sort: String): List<LibraryDoc> {
        val q = query.trim().lowercase()
        val kept = docs.filter { d ->
            (folder.isEmpty() || (folder == "Unfiled" && d.folder.isBlank()) ||
                d.folder.equals(folder, true)) &&
            (tag.isEmpty() || d.tags.any { it.equals(tag, true) }) &&
            (q.isEmpty() || d.name.lowercase().contains(q) ||
                d.folder.lowercase().contains(q) ||
                d.tags.any { it.lowercase().contains(q) })
        }
        return when (sort) {
            "Oldest" -> kept.sortedBy { it.time }
            "Name A-Z" -> kept.sortedBy { it.name.lowercase() }
            "Name Z-A" -> kept.sortedByDescending { it.name.lowercase() }
            "Largest" -> kept.sortedByDescending { it.size }
            "Smallest" -> kept.sortedBy { it.size }
            "Most pages" -> kept.sortedByDescending { it.pages }
            "Fewest pages" -> kept.sortedBy { it.pages }
            else -> kept.sortedByDescending { it.time }
        }
    }
    /** " work, Receipts ,work " -> ["work", "Receipts"] (max 12). */
    fun parseTags(raw: String): List<String> {
        val seen = mutableSetOf<String>(); val out = mutableListOf<String>()
        raw.split(',', ';', '\n').forEach {
            val t = it.trim().take(32)
            if (t.isNotEmpty() && seen.add(t.lowercase()) && out.size < 12)
                out.add(t)
        }
        return out
    }
}

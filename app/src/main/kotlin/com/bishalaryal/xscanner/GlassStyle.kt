package com.bishalaryal.xscanner

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * Liquid Glass v3 — Android Views expression (bato 1, glass-style).
 *
 * Token values are the exact LiquidGlassKit v3.0.0 numbers (FileSpace
 * v0.3.0 shipped Glass.kt; kit LIQUID-GLASS.md R0 Views equivalent:
 * same numeric values, labelled glass-style, never true refraction).
 * The kit itself is Compose + recorded-backdrop blur/lens
 * (real backdrop blur + lens refraction) and does not drop into this
 * Views app, so the same material is re-expressed natively here:
 *
 *  - translucent tint at the v3 alphas (surface/card/chip/panel/dialog)
 *  - 1dp border (dark white 0.22, light black 0.10) + specular rim
 *    white 0.45 at 1.5dp, always drawn
 *  - top-edge highlight at HighlightAlpha 0.35
 *  - lens curve/refraction illusion: a curved specular arc hugging
 *    the top edge, a rim gradient (bright top-left, softer at the
 *    bottom), layered inner-glow strokes and a soft lower inner
 *    shadow, scaled by the kit LensHeight/LensAmount proportions.
 *
 * Honest limit: true backdrop refraction (content bending through
 * the lens) and real backdrop blur of scrolling content are
 * Compose/Backdrop-only; in Views they cannot be replicated without
 * recording the content layer. API 31+ RenderEffect blur is used
 * only on decorative glow layers behind the bars (see MainActivity),
 * never on readable content.
 *
 * White-band rule (kit v0.2.1): NO elevation shadow under a
 * translucent glass surface — depth comes from border + alpha.
 */
object GlassTokens {
    // LiquidGlassKit v3.0.0 exact alphas — do not invent new values.
    const val SURFACE_ALPHA = 0.62f       // bars/top boxes over content
    const val FALLBACK_ALPHA = 0.94f      // plain translucent fallback
    const val CARD_ALPHA = 0.96f          // in-content cards/top boxes
    const val PANEL_ALPHA = 0.92f         // panels / toast / nav indicator
    const val CHIP_ALPHA = 0.94f          // chips, headers, inputs
    const val DIALOG_ALPHA = 0.97f        // dialogs/sheets/menus
    const val UPDATE_CARD_ALPHA = 0.97f   // frosted update card (dialog)
    const val HIGHLIGHT_ALPHA = 0.35f     // top edge highlight
    const val BORDER_ALPHA_LIGHT = 0.55f  // token; light border drawn black 0.10
    const val BORDER_DRAWN_LIGHT = 0.10f  // black hairline on light
    const val BORDER_ALPHA_DARK = 0.22f   // white on dark
    const val SPECULAR_ALPHA = 0.45f      // specular rim, always drawn
    const val SPECULAR_STROKE_DP = 1.5f
    const val SELECTED_ALPHA = 0.96f      // selected chip/button glass
    const val UNSELECTED_ALPHA = 0.88f    // nav item unselected
    const val GLASS_OFF_ALPHA = 0.97f     // kill-switch near-opaque
    const val MIN_INTENSITY = 0.4f
    const val MAX_INTENSITY = 1.6f

    // v3 blur / lens geometry (dp), scaled by user intensity.
    const val BLUR_RADIUS_DP = 10f
    const val LENS_HEIGHT_DP = 24f
    const val LENS_AMOUNT_DP = 36f
    const val BUTTON_BLUR_RADIUS_DP = 4f
    const val BUTTON_LENS_HEIGHT_DP = 16f
    const val BUTTON_LENS_AMOUNT_DP = 30f
    const val MIN_BLUR_API = 31           // RenderEffect
    const val MIN_LENS_API = 33           // RuntimeShader (Compose kit)

    // v3 toggle / slider values (Views GlassSwitch/SeekBar styling).
    val TOGGLE_ON: Int = Color.parseColor("#30C453")
    val SLIDER_FILL: Int = Color.parseColor("#0A84FF")
    const val TOGGLE_ON_ALPHA = 0.62f
    const val TOGGLE_OFF_ALPHA = 0.34f
    const val TOGGLE_THUMB_ALPHA = 0.94f

    fun clampIntensity(v: Float): Float =
        if (v.isNaN()) 1f else v.coerceIn(MIN_INTENSITY, MAX_INTENSITY)

    // Kit glass surface colors.
    val SURFACE_LIGHT: Int = Color.parseColor("#FAFAFA")
    val SURFACE_DARK: Int = Color.parseColor("#121212")

    // Kit radius scale (dp).
    const val RADIUS_XS = 10
    const val RADIUS_SM = 14
    const val RADIUS_MD = 20
    const val RADIUS_LG = 26
    const val RADIUS_CARD = 20            // v3 GlassCard
    const val RADIUS_PANEL = 24           // v3 GlassPanel
    const val RADIUS_TOPBOX = 18          // v3 category/top boxes
    const val RADIUS_SHEET = 28

    // Kit fixed update-card size (dp); height capped to the screen.
    const val UPDATE_CARD_WIDTH_DP = 340
    const val UPDATE_CARD_HEIGHT_DP = 480

    fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(),
            Color.red(color), Color.green(color), Color.blue(color))

    /** Blend [fg] over [bg] by [t] (0 = bg, 1 = fg), opaque result. */
    fun blend(fg: Int, bg: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(bg) + (Color.red(fg) - Color.red(bg)) * k).toInt(),
            (Color.green(bg) + (Color.green(fg) - Color.green(bg)) * k).toInt(),
            (Color.blue(bg) + (Color.blue(fg) - Color.blue(bg)) * k).toInt())
    }
}

/**
 * One glass surface: translucent fill + lens-curve specular arc +
 * rim gradient border + inner glow. All paints/shaders are cached;
 * shaders are rebuilt only when bounds change, never per frame.
 *
 * @param fillRgb base color (alpha replaced by [fillAlpha])
 * @param fillAlpha kit alpha for this element kind
 * @param radiusPx corner radius in px
 * @param dark current theme
 * @param density display density for dp-scaled lens geometry
 * @param borderRgb explicit border color, or null for the kit white rim
 * @param lens true for the curved specular/refraction illusion
 * @param intensity user intensity 0.4..1.6 (kit range), scales highlight
 */
class GlassDrawable(
    fillRgb: Int,
    private val fillAlpha: Float,
    private val radiusPx: Float,
    private val dark: Boolean,
    private val density: Float,
    borderRgb: Int? = null,
    private val lens: Boolean = true,
    intensity: Float = 1f
) : Drawable() {

    private val fillColor = GlassTokens.withAlpha(fillRgb, fillAlpha)
    private val borderBase = borderRgb
    private val highlightK = (GlassTokens.HIGHLIGHT_ALPHA *
        GlassTokens.clampIntensity(intensity)).coerceIn(0f, 0.85f)
    private val borderAlpha = if (dark) GlassTokens.BORDER_ALPHA_DARK
        else GlassTokens.BORDER_DRAWN_LIGHT

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = fillColor
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = maxOf(1f, density)
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        strokeWidth = GlassTokens.SPECULAR_STROKE_DP * density
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = maxOf(1f, density)
    }
    private val rect = RectF()
    private val arcPath = Path()
    private var shaderW = -1
    private var shaderH = -1

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
        // Inset half the rim width so the border is never clipped.
        val inset = rimPaint.strokeWidth / 2f
        rect.inset(inset, inset)
        if (bounds.width() != shaderW || bounds.height() != shaderH) {
            shaderW = bounds.width(); shaderH = bounds.height()
            buildShaders()
        }
    }

    private fun buildShaders() {
        val w = rect.width(); val h = rect.height()
        if (w <= 0f || h <= 0f) return
        // Vertical sheen: bright lens band at the top (kit LensHeight
        // proportion of the surface, capped), fading to a faint lower
        // inner shadow so the surface reads as curved glass, not flat.
        val lensBand = min(h * 0.55f,
            maxOf(GlassTokens.LENS_HEIGHT_DP * density, h * 0.28f))
        val topA = (highlightK * 255).toInt()
        val midA = (highlightK * 0.35f * 255).toInt()
        val botA = if (dark) 46 else 26
        sheenPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(
                Color.argb(topA, 255, 255, 255),
                Color.argb(midA, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Color.argb(botA, 0, 0, 0)),
            floatArrayOf(0f, (lensBand / h).coerceIn(0.05f, 0.9f), 0.72f, 1f),
            Shader.TileMode.CLAMP)
        // Rim gradient: bright top-left, softer bottom-right — the
        // lens edge catching light. Explicit border colors keep their
        // hue and only gain the same light falloff.
        val rimTop: Int; val rimMid: Int; val rimBot: Int
        if (borderBase != null) {
            rimTop = GlassTokens.withAlpha(
                GlassTokens.blend(Color.WHITE, borderBase, 0.45f), 0.95f)
            rimMid = GlassTokens.withAlpha(borderBase, 0.85f)
            rimBot = GlassTokens.withAlpha(borderBase, 0.45f)
        } else if (dark) {
            rimTop = Color.argb(
                ((borderAlpha + 0.23f).coerceAtMost(1f) * 255).toInt(),
                255, 255, 255)
            rimMid = Color.argb((borderAlpha * 255).toInt(), 255, 255, 255)
            rimBot = Color.argb(
                (borderAlpha * 0.5f * 255).toInt(), 255, 255, 255)
        } else {
            // v3 light border: black 0.10 hairline (white was invisible).
            rimTop = Color.argb((borderAlpha * 255).toInt(), 0, 0, 0)
            rimMid = Color.argb((borderAlpha * 255).toInt(), 0, 0, 0)
            rimBot = Color.argb((borderAlpha * 0.7f * 255).toInt(), 0, 0, 0)
        }
        rimPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(rimTop, rimMid, rimBot),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        // Curved specular arc hugging the top edge, brightest at the
        // top-left curve and fading along the top — the lens highlight.
        // Specular rim: v3 white 0.45, brightest top-left, fading right.
        arcPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.top,
            intArrayOf(
                Color.argb((GlassTokens.SPECULAR_ALPHA * 255).toInt(),
                    255, 255, 255),
                Color.argb(((GlassTokens.SPECULAR_ALPHA * 0.7f) * 255).toInt(),
                    255, 255, 255),
                Color.argb(0, 255, 255, 255)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        // Arc path: follows the rounded top corners, inset like a
        // refraction edge inside the rim.
        val r = min(radiusPx, min(w, h) / 2f)
        val ai = maxOf(1.5f * density, r * 0.16f)
        val ar = maxOf(0f, r - ai)
        arcPath.reset()
        arcPath.moveTo(rect.left + ai, rect.top + ai + ar)
        arcPath.arcTo(RectF(rect.left + ai, rect.top + ai,
            rect.left + ai + 2 * ar, rect.top + ai + 2 * ar), 180f, 90f)
        arcPath.lineTo(rect.right - ai - ar, rect.top + ai)
        arcPath.arcTo(RectF(rect.right - ai - 2 * ar, rect.top + ai,
            rect.right - ai, rect.top + ai + 2 * ar), 270f, 90f)
    }

    override fun draw(canvas: Canvas) {
        val w = rect.width(); val h = rect.height()
        if (w <= 0f || h <= 0f) return
        val r = min(radiusPx, min(w, h) / 2f)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        if (lens) {
            canvas.drawRoundRect(rect, r, r, sheenPaint)
            // Inner glow: two inset strokes, fading — refraction depth
            // without a blur mask (which forces software rendering).
            val glowA = (highlightK * 0.5f * 255).toInt()
            if (glowA > 4) {
                val inset1 = 2f * density
                glowPaint.color = Color.argb(glowA, 255, 255, 255)
                canvas.drawRoundRect(
                    RectF(rect.left + inset1, rect.top + inset1,
                        rect.right - inset1, rect.bottom - inset1),
                    maxOf(0f, r - inset1), maxOf(0f, r - inset1), glowPaint)
                val inset2 = 4.5f * density
                if (w > inset2 * 4 && h > inset2 * 4) {
                    glowPaint.color = Color.argb(glowA / 2, 255, 255, 255)
                    canvas.drawRoundRect(
                        RectF(rect.left + inset2, rect.top + inset2,
                            rect.right - inset2, rect.bottom - inset2),
                        maxOf(0f, r - inset2), maxOf(0f, r - inset2), glowPaint)
                }
            }
            canvas.drawPath(arcPath, arcPaint)
        }
        canvas.drawRoundRect(rect, r, r, rimPaint)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = (fillAlpha * alpha).toInt().coerceIn(0, 255)
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        rimPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Soft ambient backdrop behind the glass: the app background plus two
 * very faint radial glows (accent top, warm bottom) so translucent
 * surfaces have something to refract visually. Static, cached
 * shaders, rebuilt only on bounds change.
 */
class AmbientDrawable(
    private val bg: Int,
    private val glowTop: Int,
    private val glowBottom: Int,
    private val dark: Boolean
) : Drawable() {
    private val bgPaint = Paint().apply { color = bg }
    private val topPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val botPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderW = -1
    private var shaderH = -1

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.width() == shaderW && bounds.height() == shaderH) return
        shaderW = bounds.width(); shaderH = bounds.height()
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val topA = if (dark) 64 else 52
        val botA = if (dark) 44 else 36
        topPaint.shader = RadialGradient(
            w * 0.18f, -h * 0.08f, w * 0.95f,
            intArrayOf(GlassTokens.withAlpha(glowTop, topA / 255f),
                GlassTokens.withAlpha(glowTop, 0f)),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        botPaint.shader = RadialGradient(
            w * 0.88f, h * 1.05f, w * 0.9f,
            intArrayOf(GlassTokens.withAlpha(glowBottom, botA / 255f),
                GlassTokens.withAlpha(glowBottom, 0f)),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, bgPaint)
        canvas.drawRect(bounds, topPaint)
        canvas.drawRect(bounds, botPaint)
    }

    override fun setAlpha(alpha: Int) { bgPaint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

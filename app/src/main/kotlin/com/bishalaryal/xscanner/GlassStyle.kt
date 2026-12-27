package com.bishalaryal.xscanner

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * Clean professional surface system (v0.2.6, Bishal-approved mockup).
 *
 * Flat soft surfaces, hairline borders, no gradients, no bevels, no
 * specular arcs, no ambient glows. "Liquid Glass" in this design is
 * only a subtle frosted alpha on the bottom nav bar and dialogs when
 * the user leaves the glass switch on; every other surface is plain.
 * Intensity scales that nav/dialog alpha slightly around the approved
 * look and never reintroduces colour or gloss.
 */
object GlassTokens {
    const val SURFACE_ALPHA = 0.94f       // bottom nav bar (glass on)
    const val FALLBACK_ALPHA = 1f
    const val CARD_ALPHA = 1f
    const val PANEL_ALPHA = 1f
    const val CHIP_ALPHA = 1f
    const val DIALOG_ALPHA = 1f
    const val UPDATE_CARD_ALPHA = 1f
    const val HIGHLIGHT_ALPHA = 0f
    const val BORDER_ALPHA_LIGHT = 1f
    const val BORDER_DRAWN_LIGHT = 1f
    const val BORDER_ALPHA_DARK = 1f
    const val SPECULAR_ALPHA = 0f
    const val SPECULAR_STROKE_DP = 0f
    const val SELECTED_ALPHA = 1f
    const val UNSELECTED_ALPHA = 1f
    const val GLASS_OFF_ALPHA = 1f
    const val MIN_INTENSITY = 0.4f
    const val MAX_INTENSITY = 1.6f

    const val BLUR_RADIUS_DP = 10f
    const val LENS_HEIGHT_DP = 0f
    const val LENS_AMOUNT_DP = 0f
    const val BUTTON_BLUR_RADIUS_DP = 0f
    const val BUTTON_LENS_HEIGHT_DP = 0f
    const val BUTTON_LENS_AMOUNT_DP = 0f
    const val MIN_BLUR_API = 31
    const val MIN_LENS_API = 33

    val TOGGLE_ON: Int = Color.parseColor("#34C759")
    val SLIDER_FILL: Int = Color.parseColor("#2563EB")
    const val TOGGLE_ON_ALPHA = 1f
    const val TOGGLE_OFF_ALPHA = 0.35f
    const val TOGGLE_THUMB_ALPHA = 1f

    fun clampIntensity(v: Float): Float =
        if (v.isNaN()) 1f else v.coerceIn(MIN_INTENSITY, MAX_INTENSITY)

    val SURFACE_LIGHT: Int = Color.parseColor("#FFFFFF")
    val SURFACE_DARK: Int = Color.parseColor("#111113")

    const val RADIUS_XS = 8
    const val RADIUS_SM = 12
    const val RADIUS_MD = 16
    const val RADIUS_LG = 18
    const val RADIUS_CARD = 18
    const val RADIUS_PANEL = 18
    const val RADIUS_TOPBOX = 16
    const val RADIUS_SHEET = 20

    const val UPDATE_CARD_WIDTH_DP = 340
    const val UPDATE_CARD_HEIGHT_DP = 480

    fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(),
            Color.red(color), Color.green(color), Color.blue(color))

    fun blend(fg: Int, bg: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(bg) + (Color.red(fg) - Color.red(bg)) * k).toInt(),
            (Color.green(bg) + (Color.green(fg) - Color.green(bg)) * k).toInt(),
            (Color.blue(bg) + (Color.blue(fg) - Color.blue(bg)) * k).toInt())
    }
}

/**
 * One flat clean surface: solid/translucent fill + optional hairline
 * border. No sheen, no arc, no inner glow — the approved mockup is
 * flat. [lens]/[intensity] are kept for call-site compatibility and
 * intentionally do nothing visual beyond the fill alpha.
 */
class GlassDrawable(
    fillRgb: Int,
    private val fillAlpha: Float,
    private val radiusPx: Float,
    private val dark: Boolean,
    private val density: Float,
    borderRgb: Int? = null,
    private val lens: Boolean = false,
    intensity: Float = 1f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = GlassTokens.withAlpha(fillRgb, fillAlpha)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1f, density * 0.75f)
        color = borderRgb ?: Color.TRANSPARENT
    }
    private val hasBorder = borderRgb != null
    private val rect = RectF()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
        val inset = borderPaint.strokeWidth / 2f
        rect.inset(inset, inset)
    }

    override fun draw(canvas: Canvas) {
        val w = rect.width(); val h = rect.height()
        if (w <= 0f || h <= 0f) return
        val r = min(radiusPx, min(w, h) / 2f)
        if (fillAlpha > 0f) canvas.drawRoundRect(rect, r, r, fillPaint)
        if (hasBorder) canvas.drawRoundRect(rect, r, r, borderPaint)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = (fillAlpha * alpha).toInt().coerceIn(0, 255)
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        borderPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Plain page background. No ambient glows in the clean design. */
class AmbientDrawable(
    private val bg: Int,
    glowTop: Int,
    glowBottom: Int,
    dark: Boolean
) : Drawable() {
    private val bgPaint = Paint().apply { color = bg }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, bgPaint)
    }

    override fun setAlpha(alpha: Int) { bgPaint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

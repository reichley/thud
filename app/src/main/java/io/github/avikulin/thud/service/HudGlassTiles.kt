package io.github.avikulin.thud.service

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import io.github.avikulin.thud.R

/**
 * Builds the floating glass tile and panel backgrounds used by the live overlay.
 * Zone color is a thin accent plus a light tint so tiles stay readable at a glance.
 */
object HudGlassTiles {

    private const val DEFAULT_TINT_STRENGTH = 0.22f
    const val STRONG_TINT_STRENGTH = 0.48f

    fun apply(
        view: View?,
        accentColor: Int? = null,
        tintStrength: Float = DEFAULT_TINT_STRENGTH
    ) {
        val target = view ?: return
        target.background = tileDrawable(target.context, accentColor, tintStrength)
        target.clipToOutline = true
    }

    fun panelDrawable(context: Context): Drawable {
        return ContextCompat.getDrawable(context, R.drawable.overlay_panel_glass)
            ?: glassShape(
                context,
                fillColor = ContextCompat.getColor(context, R.color.overlay_glass_fill),
                cornerRadius = context.resources.getDimension(R.dimen.overlay_panel_corner_radius),
                strokeWidth = context.resources.getDimensionPixelSize(R.dimen.overlay_panel_border_width)
            )
    }

    fun tileDrawable(
        context: Context,
        accentColor: Int? = null,
        tintStrength: Float = DEFAULT_TINT_STRENGTH
    ): Drawable {
        val resources = context.resources
        val glassFill = ContextCompat.getColor(context, R.color.overlay_glass_fill)
        val fill = if (accentColor != null) {
            tintFill(glassFill, accentColor, tintStrength)
        } else {
            glassFill
        }
        val radius = resources.getDimension(R.dimen.hud_tile_corner_radius)
        val strokeWidth = resources.getDimensionPixelSize(R.dimen.hud_tile_border_width)
        val glass = glassShape(context, fill, radius, strokeWidth)
        if (accentColor == null) return glass

        val accentHeight = resources.getDimensionPixelSize(R.dimen.hud_tile_accent_height)
        val accentInset = resources.getDimensionPixelSize(R.dimen.hud_tile_accent_inset)
        val accent = GradientDrawable().apply {
            setColor(accentColor or 0xFF000000.toInt())
            cornerRadii = floatArrayOf(
                0f, 0f,
                0f, 0f,
                radius, radius,
                radius, radius
            )
        }
        return LayerDrawable(arrayOf(glass, accent)).apply {
            setLayerGravity(1, Gravity.BOTTOM)
            setLayerHeight(1, accentHeight)
            setLayerInset(1, accentInset, 0, accentInset, strokeWidth)
        }
    }

    private fun glassShape(
        context: Context,
        fillColor: Int,
        cornerRadius: Float,
        strokeWidth: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fillColor)
            setCornerRadius(cornerRadius)
            setStroke(strokeWidth, ContextCompat.getColor(context, R.color.overlay_glass_border))
        }
    }

    /** Mix a zone color into the glass fill while keeping the glass alpha. */
    internal fun tintFill(glassFill: Int, accentColor: Int, strength: Float): Int {
        val glassRgb = glassFill or 0xFF000000.toInt()
        val accentRgb = accentColor or 0xFF000000.toInt()
        val blended = ColorUtils.blendARGB(glassRgb, accentRgb, strength.coerceIn(0f, 1f))
        return (glassFill and 0xFF000000.toInt()) or (blended and 0x00FFFFFF)
    }
}

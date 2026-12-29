package io.github.avikulin.thud.service

import android.view.View

/**
 * Visibility for optional HUD service buttons (Controller / Screenshot).
 * GONE collapses the slot so remaining buttons keep [hud_tile_gap] spacing.
 */
object HudOptionalButtons {
    fun visibility(enabled: Boolean): Int = if (enabled) View.VISIBLE else View.GONE
}

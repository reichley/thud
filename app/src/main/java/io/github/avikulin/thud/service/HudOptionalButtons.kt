package io.github.avikulin.thud.service

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.avikulin.thud.R

/**
 * Visibility and sizing for optional HUD service buttons (Controller / Screenshot).
 * GONE collapses the slot so remaining buttons keep [hud_tile_gap] spacing.
 * When both are shown they stack in one normal-size slot.
 */
object HudOptionalButtons {
    fun visibility(enabled: Boolean): Int = if (enabled) View.VISIBLE else View.GONE

    fun apply(
        context: Context,
        group: LinearLayout,
        camera: ImageView,
        remote: ImageView,
        showScreenshot: Boolean,
        showController: Boolean
    ) {
        val resources = context.resources
        val fullWidth = resources.getDimensionPixelSize(R.dimen.service_button_width)
        val fullHeight = resources.getDimensionPixelSize(R.dimen.service_button_height)
        val stackGap = resources.getDimensionPixelSize(R.dimen.hud_optional_stack_gap)
        val compact = HudBarLayout.compactOptionalButtons(showScreenshot, showController)
        val size = HudBarLayout.optionalButtonSizePx(
            showScreenshot,
            showController,
            fullWidth,
            fullHeight,
            stackGap
        )

        group.visibility = visibility(showScreenshot || showController)
        group.orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val groupParams = group.layoutParams ?: LinearLayout.LayoutParams(fullWidth, fullHeight)
        groupParams.width = if (compact) fullWidth else LinearLayout.LayoutParams.WRAP_CONTENT
        groupParams.height = fullHeight
        group.layoutParams = groupParams

        camera.visibility = visibility(showScreenshot)
        remote.visibility = visibility(showController)
        applyButtonLayout(camera, size, compact, stackedBelowSibling = false, stackGap)
        applyButtonLayout(remote, size, compact, stackedBelowSibling = compact && showScreenshot, stackGap)

        val compactPadding = resources.getDimensionPixelSize(R.dimen.service_button_compact_padding)
        val cameraPadding = if (compact) {
            compactPadding
        } else {
            resources.getDimensionPixelSize(R.dimen.service_button_camera_padding)
        }
        val remotePadding = if (compact) {
            compactPadding
        } else {
            resources.getDimensionPixelSize(R.dimen.service_button_remote_padding)
        }
        camera.setPadding(cameraPadding, cameraPadding, cameraPadding, cameraPadding)
        remote.setPadding(remotePadding, remotePadding, remotePadding, remotePadding)
    }

    private fun applyButtonLayout(
        button: ImageView,
        size: HudBarLayout.ButtonSize,
        compact: Boolean,
        stackedBelowSibling: Boolean,
        stackGap: Int
    ) {
        val params = (button.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(size.widthPx, size.heightPx)
        params.width = size.widthPx
        params.height = size.heightPx
        params.marginStart = 0
        params.topMargin = if (compact && stackedBelowSibling) stackGap else 0
        button.layoutParams = params
    }
}

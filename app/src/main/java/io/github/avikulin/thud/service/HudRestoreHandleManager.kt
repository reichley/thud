package io.github.avikulin.thud.service

import android.app.Service
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import io.github.avikulin.thud.R

/**
 * Small restore chip shown while tHUD overlays are temporarily hidden.
 * Touches outside the chip pass through to the app underneath.
 */
class HudRestoreHandleManager(
    private val service: Service,
    private val windowManager: WindowManager
) {
    companion object {
        private const val TAG = "HudRestoreHandle"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var handleView: View? = null

    var onRestoreClicked: (() -> Unit)? = null

    fun show() {
        mainHandler.post { showNow() }
    }

    fun hide() {
        mainHandler.post { hideNow() }
    }

    fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        hideNow()
    }

    private fun showNow() {
        if (handleView != null) return

        val resources = service.resources
        val width = resources.getDimensionPixelSize(R.dimen.hud_restore_handle_width)
        val height = resources.getDimensionPixelSize(R.dimen.hud_restore_handle_height)
        val edgeMargin = resources.getDimensionPixelSize(R.dimen.overlay_edge_margin)

        val handle = TextView(service).apply {
            text = service.getString(R.string.btn_restore_hud)
            setTextColor(service.getColor(R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.hud_restore_handle_text_size))
            gravity = Gravity.CENTER
            background = service.getDrawable(R.drawable.hud_restore_handle_bg)
            contentDescription = service.getString(R.string.btn_restore_hud_content_description)
            isClickable = true
            isFocusable = true
            setOnClickListener { onRestoreClicked?.invoke() }
        }

        val params = OverlayHelper.createOverlayParams(
            width = width,
            height = height,
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            x = 0,
            y = edgeMargin
        )
        try {
            windowManager.addView(handle, params)
            handleView = handle
            Log.d(TAG, "Restore handle shown")
        } catch (e: Exception) {
            Log.e(TAG, "Error showing restore handle: ${e.message}")
        }
    }

    private fun hideNow() {
        handleView?.let { view ->
            handleView = null
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing restore handle: ${e.message}")
            }
        }
    }
}

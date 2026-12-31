package io.github.avikulin.thud.service

import android.app.Service
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Invisible 1×1 overlay that holds [WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON]
 * while the belt is running. Lives independently of the HUD so hide-all, X, and
 * notification Hide cannot drop the flag and let SCREEN_OFF kill BLE sensors.
 */
class KeepScreenOnManager(
    private val service: Service,
    private val windowManager: WindowManager
) {
    companion object {
        private const val TAG = "KeepScreenOnManager"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var keepOnView: View? = null

    fun setKeepScreenOn(keepOn: Boolean) {
        mainHandler.post {
            if (keepOn) showNow() else hideNow()
        }
    }

    fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        hideNow()
    }

    private fun showNow() {
        if (keepOnView != null) return

        val view = View(service).apply {
            setBackgroundColor(Color.TRANSPARENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val params = OverlayHelper.createOverlayParams(
            width = 1,
            height = 1,
            gravity = Gravity.TOP or Gravity.START,
            x = 0,
            y = 0
        ).apply {
            flags = flags or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        try {
            windowManager.addView(view, params)
            keepOnView = view
            Log.d(TAG, "Keep-screen-on overlay shown")
        } catch (e: Exception) {
            Log.e(TAG, "Error showing keep-screen-on overlay: ${e.message}")
        }
    }

    private fun hideNow() {
        keepOnView?.let { view ->
            keepOnView = null
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing keep-screen-on overlay: ${e.message}")
            }
        }
    }
}

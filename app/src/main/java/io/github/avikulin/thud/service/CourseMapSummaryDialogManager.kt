package io.github.avikulin.thud.service

import android.app.Service
import android.graphics.Bitmap
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.avikulin.thud.R

/**
 * Dismissible overlay that shows the end-of-run course map photo on the HUD.
 */
class CourseMapSummaryDialogManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val state: ServiceStateHolder
) {
    private var dialogView: LinearLayout? = null

    fun show(bitmap: Bitmap, title: String) {
        dismiss()
        val container = OverlayHelper.createDialogContainer(service)
        container.addView(OverlayHelper.createDialogTitle(service, title))

        val image = ImageView(service).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                OverlayHelper.calculateHeight(
                    state.screenHeight,
                    service.resources.getFloat(R.dimen.course_summary_dialog_height_fraction)
                )
            )
        }
        container.addView(image)

        val buttons = OverlayHelper.createDialogButtonRow(service)
        buttons.addView(
            OverlayHelper.createStyledButton(service, service.getString(R.string.btn_dismiss)) {
                dismiss()
            }
        )
        container.addView(buttons)

        val width = OverlayHelper.calculateWidth(
            state.screenWidth,
            service.resources.getFloat(R.dimen.course_summary_dialog_width_fraction)
        )
        windowManager.addView(container, OverlayHelper.createOverlayParams(width))
        dialogView = container
    }

    fun dismiss() {
        dialogView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        dialogView = null
    }
}

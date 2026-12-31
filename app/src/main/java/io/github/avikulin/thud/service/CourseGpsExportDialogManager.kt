package io.github.avikulin.thud.service

import android.app.Service
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import io.github.avikulin.thud.R

/**
 * Big-touch Yes/No overlay shown after a course run, before FIT export.
 * A timeout applies [defaultInclude] so an unattended finish still saves.
 */
class CourseGpsExportDialogManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val state: ServiceStateHolder
) {
    private val handler = Handler(Looper.getMainLooper())
    private var dialogView: LinearLayout? = null
    private var messageView: TextView? = null
    private var timeoutRunnable: Runnable? = null
    private var tickRunnable: Runnable? = null
    private var remainingSeconds = 0
    private var defaultInclude = CourseGpsExportPolicy.DEFAULT_INCLUDE
    private var onChoice: ((Boolean) -> Unit)? = null

    val isShowing: Boolean get() = dialogView != null

    fun show(
        defaultInclude: Boolean,
        timeoutMs: Long = CourseGpsExportPolicy.TIMEOUT_MS,
        onChoice: (Boolean) -> Unit
    ) {
        dismiss(invokeChoice = false)
        this.defaultInclude = defaultInclude
        this.onChoice = onChoice
        remainingSeconds = ((timeoutMs + 999L) / 1000L).toInt().coerceAtLeast(1)

        val container = OverlayHelper.createDialogContainer(service)
        container.addView(
            OverlayHelper.createDialogTitle(
                service,
                service.getString(R.string.course_gps_export_title)
            )
        )
        val message = OverlayHelper.createDialogMessage(service, timeoutMessage())
        messageView = message
        container.addView(message)

        val buttons = OverlayHelper.createDialogButtonRow(service).apply {
            gravity = Gravity.CENTER
        }
        val buttonHeight = service.resources.getDimensionPixelSize(
            R.dimen.course_gps_export_button_height
        )
        val buttonMinWidth = service.resources.getDimensionPixelSize(
            R.dimen.course_gps_export_button_min_width
        )
        val buttonTextSize = service.resources.getDimension(
            R.dimen.course_gps_export_button_text_size
        )
        val buttonMargin = service.resources.getDimensionPixelSize(
            R.dimen.course_gps_export_button_margin
        )

        fun choiceButton(label: String, colorResId: Int, include: Boolean) =
            OverlayHelper.createStyledButton(service, label, colorResId) {
                finish(include)
            }.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, buttonTextSize)
                minHeight = buttonHeight
                minimumHeight = buttonHeight
                minWidth = buttonMinWidth
                minimumWidth = buttonMinWidth
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    buttonHeight,
                    1f
                ).apply {
                    marginStart = buttonMargin
                    marginEnd = buttonMargin
                }
            }

        buttons.addView(
            choiceButton(
                service.getString(R.string.course_gps_export_no),
                R.color.button_secondary,
                include = false
            )
        )
        buttons.addView(
            choiceButton(
                service.getString(R.string.course_gps_export_yes),
                R.color.button_success,
                include = true
            )
        )
        container.addView(buttons)

        val width = OverlayHelper.calculateWidth(
            state.screenWidth,
            service.resources.getFloat(R.dimen.course_gps_export_dialog_width_fraction)
        )
        windowManager.addView(container, OverlayHelper.createOverlayParams(width))
        dialogView = container
        startTimeout(timeoutMs)
    }

    fun dismiss(invokeChoice: Boolean = false) {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        tickRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
        tickRunnable = null
        dialogView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        dialogView = null
        messageView = null
        val callback = onChoice
        onChoice = null
        if (invokeChoice) {
            callback?.invoke(defaultInclude)
        }
    }

    private fun finish(include: Boolean) {
        val callback = onChoice
        dismiss(invokeChoice = false)
        callback?.invoke(include)
    }

    private fun startTimeout(timeoutMs: Long) {
        val timeout = Runnable { finish(defaultInclude) }
        timeoutRunnable = timeout
        handler.postDelayed(timeout, timeoutMs)

        val tick = object : Runnable {
            override fun run() {
                remainingSeconds = (remainingSeconds - 1).coerceAtLeast(0)
                messageView?.text = timeoutMessage()
                if (remainingSeconds > 0 && dialogView != null) {
                    handler.postDelayed(this, 1_000L)
                }
            }
        }
        tickRunnable = tick
        handler.postDelayed(tick, 1_000L)
    }

    private fun timeoutMessage(): String {
        val defaultLabel = service.getString(
            if (defaultInclude) R.string.course_gps_export_yes else R.string.course_gps_export_no
        )
        return service.getString(
            R.string.course_gps_export_message,
            defaultLabel,
            remainingSeconds
        )
    }
}

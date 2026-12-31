package io.github.avikulin.thud.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.service.OverlayHelper

/**
 * Overlay dropdown for Settings. A normal [android.widget.Spinner] popup does
 * not attach reliably to a TYPE_APPLICATION_OVERLAY window, so this uses the
 * same separate overlay window as the Stryd foot-pod metric picker.
 */
class OverlayDropdown(
    private val context: Context,
    private val windowManager: WindowManager,
    private val labels: List<String>,
    initialIndex: Int,
    private val onSelected: (Int) -> Unit
) {
    val view: TextView
    var selectedIndex: Int = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        private set

    private var popupView: View? = null
    private var enabled = true

    init {
        val resources = context.resources
        view = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                resources.getDimension(R.dimen.settings_compact_input_text_size)
            )
            background = ContextCompat.getDrawable(context, R.drawable.settings_profile_input_bg)
            gravity = Gravity.CENTER
            val pad = resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
            setPadding(pad, 0, pad, 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { toggle() }
            updateLabel()
        }
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        view.isEnabled = enabled
        view.alpha = if (enabled) 1.0f else 0.5f
        if (!enabled) dismiss()
    }

    fun isEnabled(): Boolean = enabled

    fun select(index: Int, notify: Boolean = false) {
        if (index !in labels.indices) return
        selectedIndex = index
        view.updateLabel()
        if (notify) onSelected(index)
    }

    fun dismiss() {
        popupView?.let { popup ->
            try {
                windowManager.removeView(popup)
            } catch (_: Exception) {
            }
        }
        popupView = null
    }

    private fun toggle() {
        if (!enabled) return
        if (popupView != null) {
            dismiss()
            return
        }
        show()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        val resources = context.resources
        val itemPad = resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
        val textSize = resources.getDimension(R.dimen.settings_compact_input_text_size)
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val width = view.width.coerceAtLeast(
            resources.getDimensionPixelSize(R.dimen.settings_spinner_width)
        )

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.hud_background))
            setPadding(itemPad / 2, itemPad / 2, itemPad / 2, itemPad / 2)
        }
        labels.forEachIndexed { index, label ->
            list.addView(TextView(context).apply {
                text = label
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
                gravity = Gravity.CENTER
                setBackgroundColor(
                    ContextCompat.getColor(
                        context,
                        if (index == selectedIndex) R.color.spinner_button_pressed
                        else R.color.box_interactive
                    )
                )
                setPadding(itemPad, itemPad, itemPad, itemPad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = itemPad / 2 }
                setOnClickListener {
                    select(index, notify = true)
                    dismiss()
                }
            })
        }

        val maxHeight = (resources.displayMetrics.heightPixels * 0.45f).toInt()
        val scroll = ScrollView(context).apply {
            addView(list)
            layoutParams = LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE) {
                    dismiss()
                    true
                } else {
                    false
                }
            }
        }

        val params = OverlayHelper.createOverlayParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.TOP or Gravity.START,
            focusable = true,
            touchModal = false,
            x = location[0],
            y = location[1] + view.height
        ).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            format = PixelFormat.TRANSLUCENT
        }
        windowManager.addView(container, params)
        popupView = container
        container.post {
            if (container.height > maxHeight) {
                params.height = maxHeight
                try {
                    windowManager.updateViewLayout(container, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun TextView.updateLabel() {
        val label = labels.getOrNull(selectedIndex) ?: ""
        text = "$label ▾"
    }
}

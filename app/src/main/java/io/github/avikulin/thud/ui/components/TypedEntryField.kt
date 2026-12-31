package io.github.avikulin.thud.ui.components

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.service.OverlayHelper

/**
 * Compact typed-entry box that replaces a drag [TouchSpinner] in a 48 dp row.
 * The unit suffix is drawn inside the box and is not part of the editable text.
 * Values commit on IME Done or focus loss, never on each keystroke.
 */
class TypedEntryField(context: Context) : LinearLayout(context) {

    val editText: EditText
    private val suffixView: TextView
    private var committedText: String = ""
    private var suppressCommit = false
    var onCommit: ((String) -> CommitOutcome)? = null

    sealed class CommitOutcome {
        object Accepted : CommitOutcome()
        data class Rejected(val message: String) : CommitOutcome()
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ContextCompat.getDrawable(context, R.drawable.typed_entry_bg)
        val pad = resources.getDimensionPixelSize(R.dimen.typed_entry_padding)
        val textSize = resources.getDimension(R.dimen.spinner_text_size)
        val textColor = ContextCompat.getColor(context, R.color.spinner_value_text)

        editText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
            background = null
            includeFontPadding = false
            setPadding(pad, 0, 0, 0)
            gravity = Gravity.CENTER
            maxLines = 1
            isSingleLine = true
            minEms = 0
            minimumWidth = 0
            minimumHeight = 0
            filters = arrayOf(InputFilter.LengthFilter(16))
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        }
        suffixView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_label))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * 0.75f)
            includeFontPadding = false
            setPadding(0, 0, pad, 0)
            visibility = GONE
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        addView(editText)
        addView(suffixView)

        OverlayHelper.attachSoftKeyboard(editText) { hasFocus ->
            if (!hasFocus) commit()
        }
        editText.setOnEditorActionListener { view, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_NEXT) {
                view.clearFocus()
                true
            } else {
                false
            }
        }
    }

    fun setInputType(type: Int) {
        editText.inputType = type
    }

    fun bind(text: String, suffix: String?, enabled: Boolean = true) {
        suppressCommit = true
        committedText = text
        if (editText.text.toString() != text) {
            editText.setText(text)
        }
        clearError()
        setSuffix(suffix)
        setFieldEnabled(enabled)
        suppressCommit = false
    }

    fun setSuffix(suffix: String?) {
        if (suffix.isNullOrEmpty()) {
            suffixView.visibility = GONE
            suffixView.text = ""
            editText.gravity = Gravity.CENTER
        } else {
            suffixView.visibility = VISIBLE
            suffixView.text = suffix
            editText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
    }

    fun setFieldEnabled(enabled: Boolean) {
        isEnabled = enabled
        editText.isEnabled = enabled
        alpha = if (enabled) 1.0f else 0.4f
    }

    fun currentText(): String = editText.text?.toString() ?: ""

    fun hasUncommittedText(): Boolean = currentText() != committedText

    /**
     * Parse and apply the current text. Returns false when the text is rejected;
     * the stored value is left unchanged and the previous display is restored.
     */
    fun commit(): Boolean {
        if (suppressCommit || !editText.isEnabled) return true
        val typed = currentText()
        if (typed == committedText) {
            clearError()
            return true
        }
        val outcome = onCommit?.invoke(typed) ?: CommitOutcome.Accepted
        return when (outcome) {
            is CommitOutcome.Accepted -> {
                committedText = currentText()
                clearError()
                true
            }
            is CommitOutcome.Rejected -> {
                showError(outcome.message)
                false
            }
        }
    }

    fun restoreCommitted() {
        suppressCommit = true
        if (editText.text.toString() != committedText) {
            editText.setText(committedText)
        }
        suppressCommit = false
    }

    fun showError(message: String) {
        background = ContextCompat.getDrawable(context, R.drawable.typed_entry_error_bg)
        editText.error = message
        editText.contentDescription = message
    }

    fun clearError() {
        background = ContextCompat.getDrawable(context, R.drawable.typed_entry_bg)
        editText.error = null
    }
}

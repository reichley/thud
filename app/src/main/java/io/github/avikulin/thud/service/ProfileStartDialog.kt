package io.github.avikulin.thud.service

import android.content.Context
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R

/**
 * Profile list shown before a fresh start. Touch-modal overlay so the belt
 * cannot be started from the HUD underneath. Sized for the 1920×1080 console:
 * wide rows, a capped scrolling list, no keyboard.
 */
class ProfileStartDialog(
    private val context: Context,
    private val windowManager: WindowManager
) {
    companion object {
        private const val TAG = "ProfileStartDialog"
    }

    private var dialogView: View? = null

    val isShowing: Boolean get() = dialogView != null

    fun show(
        profiles: List<UserProfile>,
        activeProfileId: String,
        screenWidth: Int,
        screenHeight: Int,
        onProfileChosen: (UserProfile) -> Unit,
        onCancelled: () -> Unit
    ): Boolean {
        dismiss()

        val resources = context.resources
        val textColor = ContextCompat.getColor(context, R.color.text_primary)
        val secondaryColor = ContextCompat.getColor(context, R.color.text_secondary)
        val currentColor = ContextCompat.getColor(context, R.color.box_service)
        val rowHeight = resources.getDimensionPixelSize(R.dimen.profile_start_row_height)
        val rowTextSize = resources.getDimension(R.dimen.profile_start_row_text_size)
        val badgeTextSize = resources.getDimension(R.dimen.profile_start_badge_text_size)
        val iconSize = resources.getDimensionPixelSize(R.dimen.profile_start_icon_size)
        val itemSpacing = resources.getDimensionPixelSize(R.dimen.dialog_item_spacing)
        val rowPaddingH = resources.getDimensionPixelSize(R.dimen.profile_start_row_padding_horizontal)

        val container = OverlayHelper.createDialogContainer(context)
        container.addView(OverlayHelper.createDialogTitle(context, context.getString(R.string.profile_start_title)))
        container.addView(OverlayHelper.createDialogMessage(context, context.getString(R.string.profile_start_message)))

        val ordered = profiles.sortedWith(
            compareBy<UserProfile> { if (it.id == activeProfileId) 0 else 1 }
                .thenBy { it.name.lowercase() }
        )

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        for (profile in ordered) {
            list.addView(buildRow(
                profile = profile,
                isCurrent = profile.id == activeProfileId,
                rowHeight = rowHeight,
                rowTextSize = rowTextSize,
                badgeTextSize = badgeTextSize,
                iconSize = iconSize,
                itemSpacing = itemSpacing,
                rowPaddingH = rowPaddingH,
                textColor = textColor,
                secondaryColor = secondaryColor,
                currentColor = currentColor,
                onClick = {
                    dismiss()
                    onProfileChosen(profile)
                }
            ))
        }

        val maxListHeight = OverlayHelper.calculateHeight(
            screenHeight,
            resources.getFloat(R.dimen.profile_start_list_max_fraction)
        )
        val estimated = (rowHeight + itemSpacing) * ordered.size.coerceAtLeast(1)
        val scroll = ScrollView(context).apply {
            isFillViewport = false
            isFocusable = false
            addView(list)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                if (estimated > maxListHeight) maxListHeight else LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = resources.getDimensionPixelSize(R.dimen.dialog_section_spacing)
            }
        }
        container.addView(scroll)

        val cancel = OverlayHelper.createStyledButton(context, context.getString(R.string.btn_cancel)) {
            dismiss()
            onCancelled()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(cancel)

        val width = OverlayHelper.calculateWidth(
            screenWidth,
            resources.getFloat(R.dimen.profile_start_width_fraction)
        )
        val params = OverlayHelper.createOverlayParams(
            width = width,
            focusable = true,
            touchModal = true
        )
        return try {
            windowManager.addView(container, params)
            dialogView = container
            Log.d(TAG, "Profile start list shown (${ordered.size} profiles)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show profile start list: ${e.message}", e)
            false
        }
    }

    fun dismiss() {
        dialogView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing profile start list: ${e.message}")
            }
            dialogView = null
        }
    }

    private fun buildRow(
        profile: UserProfile,
        isCurrent: Boolean,
        rowHeight: Int,
        rowTextSize: Float,
        badgeTextSize: Float,
        iconSize: Int,
        itemSpacing: Int,
        rowPaddingH: Int,
        textColor: Int,
        secondaryColor: Int,
        currentColor: Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = rowHeight
            setPadding(rowPaddingH, 0, rowPaddingH, 0)
            isClickable = true
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = itemSpacing
            }
            if (isCurrent) setBackgroundColor(currentColor)

            addView(TextView(context).apply {
                text = profile.name
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, rowTextSize)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            })

            if (profile.pinHash != null) {
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_lock_pin)
                    setColorFilter(textColor, android.graphics.PorterDuff.Mode.SRC_IN)
                    contentDescription = context.getString(R.string.profile_start_pin_lock)
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        marginStart = itemSpacing
                    }
                })
            }

            if (isCurrent) {
                addView(TextView(context).apply {
                    text = context.getString(R.string.profile_start_current)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, badgeTextSize)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = itemSpacing
                    }
                })
            }

            setOnClickListener { onClick() }
        }
    }
}

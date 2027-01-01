package io.github.avikulin.thud.ui.components

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.service.CourseModeManager
import io.github.avikulin.thud.service.OverlayHelper
import io.github.avikulin.thud.util.CourseGps
import io.github.avikulin.thud.util.Units

/**
 * Compact Course Mode panel that occupies the metrics chart slot.
 */
class CoursePanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onPickCourse: (() -> Unit)? = null
    var onToggleAutoIncline: (() -> Unit)? = null
    var onCycleGradeScale: (() -> Unit)? = null
    var onToggleTopo: (() -> Unit)? = null
    var onSeekCourseDistance: ((Double) -> Unit)? = null

    private val routeView = CourseRouteView(context)
    private val elevationView = CourseElevationView(context)
    private val titleView: TextView
    private val statsView: TextView
    private val pickButton: android.widget.Button
    private val autoButton: android.widget.Button
    private val scaleButton: android.widget.Button
    private val topoButton: android.widget.Button

    init {
        orientation = VERTICAL
        // Glass fill comes from the chart overlay container, same as the metrics plot.
        val pad = resources.getDimensionPixelSize(R.dimen.course_panel_padding)

        titleView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.course_title_text_size))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(pad, pad, pad, 0)
            text = context.getString(R.string.course_panel_empty_title)
        }
        addView(titleView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(routeView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1.1f))
        elevationView.onSeekCourseDistance = { distanceM ->
            onSeekCourseDistance?.invoke(distanceM)
        }
        addView(elevationView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 0.9f))

        statsView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_label))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.course_stats_text_size))
            setPadding(pad, 0, pad, 0)
            gravity = Gravity.CENTER_VERTICAL
        }
        addView(statsView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val controls = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad / 2, pad, pad)
        }
        pickButton = OverlayHelper.createStyledButton(
            context,
            context.getString(R.string.course_btn_pick)
        ) { onPickCourse?.invoke() }
        autoButton = OverlayHelper.createStyledButton(
            context,
            context.getString(R.string.course_btn_auto_incline_off)
        ) { onToggleAutoIncline?.invoke() }
        scaleButton = OverlayHelper.createStyledButton(
            context,
            context.getString(R.string.course_btn_grade_scale, 100)
        ) { onCycleGradeScale?.invoke() }
        topoButton = OverlayHelper.createStyledButton(
            context,
            context.getString(R.string.course_btn_topo_on)
        ) { onToggleTopo?.invoke() }

        val btnHeight = resources.getDimensionPixelSize(R.dimen.course_control_button_height)
        val btnMargin = resources.getDimensionPixelSize(R.dimen.course_control_button_margin)
        fun addBtn(button: android.widget.Button) {
            val params = LayoutParams(0, btnHeight, 1f)
            params.setMargins(btnMargin, 0, btnMargin, 0)
            controls.addView(button, params)
        }
        addBtn(pickButton)
        addBtn(autoButton)
        addBtn(scaleButton)
        addBtn(topoButton)
        addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun bind(
        snapshot: CourseModeManager.Snapshot,
        workoutData: List<WorkoutDataPoint> = emptyList()
    ) {
        titleView.text = snapshot.courseName ?: context.getString(R.string.course_panel_empty_title)
        routeView.setTopoEnabled(snapshot.topoEnabled)
        val ranges = snapshot.track?.let { track ->
            CourseGps.completedCourseRanges(
                points = workoutData,
                currentDistanceM = snapshot.distanceM,
                courseTotalM = track.totalDistanceM
            )
        } ?: emptyList()
        routeView.setCourse(snapshot.track, snapshot.distanceM, ranges)
        elevationView.setCourse(snapshot.track, snapshot.distanceM, ranges)

        val remaining = Units.formatDistance(snapshot.remainingM.toInt())
        val gain = Units.formatClimb(snapshot.elevationGainM)
        statsView.text = context.getString(
            R.string.course_stats_line,
            snapshot.currentGradePercent,
            snapshot.upcomingGradePercent,
            remaining,
            gain
        )

        autoButton.text = if (snapshot.autoIncline) {
            context.getString(R.string.course_btn_auto_incline_on)
        } else {
            context.getString(R.string.course_btn_auto_incline_off)
        }
        autoButton.backgroundTintList = ContextCompat.getColorStateList(
            context,
            if (snapshot.autoIncline) R.color.button_success else R.color.button_secondary
        )
        scaleButton.text = context.getString(R.string.course_btn_grade_scale, snapshot.gradeScalePercent)
        pickButton.text = snapshot.courseName?.let {
            context.getString(R.string.course_btn_change)
        } ?: context.getString(R.string.course_btn_pick)
        topoButton.text = if (snapshot.topoEnabled) {
            context.getString(R.string.course_btn_topo_on)
        } else {
            context.getString(R.string.course_btn_topo_off)
        }
        topoButton.backgroundTintList = ContextCompat.getColorStateList(
            context,
            if (snapshot.topoEnabled) R.color.button_success else R.color.button_secondary
        )
    }
}

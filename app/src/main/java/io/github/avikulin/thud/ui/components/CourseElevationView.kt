package io.github.avikulin.thud.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.util.CourseElevationSeek
import io.github.avikulin.thud.util.CourseGeometry
import kotlin.math.max

/**
 * Compact elevation profile with completed fill and a current-position marker.
 * Tapping or dragging along the plot drops in at that course distance.
 */
class CourseElevationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onSeekCourseDistance: ((Double) -> Unit)? = null

    private val remainingFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_elevation_remaining)
        style = Paint.Style.FILL
    }
    private val completedFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_elevation_completed)
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_elevation_line)
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(R.dimen.course_elevation_stroke)
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_position_dot)
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(R.dimen.course_elevation_stroke)
    }
    private val seekMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_position_dot)
        style = Paint.Style.FILL
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_label_dim)
        textAlign = Paint.Align.CENTER
        textSize = resources.getDimension(R.dimen.course_empty_text_size)
    }

    private var track: CourseGeometry.CourseTrack? = null
    private var distanceM: Double = 0.0
    private var completedRanges: List<ClosedFloatingPointRange<Double>> = emptyList()
    private var seeking = false
    private val fillPath = Path()
    private val linePath = Path()
    private val seekRadius = resources.getDimension(R.dimen.course_position_radius)

    init {
        isClickable = true
    }

    fun setCourse(
        track: CourseGeometry.CourseTrack?,
        distanceM: Double,
        completedRanges: List<ClosedFloatingPointRange<Double>> = emptyList()
    ) {
        this.track = track
        this.distanceM = distanceM
        this.completedRanges = completedRanges
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val current = track
        if (current == null || current.points.size < 2 || current.totalDistanceM <= 0.0) {
            return super.onTouchEvent(event)
        }
        if (onSeekCourseDistance == null) {
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                seeking = true
                seekFromTouchX(event.x, current)
                return true
            }
            MotionEvent.ACTION_UP -> {
                seeking = false
                seekFromTouchX(event.x, current)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                seeking = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val current = track
        if (current == null || current.points.size < 2) {
            canvas.drawText(
                context.getString(R.string.course_no_elevation),
                width / 2f,
                height / 2f,
                emptyPaint
            )
            return
        }

        val pad = resources.getDimension(R.dimen.course_plot_padding)
        var minEle = Double.POSITIVE_INFINITY
        var maxEle = Double.NEGATIVE_INFINITY
        for (p in current.points) {
            minEle = minOf(minEle, p.smoothedElevationM)
            maxEle = maxOf(maxEle, p.smoothedElevationM)
        }
        val span = max(maxEle - minEle, 1.0)
        val plotW = (width - 2 * pad).coerceAtLeast(1f)
        val plotH = (height - 2 * pad).coerceAtLeast(1f)
        val total = current.totalDistanceM.coerceAtLeast(1.0)

        fun xAt(d: Double) = pad + (d / total).toFloat() * plotW
        fun yAt(ele: Double) = pad + plotH - ((ele - minEle) / span).toFloat() * plotH

        fun buildFill(fromM: Double, untilM: Double, path: Path) {
            path.reset()
            path.moveTo(xAt(fromM), pad + plotH)
            val start = CourseGeometry.interpolate(current, fromM)
            path.lineTo(xAt(fromM), yAt(start.elevationM))
            for (p in current.points) {
                if (p.distanceM <= fromM) continue
                if (p.distanceM > untilM) break
                path.lineTo(xAt(p.distanceM), yAt(p.smoothedElevationM))
            }
            val sample = CourseGeometry.interpolate(current, untilM)
            path.lineTo(xAt(untilM), yAt(sample.elevationM))
            path.lineTo(xAt(untilM), pad + plotH)
            path.close()
        }

        buildFill(0.0, current.totalDistanceM, fillPath)
        canvas.drawPath(fillPath, remainingFill)
        val progress = distanceM.coerceIn(0.0, current.totalDistanceM)
        for (range in completedRanges) {
            val fromM = range.start.coerceIn(0.0, current.totalDistanceM)
            val toM = range.endInclusive.coerceIn(0.0, current.totalDistanceM)
            if (toM > fromM) {
                buildFill(fromM, toM, fillPath)
                canvas.drawPath(fillPath, completedFill)
            }
        }

        linePath.reset()
        current.points.forEachIndexed { index, p ->
            val x = xAt(p.distanceM)
            val y = yAt(p.smoothedElevationM)
            if (index == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
        }
        canvas.drawPath(linePath, linePaint)

        val markerX = xAt(progress)
        canvas.drawLine(markerX, pad, markerX, pad + plotH, markerPaint)
        if (seeking) {
            val sample = CourseGeometry.interpolate(current, progress)
            canvas.drawCircle(markerX, yAt(sample.elevationM), seekRadius, seekMarkerPaint)
        }
    }

    private fun seekFromTouchX(x: Float, current: CourseGeometry.CourseTrack) {
        val pad = resources.getDimension(R.dimen.course_plot_padding)
        val distance = CourseElevationSeek.distanceAtPlotX(
            x = x,
            plotLeft = pad,
            plotRight = width - pad,
            totalDistanceM = current.totalDistanceM
        )
        onSeekCourseDistance?.invoke(distance)
        invalidate()
    }
}

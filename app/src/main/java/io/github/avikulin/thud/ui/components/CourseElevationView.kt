package io.github.avikulin.thud.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.util.CourseGeometry
import kotlin.math.max

/**
 * Compact elevation profile with completed fill and a current-position marker.
 */
class CourseElevationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val backgroundPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.chart_background)
        style = Paint.Style.FILL
    }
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
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_label_dim)
        textAlign = Paint.Align.CENTER
        textSize = resources.getDimension(R.dimen.course_empty_text_size)
    }

    private var track: CourseGeometry.CourseTrack? = null
    private var distanceM: Double = 0.0
    private val fillPath = Path()
    private val linePath = Path()

    fun setCourse(track: CourseGeometry.CourseTrack?, distanceM: Double) {
        this.track = track
        this.distanceM = distanceM
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)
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

        fun buildFill(untilM: Double, path: Path) {
            path.reset()
            path.moveTo(xAt(0.0), pad + plotH)
            for (p in current.points) {
                if (p.distanceM > untilM) break
                path.lineTo(xAt(p.distanceM), yAt(p.smoothedElevationM))
            }
            val sample = CourseGeometry.interpolate(current, untilM)
            path.lineTo(xAt(untilM), yAt(sample.elevationM))
            path.lineTo(xAt(untilM), pad + plotH)
            path.close()
        }

        buildFill(current.totalDistanceM, fillPath)
        canvas.drawPath(fillPath, remainingFill)
        val progress = distanceM.coerceIn(0.0, current.totalDistanceM)
        buildFill(progress, fillPath)
        canvas.drawPath(fillPath, completedFill)

        linePath.reset()
        current.points.forEachIndexed { index, p ->
            val x = xAt(p.distanceM)
            val y = yAt(p.smoothedElevationM)
            if (index == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
        }
        canvas.drawPath(linePath, linePaint)

        val markerX = xAt(progress)
        canvas.drawLine(markerX, pad, markerX, pad + plotH, markerPaint)
    }
}

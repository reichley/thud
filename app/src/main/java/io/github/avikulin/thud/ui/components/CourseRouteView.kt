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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Dark-mode GPX route polyline scaled to fit. No map tiles.
 * Completed distance is highlighted; remaining route is dimmed.
 */
class CourseRouteView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val backgroundPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.chart_background)
        style = Paint.Style.FILL
    }
    private val remainingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_route_remaining)
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(R.dimen.course_route_stroke)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val completedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_route_completed)
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(R.dimen.course_route_stroke)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val positionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
    private val path = Path()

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
                context.getString(R.string.course_no_route),
                width / 2f,
                height / 2f,
                emptyPaint
            )
            return
        }

        val pad = resources.getDimension(R.dimen.course_plot_padding)
        val projected = project(current, pad)
        drawPolyline(canvas, projected, 0.0, current.totalDistanceM, remainingPaint)
        drawPolyline(canvas, projected, 0.0, distanceM.coerceIn(0.0, current.totalDistanceM), completedPaint)

        val sample = CourseGeometry.interpolate(current, distanceM)
        val pos = projectPoint(current, sample.latitude, sample.longitude, pad)
        val radius = resources.getDimension(R.dimen.course_position_radius)
        canvas.drawCircle(pos.first, pos.second, radius, positionPaint)
    }

    private fun drawPolyline(
        canvas: Canvas,
        projected: List<Triple<Float, Float, Double>>,
        fromM: Double,
        toM: Double,
        paint: Paint
    ) {
        if (toM <= fromM) return
        path.reset()
        var started = false
        for (i in projected.indices) {
            val (x, y, d) = projected[i]
            if (d < fromM) continue
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
            if (d >= toM) break
        }
        if (started) canvas.drawPath(path, paint)
    }

    private fun project(
        track: CourseGeometry.CourseTrack,
        pad: Float
    ): List<Triple<Float, Float, Double>> {
        return track.points.map { point ->
            val xy = projectPoint(track, point.latitude, point.longitude, pad)
            Triple(xy.first, xy.second, point.distanceM)
        }
    }

    private fun projectPoint(
        track: CourseGeometry.CourseTrack,
        lat: Double,
        lon: Double,
        pad: Float
    ): Pair<Float, Float> {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (p in track.points) {
            minLat = min(minLat, p.latitude)
            maxLat = max(maxLat, p.latitude)
            minLon = min(minLon, p.longitude)
            maxLon = max(maxLon, p.longitude)
        }
        val midLat = (minLat + maxLat) / 2.0
        val lonScale = cos(Math.toRadians(midLat)).coerceAtLeast(0.01)
        val spanX = max((maxLon - minLon) * lonScale, 1e-9)
        val spanY = max(maxLat - minLat, 1e-9)
        val plotW = (width - 2 * pad).coerceAtLeast(1f)
        val plotH = (height - 2 * pad).coerceAtLeast(1f)
        val scale = min(plotW / spanX.toFloat(), plotH / spanY.toFloat())
        val usedW = spanX.toFloat() * scale
        val usedH = spanY.toFloat() * scale
        val originX = pad + (plotW - usedW) / 2f
        val originY = pad + (plotH - usedH) / 2f
        val x = originX + ((lon - minLon) * lonScale).toFloat() * scale
        val y = originY + usedH - ((lat - minLat).toFloat() * scale)
        return x to y
    }
}

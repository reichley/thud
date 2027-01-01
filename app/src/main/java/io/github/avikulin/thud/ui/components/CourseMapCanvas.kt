package io.github.avikulin.thud.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.CourseMapProjection
import io.github.avikulin.thud.util.WebMercatorTiles

/**
 * Shared Course Mode route drawing: optional topo tiles, remaining/completed
 * polyline, and a position dot. Used by the live panel and the end-of-run photo.
 */
class CourseMapCanvas(context: Context) {

    private val remainingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_route_remaining)
        style = Paint.Style.STROKE
        strokeWidth = context.resources.getDimension(R.dimen.course_route_stroke)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val remainingTopoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_route_remaining_topo)
        style = Paint.Style.STROKE
        strokeWidth = context.resources.getDimension(R.dimen.course_route_stroke)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val completedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_route_completed)
        style = Paint.Style.STROKE
        strokeWidth = context.resources.getDimension(R.dimen.course_route_stroke)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val positionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_position_dot)
        style = Paint.Style.FILL
    }
    private val scrimPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.course_topo_scrim)
        style = Paint.Style.FILL
    }
    private val attributionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_label)
        textAlign = Paint.Align.LEFT
        textSize = context.resources.getDimension(R.dimen.course_attribution_text_size)
    }
    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val tileDest = RectF()
    private val attribution = context.getString(R.string.course_topo_attribution)
    private val positionRadius = context.resources.getDimension(R.dimen.course_position_radius)

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        pad: Float,
        track: CourseGeometry.CourseTrack,
        distanceM: Double,
        coverage: WebMercatorTiles.TileCoverage?,
        tileBitmaps: Map<WebMercatorTiles.TileId, Bitmap>,
        completedRanges: List<ClosedFloatingPointRange<Double>> = emptyList(),
        recordedSegments: List<CourseGeometry.CourseTrack> = emptyList()
    ) {
        val transform = CourseMapProjection.transform(
            track = track,
            width = width,
            height = height,
            pad = pad,
            zoom = coverage?.zoom
        )
        val showTiles = coverage != null && tileBitmaps.isNotEmpty()
        if (showTiles) {
            drawTiles(canvas, transform, coverage!!, tileBitmaps)
            canvas.drawRect(0f, 0f, width, height, scrimPaint)
            canvas.drawText(attribution, pad, height - pad / 2f, attributionPaint)
        }

        val projected = track.points.map { point ->
            val xy = transform.toView(point.latitude, point.longitude)
            Triple(xy.first, xy.second, point.distanceM)
        }
        val remaining = if (showTiles) remainingTopoPaint else remainingPaint
        if (recordedSegments.isEmpty()) {
            drawPolyline(canvas, projected, 0.0, track.totalDistanceM, remaining)
            for (range in completedRanges) {
                drawPolyline(
                    canvas,
                    projected,
                    range.start,
                    range.endInclusive,
                    completedPaint
                )
            }
        } else {
            for (segment in recordedSegments) {
                val segmentProjected = segment.points.map { point ->
                    val xy = transform.toView(point.latitude, point.longitude)
                    Triple(xy.first, xy.second, point.distanceM)
                }
                drawPolyline(canvas, segmentProjected, 0.0, segment.totalDistanceM, completedPaint)
            }
        }

        val sample = CourseGeometry.interpolate(track, distanceM)
        val pos = transform.toView(sample.latitude, sample.longitude)
        canvas.drawCircle(pos.first, pos.second, positionRadius, positionPaint)
    }

    private fun drawTiles(
        canvas: Canvas,
        transform: CourseMapProjection.Transform,
        coverage: WebMercatorTiles.TileCoverage,
        tileBitmaps: Map<WebMercatorTiles.TileId, Bitmap>
    ) {
        val tileSize = WebMercatorTiles.TILE_SIZE_PX.toDouble()
        for (tile in coverage.tiles) {
            val bitmap = tileBitmaps[tile] ?: continue
            val left = transform.pixelToViewX(tile.x * tileSize)
            val top = transform.pixelToViewY(tile.y * tileSize)
            val right = transform.pixelToViewX((tile.x + 1) * tileSize)
            val bottom = transform.pixelToViewY((tile.y + 1) * tileSize)
            tileDest.set(left, top, right, bottom)
            canvas.drawBitmap(bitmap, null, tileDest, tilePaint)
        }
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
}

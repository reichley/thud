package io.github.avikulin.thud.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.service.CourseTileLoader
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.WebMercatorTiles
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

/**
 * GPX route polyline over an optional topographic tile mosaic.
 * Completed distance is highlighted; remaining route is dimmed.
 * Route points are projected in Web Mercator pixel space so they stay
 * aligned with the stitched tiles.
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
    private val remainingTopoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.course_route_remaining_topo)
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
    private val scrimPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.course_topo_scrim)
        style = Paint.Style.FILL
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_label_dim)
        textAlign = Paint.Align.CENTER
        textSize = resources.getDimension(R.dimen.course_empty_text_size)
    }
    private val attributionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_label)
        textAlign = Paint.Align.LEFT
        textSize = resources.getDimension(R.dimen.course_attribution_text_size)
    }
    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var track: CourseGeometry.CourseTrack? = null
    private var distanceM: Double = 0.0
    private var topoEnabled: Boolean = true
    private val path = Path()
    private val tileDest = RectF()

    private val tileLoader = CourseTileLoader(context.applicationContext)
    private val tileExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadGeneration = AtomicInteger(0)
    private val tileBitmaps = HashMap<WebMercatorTiles.TileId, Bitmap>()
    private var coverage: WebMercatorTiles.TileCoverage? = null
    private var tilesVisible = false

    fun setTopoEnabled(enabled: Boolean) {
        if (topoEnabled == enabled) return
        topoEnabled = enabled
        if (enabled) {
            requestTiles()
        } else {
            tilesVisible = false
        }
        invalidate()
    }

    fun setCourse(track: CourseGeometry.CourseTrack?, distanceM: Double) {
        val trackChanged = trackKey(track) != trackKey(this.track)
        this.track = track
        this.distanceM = distanceM
        if (trackChanged) {
            requestTiles()
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        loadGeneration.incrementAndGet()
        super.onDetachedFromWindow()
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
        val transform = mercatorTransform(current, pad)
        val showTiles = topoEnabled && tilesVisible && tileBitmaps.isNotEmpty()
        if (showTiles) {
            drawTiles(canvas, transform)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            canvas.drawText(
                context.getString(R.string.course_topo_attribution),
                pad,
                height - pad / 2f,
                attributionPaint
            )
        }

        val projected = current.points.map { point ->
            val xy = transform.toView(point.latitude, point.longitude)
            Triple(xy.first, xy.second, point.distanceM)
        }
        val remaining = if (showTiles) remainingTopoPaint else remainingPaint
        drawPolyline(canvas, projected, 0.0, current.totalDistanceM, remaining)
        drawPolyline(canvas, projected, 0.0, distanceM.coerceIn(0.0, current.totalDistanceM), completedPaint)

        val sample = CourseGeometry.interpolate(current, distanceM)
        val pos = transform.toView(sample.latitude, sample.longitude)
        val radius = resources.getDimension(R.dimen.course_position_radius)
        canvas.drawCircle(pos.first, pos.second, radius, positionPaint)
    }

    private fun drawTiles(canvas: Canvas, transform: MercatorTransform) {
        val currentCoverage = coverage ?: return
        val tileSize = WebMercatorTiles.TILE_SIZE_PX.toDouble()
        for (tile in currentCoverage.tiles) {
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

    private fun mercatorTransform(track: CourseGeometry.CourseTrack, pad: Float): MercatorTransform {
        val zoom = coverage?.zoom ?: WebMercatorTiles.selectCoverage(
            track.points.map { it.latitude to it.longitude }
        )?.zoom ?: 12
        var minPx = Double.POSITIVE_INFINITY
        var maxPx = Double.NEGATIVE_INFINITY
        var minPy = Double.POSITIVE_INFINITY
        var maxPy = Double.NEGATIVE_INFINITY
        for (point in track.points) {
            val pixel = WebMercatorTiles.project(point.latitude, point.longitude, zoom)
            minPx = min(minPx, pixel.x)
            maxPx = max(maxPx, pixel.x)
            minPy = min(minPy, pixel.y)
            maxPy = max(maxPy, pixel.y)
        }
        val padPxX = max((maxPx - minPx) * 0.08, 8.0)
        val padPxY = max((maxPy - minPy) * 0.08, 8.0)
        minPx -= padPxX
        maxPx += padPxX
        minPy -= padPxY
        maxPy += padPxY
        val spanX = max(maxPx - minPx, 1e-6)
        val spanY = max(maxPy - minPy, 1e-6)
        val plotW = (width - 2 * pad).coerceAtLeast(1f)
        val plotH = (height - 2 * pad).coerceAtLeast(1f)
        val scale = min(plotW / spanX.toFloat(), plotH / spanY.toFloat())
        val usedW = spanX.toFloat() * scale
        val usedH = spanY.toFloat() * scale
        val originX = pad + (plotW - usedW) / 2f
        val originY = pad + (plotH - usedH) / 2f
        return MercatorTransform(zoom, minPx, minPy, originX, originY, scale)
    }

    private fun requestTiles() {
        val current = track
        val generation = loadGeneration.incrementAndGet()
        tileBitmaps.clear()
        tilesVisible = false
        coverage = null
        if (!topoEnabled || current == null || current.points.size < 2) {
            return
        }
        val selected = WebMercatorTiles.selectCoverage(
            current.points.map { it.latitude to it.longitude }
        ) ?: return
        coverage = selected
        tileExecutor.execute {
            val loaded = LinkedHashMap<WebMercatorTiles.TileId, Bitmap>()
            for (tile in selected.tiles) {
                if (loadGeneration.get() != generation) return@execute
                val bitmap = tileLoader.cachedOrFetch(tile) ?: continue
                loaded[tile] = bitmap
            }
            mainHandler.post {
                if (loadGeneration.get() != generation) return@post
                tileBitmaps.clear()
                tileBitmaps.putAll(loaded)
                tilesVisible = loaded.isNotEmpty()
                invalidate()
            }
        }
    }

    private fun trackKey(track: CourseGeometry.CourseTrack?): String {
        if (track == null || track.points.isEmpty()) return ""
        val first = track.points.first()
        val last = track.points.last()
        return "${track.points.size}|${track.totalDistanceM}|${first.latitude}|${first.longitude}|${last.latitude}|${last.longitude}"
    }

    private class MercatorTransform(
        val zoom: Int,
        val minPx: Double,
        val minPy: Double,
        val originX: Float,
        val originY: Float,
        val scale: Float
    ) {
        fun pixelToViewX(pixelX: Double): Float = originX + ((pixelX - minPx) * scale).toFloat()
        fun pixelToViewY(pixelY: Double): Float = originY + ((pixelY - minPy) * scale).toFloat()

        fun toView(lat: Double, lon: Double): Pair<Float, Float> {
            val pixel = WebMercatorTiles.project(lat, lon, zoom)
            return pixelToViewX(pixel.x) to pixelToViewY(pixel.y)
        }
    }
}

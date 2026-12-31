package io.github.avikulin.thud.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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

    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_label_dim)
        textAlign = Paint.Align.CENTER
        textSize = resources.getDimension(R.dimen.course_empty_text_size)
    }
    private val mapCanvas = CourseMapCanvas(context)

    private var track: CourseGeometry.CourseTrack? = null
    private var distanceM: Double = 0.0
    private var completedRanges: List<ClosedFloatingPointRange<Double>> = emptyList()
    private var topoEnabled: Boolean = true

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

    fun setCourse(
        track: CourseGeometry.CourseTrack?,
        distanceM: Double,
        completedRanges: List<ClosedFloatingPointRange<Double>> = emptyList()
    ) {
        val trackChanged = trackKey(track) != trackKey(this.track)
        this.track = track
        this.distanceM = distanceM
        this.completedRanges = completedRanges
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
        val tiles = if (topoEnabled && tilesVisible) tileBitmaps else emptyMap()
        mapCanvas.draw(
            canvas = canvas,
            width = width.toFloat(),
            height = height.toFloat(),
            pad = pad,
            track = current,
            distanceM = distanceM,
            coverage = if (tiles.isNotEmpty()) coverage else null,
            tileBitmaps = tiles,
            completedRanges = completedRanges
        )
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
}

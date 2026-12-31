package io.github.avikulin.thud.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.service.CourseTileLoader
import io.github.avikulin.thud.ui.components.CourseMapCanvas
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the end-of-run course map PNG: topo (when tiles load), route
 * progress, and a stats strip. FIT files cannot embed this image; it is
 * saved next to screenshots and uploaded as a Garmin activity photo.
 */
class CourseMapSummaryRenderer(private val context: Context) {

    fun render(
        track: CourseGeometry.CourseTrack,
        stats: CourseMapPhoto.Stats,
        topoEnabled: Boolean,
        completedRanges: List<ClosedFloatingPointRange<Double>> = emptyList(),
        recordedSegments: List<CourseGeometry.CourseTrack> = emptyList()
    ): Bitmap {
        val resources = context.resources
        val width = resources.getDimensionPixelSize(R.dimen.course_summary_width)
        val height = resources.getDimensionPixelSize(R.dimen.course_summary_height)
        val statsHeight = resources.getDimensionPixelSize(R.dimen.course_summary_stats_height)
        val pad = resources.getDimension(R.dimen.course_plot_padding)
        val mapHeight = (height - statsHeight).coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ContextCompat.getColor(context, R.color.chart_background))

        val tiles = LinkedHashMap<WebMercatorTiles.TileId, Bitmap>()
        var coverage: WebMercatorTiles.TileCoverage? = null
        if (topoEnabled) {
            coverage = WebMercatorTiles.selectCoverage(
                track.points.map { it.latitude to it.longitude }
            )
            val loader = CourseTileLoader(context.applicationContext)
            coverage?.tiles?.forEach { tile ->
                loader.cachedOrFetch(tile)?.let { tiles[tile] = it }
            }
        }

        canvas.save()
        canvas.clipRect(0, 0, width, mapHeight)
        CourseMapCanvas(context).draw(
            canvas = canvas,
            width = width.toFloat(),
            height = mapHeight.toFloat(),
            pad = pad,
            track = track,
            distanceM = stats.progressM,
            coverage = if (tiles.isNotEmpty()) coverage else null,
            tileBitmaps = tiles,
            completedRanges = completedRanges,
            recordedSegments = recordedSegments
        )
        canvas.restore()

        drawStats(canvas, width, height, statsHeight, stats)
        return bitmap
    }

    fun savePng(bitmap: Bitmap, file: File): Boolean {
        return try {
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            file.exists() && file.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun drawStats(
        canvas: Canvas,
        width: Int,
        height: Int,
        statsHeight: Int,
        stats: CourseMapPhoto.Stats
    ) {
        val resources = context.resources
        val top = (height - statsHeight).toFloat()
        val pad = resources.getDimension(R.dimen.course_summary_stats_padding)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.text_primary)
            textSize = resources.getDimension(R.dimen.course_summary_title_text_size)
            typeface = Typeface.DEFAULT_BOLD
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.text_label)
            textSize = resources.getDimension(R.dimen.course_summary_stats_text_size)
        }
        canvas.drawRect(
            0f,
            top,
            width.toFloat(),
            height.toFloat(),
            Paint().apply { color = ContextCompat.getColor(context, R.color.overlay_glass_fill) }
        )
        canvas.drawText(stats.courseName, pad, top + pad + titlePaint.textSize, titlePaint)

        val distance = Units.formatDistance(stats.distanceM.toInt())
        val duration = PaceConverter.formatDuration(stats.durationSeconds)
        val pace = Units.formatPaceFromSpeed(stats.avgSpeedKph) + Units.paceSuffix()
        val climb = Units.formatClimb(stats.elevationGainM)
        val hr = if (stats.avgHeartRateBpm > 0) "${stats.avgHeartRateBpm} bpm" else "--"
        val progress = Units.formatDistance(stats.progressM.toInt())
        val courseLen = Units.formatDistance(stats.courseDistanceM.toInt())
        val line = context.getString(
            R.string.course_summary_stats_line,
            distance,
            duration,
            pace,
            climb,
            hr,
            progress,
            courseLen
        )
        canvas.drawText(line, pad, top + pad + titlePaint.textSize + pad + linePaint.textSize, linePaint)
    }
}

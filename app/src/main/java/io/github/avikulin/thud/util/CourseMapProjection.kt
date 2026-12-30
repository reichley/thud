package io.github.avikulin.thud.util

import kotlin.math.max
import kotlin.math.min

/**
 * Web Mercator plot transform shared by the live Course Mode route view
 * and the end-of-run course map photo.
 */
object CourseMapProjection {

    data class Transform(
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

    fun transform(
        track: CourseGeometry.CourseTrack,
        width: Float,
        height: Float,
        pad: Float,
        zoom: Int? = null
    ): Transform {
        val resolvedZoom = zoom ?: WebMercatorTiles.selectCoverage(
            track.points.map { it.latitude to it.longitude }
        )?.zoom ?: 12
        var minPx = Double.POSITIVE_INFINITY
        var maxPx = Double.NEGATIVE_INFINITY
        var minPy = Double.POSITIVE_INFINITY
        var maxPy = Double.NEGATIVE_INFINITY
        for (point in track.points) {
            val pixel = WebMercatorTiles.project(point.latitude, point.longitude, resolvedZoom)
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
        return Transform(resolvedZoom, minPx, minPy, originX, originY, scale)
    }
}

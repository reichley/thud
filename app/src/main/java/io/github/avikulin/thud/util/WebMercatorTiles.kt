package io.github.avikulin.thud.util

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Web Mercator slippy-map math for OSM-style `{z}/{x}/{y}` tiles.
 *
 * Pixel space uses 256 px tiles. Latitude is clamped to the Web Mercator limit
 * of about ±85.0511°.
 */
object WebMercatorTiles {

    const val TILE_SIZE_PX = 256
    const val MIN_ZOOM = 0
    const val MAX_ZOOM = 17
    const val TARGET_TILE_MIN = 4
    const val TARGET_TILE_MAX = 12
    const val MAX_LATITUDE = 85.05112878

    data class LatLonBounds(
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double
    ) {
        val latSpan: Double get() = maxLat - minLat
        val lonSpan: Double get() = maxLon - minLon
    }

    data class TileId(val z: Int, val x: Int, val y: Int)

    data class Pixel(val x: Double, val y: Double)

    data class TileCoverage(
        val zoom: Int,
        val tiles: List<TileId>,
        val minTileX: Int,
        val maxTileX: Int,
        val minTileY: Int,
        val maxTileY: Int
    ) {
        val tileCount: Int get() = tiles.size
    }

    fun clampLatitude(lat: Double): Double = lat.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)

    fun clampLongitude(lon: Double): Double = lon.coerceIn(-180.0, 180.0)

    /** Fractional tile X at [zoom] (0 .. 2^zoom). */
    fun lonToTileX(lon: Double, zoom: Int): Double {
        val n = tilesPerAxis(zoom)
        return (clampLongitude(lon) + 180.0) / 360.0 * n
    }

    /** Fractional tile Y at [zoom] (0 .. 2^zoom), origin at the north edge. */
    fun latToTileY(lat: Double, zoom: Int): Double {
        val n = tilesPerAxis(zoom)
        val latRad = Math.toRadians(clampLatitude(lat))
        val merc = ln(tan(latRad) + 1.0 / cos(latRad))
        return (1.0 - merc / PI) / 2.0 * n
    }

    fun tileXToLon(x: Double, zoom: Int): Double {
        val n = tilesPerAxis(zoom)
        return x / n * 360.0 - 180.0
    }

    fun tileYToLat(y: Double, zoom: Int): Double {
        val n = tilesPerAxis(zoom)
        val merc = PI * (1.0 - 2.0 * y / n)
        return Math.toDegrees(atan(sinh(merc)))
    }

    fun project(lat: Double, lon: Double, zoom: Int): Pixel {
        return Pixel(
            x = lonToTileX(lon, zoom) * TILE_SIZE_PX,
            y = latToTileY(lat, zoom) * TILE_SIZE_PX
        )
    }

    fun tileContaining(lat: Double, lon: Double, zoom: Int): TileId {
        val n = tilesPerAxis(zoom).toInt()
        val x = floor(lonToTileX(lon, zoom)).toInt().coerceIn(0, n - 1)
        val y = floor(latToTileY(lat, zoom)).toInt().coerceIn(0, n - 1)
        return TileId(zoom, x, y)
    }

    fun boundsOf(points: List<Pair<Double, Double>>): LatLonBounds? {
        if (points.isEmpty()) return null
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for ((lat, lon) in points) {
            minLat = min(minLat, lat)
            maxLat = max(maxLat, lat)
            minLon = min(minLon, lon)
            maxLon = max(maxLon, lon)
        }
        return LatLonBounds(minLat, maxLat, minLon, maxLon)
    }

    /**
     * Expand a bounding box so the route is not flush with the tile mosaic edge.
     */
    fun padBounds(bounds: LatLonBounds, fraction: Double = 0.12): LatLonBounds {
        val latPad = max(bounds.latSpan * fraction, 0.002)
        val lonPad = max(bounds.lonSpan * fraction, 0.002)
        return LatLonBounds(
            minLat = clampLatitude(bounds.minLat - latPad),
            maxLat = clampLatitude(bounds.maxLat + latPad),
            minLon = clampLongitude(bounds.minLon - lonPad),
            maxLon = clampLongitude(bounds.maxLon + lonPad)
        )
    }

    fun coverageAt(bounds: LatLonBounds, zoom: Int): TileCoverage {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val n = tilesPerAxis(z).toInt()
        val x0 = floor(lonToTileX(bounds.minLon, z)).toInt().coerceIn(0, n - 1)
        val x1 = floor(lonToTileX(bounds.maxLon, z)).toInt().coerceIn(0, n - 1)
        val y0 = floor(latToTileY(bounds.maxLat, z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(latToTileY(bounds.minLat, z)).toInt().coerceIn(0, n - 1)
        val minX = min(x0, x1)
        val maxX = max(x0, x1)
        val minY = min(y0, y1)
        val maxY = max(y0, y1)
        val tiles = ArrayList<TileId>((maxX - minX + 1) * (maxY - minY + 1))
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                tiles.add(TileId(z, x, y))
            }
        }
        return TileCoverage(z, tiles, minX, maxX, minY, maxY)
    }

    /**
     * Pick the highest zoom whose covering tile count sits in [TARGET_TILE_MIN]..[TARGET_TILE_MAX].
     * Tiny courses that never reach 4 tiles keep the highest zoom with at most 12 tiles.
     * Huge boxes drop zoom until the mosaic fits.
     */
    fun selectCoverage(bounds: LatLonBounds): TileCoverage {
        val padded = padBounds(bounds)
        for (zoom in MAX_ZOOM downTo MIN_ZOOM) {
            val coverage = coverageAt(padded, zoom)
            if (coverage.tileCount in TARGET_TILE_MIN..TARGET_TILE_MAX) {
                return coverage
            }
        }
        for (zoom in MAX_ZOOM downTo MIN_ZOOM) {
            val coverage = coverageAt(padded, zoom)
            if (coverage.tileCount <= TARGET_TILE_MAX) {
                return coverage
            }
        }
        return coverageAt(padded, MIN_ZOOM)
    }

    fun selectCoverage(points: List<Pair<Double, Double>>): TileCoverage? {
        val bounds = boundsOf(points) ?: return null
        return selectCoverage(bounds)
    }

    private fun tilesPerAxis(zoom: Int): Double {
        val z = zoom.coerceIn(MIN_ZOOM, 30)
        return (1 shl z).toDouble()
    }
}

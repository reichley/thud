package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WebMercatorTilesTest {

    @Test
    fun originAndEquatorMapToKnownTiles() {
        val world = WebMercatorTiles.tileContaining(0.0, 0.0, 0)
        assertEquals(WebMercatorTiles.TileId(0, 0, 0), world)

        val z1 = WebMercatorTiles.tileContaining(0.0, 0.0, 1)
        assertEquals(1, z1.x)
        assertEquals(1, z1.y)

        val west = WebMercatorTiles.tileContaining(0.0, -180.0, 1)
        assertEquals(0, west.x)
        val north = WebMercatorTiles.tileContaining(80.0, 0.0, 1)
        assertEquals(0, north.y)
    }

    @Test
    fun boulderColoradoProjectsIntoExpectedZoom12Tile() {
        // Independently: lon -105.2705 → x ≈ 850.26 at z=12; lat 40.015 → y ≈ 1550.44
        val tile = WebMercatorTiles.tileContaining(40.0150, -105.2705, 12)
        assertEquals(12, tile.z)
        assertEquals(850, tile.x)
        assertEquals(1550, tile.y)
    }

    @Test
    fun pixelProjectionRoundTripsThroughTileFractions() {
        val lat = 40.0150
        val lon = -105.2705
        val zoom = 14
        val pixel = WebMercatorTiles.project(lat, lon, zoom)
        val tileX = pixel.x / WebMercatorTiles.TILE_SIZE_PX
        val tileY = pixel.y / WebMercatorTiles.TILE_SIZE_PX
        assertEquals(lon, WebMercatorTiles.tileXToLon(tileX, zoom), 1e-6)
        assertEquals(lat, WebMercatorTiles.tileYToLat(tileY, zoom), 1e-5)
    }

    @Test
    fun neighborhoodCourseSelectsZoomWithFourToTwelveTiles() {
        val points = listOf(
            40.010 to -105.280,
            40.020 to -105.270,
            40.015 to -105.260,
            40.025 to -105.275
        )
        val coverage = WebMercatorTiles.selectCoverage(points)!!
        assertTrue(
            "tile count ${coverage.tileCount} at z=${coverage.zoom} should be 4..12",
            coverage.tileCount in 4..12
        )
        assertEquals(coverage.tileCount, coverage.tiles.size)
        assertTrue(coverage.tiles.all { it.z == coverage.zoom })
    }

    @Test
    fun largerBoundingBoxUsesALowerZoomThanASmallLoop() {
        val small = WebMercatorTiles.selectCoverage(
            listOf(40.014 to -105.272, 40.016 to -105.269)
        )!!
        val large = WebMercatorTiles.selectCoverage(
            listOf(39.5 to -105.8, 40.5 to -104.6)
        )!!
        assertTrue(
            "large zoom ${large.zoom} should be below small zoom ${small.zoom}",
            large.zoom < small.zoom
        )
        assertTrue(large.tileCount <= WebMercatorTiles.TARGET_TILE_MAX)
        assertTrue(small.tileCount <= WebMercatorTiles.TARGET_TILE_MAX)
    }

    @Test
    fun tinyCourseStillCapsTileCountAtTwelve() {
        val coverage = WebMercatorTiles.selectCoverage(
            listOf(40.0150 to -105.2705, 40.0151 to -105.2704)
        )!!
        assertTrue(coverage.tileCount <= WebMercatorTiles.TARGET_TILE_MAX)
        assertTrue(coverage.tileCount >= 1)
        assertTrue(coverage.zoom in WebMercatorTiles.MIN_ZOOM..WebMercatorTiles.MAX_ZOOM)
    }

    @Test
    fun paddedBoundsExpandTheCourseBox() {
        val raw = WebMercatorTiles.LatLonBounds(40.01, 40.02, -105.28, -105.26)
        val padded = WebMercatorTiles.padBounds(raw)
        assertTrue(padded.minLat < raw.minLat)
        assertTrue(padded.maxLat > raw.maxLat)
        assertTrue(padded.minLon < raw.minLon)
        assertTrue(padded.maxLon > raw.maxLon)
        assertTrue(abs(padded.latSpan) > raw.latSpan)
    }
}

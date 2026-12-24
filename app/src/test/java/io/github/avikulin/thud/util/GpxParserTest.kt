package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxParserTest {

    @Test
    fun parsesTrackPointsWithElevationAndName() {
        val gpx = """
            <?xml version="1.0"?>
            <gpx>
              <trk>
                <name>River Loop</name>
                <trkseg>
                  <trkpt lat="40.0150" lon="-105.2705"><ele>1655.2</ele></trkpt>
                  <trkpt lat="40.0160" lon="-105.2705"><ele>1660.0</ele></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()
        val parsed = GpxParser.parse(gpx)
        assertEquals("River Loop", parsed.name)
        assertEquals(2, parsed.points.size)
        assertEquals(40.0150, parsed.points[0].latitude, 0.0)
        assertEquals(-105.2705, parsed.points[0].longitude, 0.0)
        assertEquals(1655.2, parsed.points[0].elevationM!!, 0.0)
        assertEquals(1660.0, parsed.points[1].elevationM!!, 0.0)
    }

    @Test
    fun fallsBackToRoutePointsWhenNoTrack() {
        val gpx = """
            <gpx>
              <rte>
                <name>Out and back</name>
                <rtept lat="51.5" lon="-0.12"><ele>12</ele></rtept>
                <rtept lat="51.501" lon="-0.12"></rtept>
              </rte>
            </gpx>
        """.trimIndent()
        val parsed = GpxParser.parse(gpx)
        assertEquals("Out and back", parsed.name)
        assertEquals(2, parsed.points.size)
        assertEquals(12.0, parsed.points[0].elevationM!!, 0.0)
        assertNull(parsed.points[1].elevationM)
    }

    @Test
    fun prefersTrackPointsOverRoutePoints() {
        val gpx = """
            <gpx>
              <rte><rtept lat="1.0" lon="2.0"></rtept><rtept lat="1.1" lon="2.0"></rtept></rte>
              <trk><trkseg>
                <trkpt lat="10.0" lon="20.0"><ele>1</ele></trkpt>
                <trkpt lat="10.1" lon="20.0"><ele>2</ele></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val parsed = GpxParser.parse(gpx)
        assertEquals(10.0, parsed.points[0].latitude, 0.0)
        assertEquals(2, parsed.points.size)
    }

    @Test
    fun acceptsNamespacePrefixesAndSelfClosingPoints() {
        val gpx = """
            <gpx:gpx xmlns:gpx="http://www.topografix.com/GPX/1/1">
              <gpx:trk><gpx:trkseg>
                <gpx:trkpt lat="0.0" lon="0.0"/>
                <gpx:trkpt lat="0.001" lon="0.0"><gpx:ele>5</gpx:ele></gpx:trkpt>
              </gpx:trkseg></gpx:trk>
            </gpx:gpx>
        """.trimIndent()
        val parsed = GpxParser.parse(gpx)
        assertEquals(2, parsed.points.size)
        assertNull(parsed.points[0].elevationM)
        assertEquals(5.0, parsed.points[1].elevationM!!, 0.0)
    }

    @Test
    fun emptyOrInvalidXmlYieldsNoPoints() {
        assertTrue(GpxParser.parse("").points.isEmpty())
        assertTrue(GpxParser.parse("<gpx></gpx>").points.isEmpty())
        assertTrue(GpxParser.parse("not xml").points.isEmpty())
    }

    @Test
    fun pointCodecRoundTripPreservesMissingElevation() {
        val original = listOf(
            GpxParser.RawPoint(1.0, 2.0, 3.0),
            GpxParser.RawPoint(1.1, 2.1, null)
        )
        val decoded = CoursePointCodec.decode(CoursePointCodec.encode(original))
        assertEquals(2, decoded.size)
        assertEquals(3.0, decoded[0].elevationM!!, 0.0)
        assertNull(decoded[1].elevationM)
    }
}

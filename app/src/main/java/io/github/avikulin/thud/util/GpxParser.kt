package io.github.avikulin.thud.util

/**
 * Parses GPX XML into a named list of geographic points.
 *
 * Track points (`trkpt`) are preferred. If a file has no track points, route
 * points (`rtept`) are used. Namespace prefixes are ignored. Elevation is
 * optional; missing values stay null so [CourseGeometry] can interpolate them.
 *
 * This parser is JVM-only (no Android XML APIs) so unit tests can run on the host.
 */
object GpxParser {

    data class RawPoint(
        val latitude: Double,
        val longitude: Double,
        val elevationM: Double? = null
    )

    data class ParseResult(
        val name: String?,
        val points: List<RawPoint>
    )

    private val NAME_REGEX = Regex(
        """<(?:[\w.]+:)?name\b[^>]*>(.*?)</(?:[\w.]+:)?name>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val POINT_BLOCK_REGEX = Regex(
        """<(?:[\w.]+:)?(trkpt|rtept)\b([^>]*?)(?:/>|>(.*?)</(?:[\w.]+:)?\1\s*>)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val ATTR_REGEX = Regex(
        """\b(lat|lon)\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )

    private val ELE_REGEX = Regex(
        """<(?:[\w.]+:)?ele\b[^>]*>([^<]+)</(?:[\w.]+:)?ele>""",
        RegexOption.IGNORE_CASE
    )

    fun parse(xml: String): ParseResult {
        if (xml.isBlank()) return ParseResult(null, emptyList())
        val cleaned = xml.removePrefix("\uFEFF")
        val name = NAME_REGEX.find(cleaned)?.groupValues?.get(1)?.let { decodeXml(it.trim()) }
            ?.takeIf { it.isNotEmpty() }

        val trackPoints = mutableListOf<RawPoint>()
        val routePoints = mutableListOf<RawPoint>()
        for (match in POINT_BLOCK_REGEX.findAll(cleaned)) {
            val kind = match.groupValues[1].lowercase()
            val point = parsePoint(match.groupValues[2], match.groupValues.getOrElse(3) { "" })
                ?: continue
            if (kind == "trkpt") trackPoints.add(point) else routePoints.add(point)
        }
        val points = if (trackPoints.isNotEmpty()) trackPoints else routePoints
        return ParseResult(name, points)
    }

    private fun parsePoint(attrs: String, body: String): RawPoint? {
        var lat: Double? = null
        var lon: Double? = null
        for (attr in ATTR_REGEX.findAll(attrs)) {
            val value = attr.groupValues[2].toDoubleOrNull() ?: continue
            when (attr.groupValues[1].lowercase()) {
                "lat" -> lat = value
                "lon" -> lon = value
            }
        }
        if (lat == null || lon == null) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val ele = ELE_REGEX.find(body)?.groupValues?.get(1)?.trim()?.toDoubleOrNull()
        return RawPoint(lat, lon, ele)
    }

    private fun decodeXml(value: String): String {
        return value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}

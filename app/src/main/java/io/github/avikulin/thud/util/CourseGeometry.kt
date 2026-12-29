package io.github.avikulin.thud.util

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Distance, elevation smoothing, grade, and interpolation along a GPX course.
 *
 * Canonical units: meters and percent grade. Display conversion lives in [Units].
 */
object CourseGeometry {

    const val EARTH_RADIUS_M = 6_371_000.0
    /** Centered rolling window used to smooth raw GPS elevation. */
    const val SMOOTH_WINDOW_M = 80.0
    /** Distance span used when converting smoothed elevation into grade. */
    const val GRADE_SPAN_M = 40.0
    /** How far ahead "upcoming grade" looks from the current position. */
    const val UPCOMING_LOOKAHEAD_M = 80.0

    data class TrackPoint(
        val latitude: Double,
        val longitude: Double,
        val distanceM: Double,
        val rawElevationM: Double,
        val smoothedElevationM: Double
    )

    data class CourseTrack(
        val name: String?,
        val points: List<TrackPoint>,
        val totalDistanceM: Double,
        val elevationGainM: Double
    ) {
        val isEmpty: Boolean get() = points.size < 2 || totalDistanceM <= 0.0
    }

    data class Sample(
        val latitude: Double,
        val longitude: Double,
        val distanceM: Double,
        val elevationM: Double,
        val gradePercent: Double
    )

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lon2 - lon1)
        val a = sin(dPhi / 2) * sin(dPhi / 2) +
            cos(phi1) * cos(phi2) * sin(dLambda / 2) * sin(dLambda / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_M * c
    }

    /**
     * Build a processed track from raw GPX points. Consecutive duplicates
     * (zero haversine distance) are dropped. Missing elevations are linearly
     * interpolated, then smoothed over [SMOOTH_WINDOW_M].
     */
    fun buildTrack(rawPoints: List<GpxParser.RawPoint>, name: String? = null): CourseTrack {
        if (rawPoints.isEmpty()) {
            return CourseTrack(name, emptyList(), 0.0, 0.0)
        }

        val filledEle = interpolateMissingElevation(rawPoints)
        val distances = DoubleArray(rawPoints.size)
        var cumulative = 0.0
        distances[0] = 0.0
        for (i in 1 until rawPoints.size) {
            val step = haversineMeters(
                rawPoints[i - 1].latitude, rawPoints[i - 1].longitude,
                rawPoints[i].latitude, rawPoints[i].longitude
            )
            cumulative += step
            distances[i] = cumulative
        }

        val kept = mutableListOf<Int>()
        kept.add(0)
        for (i in 1 until rawPoints.size) {
            if (distances[i] - distances[kept.last()] > 0.05) {
                kept.add(i)
            }
        }
        if (kept.size == 1 && rawPoints.size > 1) {
            kept.add(rawPoints.lastIndex)
        }

        val compactDist = DoubleArray(kept.size) { distances[kept[it]] }
        val compactEle = DoubleArray(kept.size) { filledEle[kept[it]] }
        val smoothed = smoothElevation(compactDist, compactEle, SMOOTH_WINDOW_M)

        val points = kept.mapIndexed { index, rawIndex ->
            val raw = rawPoints[rawIndex]
            TrackPoint(
                latitude = raw.latitude,
                longitude = raw.longitude,
                distanceM = compactDist[index],
                rawElevationM = compactEle[index],
                smoothedElevationM = smoothed[index]
            )
        }
        val total = points.lastOrNull()?.distanceM ?: 0.0
        return CourseTrack(name, points, total, elevationGain(points))
    }

    fun interpolate(track: CourseTrack, distanceM: Double): Sample {
        if (track.points.isEmpty()) {
            return Sample(0.0, 0.0, 0.0, 0.0, 0.0)
        }
        val d = distanceM.coerceIn(0.0, track.totalDistanceM)
        val (i0, i1, t) = locate(track, d)
        val a = track.points[i0]
        val b = track.points[i1]
        val lat = a.latitude + (b.latitude - a.latitude) * t
        val lon = a.longitude + (b.longitude - a.longitude) * t
        val ele = a.smoothedElevationM + (b.smoothedElevationM - a.smoothedElevationM) * t
        return Sample(lat, lon, d, ele, gradeAt(track, d))
    }

    fun elevationAt(track: CourseTrack, distanceM: Double): Double {
        if (track.points.isEmpty()) return 0.0
        val d = distanceM.coerceIn(0.0, track.totalDistanceM)
        val (i0, i1, t) = locate(track, d)
        val a = track.points[i0].smoothedElevationM
        val b = track.points[i1].smoothedElevationM
        return a + (b - a) * t
    }

    /**
     * Grade percent at [distanceM] from smoothed elevation over [GRADE_SPAN_M].
     * Near the ends the span shrinks so the first/last sample still has a grade.
     */
    fun gradeAt(track: CourseTrack, distanceM: Double, spanM: Double = GRADE_SPAN_M): Double {
        if (track.totalDistanceM <= 0.0) return 0.0
        val half = spanM / 2.0
        val d = distanceM.coerceIn(0.0, track.totalDistanceM)
        var start = d - half
        var end = d + half
        if (start < 0.0) {
            end = min(track.totalDistanceM, end - start)
            start = 0.0
        }
        if (end > track.totalDistanceM) {
            start = max(0.0, start - (end - track.totalDistanceM))
            end = track.totalDistanceM
        }
        val deltaD = end - start
        if (deltaD < 1.0) return 0.0
        val deltaE = elevationAt(track, end) - elevationAt(track, start)
        return (deltaE / deltaD) * 100.0
    }

    fun upcomingGrade(track: CourseTrack, distanceM: Double): Double {
        val ahead = wrapDistanceM(distanceM + UPCOMING_LOOKAHEAD_M, track.totalDistanceM)
        return gradeAt(track, ahead)
    }

    fun remainingDistanceM(track: CourseTrack, distanceM: Double): Double {
        return (track.totalDistanceM - distanceM.coerceAtLeast(0.0)).coerceAtLeast(0.0)
    }

    /**
     * Map a raw course distance onto the loaded track, wrapping past each
     * finish back to the start of the next lap. Exact positive multiples of
     * [totalDistanceM] stay at the finish so drop-in at the end of the profile
     * still lands there. Negative distances clamp to the start.
     */
    fun wrapDistanceM(distanceM: Double, totalDistanceM: Double): Double {
        if (totalDistanceM <= 0.0) return 0.0
        if (distanceM <= 0.0) return 0.0
        val remainder = distanceM % totalDistanceM
        return if (remainder == 0.0) totalDistanceM else remainder
    }

    private fun interpolateMissingElevation(raw: List<GpxParser.RawPoint>): DoubleArray {
        val ele = DoubleArray(raw.size) { raw[it].elevationM ?: Double.NaN }
        var lastKnown = -1
        for (i in ele.indices) {
            if (!ele[i].isNaN()) {
                if (lastKnown >= 0 && i - lastKnown > 1) {
                    val startEle = ele[lastKnown]
                    val endEle = ele[i]
                    val span = (i - lastKnown).toDouble()
                    for (j in lastKnown + 1 until i) {
                        val t = (j - lastKnown) / span
                        ele[j] = startEle + (endEle - startEle) * t
                    }
                } else if (lastKnown < 0) {
                    for (j in 0 until i) ele[j] = ele[i]
                }
                lastKnown = i
            }
        }
        if (lastKnown < 0) {
            ele.fill(0.0)
        } else if (lastKnown < ele.lastIndex) {
            for (j in lastKnown + 1..ele.lastIndex) ele[j] = ele[lastKnown]
        }
        return ele
    }

    private fun smoothElevation(distances: DoubleArray, elevation: DoubleArray, windowM: Double): DoubleArray {
        val n = elevation.size
        val out = DoubleArray(n)
        val half = windowM / 2.0
        var left = 0
        var right = 0
        for (i in 0 until n) {
            val d = distances[i]
            while (left < n && distances[left] < d - half) left++
            if (right < i) right = i
            while (right + 1 < n && distances[right + 1] <= d + half) right++
            var sum = 0.0
            var count = 0
            for (j in left..right) {
                sum += elevation[j]
                count++
            }
            out[i] = if (count == 0) elevation[i] else sum / count
        }
        return out
    }

    private fun elevationGain(points: List<TrackPoint>): Double {
        var gain = 0.0
        for (i in 1 until points.size) {
            val delta = points[i].smoothedElevationM - points[i - 1].smoothedElevationM
            if (delta > 0.0) gain += delta
        }
        return gain
    }

    private fun locate(track: CourseTrack, distanceM: Double): Triple<Int, Int, Double> {
        val points = track.points
        if (points.size == 1) return Triple(0, 0, 0.0)
        if (distanceM <= 0.0) return Triple(0, 1, 0.0)
        if (distanceM >= track.totalDistanceM) {
            return Triple(points.lastIndex - 1, points.lastIndex, 1.0)
        }
        var lo = 0
        var hi = points.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (points[mid].distanceM <= distanceM) lo = mid else hi = mid
        }
        val span = points[hi].distanceM - points[lo].distanceM
        val t = if (span <= 0.0) 0.0 else ((distanceM - points[lo].distanceM) / span).coerceIn(0.0, 1.0)
        return Triple(lo, hi, t)
    }
}

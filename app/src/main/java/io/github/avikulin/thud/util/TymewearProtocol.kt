package io.github.avikulin.thud.util

import java.util.UUID
import kotlin.math.round

/**
 * Tymewear Vital Pro measurement protocol.
 *
 * Characteristic `40B50004` carries several packet types. Only type `0x01` (17-byte breath
 * summary, little-endian) is interpreted. IMU (`0x02`), `0x04`, ADC peaks (`0x06`), and
 * anything else are ignored.
 *
 * Formulas were checked against a real `TYME-854C` nRF Connect log and a Garmin `.fit` file:
 * - Breathing rate from the timestamp delta between consecutive accepted `0x01` packets:
 *   `BR = 1500 / deltaTicks` (25 ticks/s × 60 s).
 * - First breath, a backwards tick, a uint32 wrap that is not a short gap, or a stale gap
 *   longer than 60 s falls back to `BR = 6000 / (A + B)` when `A + B > 0`.
 *   `A` and `B` are inhale/exhale durations in 10 ms units, so
 *   `60 / ((A + B) × 0.01) = 6000 / (A + B)`.
 * - Tidal volume is the raw uint16 `C` (hundredths of a volume unit). Bytes 11..12 repeat `C`.
 * - Minute ventilation is `VE = BR × C / 100`. FIT stores that rounded to uint16.
 *
 * VitalPro firmware `F009203` can emit a duplicate `0x01` summary 15 ticks (0.6 s) after a
 * real breath. [BreathTracker] drops those repeats, rejects implausible rates above 60 brpm,
 * and emits Garmin-style smoothed BR (3-breath median, then 5-breath average), TV (3-breath
 * median, then 3-breath average), and VE from the smoothed pair.
 */
object TymewearProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("40B50000-30B5-11E5-A151-FEFF819CDC90")
    val MEASUREMENT_UUID: UUID = UUID.fromString("40B50004-30B5-11E5-A151-FEFF819CDC90")
    val BATTERY_SERVICE_UUID: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL_UUID: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val NAME_PREFIX = "TYME-"

    const val PACKET_BREATH: Int = 0x01
    const val BREATH_PACKET_SIZE = 17

    /** 25 ticks/s × 60 s. One breath per this many ticks is 1 brpm. */
    const val TICKS_PER_MINUTE = 1500.0

    /** `6000 / (A + B)` when durations are in 10 ms units. */
    const val FALLBACK_RATE_SCALE = 6000.0

    /**
     * Gaps longer than 60 s (1500 ticks, slower than 1 brpm) are treated as a reset.
     * A uint32 wrap is accepted only when the wrapped delta still fits in this window.
     */
    const val MAX_BREATH_INTERVAL_TICKS = 1500L

    /**
     * Repeats at most 20 ticks (0.8 s) after the last accepted breath are firmware duplicates,
     * not a new breath. 15-tick F009203 copies fall in this window.
     */
    const val DUPLICATE_BREATH_TICKS = 20L

    /** Rates above this are treated as sensor outliers rather than real breathing. */
    const val MAX_PLAUSIBLE_BREATHING_RATE = 60.0

    const val BR_MEDIAN_WINDOW = 3
    const val TV_MEDIAN_WINDOW = 3
    const val BR_AVERAGE_WINDOW = 5
    const val TV_AVERAGE_WINDOW = 3

    private const val UINT32_RANGE = 1L shl 32

    data class BreathSample(
        val timestampTicks: Long,
        val inhaleDuration: Int,
        val exhaleDuration: Int,
        val tidalVolumeRaw: Int,
        val breathingRateBrpm: Double,
        val minuteVentilation: Double,
        /** True when BR came from the timestamp delta rather than the A+B fallback. */
        val rateFromTimestampDelta: Boolean
    )

    /**
     * Tracks the previous accepted `0x01` timestamp so breathing rate can use the tick delta,
     * then median-filters and averages BR/TV the way Garmin's Tymewear data field does.
     * Not thread-safe; the BLE manager serializes calls.
     */
    class BreathTracker {
        private var previousTicks: Long? = null
        private var lastGoodRateBrpm: Double? = null
        private val rawBreathingRates = ArrayDeque<Double>()
        private val rawTidalVolumes = ArrayDeque<Double>()
        private val medianBreathingRates = ArrayDeque<Double>()
        private val medianTidalVolumes = ArrayDeque<Double>()

        fun reset() {
            previousTicks = null
            lastGoodRateBrpm = null
            rawBreathingRates.clear()
            rawTidalVolumes.clear()
            medianBreathingRates.clear()
            medianTidalVolumes.clear()
        }

        /**
         * @return a breath sample for a valid type `0x01` packet, or null when the packet
         * is a different type, the wrong length, a duplicate of the last accepted breath,
         * or an implausible short-gap outlier.
         */
        fun ingest(packet: ByteArray): BreathSample? {
            if (packet.isEmpty() || (packet[0].toInt() and 0xFF) != PACKET_BREATH) return null
            if (packet.size != BREATH_PACKET_SIZE) return null

            val ticks = uint32Le(packet, 1)
            val previous = previousTicks
            // A second notification of the same summary must not replace a delta-based rate
            // with the A+B fallback (delta would be 0). Firmware F009203 also repeats the
            // summary ~15 ticks later; those copies must not advance the accepted timestamp.
            if (previous != null && ticks == previous) return null
            if (previous != null && isDuplicateBreath(previous, ticks)) return null

            val inhale = uint16Le(packet, 5)
            val exhale = uint16Le(packet, 7)
            val tidalVolume = uint16Le(packet, 9)
            val (computedRate, fromDelta) = breathingRate(previous, ticks, inhale, exhale)
            val rate = plausibleBreathingRate(computedRate, fromDelta) ?: return null

            previousTicks = ticks
            lastGoodRateBrpm = rate
            val smoothedRate = smoothBreathingRate(rate)
            val smoothedTidalVolume = smoothTidalVolume(tidalVolume.toDouble())
            return BreathSample(
                timestampTicks = ticks,
                inhaleDuration = inhale,
                exhaleDuration = exhale,
                tidalVolumeRaw = round(smoothedTidalVolume).toInt(),
                breathingRateBrpm = smoothedRate,
                minuteVentilation = minuteVentilation(smoothedRate, smoothedTidalVolume),
                rateFromTimestampDelta = fromDelta
            )
        }

        /**
         * Keep a short-gap packet from emitting BR > 60. Delta-based outliers are dropped
         * so the next real breath still measures from the last accepted timestamp. Fallback
         * rates above 60 hold the last good BR when one exists.
         */
        private fun plausibleBreathingRate(computedRate: Double, fromDelta: Boolean): Double? {
            if (computedRate <= MAX_PLAUSIBLE_BREATHING_RATE) return computedRate
            if (fromDelta) return null
            return lastGoodRateBrpm
        }

        private fun smoothBreathingRate(rate: Double): Double {
            pushWindow(rawBreathingRates, rate, BR_MEDIAN_WINDOW)
            pushWindow(medianBreathingRates, medianOf(rawBreathingRates), BR_AVERAGE_WINDOW)
            return averageOf(medianBreathingRates)
        }

        private fun smoothTidalVolume(tidalVolume: Double): Double {
            pushWindow(rawTidalVolumes, tidalVolume, TV_MEDIAN_WINDOW)
            pushWindow(medianTidalVolumes, medianOf(rawTidalVolumes), TV_AVERAGE_WINDOW)
            return averageOf(medianTidalVolumes)
        }
    }

    fun minuteVentilation(breathingRateBrpm: Double, tidalVolume: Double): Double {
        return breathingRateBrpm * tidalVolume / 100.0
    }

    /**
     * Breathing rate in breaths/min.
     * @return rate and whether it came from a usable timestamp delta.
     */
    fun breathingRate(
        previousTicks: Long?,
        timestampTicks: Long,
        inhaleDuration: Int,
        exhaleDuration: Int
    ): Pair<Double, Boolean> {
        val fallback = fallbackBreathingRate(inhaleDuration, exhaleDuration) ?: 0.0
        if (previousTicks == null) return fallback to false

        var delta = timestampTicks - previousTicks
        if (delta < 0) {
            val wrapped = delta + UINT32_RANGE
            delta = if (wrapped in 1..MAX_BREATH_INTERVAL_TICKS) wrapped else Long.MIN_VALUE
        }
        if (delta <= 0L || delta > MAX_BREATH_INTERVAL_TICKS) return fallback to false
        return (TICKS_PER_MINUTE / delta) to true
    }

    /** `6000 / (A + B)`, or null when the durations cannot describe a breath. */
    fun fallbackBreathingRate(inhaleDuration: Int, exhaleDuration: Int): Double? {
        val sum = inhaleDuration + exhaleDuration
        if (sum <= 0) return null
        return FALLBACK_RATE_SCALE / sum
    }

    fun minuteVentilation(breathingRateBrpm: Double, tidalVolumeRaw: Int): Double {
        return minuteVentilation(breathingRateBrpm, tidalVolumeRaw.toDouble())
    }

    /**
     * True when [timestampTicks] is a forward gap of at most [DUPLICATE_BREATH_TICKS]
     * from [previousTicks], including a uint32 wrap.
     */
    fun isDuplicateBreath(previousTicks: Long, timestampTicks: Long): Boolean {
        val delta = forwardTickDelta(previousTicks, timestampTicks) ?: return false
        return delta in 1..DUPLICATE_BREATH_TICKS
    }

    private fun forwardTickDelta(previousTicks: Long, timestampTicks: Long): Long? {
        var delta = timestampTicks - previousTicks
        if (delta < 0) {
            val wrapped = delta + UINT32_RANGE
            delta = if (wrapped in 1..MAX_BREATH_INTERVAL_TICKS) wrapped else return null
        }
        return delta
    }

    private fun pushWindow(window: ArrayDeque<Double>, value: Double, maxSize: Int) {
        window.addLast(value)
        while (window.size > maxSize) window.removeFirst()
    }

    private fun medianOf(values: ArrayDeque<Double>): Double {
        val sorted = values.toDoubleArray().also { it.sort() }
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        } else {
            sorted[mid]
        }
    }

    private fun averageOf(values: ArrayDeque<Double>): Double {
        var sum = 0.0
        for (value in values) sum += value
        return sum / values.size
    }

    /** FIT `tyme_minute_volume` / lap average: VE rounded to uint16. */
    fun minuteVolumeUint16(minuteVentilation: Double): Int {
        if (!minuteVentilation.isFinite() || minuteVentilation <= 0.0) return 0
        return round(minuteVentilation).toInt().coerceIn(0, 65535)
    }

    /** FIT `tyme_time_stamp` is sint32. Keep the uint32 bit pattern. */
    fun timestampSint32(ticks: Long): Int = (ticks and 0xFFFFFFFFL).toInt()

    fun uint16Le(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
    }

    fun uint32Le(data: ByteArray, offset: Int): Long {
        return (data[offset].toLong() and 0xFF) or
            ((data[offset + 1].toLong() and 0xFF) shl 8) or
            ((data[offset + 2].toLong() and 0xFF) shl 16) or
            ((data[offset + 3].toLong() and 0xFF) shl 24)
    }

    /** Parse an nRF Connect hex dump (`"016F 0B00 ..."` or a contiguous hex string). */
    fun parseHex(grouped: String): ByteArray {
        val hex = grouped.filter { !it.isWhitespace() }
        require(hex.length % 2 == 0) { "hex length ${hex.length} is odd" }
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}

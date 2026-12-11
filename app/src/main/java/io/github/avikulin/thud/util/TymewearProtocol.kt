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
 * - Breathing rate from the timestamp delta between consecutive `0x01` packets:
 *   `BR = 1500 / deltaTicks` (25 ticks/s × 60 s).
 * - First breath, a backwards tick, a uint32 wrap that is not a short gap, or a stale gap
 *   longer than 60 s falls back to `BR = 6000 / (A + B)` when `A + B > 0`.
 *   `A` and `B` are inhale/exhale durations in 10 ms units, so
 *   `60 / ((A + B) × 0.01) = 6000 / (A + B)`.
 * - Tidal volume is the raw uint16 `C` (hundredths of a volume unit). Bytes 11..12 repeat `C`.
 * - Minute ventilation is `VE = BR × C / 100`. FIT stores that rounded to uint16.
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
     * Tracks the previous `0x01` timestamp so breathing rate can use the tick delta.
     * Not thread-safe; the BLE manager serializes calls.
     */
    class BreathTracker {
        private var previousTicks: Long? = null

        fun reset() {
            previousTicks = null
        }

        /**
         * @return a breath sample for a valid type `0x01` packet, or null when the packet
         * is a different type, the wrong length, or a duplicate of the previous timestamp.
         */
        fun ingest(packet: ByteArray): BreathSample? {
            if (packet.isEmpty() || (packet[0].toInt() and 0xFF) != PACKET_BREATH) return null
            if (packet.size != BREATH_PACKET_SIZE) return null

            val ticks = uint32Le(packet, 1)
            val previous = previousTicks
            // A second notification of the same summary must not replace a delta-based rate
            // with the A+B fallback (delta would be 0).
            if (previous != null && ticks == previous) return null

            val inhale = uint16Le(packet, 5)
            val exhale = uint16Le(packet, 7)
            val tidalVolume = uint16Le(packet, 9)
            val (rate, fromDelta) = breathingRate(previous, ticks, inhale, exhale)
            previousTicks = ticks
            return BreathSample(
                timestampTicks = ticks,
                inhaleDuration = inhale,
                exhaleDuration = exhale,
                tidalVolumeRaw = tidalVolume,
                breathingRateBrpm = rate,
                minuteVentilation = minuteVentilation(rate, tidalVolume),
                rateFromTimestampDelta = fromDelta
            )
        }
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
        return breathingRateBrpm * tidalVolumeRaw / 100.0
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

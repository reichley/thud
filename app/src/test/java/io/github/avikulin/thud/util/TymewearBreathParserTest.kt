package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Breath-summary parsing checked against the TYME-854C nRF Connect capture.
 * Hex strings are the characteristic `40B50004` values from that log.
 */
class TymewearBreathParserTest {

    // First 0x01 in the capture: ticks 0x0B6F, A=106, B=148, C=63 (repeated), E=7 (repeated).
    private val firstBreath = "016F 0B00 006A 0094 003F 003F 0007 0007 00"

    // Next 0x01: ticks 0x0BCF, A=153, B=143, C=81.
    private val secondBreath = "01CF 0B00 0099 008F 0051 0051 000C 000C 00"

    // Following 0x01: ticks 0x0C27, A=167, B=143, C=66.
    private val thirdBreath = "0127 0C00 00A7 008F 0042 0042 000B 000B 00"

    private val imuPacket = "0222 0B00 000C 0000 0000 0007 00"
    private val type04Packet = "043B 0B00 004B 8A9A 0084 09"

    @Test
    fun firstBreathUsesInhaleExhaleFallback() {
        val tracker = TymewearProtocol.BreathTracker()
        val sample = tracker.ingest(TymewearProtocol.parseHex(firstBreath))!!

        assertEquals(0x0B6FL, sample.timestampTicks)
        assertEquals(106, sample.inhaleDuration)
        assertEquals(148, sample.exhaleDuration)
        assertEquals(63, sample.tidalVolumeRaw)
        assertFalse(sample.rateFromTimestampDelta)

        val expectedRate = 6000.0 / (106 + 148)
        assertEquals(expectedRate, sample.breathingRateBrpm, 1e-9)
        assertEquals(expectedRate * 63 / 100.0, sample.minuteVentilation, 1e-9)
        assertEquals(15, TymewearProtocol.minuteVolumeUint16(sample.minuteVentilation))
    }

    @Test
    fun laterBreathsUseTimestampDeltaAndIgnoreOtherPacketTypes() {
        val tracker = TymewearProtocol.BreathTracker()
        assertNull(tracker.ingest(TymewearProtocol.parseHex(imuPacket)))
        assertNull(tracker.ingest(TymewearProtocol.parseHex(type04Packet)))
        assertNull(tracker.ingest(byteArrayOf(0x06, 0x01, 0x02, 0x03, 0x04)))

        val first = tracker.ingest(TymewearProtocol.parseHex(firstBreath))!!
        assertNull(tracker.ingest(TymewearProtocol.parseHex(imuPacket)))
        assertNull(tracker.ingest(TymewearProtocol.parseHex(type04Packet)))

        val second = tracker.ingest(TymewearProtocol.parseHex(secondBreath))!!
        assertTrue(second.rateFromTimestampDelta)
        assertEquals(3023L - 2927L, 96L)
        assertEquals(0x0BCFL, second.timestampTicks)
        assertEquals(153, second.inhaleDuration)
        assertEquals(143, second.exhaleDuration)
        // Tracker emits Garmin-style smoothed BR/TV; raw 15.625 brpm and TV 81 are filtered
        // with the first breath rather than passed through unchanged.
        assertTrue(second.breathingRateBrpm in 15.0..24.0)
        assertTrue(second.tidalVolumeRaw in 63..81)
        assertEquals(
            second.breathingRateBrpm * second.tidalVolumeRaw / 100.0,
            second.minuteVentilation,
            0.6
        )

        val third = tracker.ingest(TymewearProtocol.parseHex(thirdBreath))!!
        assertTrue(third.rateFromTimestampDelta)
        assertEquals(0x0C27L, third.timestampTicks)
        assertEquals(167, third.inhaleDuration)
        assertEquals(143, third.exhaleDuration)
        assertTrue(third.breathingRateBrpm in 15.0..24.0)
        assertTrue(third.tidalVolumeRaw in 63..81)
        assertTrue(third.minuteVentilation > 0.0)

        // The ignored packets must not have changed the baseline used by the second breath.
        assertEquals(96L, second.timestampTicks - first.timestampTicks)
        assertEquals(1500.0 / 96.0, TymewearProtocol.breathingRate(first.timestampTicks, second.timestampTicks, 153, 143).first, 1e-9)
    }

    @Test
    fun duplicateTimestampIsIgnored() {
        val tracker = TymewearProtocol.BreathTracker()
        val packet = TymewearProtocol.parseHex(firstBreath)
        assertEquals(63, tracker.ingest(packet)!!.tidalVolumeRaw)
        assertNull(tracker.ingest(packet))
    }

    @Test
    fun malformedBreathPacketsAreIgnored() {
        val tracker = TymewearProtocol.BreathTracker()
        assertNull(tracker.ingest(ByteArray(0)))
        assertNull(tracker.ingest(TymewearProtocol.parseHex("01 6F 0B 00 00 6A 00")))
        // 17 bytes, but not a breath summary.
        assertNull(tracker.ingest(ByteArray(17) { 0x02.toByte() }))
    }

    @Test
    fun uint32WrapUsesTheShortWrappedDelta() {
        val previous = 0xFFFFFFF0L
        val now = 0x10L
        val (rate, fromDelta) = TymewearProtocol.breathingRate(previous, now, 100, 100)
        assertTrue(fromDelta)
        // Wrapped delta is 32 ticks.
        assertEquals(1500.0 / 32.0, rate, 1e-9)
    }

    @Test
    fun staleGapAndBackwardsTicksFallBack() {
        val (stale, staleFromDelta) = TymewearProtocol.breathingRate(1000L, 1000L + 2000L, 106, 148)
        assertFalse(staleFromDelta)
        assertEquals(6000.0 / 254.0, stale, 1e-9)

        val (backwards, backwardsFromDelta) = TymewearProtocol.breathingRate(5000L, 4900L, 106, 148)
        assertFalse(backwardsFromDelta)
        assertEquals(6000.0 / 254.0, backwards, 1e-9)

        val (noDurations, _) = TymewearProtocol.breathingRate(null, 10L, 0, 0)
        assertEquals(0.0, noDurations, 0.0)
    }

    @Test
    fun timestampSint32KeepsTheUint32Bits() {
        assertEquals(2927, TymewearProtocol.timestampSint32(0x0B6FL))
        assertEquals(-1, TymewearProtocol.timestampSint32(0xFFFFFFFFL))
    }
}

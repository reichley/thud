package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * VitalPro firmware F009203 duplicate-breath handling and Garmin-style BR/TV/VE smoothing.
 */
class TymewearProtocolTest {

    @Test
    fun vitalProFifteenTickDuplicatesAreDroppedWithoutCorruptingTheNextDelta() {
        val withDuplicates = TymewearProtocol.BreathTracker()
        val withoutDuplicates = TymewearProtocol.BreathTracker()

        val realTicks = longArrayOf(1_000L, 1_050L, 1_100L, 1_150L, 1_200L, 1_250L)
        val emittedWithDup = mutableListOf<TymewearProtocol.BreathSample>()
        val emittedClean = mutableListOf<TymewearProtocol.BreathSample>()

        for (ticks in realTicks) {
            val packet = breathPacket(ticks, inhale = 100, exhale = 100, tidalVolume = 400)
            emittedWithDup += withDuplicates.ingest(packet)!!
            emittedClean += withoutDuplicates.ingest(packet)!!

            // Firmware F009203 repeats the same 0x01 summary 15 ticks (0.6 s) later.
            val duplicate = breathPacket(ticks + 15L, inhale = 100, exhale = 100, tidalVolume = 400)
            assertNull(
                "15-tick duplicate at ${ticks + 15L} must be ignored",
                withDuplicates.ingest(duplicate)
            )
        }

        assertEquals(emittedClean.size, emittedWithDup.size)
        emittedWithDup.forEachIndexed { index, sample ->
            assertTrue("duplicate path must not emit BR=100, got ${sample.breathingRateBrpm}", sample.breathingRateBrpm < 60.0)
            assertTrue(sample.minuteVentilation < 250.0)
            assertEquals(emittedClean[index].timestampTicks, sample.timestampTicks)
            assertEquals(emittedClean[index].breathingRateBrpm, sample.breathingRateBrpm, 1e-9)
            assertEquals(emittedClean[index].tidalVolumeRaw, sample.tidalVolumeRaw)
            assertEquals(emittedClean[index].minuteVentilation, sample.minuteVentilation, 1e-9)
        }

        // After the first real breath, every later rate must still come from the 50-tick gap.
        emittedWithDup.drop(1).forEach { sample ->
            assertTrue(sample.rateFromTimestampDelta)
        }
    }

    @Test
    fun duplicateWindowDoesNotAdvanceTheAcceptedTimestamp() {
        val tracker = TymewearProtocol.BreathTracker()
        tracker.ingest(breathPacket(2_000L, 90, 110, 380))!!
        val second = tracker.ingest(breathPacket(2_050L, 90, 110, 380))!!
        assertTrue(second.rateFromTimestampDelta)

        assertNull(tracker.ingest(breathPacket(2_065L, 90, 110, 380)))
        assertNull(tracker.ingest(breathPacket(2_070L, 90, 110, 400))) // still inside 20 ticks of 2050

        val third = tracker.ingest(breathPacket(2_100L, 90, 110, 380))!!
        val clean = TymewearProtocol.BreathTracker()
        clean.ingest(breathPacket(2_000L, 90, 110, 380))
        clean.ingest(breathPacket(2_050L, 90, 110, 380))
        val cleanThird = clean.ingest(breathPacket(2_100L, 90, 110, 380))!!

        assertEquals(2_100L, third.timestampTicks)
        assertEquals(cleanThird.breathingRateBrpm, third.breathingRateBrpm, 1e-9)
        assertEquals(cleanThird.minuteVentilation, third.minuteVentilation, 1e-9)
    }

    @Test
    fun breathingRateAboveSixtyIsNotEmitted() {
        val tracker = TymewearProtocol.BreathTracker()
        val first = tracker.ingest(breathPacket(3_000L, 100, 100, 400))!!
        val second = tracker.ingest(breathPacket(3_050L, 100, 100, 400))!!
        assertTrue(first.breathingRateBrpm <= 60.0)
        assertTrue(second.breathingRateBrpm <= 60.0)

        // 22 ticks → 1500/22 ≈ 68.2 brpm, outside the 20-tick duplicate window.
        val outlier = tracker.ingest(breathPacket(3_072L, 100, 100, 400))
        if (outlier != null) {
            assertTrue(
                "BR sanity backstop must hold or drop rates above 60, got ${outlier.breathingRateBrpm}",
                outlier.breathingRateBrpm <= 60.0 + 1e-9
            )
        }

        val next = tracker.ingest(breathPacket(3_100L, 100, 100, 400))!!
        assertTrue(next.breathingRateBrpm <= 60.0 + 1e-9)
        assertTrue(next.breathingRateBrpm > 20.0)
    }

    @Test
    fun singleBreathTidalVolumeSpikeIsSuppressed() {
        val tracker = TymewearProtocol.BreathTracker()
        val volumes = intArrayOf(400, 410, 390, 900, 405, 395, 400, 408)
        val emitted = mutableListOf<TymewearProtocol.BreathSample>()
        var ticks = 4_000L
        tracker.ingest(breathPacket(ticks, 100, 100, volumes[0]))!!.also { emitted += it }
        for (i in 1 until volumes.size) {
            ticks += 50L
            emitted += tracker.ingest(breathPacket(ticks, 100, 100, volumes[i]))!!
        }

        val spikeIndex = 3
        val spikeSample = emitted[spikeIndex]
        assertTrue(
            "median + rolling average must suppress a 900 TV spike, got ${spikeSample.tidalVolumeRaw}",
            spikeSample.tidalVolumeRaw < 500
        )
        emitted.forEach { sample ->
            assertTrue(sample.tidalVolumeRaw in 350..450)
            assertTrue(sample.minuteVentilation < 200.0)
        }
    }

    @Test
    fun steadyBreathingConvergesAndFirstBreathsAreUsableImmediately() {
        val tracker = TymewearProtocol.BreathTracker()
        val trueBr = 30.0
        val trueTv = 400
        val trueVe = trueBr * trueTv / 100.0
        var ticks = 5_000L

        val first = tracker.ingest(breathPacket(ticks, inhale = 100, exhale = 100, tidalVolume = trueTv))!!
        assertEquals(trueBr, first.breathingRateBrpm, 1e-9)
        assertEquals(trueTv, first.tidalVolumeRaw)
        assertEquals(trueVe, first.minuteVentilation, 1e-9)

        ticks += 50L
        val second = tracker.ingest(breathPacket(ticks, inhale = 100, exhale = 100, tidalVolume = trueTv))!!
        assertEquals(trueBr, second.breathingRateBrpm, 0.05)
        assertEquals(trueTv, second.tidalVolumeRaw)
        assertEquals(trueVe, second.minuteVentilation, 0.2)

        var last = second
        repeat(10) {
            ticks += 50L
            last = tracker.ingest(breathPacket(ticks, inhale = 100, exhale = 100, tidalVolume = trueTv))!!
        }

        assertEquals(trueBr, last.breathingRateBrpm, 0.05)
        assertEquals(trueTv, last.tidalVolumeRaw)
        assertEquals(trueVe, last.minuteVentilation, 0.2)
        assertTrue(last.rateFromTimestampDelta)
    }

    @Test
    fun resetClearsDuplicateBaselineAndFilterState() {
        val tracker = TymewearProtocol.BreathTracker()
        var ticks = 6_000L
        repeat(6) { index ->
            val tv = if (index == 3) 900 else 400
            assertNotNull(tracker.ingest(breathPacket(ticks, 100, 100, tv)))
            ticks += 50L
        }

        tracker.reset()

        val fresh = TymewearProtocol.BreathTracker()
        val afterReset = tracker.ingest(breathPacket(7_000L, 100, 100, 420))!!
        val firstFresh = fresh.ingest(breathPacket(7_000L, 100, 100, 420))!!

        assertEquals(firstFresh.breathingRateBrpm, afterReset.breathingRateBrpm, 1e-9)
        assertEquals(firstFresh.tidalVolumeRaw, afterReset.tidalVolumeRaw)
        assertEquals(firstFresh.minuteVentilation, afterReset.minuteVentilation, 1e-9)
        assertEquals(false, afterReset.rateFromTimestampDelta)

        // Duplicate window must also restart from the post-reset baseline.
        assertNull(tracker.ingest(breathPacket(7_015L, 100, 100, 420)))
        val second = tracker.ingest(breathPacket(7_050L, 100, 100, 420))!!
        assertTrue(second.rateFromTimestampDelta)
        assertTrue(abs(second.breathingRateBrpm - 30.0) < 1.0)
    }

    private fun breathPacket(
        ticks: Long,
        inhale: Int,
        exhale: Int,
        tidalVolume: Int
    ): ByteArray {
        val packet = ByteArray(TymewearProtocol.BREATH_PACKET_SIZE)
        packet[0] = TymewearProtocol.PACKET_BREATH.toByte()
        packet[1] = (ticks and 0xFF).toByte()
        packet[2] = ((ticks shr 8) and 0xFF).toByte()
        packet[3] = ((ticks shr 16) and 0xFF).toByte()
        packet[4] = ((ticks shr 24) and 0xFF).toByte()
        packet[5] = (inhale and 0xFF).toByte()
        packet[6] = ((inhale shr 8) and 0xFF).toByte()
        packet[7] = (exhale and 0xFF).toByte()
        packet[8] = ((exhale shr 8) and 0xFF).toByte()
        packet[9] = (tidalVolume and 0xFF).toByte()
        packet[10] = ((tidalVolume shr 8) and 0xFF).toByte()
        packet[11] = packet[9]
        packet[12] = packet[10]
        return packet
    }
}

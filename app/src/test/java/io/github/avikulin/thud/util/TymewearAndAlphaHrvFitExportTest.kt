package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.DeveloperDataIdMesg
import com.garmin.fit.DeveloperDataIdMesgListener
import com.garmin.fit.DeveloperField
import com.garmin.fit.FieldDescriptionMesg
import com.garmin.fit.FieldDescriptionMesgListener
import com.garmin.fit.FitBaseType
import com.garmin.fit.LapMesg
import com.garmin.fit.LapMesgListener
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.RecordMesg
import com.garmin.fit.RecordMesgListener
import com.garmin.fit.SessionMesg
import com.garmin.fit.SessionMesgListener
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * Encodes a short activity and checks the Tymewear and alphaHRV developer fields
 * against the definitions taken from a real Forerunner 970 file. tHUD's existing
 * per-sensor DFA field (UINT16 × 1000) is still written.
 */
class TymewearAndAlphaHrvFitExportTest {

    @Test
    fun exportsTymewearAndUnscaledAlpha1WithoutColliding() {
        val tracker = TymewearProtocol.BreathTracker()
        val first = tracker.ingest(TymewearProtocol.parseHex("016F 0B00 006A 0094 003F 003F 0007 0007 00"))!!
        val second = tracker.ingest(TymewearProtocol.parseHex("01CF 0B00 0099 008F 0051 0051 000C 000C 00"))!!

        val start = 1_700_000_000_000L
        val hrSensors = listOf("AA:BB:CC:DD:EE:01" to "Polar", "AA:BB:CC:DD:EE:02" to "Garmin")
        val points = listOf(
            point(start, 0, first, hrSensors),
            point(start + 1000, 1000, second, hrSensors),
            point(start + 2000, 2000, null, hrSensors)
        )

        val file = File.createTempFile("tymewear-fit", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "Tymewear",
                startTimeMs = start,
                hrSensors = hrSensors,
                tymewearId = "TYME-854C",
                activeDfaSensorMac = "AA:BB:CC:DD:EE:02"
            )
            val decoded = decode(file)

            val tymeId = decoded.devIds.single { it.applicationVersion == 101L }
            val alphaId = decoded.devIds.single { it.applicationVersion == 173L }
            assertBytes(TYMEWEAR_APP_ID, tymeId)
            assertBytes(ALPHAHRV_APP_ID, alphaId)

            val indices = decoded.devIds.map { it.developerDataIndex.toInt() }
            assertEquals(indices.size, indices.toSet().size)
            assertTrue(tymeId.developerDataIndex != alphaId.developerDataIndex)

            val tymeFields = decoded.fields.filter { it.developerDataIndex == tymeId.developerDataIndex }
            assertField(tymeFields, "tyme_time_stamp", 1, FitBaseType.SINT32, null)
            assertField(tymeFields, "tyme_breath_rate", 2, FitBaseType.FLOAT32, "brpm")
            assertField(tymeFields, "tyme_tidal_volume", 3, FitBaseType.UINT16, "vol/br")
            assertField(tymeFields, "tyme_minute_volume", 4, FitBaseType.UINT16, "vol/min")
            assertField(tymeFields, "tyme_minute_volume_LAP", 5, FitBaseType.UINT16, "vol/min")
            assertField(tymeFields, "tymewear_id", 0, FitBaseType.STRING, null)
            tymeFields.forEach { assertUnscaled(it) }

            val alphaFields = decoded.fields.filter { it.developerDataIndex == alphaId.developerDataIndex }
            assertField(alphaFields, "Alpha1", 0, FitBaseType.FLOAT32, null)
            alphaFields.forEach { assertUnscaled(it) }

            assertEquals(3, decoded.records.size)
            assertBreath(decoded.records[0], first)
            assertBreath(decoded.records[1], second)
            assertNull(field(decoded.records[2], "tyme_breath_rate"))

            decoded.records.forEach { record ->
                val alpha = field(record, "Alpha1")
                assertNotNull(alpha)
                assertEquals(0.82f, alpha!!.floatValue, 1e-5f)
                // Existing per-sensor DFA fields stay scaled by 1000 and use their own developer index.
                val polar = record.developerFields.first { it.name.startsWith("DFA_Polar") }
                val garmin = record.developerFields.first { it.name.startsWith("DFA_Garmin") }
                assertEquals(550, polar.integerValue)
                assertEquals(820, garmin.integerValue)
                assertTrue(polar.developerDataIndex != alpha.developerDataIndex)
                assertTrue(garmin.developerDataIndex != alpha.developerDataIndex)
            }

            val hrNames = decoded.fields.map { it.getFieldName(0) }
            assertTrue(hrNames.contains("Polar"))
            assertTrue(hrNames.contains("Garmin"))
            assertTrue(hrNames.contains("Raw Treadmill Speed"))

            val avgVe = (first.minuteVentilation + second.minuteVentilation) / 2.0
            val lapVe = decoded.laps.single().developerFields.first { it.name == "tyme_minute_volume_LAP" }
            assertEquals(TymewearProtocol.minuteVolumeUint16(avgVe), lapVe.integerValue)

            val sessionId = decoded.sessions.single().developerFields.first { it.name == "tymewear_id" }
            assertEquals("TYME-854C", sessionId.stringValue)
        } finally {
            file.delete()
        }
    }

    private fun point(
        timestampMs: Long,
        elapsedMs: Long,
        breath: TymewearProtocol.BreathSample?,
        hrSensors: List<Pair<String, String>>
    ): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = 10.0,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = elapsedMs / 1000.0 * 10.0 / 3600.0,
            elevationGainM = 0.0,
            powerWatts = 200.0,
            rawTreadmillSpeedKph = 10.0,
            allHrSensors = mapOf(0 to 140, 1 to 138),
            primaryHrIndex = 1,
            dfaAlpha1BySensor = mapOf(0 to 0.55, 1 to 0.82),
            tymeTimestampTicks = breath?.timestampTicks ?: -1L,
            tymeBreathRateBrpm = breath?.breathingRateBrpm ?: 0.0,
            tymeTidalVolume = breath?.tidalVolumeRaw ?: 0,
            tymeMinuteVolume = breath?.minuteVentilation ?: 0.0,
            tymeDeviceName = if (breath != null) "TYME-854C" else ""
        ).also { require(hrSensors.size == 2) }
    }

    private fun assertBreath(record: RecordMesg, breath: TymewearProtocol.BreathSample) {
        assertEquals(
            TymewearProtocol.timestampSint32(breath.timestampTicks),
            field(record, "tyme_time_stamp")!!.integerValue
        )
        assertEquals(breath.breathingRateBrpm.toFloat(), field(record, "tyme_breath_rate")!!.floatValue, 1e-4f)
        assertEquals(breath.tidalVolumeRaw, field(record, "tyme_tidal_volume")!!.integerValue)
        assertEquals(
            TymewearProtocol.minuteVolumeUint16(breath.minuteVentilation),
            field(record, "tyme_minute_volume")!!.integerValue
        )
    }

    private fun field(record: RecordMesg, name: String): DeveloperField? {
        return record.developerFields.firstOrNull { it.name == name }
    }

    private fun assertField(
        fields: List<FieldDescriptionMesg>,
        name: String,
        number: Int,
        baseType: Short,
        units: String?
    ) {
        val desc = fields.single { it.getFieldName(0) == name }
        assertEquals(number, desc.fieldDefinitionNumber.toInt())
        assertEquals(baseType, desc.fitBaseTypeId)
        if (units == null) {
            assertTrue(desc.getUnits(0).isNullOrEmpty())
        } else {
            assertEquals(units, desc.getUnits(0))
        }
    }

    private fun assertUnscaled(desc: FieldDescriptionMesg) {
        val scale = desc.scale
        val offset = desc.offset
        assertTrue(scale == null || scale.toInt() == 1)
        assertTrue(offset == null || offset.toInt() == 0)
    }

    private fun assertBytes(expected: ByteArray, mesg: DeveloperDataIdMesg) {
        val actual = ByteArray(expected.size) { i ->
            (mesg.getApplicationId(i).toInt() and 0xFF).toByte()
        }
        assertTrue(expected.contentEquals(actual))
    }

    private fun decode(file: File): DecodedFit {
        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        val decoded = DecodedFit()
        broadcaster.addListener(DeveloperDataIdMesgListener { decoded.devIds.add(it) })
        broadcaster.addListener(FieldDescriptionMesgListener { decoded.fields.add(it) })
        broadcaster.addListener(RecordMesgListener { decoded.records.add(it) })
        broadcaster.addListener(LapMesgListener { decoded.laps.add(it) })
        broadcaster.addListener(SessionMesgListener { decoded.sessions.add(it) })
        FileInputStream(file).use { input ->
            assertTrue(decode.read(input, broadcaster, broadcaster))
        }
        return decoded
    }

    private class DecodedFit {
        val devIds = mutableListOf<DeveloperDataIdMesg>()
        val fields = mutableListOf<FieldDescriptionMesg>()
        val records = mutableListOf<RecordMesg>()
        val laps = mutableListOf<LapMesg>()
        val sessions = mutableListOf<SessionMesg>()
    }

    companion object {
        private val TYMEWEAR_APP_ID = byteArrayOf(
            0xD3.toByte(), 0xA4.toByte(), 0x17, 0x49,
            0x4A, 0xB1.toByte(), 0x42, 0xB4.toByte(),
            0xA4.toByte(), 0xA2.toByte(), 0xFA.toByte(), 0x35,
            0x08, 0xBC.toByte(), 0x8C.toByte(), 0x82.toByte()
        )
        private val ALPHAHRV_APP_ID = byteArrayOf(
            0x1A, 0x69, 0xB1.toByte(), 0x0A,
            0x1D, 0x31, 0x4A, 0xFE.toByte(),
            0xA3.toByte(), 0x2F, 0x6A, 0x57,
            0x9A.toByte(), 0xE2.toByte(), 0x0D, 0x9F.toByte()
        )
    }
}

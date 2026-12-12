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
import com.garmin.fit.MesgNum
import com.garmin.fit.RecordMesg
import com.garmin.fit.RecordMesgListener
import com.garmin.fit.SessionMesg
import com.garmin.fit.SessionMesgListener
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * Stryd speed is a FLOAT32 m/s field on tHUD's speed-calibration app ID.
 * The standard FIT decoder reads that value directly, with no scale.
 */
class StrydSpeedDeveloperFieldFitExportTest {

    @Test
    fun strydSpeedIsOnThudAppIdAndPowerStaysOnStryd() {
        val start = 1_700_000_000_000L
        val points = listOf(
            point(start, 0, strydKph = 10.0, rawKph = 9.0, power = 220.0),
            point(start + 1000, 1000, strydKph = 10.0, rawKph = 9.0, power = 220.0)
        )
        val file = export(points, start)
        try {
            val decoded = decode(file)
            val strydId = decoded.devIds.single { appId(it).contentEquals(STRYD_APP_ID) }
            val thudId = decoded.devIds.single { appId(it).contentEquals(THUD_SPEED_APP_ID) }
            assertTrue(strydId.developerDataIndex != thudId.developerDataIndex)

            val strydFields = decoded.fields.filter { it.developerDataIndex == strydId.developerDataIndex }
            assertEquals(setOf("Power", "Lap Power", "CP"), strydFields.map { it.getFieldName(0) }.toSet())
            assertPowerField(strydFields, "Power", 0, MesgNum.RECORD)
            assertPowerField(strydFields, "Lap Power", 10, MesgNum.LAP)
            assertPowerField(strydFields, "CP", 99, MesgNum.SESSION)

            val thudFields = decoded.fields.filter { it.developerDataIndex == thudId.developerDataIndex }
            assertSpeedField(thudFields, "Raw Treadmill Speed", 0, MesgNum.RECORD)
            assertSpeedField(thudFields, "Calibrated Treadmill Speed", 1, MesgNum.RECORD)
            assertSpeedField(thudFields, "Stryd Speed", 2, MesgNum.RECORD)
            assertSpeedField(thudFields, "Avg Stryd Speed", 3, MesgNum.LAP)
            assertSpeedField(thudFields, "Avg Stryd Speed", 4, MesgNum.SESSION)
            assertEquals(setOf(0, 1, 2, 3, 4), thudFields.map { it.fieldDefinitionNumber.toInt() }.toSet())

            val record = decoded.records.first()
            assertSpeedValue(record.developerFields, "Stryd Speed", thudId, 2, 10.0)
            assertEquals(2.7778f, speed(record.developerFields, "Stryd Speed").floatValue, 1e-4f)
            assertSpeedValue(record.developerFields, "Raw Treadmill Speed", thudId, 0, 9.0)
            assertSpeedValue(record.developerFields, "Calibrated Treadmill Speed", thudId, 1, 9.0)
            assertTrue(record.developerFields.none { it.developerDataIndex == strydId.developerDataIndex && it.name.contains("Speed") })

            val power = record.developerFields.single { it.name == "Power" }
            assertEquals(strydId.developerDataIndex, power.developerDataIndex)
            assertEquals(0, power.num)
            assertEquals(220, power.integerValue)

            val lapSpeed = speed(decoded.laps.single().developerFields, "Avg Stryd Speed")
            assertEquals(thudId.developerDataIndex, lapSpeed.developerDataIndex)
            assertEquals(3, lapSpeed.num)
            assertEquals(metersPerSecond(10.0), lapSpeed.floatValue, 0f)
            val lapPower = decoded.laps.single().developerFields.single { it.name == "Lap Power" }
            assertEquals(strydId.developerDataIndex, lapPower.developerDataIndex)
            assertEquals(10, lapPower.num)

            val sessionSpeed = speed(decoded.sessions.single().developerFields, "Avg Stryd Speed")
            assertEquals(thudId.developerDataIndex, sessionSpeed.developerDataIndex)
            assertEquals(4, sessionSpeed.num)
            assertEquals(metersPerSecond(10.0), sessionSpeed.floatValue, 0f)
            val cp = decoded.sessions.single().developerFields.single { it.name == "CP" }
            assertEquals(strydId.developerDataIndex, cp.developerDataIndex)
            assertEquals(99, cp.num)
            assertEquals(305, cp.integerValue)
        } finally {
            file.delete()
        }
    }

    @Test
    fun strydSpeedStillUsesThudIdWhenTreadmillSpeedIsAbsent() {
        val start = 1_700_000_100_000L
        val points = listOf(
            point(start, 0, strydKph = 12.0, rawKph = 0.0, power = 0.0)
        )
        val file = export(points, start)
        try {
            val decoded = decode(file)
            val thudId = decoded.devIds.single { appId(it).contentEquals(THUD_SPEED_APP_ID) }
            val thudFields = decoded.fields.filter { it.developerDataIndex == thudId.developerDataIndex }
            assertSpeedField(thudFields, "Stryd Speed", 2, MesgNum.RECORD)
            assertSpeedField(thudFields, "Raw Treadmill Speed", 0, MesgNum.RECORD)
            assertSpeedField(thudFields, "Calibrated Treadmill Speed", 1, MesgNum.RECORD)
            assertSpeedField(thudFields, "Avg Stryd Speed", 3, MesgNum.LAP)
            assertSpeedField(thudFields, "Avg Stryd Speed", 4, MesgNum.SESSION)

            val record = decoded.records.single()
            assertSpeedValue(record.developerFields, "Stryd Speed", thudId, 2, 12.0)
            assertNull(record.developerFields.firstOrNull { it.name == "Raw Treadmill Speed" })
            assertNull(record.developerFields.firstOrNull { it.name == "Calibrated Treadmill Speed" })

            val lap = speed(decoded.laps.single().developerFields, "Avg Stryd Speed")
            assertEquals(thudId.developerDataIndex, lap.developerDataIndex)
            assertEquals(metersPerSecond(12.0), lap.floatValue, 0f)
            val session = speed(decoded.sessions.single().developerFields, "Avg Stryd Speed")
            assertEquals(thudId.developerDataIndex, session.developerDataIndex)
            assertEquals(metersPerSecond(12.0), session.floatValue, 0f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun speedFieldsAreOmittedFromStrydAppWhenStrydSpeedIsAbsent() {
        val start = 1_700_000_200_000L
        val points = listOf(
            point(start, 0, strydKph = 0.0, rawKph = 8.0, power = 180.0)
        )
        val file = export(points, start)
        try {
            val decoded = decode(file)
            val names = decoded.fields.map { it.getFieldName(0) }
            assertTrue(names.none { it == "Stryd Speed" || it == "Avg Stryd Speed" })
            val strydId = decoded.devIds.single { appId(it).contentEquals(STRYD_APP_ID) }
            val strydNums = decoded.fields
                .filter { it.developerDataIndex == strydId.developerDataIndex }
                .map { it.fieldDefinitionNumber.toInt() }
            assertEquals(setOf(0, 10, 99), strydNums.toSet())

            val thudId = decoded.devIds.single { appId(it).contentEquals(THUD_SPEED_APP_ID) }
            val thudFields = decoded.fields.filter { it.developerDataIndex == thudId.developerDataIndex }
            assertSpeedField(thudFields, "Raw Treadmill Speed", 0, MesgNum.RECORD)
            assertSpeedField(thudFields, "Calibrated Treadmill Speed", 1, MesgNum.RECORD)
            val record = decoded.records.single()
            assertSpeedValue(record.developerFields, "Raw Treadmill Speed", thudId, 0, 8.0)
            assertSpeedValue(record.developerFields, "Calibrated Treadmill Speed", thudId, 1, 8.0)
        } finally {
            file.delete()
        }
    }

    private fun export(points: List<WorkoutDataPoint>, start: Long): File {
        val file = File.createTempFile("stryd-speed", ".fit")
        FitFileExporter(null).writeFitFile(
            file = file,
            workoutData = points,
            workoutName = "StrydSpeed",
            startTimeMs = start
        )
        return file
    }

    private fun point(
        timestampMs: Long,
        elapsedMs: Long,
        strydKph: Double,
        rawKph: Double,
        power: Double
    ): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = 10.0,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = elapsedMs / 1000.0 * 10.0 / 3600.0,
            elevationGainM = 0.0,
            powerWatts = power,
            strydSpeedKph = strydKph,
            rawTreadmillSpeedKph = rawKph
        )
    }

    private fun assertPowerField(
        fields: List<FieldDescriptionMesg>,
        name: String,
        number: Int,
        nativeMesg: Int
    ) {
        val desc = fields.single { it.getFieldName(0) == name && it.fieldDefinitionNumber.toInt() == number }
        assertEquals(nativeMesg, desc.nativeMesgNum)
        assertEquals(FitBaseType.UINT16, desc.fitBaseTypeId)
        assertEquals("Watts", desc.getUnits(0))
    }

    private fun assertSpeedField(
        fields: List<FieldDescriptionMesg>,
        name: String,
        number: Int,
        nativeMesg: Int
    ) {
        val desc = fields.single { it.getFieldName(0) == name && it.fieldDefinitionNumber.toInt() == number }
        assertEquals(nativeMesg, desc.nativeMesgNum)
        assertEquals(FitBaseType.FLOAT32, desc.fitBaseTypeId)
        assertEquals("m/s", desc.getUnits(0))
        val scale = desc.scale
        assertTrue(scale == null || scale.toInt() == 1)
    }

    private fun assertSpeedValue(
        fields: Iterable<DeveloperField>,
        name: String,
        owner: DeveloperDataIdMesg,
        number: Int,
        speedKph: Double
    ) {
        val field = speed(fields, name)
        assertEquals(owner.developerDataIndex, field.developerDataIndex)
        assertTrue(appId(owner).contentEquals(THUD_SPEED_APP_ID))
        assertEquals(number, field.num)
        assertEquals(metersPerSecond(speedKph), field.floatValue, 0f)
    }

    private fun speed(fields: Iterable<DeveloperField>, name: String): DeveloperField {
        return fields.single { it.name == name }
    }

    private fun metersPerSecond(kph: Double): Float = (kph / 3.6).toFloat()

    private fun appId(mesg: DeveloperDataIdMesg): ByteArray {
        return ByteArray(16) { i -> (mesg.getApplicationId(i).toInt() and 0xFF).toByte() }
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
        private val STRYD_APP_ID = byteArrayOf(
            0x18, 0xFB.toByte(), 0x2C, 0xF0.toByte(),
            0x1A, 0x4B, 0x43, 0x0D,
            0xAD.toByte(), 0x66, 0x98.toByte(), 0x8C.toByte(),
            0x84.toByte(), 0x74, 0x21, 0xF4.toByte()
        )

        /** UUID v3 of the UTF-8 string "tHUD-SpeedCalibration". */
        private val THUD_SPEED_APP_ID = byteArrayOf(
            0xC5.toByte(), 0x05, 0x0B, 0xD9.toByte(),
            0x82.toByte(), 0x62, 0x3C, 0xC3.toByte(),
            0xA9.toByte(), 0x70, 0x23, 0x2B,
            0x4A, 0xD8.toByte(), 0x01, 0x38
        )
    }
}

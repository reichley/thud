package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.DeveloperDataIdMesg
import com.garmin.fit.DeveloperDataIdMesgListener
import com.garmin.fit.DeveloperField
import com.garmin.fit.FieldDescriptionMesg
import com.garmin.fit.FieldDescriptionMesgListener
import com.garmin.fit.Fit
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * Stryd speed developer fields belong on tHUD's speed-calibration app ID, with scale 1000,
 * so Garmin Connect does not label them "Heart Rate IQ" or plot millimeters per second.
 *
 * FIT SDK 21.194 types field_description.scale as uint8, and its decoder drops the field when
 * the file stores a wider float32. Scale is therefore checked from the definition and data bytes.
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
            assertField(strydFields, "Power", 0, MesgNum.RECORD, "Watts")
            assertField(strydFields, "Lap Power", 10, MesgNum.LAP, "Watts")
            assertField(strydFields, "CP", 99, MesgNum.SESSION, "Watts")

            val thudFields = decoded.fields.filter { it.developerDataIndex == thudId.developerDataIndex }
            assertField(thudFields, "Raw Treadmill Speed", 0, MesgNum.RECORD, "m/s")
            assertField(thudFields, "Calibrated Treadmill Speed", 1, MesgNum.RECORD, "m/s")
            assertField(thudFields, "Stryd Speed", 2, MesgNum.RECORD, "m/s")
            assertField(thudFields, "Avg Stryd Speed", 3, MesgNum.LAP, "m/s")
            assertField(thudFields, "Avg Stryd Speed", 4, MesgNum.SESSION, "m/s")
            assertEquals(
                setOf(0, 1, 2, 3, 4),
                thudFields.map { it.fieldDefinitionNumber.toInt() }.toSet()
            )

            val scales = readFieldDescriptionScales(file)
            thudFields.forEach { desc ->
                val scale = scales.single {
                    it.devIndex == desc.developerDataIndex.toInt() &&
                        it.fieldNum == desc.fieldDefinitionNumber.toInt()
                }.scale
                assertEquals(1000f, scale, 0f)
                val sdkScale = desc.scale
                if (sdkScale != null) assertEquals(1000f, sdkScale.toFloat(), 0f)
            }

            val record = decoded.records.first()
            assertSpeed(record.developerFields, "Stryd Speed", thudId, 2, expectedMillis(10.0))
            assertSpeed(record.developerFields, "Raw Treadmill Speed", thudId, 0, expectedMillis(9.0))
            assertSpeed(record.developerFields, "Calibrated Treadmill Speed", thudId, 1, expectedMillis(9.0))
            val power = record.developerFields.single { it.name == "Power" }
            assertEquals(strydId.developerDataIndex, power.developerDataIndex)
            assertEquals(0, power.num)
            assertEquals(220, power.integerValue)

            val lapSpeed = decoded.laps.single().developerFields.single { it.name == "Avg Stryd Speed" }
            assertEquals(thudId.developerDataIndex, lapSpeed.developerDataIndex)
            assertEquals(3, lapSpeed.num)
            assertEquals(expectedMillis(10.0), lapSpeed.integerValue)
            val lapPower = decoded.laps.single().developerFields.single { it.name == "Lap Power" }
            assertEquals(strydId.developerDataIndex, lapPower.developerDataIndex)
            assertEquals(10, lapPower.num)

            val sessionSpeed = decoded.sessions.single().developerFields.single { it.name == "Avg Stryd Speed" }
            assertEquals(thudId.developerDataIndex, sessionSpeed.developerDataIndex)
            assertEquals(4, sessionSpeed.num)
            assertEquals(expectedMillis(10.0), sessionSpeed.integerValue)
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
            assertNotNull(thudFields.singleOrNull { it.getFieldName(0) == "Stryd Speed" })
            assertNotNull(thudFields.singleOrNull { it.getFieldName(0) == "Raw Treadmill Speed" })

            val scales = readFieldDescriptionScales(file)
            assertEquals(
                1000f,
                scales.single { it.name == "Stryd Speed" }.scale,
                0f
            )

            val record = decoded.records.single()
            assertSpeed(record.developerFields, "Stryd Speed", thudId, 2, expectedMillis(12.0))
            assertNull(record.developerFields.firstOrNull { it.name == "Raw Treadmill Speed" })
            assertNull(record.developerFields.firstOrNull { it.name == "Calibrated Treadmill Speed" })

            val lap = decoded.laps.single().developerFields.single { it.name == "Avg Stryd Speed" }
            assertEquals(thudId.developerDataIndex, lap.developerDataIndex)
            val session = decoded.sessions.single().developerFields.single { it.name == "Avg Stryd Speed" }
            assertEquals(thudId.developerDataIndex, session.developerDataIndex)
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

            val scales = readFieldDescriptionScales(file)
            assertEquals(1000f, scales.single { it.name == "Raw Treadmill Speed" }.scale, 0f)
            assertEquals(1000f, scales.single { it.name == "Calibrated Treadmill Speed" }.scale, 0f)
            assertTrue(scales.none { it.name == "Stryd Speed" || it.name == "Avg Stryd Speed" })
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

    private fun assertField(
        fields: List<FieldDescriptionMesg>,
        name: String,
        number: Int,
        nativeMesg: Int,
        units: String
    ) {
        val desc = fields.single { it.getFieldName(0) == name && it.fieldDefinitionNumber.toInt() == number }
        assertEquals(nativeMesg, desc.nativeMesgNum)
        assertEquals(units, desc.getUnits(0))
    }

    private fun assertSpeed(
        fields: Iterable<DeveloperField>,
        name: String,
        owner: DeveloperDataIdMesg,
        number: Int,
        millis: Int
    ) {
        val field = fields.single { it.name == name }
        assertEquals(owner.developerDataIndex, field.developerDataIndex)
        assertTrue(appId(owner).contentEquals(THUD_SPEED_APP_ID))
        assertEquals(number, field.num)
        // Java SDK 21.194 does not apply a float32 field_description scale, so this is the stored mm/s.
        assertEquals(millis, field.integerValue)
    }

    /** Same rounding DeveloperField.setValue uses after multiplying m/s by scale 1000. */
    private fun expectedMillis(kph: Double): Int {
        return Math.round((kph / 3.6).toFloat().toDouble() * 1000.0).toInt()
    }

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

    private class FieldDef(val num: Int, val size: Int, val baseType: Int)
    private class Def(val mesgNum: Int, val bigEndian: Boolean, val fields: List<FieldDef>, val devDataSize: Int)
    private class ParsedScale(val devIndex: Int, val fieldNum: Int, val name: String, val scale: Float)

    /**
     * Reads field_description scale from the file definition. The Java decoder discards a
     * float32 scale because the profile type is uint8.
     */
    private fun readFieldDescriptionScales(file: File): List<ParsedScale> {
        val bytes = file.readBytes()
        val headerSize = bytes[0].toInt() and 0xFF
        val dataSize = readU32Le(bytes, 4)
        val end = headerSize + dataSize
        var offset = headerSize
        val defs = HashMap<Int, Def>()
        val scales = mutableListOf<ParsedScale>()
        while (offset < end) {
            val header = bytes[offset].toInt() and 0xFF
            assertTrue(header and 0x80 == 0)
            val local = header and 0x0F
            if (header and 0x40 != 0) {
                val bigEndian = (bytes[offset + 2].toInt() and 0xFF) == 1
                val mesgNum = readU16(bytes, offset + 3, bigEndian)
                val numFields = bytes[offset + 5].toInt() and 0xFF
                var cursor = offset + 6
                val fields = ArrayList<FieldDef>(numFields)
                repeat(numFields) {
                    fields += FieldDef(
                        bytes[cursor].toInt() and 0xFF,
                        bytes[cursor + 1].toInt() and 0xFF,
                        bytes[cursor + 2].toInt() and 0xFF
                    )
                    cursor += 3
                }
                var devDataSize = 0
                if (header and 0x20 != 0) {
                    val devCount = bytes[cursor].toInt() and 0xFF
                    cursor += 1
                    repeat(devCount) {
                        devDataSize += bytes[cursor + 1].toInt() and 0xFF
                        cursor += 3
                    }
                }
                defs[local] = Def(mesgNum, bigEndian, fields, devDataSize)
                offset = cursor
            } else {
                val def = defs.getValue(local)
                val dataStart = offset + 1
                if (def.mesgNum == MesgNum.FIELD_DESCRIPTION) {
                    parseFieldDescription(bytes, dataStart, def)?.let { scales += it }
                }
                offset = dataStart + def.fields.sumOf { it.size } + def.devDataSize
            }
        }
        return scales
    }

    private fun parseFieldDescription(bytes: ByteArray, start: Int, def: Def): ParsedScale? {
        var cursor = start
        var devIndex = -1
        var fieldNum = -1
        var name = ""
        var scale: Float? = null
        for (field in def.fields) {
            if (field.size == 0) continue
            when (field.num) {
                0 -> devIndex = bytes[cursor].toInt() and 0xFF
                1 -> fieldNum = bytes[cursor].toInt() and 0xFF
                3 -> name = cString(bytes, cursor, field.size)
                6 -> {
                    assertEquals(Fit.BASE_TYPE_FLOAT32, field.baseType)
                    assertEquals(4, field.size)
                    scale = readF32(bytes, cursor, def.bigEndian)
                }
            }
            cursor += field.size
        }
        val parsedScale = scale ?: return null
        return ParsedScale(devIndex, fieldNum, name, parsedScale)
    }

    private fun cString(bytes: ByteArray, offset: Int, size: Int): String {
        var end = offset
        val limit = offset + size
        while (end < limit && bytes[end].toInt() != 0) end++
        return String(bytes, offset, end - offset, Charsets.UTF_8)
    }

    private fun readU32Le(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun readU16(bytes: ByteArray, offset: Int, bigEndian: Boolean): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        return if (bigEndian) (b0 shl 8) or b1 else (b1 shl 8) or b0
    }

    private fun readF32(bytes: ByteArray, offset: Int, bigEndian: Boolean): Float {
        val raw = if (bigEndian) {
            ((bytes[offset].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
        } else {
            (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)
        }
        return Float.fromBits(raw)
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

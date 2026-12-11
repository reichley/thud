package io.github.avikulin.thud.service

import io.github.avikulin.thud.util.TymewearProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleSensorClassifierTest {

    @Test
    fun tymewearServiceUuidWinsOverRsc() {
        val type = BleSensorClassifier.classify(
            listOf(BleSensorClassifier.RSC_SERVICE, TymewearProtocol.SERVICE_UUID),
            "TYME-854C"
        )
        assertEquals(SensorDeviceType.BREATHING, type)
    }

    @Test
    fun tymewearNamePrefixClassifiesWithoutTheServiceUuid() {
        val type = BleSensorClassifier.classify(
            listOf(BleSensorClassifier.RSC_SERVICE),
            "TYME-854C"
        )
        assertEquals(SensorDeviceType.BREATHING, type)
    }

    @Test
    fun serviceUuidClassifiesWhenTheNameIsMissing() {
        val type = BleSensorClassifier.classify(
            listOf(TymewearProtocol.SERVICE_UUID),
            null
        )
        assertEquals(SensorDeviceType.BREATHING, type)
    }

    @Test
    fun heartRateAndFootPodStayDistinct() {
        assertEquals(
            SensorDeviceType.HR_SENSOR,
            BleSensorClassifier.classify(listOf(BleSensorClassifier.HEART_RATE_SERVICE), "Polar H10")
        )
        assertEquals(
            SensorDeviceType.FOOT_POD,
            BleSensorClassifier.classify(listOf(BleSensorClassifier.CYCLING_POWER_SERVICE), "Stryd")
        )
        assertEquals(
            SensorDeviceType.FOOT_POD,
            BleSensorClassifier.classify(listOf(BleSensorClassifier.RSC_SERVICE), "Stryd")
        )
    }

    @Test
    fun unknownAdvertisementIsSkipped() {
        assertNull(BleSensorClassifier.classify(emptyList(), "Headphones"))
        assertNull(BleSensorClassifier.classify(emptyList(), "TYME"))
    }
}

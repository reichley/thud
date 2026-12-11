package io.github.avikulin.thud.service

import io.github.avikulin.thud.util.TymewearProtocol
import java.util.UUID

/**
 * Classifies a BLE advertisement for the unified sensor scan.
 *
 * Tymewear is checked before RSC / cycling power. A Vital Pro advertises the Tymewear
 * service and also Running Speed and Cadence; the name prefix `TYME-` covers advertisements
 * that omit the 128-bit UUID.
 */
object BleSensorClassifier {
    val HEART_RATE_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    val CYCLING_POWER_SERVICE: UUID = UUID.fromString("00001818-0000-1000-8000-00805f9b34fb")
    val RSC_SERVICE: UUID = UUID.fromString("00001814-0000-1000-8000-00805f9b34fb")

    fun classify(serviceUuids: Collection<UUID>, deviceName: String?): SensorDeviceType? {
        val name = deviceName.orEmpty()
        if (serviceUuids.any { it == TymewearProtocol.SERVICE_UUID } ||
            name.startsWith(TymewearProtocol.NAME_PREFIX)
        ) {
            return SensorDeviceType.BREATHING
        }
        if (serviceUuids.any { it == HEART_RATE_SERVICE }) return SensorDeviceType.HR_SENSOR
        if (serviceUuids.any { it == CYCLING_POWER_SERVICE || it == RSC_SERVICE }) {
            return SensorDeviceType.FOOT_POD
        }
        return null
    }
}

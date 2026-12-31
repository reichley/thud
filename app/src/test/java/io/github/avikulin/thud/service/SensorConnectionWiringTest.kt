package io.github.avikulin.thud.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Idle BLE policy must be wired through HUDService without belt commands,
 * and hide-all must still leave sensor connections alone.
 */
class SensorConnectionWiringTest {

    @Test
    fun serviceDoesNotAutoConnectSensorsOnCreateOrHudShow() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val onCreate = functionBody(service, "onCreate")
        assertFalse(
            "Service start must not connect saved sensors while the treadmill is idle",
            onCreate.contains("connectSavedBluetoothSensors()")
        )

        val showHud = functionBody(service, "showHudPreservingSensors")
        assertFalse(
            "Showing the HUD must not connect sensors unless a session is active",
            showHud.contains("connectSavedBluetoothSensors()")
        )
        assertTrue(showHud.contains("refreshSensorSession()"))
    }

    @Test
    fun reconnectLoopsStopWhenTheIdleSessionEnds() {
        val policy = readRepoFile("src/main/java/io/github/avikulin/thud/service/BleReconnectPolicy.kt")
        val hr = readRepoFile("src/main/java/io/github/avikulin/thud/service/HrSensorManager.kt")
        val stryd = readRepoFile("src/main/java/io/github/avikulin/thud/service/StrydManager.kt")
        val tyme = readRepoFile("src/main/java/io/github/avikulin/thud/service/TymewearManager.kt")
        assertTrue(policy.contains("sessionActive"))
        assertTrue(hr.contains("sessionActive = state.bleSensorSessionActive"))
        assertTrue(stryd.contains("sessionActive = state.bleSensorSessionActive"))
        assertTrue(tyme.contains("sessionActive = state.bleSensorSessionActive"))
    }

    @Test
    fun hideAllStillPreservesSensorConnections() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val hideFn = functionBody(service, "hideHud")
        val minimizeFn = functionBody(service, "minimizeHud")
        val restoreFn = functionBody(service, "restoreFromMinimize")
        assertFalse(hideFn.contains("disconnect"))
        assertFalse(minimizeFn.contains("disconnect"))
        assertTrue(restoreFn.contains("preserveBluetoothSensors = true"))
    }

    @Test
    fun sensorUiAndBeltUseRefreshTheSessionWithoutBeltCommands() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        assertTrue(service.contains("SensorIdleController"))
        assertTrue(functionBody(service, "openBluetoothSensorDialog").contains("onUserRequestedSensors"))
        assertTrue(functionBody(service, "onHrBoxClicked").contains("onUserRequestedSensors"))
        assertTrue(functionBody(service, "onFootPodBoxClicked").contains("onUserRequestedSensors"))
        assertTrue(functionBody(service, "onBreathingBoxClicked").contains("onUserRequestedSensors"))
        assertTrue(functionBody(service, "onDfaBoxClicked").contains("onUserRequestedSensors"))
        assertTrue(functionBody(service, "onWorkoutStateChanged").contains("onBeltState"))
        assertTrue(functionBody(service, "startNewRun").contains("onRunStarted"))

        val refresh = functionBody(service, "refreshSensorSession")
        assertFalse(refresh.contains("setTreadmillSpeed"))
        assertFalse(refresh.contains("setTreadmillIncline"))
        assertFalse(refresh.contains("togglePause"))
        assertFalse(refresh.contains("stopWorkout"))
    }

    @Test
    fun idleDisconnectClearsDisplayedSensorValues() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val disconnect = functionBody(service, "disconnectSensorsForIdleSession")
        assertTrue(disconnect.contains("hrSensorManager.disconnectAll()"))
        assertTrue(disconnect.contains("strydManager.disconnect()"))
        assertTrue(disconnect.contains("tymewearManager.disconnect()"))
        assertTrue(disconnect.contains("clearIdleSensorReadings()"))
        assertTrue(functionBody(service, "onHeartRateUpdate").contains("shouldAcceptLiveData"))
        assertTrue(functionBody(service, "onStrydData").contains("shouldAcceptLiveData"))
        assertTrue(functionBody(service, "onTymewearBreath").contains("shouldAcceptLiveData"))
    }

    @Test
    fun settingsExposeTheIdleTimeoutDropdown() {
        val settings = readRepoFile("src/main/java/io/github/avikulin/thud/service/SettingsManager.kt")
        assertTrue(settings.contains("PREF_SENSOR_IDLE_TIMEOUT_MINUTES"))
        assertTrue(settings.contains("dropdownSensorIdleTimeout"))
        assertTrue(settings.contains("SensorConnectionPolicy.IDLE_TIMEOUT_OPTIONS_MINUTES"))
    }

    private fun functionBody(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue("Missing fun $name", start >= 0)
        val brace = source.indexOf('{', start)
        var depth = 0
        for (i in brace until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(brace, i + 1)
                }
            }
        }
        error("Unclosed fun $name")
    }

    private fun readRepoFile(relativeToApp: String): String {
        val startDir = System.getProperty("user.dir") ?: error("user.dir is unset")
        var dir: File? = File(startDir)
        val candidates = mutableListOf<File>()
        repeat(6) {
            if (dir == null) return@repeat
            candidates.add(File(dir, relativeToApp))
            candidates.add(File(dir, "app/$relativeToApp"))
            dir = dir?.parentFile
        }
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not find $relativeToApp from ${System.getProperty("user.dir")}")
        return file.readText()
    }
}

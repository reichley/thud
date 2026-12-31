package io.github.avikulin.thud.service

import android.Manifest
import android.os.Build
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android 12+ runtime Bluetooth permissions required to scan and connect sensors.
 * minSdk is 33, so these checks always apply on supported consoles.
 */
class BluetoothPermissionsTest {

    @Test
    fun android13RequiresScanAndConnect() {
        assertArrayEquals(
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            ),
            BluetoothPermissions.requiredRuntimePermissions(Build.VERSION_CODES.TIRAMISU)
        )
    }

    @Test
    fun missingListsEveryUngrantedRuntimePermission() {
        val granted = setOf(Manifest.permission.BLUETOOTH_SCAN)
        val missing = BluetoothPermissions.missingRuntimePermissions(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            isGranted = { it in granted }
        )
        assertEquals(listOf(Manifest.permission.BLUETOOTH_CONNECT), missing)
    }

    @Test
    fun scanAndConnectAreGrantedOnlyWhenBothAreGranted() {
        val noneGranted = BluetoothPermissions.hasScanAndConnect(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            isGranted = { false }
        )
        val scanOnly = BluetoothPermissions.hasScanAndConnect(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            isGranted = { it == Manifest.permission.BLUETOOTH_SCAN }
        )
        val bothGranted = BluetoothPermissions.hasScanAndConnect(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            isGranted = { true }
        )

        assertFalse(noneGranted)
        assertFalse(scanOnly)
        assertTrue(bothGranted)
    }

    @Test
    fun connectPermissionIsIndependentOfScan() {
        assertFalse(
            BluetoothPermissions.hasConnect(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                isGranted = { it == Manifest.permission.BLUETOOTH_SCAN }
            )
        )
        assertTrue(
            BluetoothPermissions.hasConnect(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                isGranted = { it == Manifest.permission.BLUETOOTH_CONNECT }
            )
        )
    }

    @Test
    fun deniedGrantResultsAreNotTreatedAsGranted() {
        val permissions = arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
        assertFalse(
            BluetoothPermissions.wereScanAndConnectGranted(
                permissions,
                intArrayOf(
                    android.content.pm.PackageManager.PERMISSION_GRANTED,
                    android.content.pm.PackageManager.PERMISSION_DENIED
                )
            )
        )
        assertTrue(
            BluetoothPermissions.wereScanAndConnectGranted(
                permissions,
                intArrayOf(
                    android.content.pm.PackageManager.PERMISSION_GRANTED,
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                )
            )
        )
        assertFalse(BluetoothPermissions.wereScanAndConnectGranted(permissions, intArrayOf()))
    }
}

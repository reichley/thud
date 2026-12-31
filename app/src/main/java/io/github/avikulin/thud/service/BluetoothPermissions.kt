package io.github.avikulin.thud.service

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Single source of truth for the Android 12+ Bluetooth runtime permissions
 * required to scan for and connect to HR, Stryd, and Tymewear sensors.
 */
object BluetoothPermissions {

    fun requiredRuntimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> {
        return if (sdkInt >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            emptyArray()
        }
    }

    fun missingRuntimePermissions(
        sdkInt: Int,
        isGranted: (String) -> Boolean
    ): List<String> {
        return requiredRuntimePermissions(sdkInt).filterNot(isGranted)
    }

    fun hasScanAndConnect(
        sdkInt: Int,
        isGranted: (String) -> Boolean
    ): Boolean {
        return missingRuntimePermissions(sdkInt, isGranted).isEmpty()
    }

    fun hasConnect(
        sdkInt: Int,
        isGranted: (String) -> Boolean
    ): Boolean {
        if (sdkInt < Build.VERSION_CODES.S) return true
        return isGranted(Manifest.permission.BLUETOOTH_CONNECT)
    }

    fun hasScanAndConnect(context: Context): Boolean {
        return hasScanAndConnect(Build.VERSION.SDK_INT) { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasConnect(context: Context): Boolean {
        return hasConnect(Build.VERSION.SDK_INT) { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun missingRuntimePermissions(context: Context): Array<String> {
        return missingRuntimePermissions(Build.VERSION.SDK_INT) { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
    }

    fun wereScanAndConnectGranted(permissions: Array<out String>, grantResults: IntArray): Boolean {
        if (permissions.isEmpty() || grantResults.size < permissions.size) return false
        val granted = permissions.indices
            .filter { grantResults[it] == PackageManager.PERMISSION_GRANTED }
            .map { permissions[it] }
            .toSet()
        return hasScanAndConnect(Build.VERSION_CODES.S) { it in granted }
    }

    /**
     * [BluetoothDevice.getName] requires BLUETOOTH_CONNECT. Returns [fallback] when
     * the permission is missing or the adapter throws [SecurityException].
     */
    fun safeDeviceName(context: Context, device: BluetoothDevice?, fallback: String): String {
        if (device == null) return fallback
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return fallback
        }
        return try {
            device.name?.takeIf { it.isNotBlank() } ?: fallback
        } catch (_: SecurityException) {
            fallback
        }
    }
}

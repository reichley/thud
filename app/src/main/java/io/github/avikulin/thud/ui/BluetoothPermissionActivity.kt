package io.github.avikulin.thud.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.ActivityCompat
import io.github.avikulin.thud.HUDService
import io.github.avikulin.thud.service.BluetoothPermissions

/**
 * Transparent activity that requests Nearby devices (Bluetooth scan/connect)
 * permission. An overlay [android.app.Service] cannot show the runtime dialog.
 */
class BluetoothPermissionActivity : Activity() {

    companion object {
        private const val TAG = "BluetoothPermission"
        private const val REQUEST_CODE_BLUETOOTH = 1101
        const val EXTRA_SHOW_SENSOR_DIALOG = "show_sensor_dialog"

        fun request(context: Context, showSensorDialog: Boolean = false) {
            val intent = Intent(context, BluetoothPermissionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_SHOW_SENSOR_DIALOG, showSensorDialog)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val missing = BluetoothPermissions.missingRuntimePermissions(this)
        if (missing.isEmpty()) {
            deliverResult(granted = true)
            return
        }
        Log.d(TAG, "Requesting Bluetooth runtime permissions")
        ActivityCompat.requestPermissions(this, missing, REQUEST_CODE_BLUETOOTH)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE_BLUETOOTH) return
        val granted = BluetoothPermissions.hasScanAndConnect(this)
        Log.d(TAG, "Bluetooth permission ${if (granted) "granted" else "denied"}")
        deliverResult(granted)
    }

    private fun deliverResult(granted: Boolean) {
        val resultIntent = Intent(this, HUDService::class.java).apply {
            action = HUDService.ACTION_BLUETOOTH_PERMISSION_RESULT
            putExtra(HUDService.EXTRA_BLUETOOTH_GRANTED, granted)
            putExtra(
                HUDService.EXTRA_SHOW_SENSOR_DIALOG,
                intent.getBooleanExtra(EXTRA_SHOW_SENSOR_DIALOG, false)
            )
        }
        startService(resultIntent)
        finish()
    }
}

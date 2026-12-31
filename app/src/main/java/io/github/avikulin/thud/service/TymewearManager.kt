package io.github.avikulin.thud.service

import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.avikulin.thud.util.TymewearProtocol

/**
 * Bluetooth LE connection to one Tymewear Vital Pro breathing sensor.
 *
 * Connection is a plain `connectGatt(..., TRANSPORT_LE)` with no bonding and no init write.
 * Notifications are enabled on `40B50004` (CCCD `0x2902`). Battery Level (`0x2A19`) is read
 * when the Battery Service is present. Discovery and the connect/forget UI live in
 * [BluetoothSensorDialogManager]; this class owns the GATT session, auto-reconnect, and parsing.
 */
class TymewearManager(
    private val service: Service,
    private val state: ServiceStateHolder
) {
    companion object {
        private const val TAG = "TymewearManager"

        const val METRIC_BREATH_RATE = "breath_rate"
        const val METRIC_TIDAL_VOLUME = "tidal_volume"
        const val METRIC_MINUTE_VENTILATION = "minute_ventilation"
    }

    interface Listener {
        fun onTymewearConnected(deviceName: String)
        fun onTymewearDisconnected()
        fun onTymewearBreath(sample: TymewearProtocol.BreathSample)
    }

    var listener: Listener? = null

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var connectedDevice: BluetoothDevice? = null

    private val handler = Handler(Looper.getMainLooper())
    private val breathTracker = TymewearProtocol.BreathTracker()

    private var intentionalDisconnect = false
    private val reconnectController = BleReconnectController(
        poster = BleReconnectController.handlerPoster(handler),
        canRetry = { canRetryReconnect() },
        reconnect = { reconnectSavedTymewear() }
    )

    val isReconnecting: Boolean get() = reconnectController.isReconnecting

    /** Bumped on every connect/disconnect so a late callback from an old GATT is ignored. */
    private var connectionGeneration = 0

    @Volatile
    var lastDataTimestampMs: Long = 0L
        private set

    /** Mirrors [ServiceStateHolder.tymeBatteryPercent]. -1 when the strap has not reported it. */
    val batteryLevelPercent: Int
        get() = state.tymeBatteryPercent

    fun initialize(): Boolean {
        val bluetoothManager = service.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = bluetoothManager?.adapter
        if (bluetoothAdapter == null) {
            Log.e(TAG, "Bluetooth not available")
            return false
        }
        return true
    }

    private fun hasPermissions(): Boolean {
        return BluetoothPermissions.hasScanAndConnect(service)
    }

    /**
     * Connect the most recently used saved Tymewear sensor.
     */
    fun autoConnect() {
        intentionalDisconnect = false
        if (!hasPermissions()) {
            Log.w(TAG, "Missing Bluetooth permissions for auto-connect")
            return
        }
        val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val saved = SavedBluetoothDevices.getByType(prefs, SensorDeviceType.BREATHING)
        if (saved.isEmpty() || bluetoothAdapter == null) {
            Log.d(TAG, "No saved Tymewear sensors to auto-connect")
            return
        }
        for (device in saved) {
            Log.d(TAG, "Attempting auto-connect to ${device.name} (${device.mac})")
            if (connectToDeviceByMac(device.mac)) return
        }
    }

    /**
     * Connect to a discovered device. Closes any previous GATT session first.
     */
    @SuppressLint("MissingPermission")
    fun connectToDevice(device: BluetoothDevice) {
        if (!hasPermissions()) {
            Log.w(TAG, "Missing Bluetooth permissions for Tymewear connect")
            return
        }
        Log.d(TAG, "Connecting to ${BluetoothPermissions.safeDeviceName(service, device, device.address)} (${device.address})")
        reconnectController.onConnectStarted()
        intentionalDisconnect = false
        connectionGeneration++
        val generation = connectionGeneration

        bluetoothGatt?.close()
        bluetoothGatt = null
        breathTracker.reset()
        clearLiveMetrics()
        state.tymeConnected = false

        connectedDevice = device
        bluetoothGatt = device.connectGatt(
            service,
            false,
            GattCallback(generation),
            BluetoothDevice.TRANSPORT_LE
        )
        if (bluetoothGatt == null) {
            Log.e(TAG, "connectGatt returned null")
            reconnectController.onConnectFailed()
            scheduleReconnect()
        }
    }

    /**
     * User or screen-off disconnect. Does not schedule a reconnect.
     * The last device name is kept so a workout exported after disconnect still has an id.
     */
    @SuppressLint("MissingPermission")
    fun disconnect() {
        Log.d(TAG, "Disconnecting Tymewear")
        intentionalDisconnect = true
        reconnectController.stop()
        connectionGeneration++

        val gatt = bluetoothGatt
        bluetoothGatt = null
        connectedDevice = null
        gatt?.disconnect()
        gatt?.close()

        val wasConnected = state.tymeConnected
        breathTracker.reset()
        clearLiveMetrics()
        state.tymeConnected = false
        state.tymeBatteryPercent = -1
        // The generation bump drops the GATT callback, so consume the flag here.
        // A later link loss (after screen-on autoConnect) must still be allowed to reconnect.
        intentionalDisconnect = false
        if (wasConnected) {
            handler.post { listener?.onTymewearDisconnected() }
        }
    }

    fun reconnect() {
        disconnect()
        intentionalDisconnect = false
        autoConnect()
    }

    fun forgetDevice(mac: String) {
        if (connectedDevice?.address == mac || reconnectController.isReconnecting) {
            disconnect()
            lastDataTimestampMs = 0L
        } else {
            reconnectController.stop()
        }
        val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        SavedBluetoothDevices.remove(prefs, mac)
        Log.d(TAG, "Tymewear device forgotten: $mac")
    }

    @SuppressLint("MissingPermission")
    fun connectToDeviceByMac(mac: String): Boolean {
        if (!hasPermissions()) {
            Log.w(TAG, "Missing Bluetooth permissions for Tymewear connect")
            return false
        }
        if (bluetoothAdapter == null) {
            reconnectController.onConnectFailed()
            scheduleReconnect()
            return false
        }
        return try {
            val device = bluetoothAdapter?.getRemoteDevice(mac)
            if (device != null) {
                connectToDevice(device)
                true
            } else {
                reconnectController.onConnectFailed()
                scheduleReconnect()
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to connect to $mac: ${e.message}")
            reconnectController.onConnectFailed()
            scheduleReconnect()
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun getConnectedDeviceName(): String? {
        return if (state.tymeConnected) {
            BluetoothPermissions.safeDeviceName(
                service,
                connectedDevice,
                state.tymeDeviceName.ifEmpty { "TYME" }
            )
        } else {
            null
        }
    }

    fun getConnectedDeviceMac(): String? {
        return if (state.tymeConnected) connectedDevice?.address else null
    }

    fun getSelectedMetric(): String {
        val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(SettingsManager.PREF_TYMEWEAR_METRIC, SettingsManager.DEFAULT_TYMEWEAR_METRIC)
            ?: SettingsManager.DEFAULT_TYMEWEAR_METRIC
    }

    fun setSelectedMetric(metric: String) {
        service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(SettingsManager.PREF_TYMEWEAR_METRIC, metric)
            .apply()
    }

    /** Cycle the HUD tile: breathing rate, tidal volume, minute ventilation. */
    fun cycleSelectedMetric(): String {
        val next = when (getSelectedMetric()) {
            METRIC_BREATH_RATE -> METRIC_TIDAL_VOLUME
            METRIC_TIDAL_VOLUME -> METRIC_MINUTE_VENTILATION
            else -> METRIC_BREATH_RATE
        }
        setSelectedMetric(next)
        return next
    }

    @SuppressLint("MissingPermission")
    fun refreshBatteryLevel() {
        if (!hasPermissions()) return
        val gatt = bluetoothGatt ?: return
        if (!state.tymeConnected) return
        val battery = gatt.getService(TymewearProtocol.BATTERY_SERVICE_UUID)
            ?.getCharacteristic(TymewearProtocol.BATTERY_LEVEL_UUID)
        if (battery != null) {
            gatt.readCharacteristic(battery)
            Log.d(TAG, "Requested battery level refresh")
        }
    }

    @SuppressLint("MissingPermission")
    fun cleanup() {
        reconnectController.stop()
        disconnect()
        handler.removeCallbacksAndMessages(null)
    }

    private fun clearLiveMetrics() {
        state.tymeBreathRateBrpm = 0.0
        state.tymeTidalVolume = 0
        state.tymeMinuteVolume = 0.0
        state.tymeTimestampTicks = -1L
    }

    private fun scheduleReconnect() {
        reconnectController.schedule()
    }

    private fun reconnectSavedTymewear() {
        if (state.tymeConnected) {
            reconnectController.onConnected()
            return
        }
        if (bluetoothGatt != null) {
            Log.d(TAG, "Skipping Tymewear reconnect; GATT already active")
            return
        }
        Log.d(TAG, "Attempting Tymewear auto-reconnect")
        autoConnect()
        if (bluetoothGatt == null && !state.tymeConnected) {
            reconnectController.onConnectFailed()
            scheduleReconnect()
        }
    }

    private fun canRetryReconnect(): Boolean {
        val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val stillSelected = SavedBluetoothDevices.getByType(prefs, SensorDeviceType.BREATHING).isNotEmpty()
        return BleReconnectPolicy.shouldRetry(
            serviceRunning = state.isRunning,
            deviceStillSelected = stillSelected,
            userStopped = intentionalDisconnect,
            sessionActive = state.bleSensorSessionActive
        )
    }

    private inner class GattCallback(val generation: Int) : BluetoothGattCallback() {
        private var pendingInitialBatteryRead = false

        private fun isCurrent(): Boolean = generation == connectionGeneration

        @SuppressLint("MissingPermission")
        private fun resolveDeviceName(gatt: BluetoothGatt): String {
            BluetoothPermissions.safeDeviceName(service, gatt.device, "").takeIf { it.isNotEmpty() }?.let { return it }
            BluetoothPermissions.safeDeviceName(service, connectedDevice, "").takeIf { it.isNotEmpty() }?.let { return it }
            val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            SavedBluetoothDevices.getAll(prefs)
                .firstOrNull { it.mac == gatt.device.address }
                ?.name
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
            return "TYME"
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrent()) {
                gatt.close()
                return
            }
            Log.d(TAG, "onConnectionStateChange: status=$status, newState=$newState")
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "Connected to GATT server")
                    reconnectController.onConnected()
                    intentionalDisconnect = false
                    val deviceName = resolveDeviceName(gatt)
                    state.tymeDeviceName = deviceName
                    val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
                    SavedBluetoothDevices.save(
                        prefs,
                        SavedBluetoothDevice(
                            mac = gatt.device.address,
                            name = deviceName,
                            type = SensorDeviceType.BREATHING
                        )
                    )
                    breathTracker.reset()
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "Disconnected from GATT server")
                    val wasIntentional = intentionalDisconnect
                    intentionalDisconnect = false
                    if (bluetoothGatt == gatt) bluetoothGatt = null
                    gatt.close()
                    breathTracker.reset()
                    clearLiveMetrics()
                    state.tymeConnected = false
                    state.tymeBatteryPercent = -1
                    handler.post {
                        reconnectController.onConnectFailed()
                        if (!wasIntentional && isCurrent()) {
                            scheduleReconnect()
                        }
                        listener?.onTymewearDisconnected()
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!isCurrent()) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "Service discovery failed: $status")
                return
            }
            val measurement = gatt.getService(TymewearProtocol.SERVICE_UUID)
                ?.getCharacteristic(TymewearProtocol.MEASUREMENT_UUID)
            if (measurement == null) {
                Log.e(TAG, "Tymewear measurement characteristic not found")
                return
            }
            gatt.setCharacteristicNotification(measurement, true)
            val descriptor = measurement.getDescriptor(TymewearProtocol.CCCD_UUID)
            if (descriptor == null) {
                Log.e(TAG, "Tymewear CCCD not found")
                return
            }
            val props = measurement.properties
            val indicateOnly = (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 &&
                (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
            @Suppress("DEPRECATION")
            descriptor.value = if (indicateOnly) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
            Log.d(TAG, "Subscribing to Tymewear breath summary")
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (!isCurrent()) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "CCCD write failed: $status")
                return
            }
            if (descriptor.characteristic?.uuid != TymewearProtocol.MEASUREMENT_UUID) return
            Log.d(TAG, "Tymewear notifications enabled")
            val battery = gatt.getService(TymewearProtocol.BATTERY_SERVICE_UUID)
                ?.getCharacteristic(TymewearProtocol.BATTERY_LEVEL_UUID)
            if (battery != null) {
                pendingInitialBatteryRead = true
                gatt.readCharacteristic(battery)
            } else {
                Log.d(TAG, "Battery service not available")
                notifyConnected(gatt)
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            if (!isCurrent()) return
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == TymewearProtocol.BATTERY_LEVEL_UUID) {
                @Suppress("DEPRECATION")
                val data = characteristic.value
                if (data != null && data.isNotEmpty()) {
                    applyBattery(data[0].toInt() and 0xFF)
                }
            }
            finishInitialBatteryRead(gatt)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (!isCurrent()) return
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == TymewearProtocol.BATTERY_LEVEL_UUID) {
                if (value.isNotEmpty()) applyBattery(value[0].toInt() and 0xFF)
            }
            finishInitialBatteryRead(gatt)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            if (!isCurrent()) return
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            if (characteristic.uuid == TymewearProtocol.MEASUREMENT_UUID) {
                handleMeasurement(data)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (!isCurrent()) return
            if (characteristic.uuid == TymewearProtocol.MEASUREMENT_UUID) {
                handleMeasurement(value)
            }
        }

        private fun applyBattery(level: Int) {
            state.tymeBatteryPercent = level
            Log.d(TAG, "Battery level: $level%")
        }

        private fun finishInitialBatteryRead(gatt: BluetoothGatt) {
            if (!pendingInitialBatteryRead) return
            pendingInitialBatteryRead = false
            notifyConnected(gatt)
        }

        private fun notifyConnected(gatt: BluetoothGatt) {
            val deviceName = resolveDeviceName(gatt)
            state.tymeDeviceName = deviceName
            state.tymeConnected = true
            val prefs = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            val saved = SavedBluetoothDevices.getAll(prefs).firstOrNull { it.mac == gatt.device.address }
            if (saved == null || saved.name != deviceName) {
                SavedBluetoothDevices.save(
                    prefs,
                    SavedBluetoothDevice(
                        mac = gatt.device.address,
                        name = deviceName,
                        type = SensorDeviceType.BREATHING
                    )
                )
            }
            handler.post { listener?.onTymewearConnected(deviceName) }
        }

        private fun handleMeasurement(data: ByteArray) {
            val sample = breathTracker.ingest(data) ?: return
            lastDataTimestampMs = System.currentTimeMillis()
            state.tymeTimestampTicks = sample.timestampTicks
            state.tymeBreathRateBrpm = sample.breathingRateBrpm
            state.tymeTidalVolume = sample.tidalVolumeRaw
            state.tymeMinuteVolume = sample.minuteVentilation
            handler.post { listener?.onTymewearBreath(sample) }
        }
    }
}

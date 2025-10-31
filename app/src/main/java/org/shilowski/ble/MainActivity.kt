package org.shilowski.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * References:
 * (for regular ble) https://github.com/philipplackner/BluetoothChat/
 * (for low energy) https://github.com/MatthiasKerat/BLETutorialYt/
 *
 * https://medium.com/@ravinder.bhandari08/beginners-guide-to-building-a-ble-app-with-android-82b3ab3edf74
 * https://proandroiddev.com/android-bluetooth-and-ble-the-modern-way-a-complete-guide-4e95138998a0
 */

enum class ConnectionStatus { UNSUPPORTED, BLE_DISABLED, NO_PERMISSIONS, READY, SCANNING, CONNECTED, UNKNOWN }

private const val XIAOMI_DEVICE_NAME = "LYWSD03MMC"
private const val XIAOMI_SERVICE = "ebe0ccb0-7a0a-4b0c-8a1a-6ff2997da3a6"
private const val XIAOMI_CHARACTERISTIC = "ebe0ccc1-7a0a-4b0c-8a1a-6ff2997da3a6"
private const val XIAOMI_CCCD_DESCRIPTOR = "00002902-0000-1000-8000-00805f9b34fb"

class MainActivity : AppCompatActivity() {

    private val permissionsGranted: Boolean get() = permissions.all {
        val permission = ContextCompat.checkSelfPermission(this, it)
        permission == PackageManager.PERMISSION_GRANTED
    }

    // region BINDING
    private val statusTextView: TextView get() = findViewById(R.id.statusTextView)
    private val resultTextView: TextView get() = findViewById(R.id.resultTextView)
    private val devicesView: ScrollView get() = findViewById(R.id.devicesContainerView)
    private val devicesContainer: LinearLayout get() = findViewById(R.id.devicesContainerLayout)
    private val loadingProgressBar: ProgressBar get() = findViewById(R.id.loadingBar)
    private val bluetoothButton: Button get() = findViewById(R.id.bluetoothButton)
    private val permissionsButton: Button get() = findViewById(R.id.permissionsButton)
    private val scanButton: Button get() = findViewById(R.id.scannerButton)
    private val cancelButton: Button get() = findViewById(R.id.cancelScanButton)
    private val disconnectButton: Button get() = findViewById(R.id.disconnectButton)
    // endregion BINDING

    // region STATE
    private val scannedDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    private val connectionState = MutableStateFlow(ConnectionStatus.UNKNOWN)
    private val readingsState = MutableStateFlow("No data provided")
    // endregion STATE

    private val bleManager by lazy {
        // some devices do not support bluetooth
        getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    }
    private val bleAdapter by lazy { bleManager?.adapter }

    // region LAUNCHER
    private val bluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ -> checkStatus() }
    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> checkStatus() }
    // endregion LAUNCHER

    private val foundDeviceReceiver = BleReceiver { newDevice ->
        scannedDevices.update { devices ->
            if(newDevice in devices) devices else devices + newDevice
        }
    }

    // region DEVICE_CONNECTION
    private var isScanning: Boolean = false
    private var connectedDevice: BluetoothDevice? = null
    private var gatt: BluetoothGatt? = null

    private val gattCallback = object : BluetoothGattCallback() {

        private var connectionAttempt = 1
        private val maxAttempts = 5

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            val isStatusOk = (status == BluetoothGatt.GATT_SUCCESS) //0
            val isConnected = (newState == BluetoothProfile.STATE_CONNECTED) //2
            val isDisconnected = (newState == BluetoothProfile.STATE_DISCONNECTED) //0

            when {
                isStatusOk && isConnected -> {
                    connectionAttempt = 1
                    gatt?.discoverServices()
                    this@MainActivity.gatt = gatt
                    checkStatus()
                }
                isStatusOk && isDisconnected -> {
                    this@MainActivity.connectedDevice = null
                    this@MainActivity.gatt = null
                    gatt?.close()
                    checkStatus()
                }
                connectionAttempt <= maxAttempts -> {
                    connectionAttempt+=1
                    connectedDevice?.connectGatt(applicationContext, false, this)
                }
                else -> {
                    this@MainActivity.connectedDevice = null
                    this@MainActivity.gatt = null
                    gatt?.close()
                    checkStatus()
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            gatt?.printGattTable()
            gatt?.requestMtu(517)
        }

        override fun onMtuChanged(gatt: BluetoothGatt?, mtu: Int, status: Int) {
            gatt?.findCharacteristics(XIAOMI_SERVICE, XIAOMI_CHARACTERISTIC)
                ?.let { gatt.enableNotification(it, XIAOMI_CCCD_DESCRIPTOR) }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != UUID.fromString(XIAOMI_CHARACTERISTIC)) { return }
            readingsState.update { characteristic.value.parseToTemperatureAndHumidityData() }
        }
    }
    // endregion DEVICE_CONNECTION

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("MissingPermission")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        scanButton.setOnClickListener { startScanning() }
        cancelButton.setOnClickListener { stopScanning() }
        bluetoothButton.setOnClickListener { enableBluetooth() }
        permissionsButton.setOnClickListener { checkPermissions() }
        disconnectButton.setOnClickListener { disconnect() }

        lifecycleScope.launch {
            connectionState.collectLatest { renderStatus(it) }
        }
        lifecycleScope.launch {
            scannedDevices.collectLatest { renderScannedDevices(it) }
        }
        lifecycleScope.launch {
            readingsState.collectLatest { renderReadings(it) }
        }
    }

    @SuppressLint("MissingPermission")
    override fun onStart() {
        super.onStart()
        checkStatus()
        registerReceiver(
            foundDeviceReceiver,
            IntentFilter(BluetoothDevice.ACTION_FOUND)
        )
    }

    @SuppressLint("MissingPermission")
    override fun onStop() {
        super.onStop()
        unregisterReceiver(foundDeviceReceiver)
    }

    // region RENDER
    private fun renderStatus(status: ConnectionStatus) {
        statusTextView.text = "Status: ${status.name}"
        loadingProgressBar.isVisible = (status == ConnectionStatus.UNKNOWN)
        bluetoothButton.isVisible = (status == ConnectionStatus.BLE_DISABLED)
        permissionsButton.isVisible = (status == ConnectionStatus.NO_PERMISSIONS)
        scanButton.isVisible = (status == ConnectionStatus.READY)
        cancelButton.isVisible = (status == ConnectionStatus.SCANNING)
        disconnectButton.isVisible = (status == ConnectionStatus.CONNECTED)
        resultTextView.isVisible = (status == ConnectionStatus.CONNECTED)
        devicesView.isVisible = (status == ConnectionStatus.READY) || (status == ConnectionStatus.SCANNING)
    }

    @SuppressLint("MissingPermission", "NewApi")
    private fun renderScannedDevices(devices: List<BluetoothDevice>) {
        if (permissionsGranted.not()) { return }

        devicesContainer.removeAllViews()
        devices.mapNotNull { device ->
            val button = device.name?.let { name ->
                Button(this).also {
                    it.id = View.generateViewId()
                    it.text = "$name (${device.address})"
                    it.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    it.setOnClickListener { connectToDevice(device) }
                }
            } ?: return@mapNotNull null

            devicesContainer.addView(button)
        }
    }

    private fun renderReadings(readings: String) {
        resultTextView.text = readings
    }
    // endregion RENDER

    @SuppressLint("MissingPermission")
    private fun checkStatus() {
        val status = when {
            (bleManager == null || bleAdapter == null) -> ConnectionStatus.UNSUPPORTED
            permissionsGranted.not() -> ConnectionStatus.NO_PERMISSIONS
            (bleAdapter?.isEnabled == false) -> ConnectionStatus.BLE_DISABLED
            (bleAdapter?.isDiscovering == true) || isScanning -> ConnectionStatus.SCANNING
            connectedDevice != null && gatt != null -> ConnectionStatus.CONNECTED
            else -> ConnectionStatus.READY
        }

        connectionState.update { status }
    }

    // region BLE_CONTROLLER
    private fun enableBluetooth() {
        checkStatus()
        if (bleAdapter?.isEnabled == true) { return }
        val bluetoothIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        bluetoothLauncher.launch(bluetoothIntent)
    }

    private fun checkPermissions() {
        if (permissionsGranted.not()) permissionsLauncher.launch(permissions.toTypedArray())
    }

    @SuppressLint("MissingPermission")
    private fun startScanning() {
        if (permissionsGranted.not()) { return }
        isScanning = true
        bleAdapter?.startDiscovery()
        checkStatus()
    }

    @SuppressLint("MissingPermission")
    private fun stopScanning() {
        if (permissionsGranted.not()) { return }
        isScanning = false
        bleAdapter?.cancelDiscovery()
        checkStatus()
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        if (permissionsGranted.not()) { return }

        stopScanning()
        connectedDevice = device
        device.connectGatt(applicationContext, false, gattCallback)
    }

    @SuppressLint("MissingPermission")
    private fun disconnect() {
        if (permissionsGranted.not()) { return }

        stopScanning()

        gatt?.findCharacteristics(XIAOMI_SERVICE, XIAOMI_CHARACTERISTIC)
            ?.let { gatt?.disconnectCharacteristic(it, XIAOMI_CCCD_DESCRIPTOR) }

        gatt?.disconnect()
    }
    // endregion BLE_CONTROLLER

    companion object {

        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.BLUETOOTH,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }
}
package org.shilowski.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.util.UUID

class HidActivity : AppCompatActivity() {

    private val permissionsGranted: Boolean get() = permissions.all {
        val permission = ContextCompat.checkSelfPermission(this, it)
        permission == PackageManager.PERMISSION_GRANTED
    }

    private val HID_SERVICE_UUID = UUID.fromString("00001812-0000-1000-8000-00805f9b34fb")
    private val HID_REPORT_UUID = UUID.fromString("00002a4d-0000-1000-8000-00805f9b34fb")
    private val HID_REPORT_MAP_UUID = UUID.fromString("00002a4b-0000-1000-8000-00805f9b34fb")

    private val bleManager by lazy {
        // some devices do not support bluetooth
        getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    }
    private val bleAdapter by lazy { bleManager?.adapter }

    private val bluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ -> checkStatus() }
    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> checkStatus() }

    private val connectionState = MutableStateFlow(ConnectionStatus.UNKNOWN)

    // region BINDING
    private val statusTextView: TextView get() = findViewById(R.id.statusTextView)
    private val loadingProgressBar: ProgressBar get() = findViewById(R.id.loadingBar)
    private val controlsContainer: ViewGroup get() = findViewById(R.id.controlsContainer)
    private val clickButton: Button get() = findViewById(R.id.centerButton)
    private val leftButton: Button get() = findViewById(R.id.leftButton)
    private val topButton: Button get() = findViewById(R.id.topButton)
    private val rightButton: Button get() = findViewById(R.id.rightButton)
    private val downButton: Button get() = findViewById(R.id.downButton)
    private val bluetoothButton: Button get() = findViewById(R.id.bluetoothButton)
    private val permissionsButton: Button get() = findViewById(R.id.permissionsButton)
    private val startButton: Button get() = findViewById(R.id.startButton)
    private val disconnectButton: Button get() = findViewById(R.id.disconnectButton)
    // endregion BINDING

    // region DEVICE_CONNECTION
    private var gattServer: BluetoothGattServer? = null
    private val connectedDevices = mutableListOf<BluetoothDevice>()

    private val gattCallback = object : BluetoothGattServerCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedDevices.add(device)
                Log.d("HID", "Device connected: ${device.name}")
                checkStatus()
            } else {
                connectedDevices.remove(device)
                Log.d("HID", "Device disconnected: ${device.name}")
                checkStatus()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }
    }
    // endregion DEVICE_CONNECTION

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("MissingPermission")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hid)

        bluetoothButton.setOnClickListener { enableBluetooth() }
        permissionsButton.setOnClickListener { checkPermissions() }
        disconnectButton.setOnClickListener { disconnect() }
        startButton.setOnClickListener { startServer() }
        clickButton.setOnClickListener { mouseClick() }
        topButton.setOnClickListener { TODO() }
        topButton.setOnClickListener { TODO() }
        leftButton.setOnClickListener { TODO() }
        rightButton.setOnClickListener { moveMouseRight() }
        downButton.setOnClickListener { TODO() }

        connectionState.onEach { renderStatus(it) }
            .launchIn(lifecycleScope)
    }

    @SuppressLint("MissingPermission")
    override fun onStart() {
        super.onStart()
        checkStatus()
    }

    private fun renderStatus(status: ConnectionStatus) {
        statusTextView.text = "Status: ${status.name}"
        loadingProgressBar.isVisible = (status == ConnectionStatus.UNKNOWN)
        bluetoothButton.isVisible = (status == ConnectionStatus.BLE_DISABLED)
        permissionsButton.isVisible = (status == ConnectionStatus.NO_PERMISSIONS)
        startButton.isVisible = (status == ConnectionStatus.READY)
        disconnectButton.isVisible = (status == ConnectionStatus.CONNECTED)
        controlsContainer.isVisible = (status == ConnectionStatus.CONNECTED)
    }

    @SuppressLint("MissingPermission")
    private fun checkStatus() {
        val status = when {
            (bleManager == null || bleAdapter == null) -> ConnectionStatus.UNSUPPORTED
            permissionsGranted.not() -> ConnectionStatus.NO_PERMISSIONS
            (bleAdapter?.isEnabled == false) -> ConnectionStatus.BLE_DISABLED
            gattServer != null && connectedDevices.isNotEmpty() -> ConnectionStatus.CONNECTED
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
    private fun disconnect() {
        if (permissionsGranted.not()) { return }

        gattServer?.close()
        gattServer = null
        connectedDevices.clear()
        checkStatus()
    }

    @SuppressLint("MissingPermission")
    private fun startServer() {
        if (permissionsGranted.not()) { return }

        gattServer = bleManager?.openGattServer(this, gattCallback)

        val hidService = BluetoothGattService(HID_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)

        // HID Report Characteristic (for sending mouse data)
        val reportCharacteristic = BluetoothGattCharacteristic(
            HID_REPORT_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
         BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        )

        // HID Report Map (describes the mouse device)
        val reportMapCharacteristic = BluetoothGattCharacteristic(
            HID_REPORT_MAP_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )

        hidService.addCharacteristic(reportCharacteristic)
        hidService.addCharacteristic(reportMapCharacteristic)

        gattServer?.addService(hidService)

        startAdvertising()
    }

    private fun startAdvertising() {
        val advertiser = bleAdapter?.bluetoothLeAdvertiser
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(HID_SERVICE_UUID))
            .build()

        advertiser?.startAdvertising(settings, data, advertiseCallback)
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            Log.d("HID", "BLE HID Advertising started")
        }

        override fun onStartFailure(errorCode: Int) {
            Log.e("HID", "BLE HID Advertising failed: $errorCode")
        }
    }

    // Simple mouse movement - move cursor right
    fun moveMouseRight() {
        val mouseReport = byteArrayOf(
            0x01,    // Button (none pressed)
            0x05,    // X movement (right)
            0x00,    // Y movement (none)
            0x00     // Wheel (none)
        )
        sendHidReport(mouseReport)
    }

    // Simple mouse click
    fun mouseClick() {
        val clickReport = byteArrayOf(
            0x01,    // Left button pressed
            0x00,    // No movement
            0x00,    // No movement
            0x00     // No wheel
        )
        sendHidReport(clickReport)

        // Release button after short delay
        Handler(Looper.getMainLooper()).postDelayed({
            val releaseReport = byteArrayOf(0x00, 0x00, 0x00, 0x00)
            sendHidReport(releaseReport)
        }, 100)
    }

    @SuppressLint("MissingPermission")
    private fun sendHidReport(report: ByteArray) {
        val characteristic = BluetoothGattCharacteristic(
            HID_REPORT_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        characteristic.value = report

        // This would send to all connected devices
        connectedDevices.forEach { device ->
            gattServer?.notifyCharacteristicChanged(device, characteristic, false)
        }
    }

    // endregion BLE_CONTROLLER

    companion object {

        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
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
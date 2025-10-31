package org.shilowski.ble

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BleReceiver(
    private val onDeviceFound: (BluetoothDevice) -> Unit
) : BroadcastReceiver() {

    private val isApiTiramisuOrHigher = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)

    override fun onReceive(context: Context?, intent: Intent?) {
        val hasDeviceAction = (intent?.action == BluetoothDevice.ACTION_FOUND)
        if (hasDeviceAction.not()) return

        val device = if (isApiTiramisuOrHigher) {
            intent?.getParcelableExtra(
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java
            )
        } else {
            intent?.getParcelableExtra(
                BluetoothDevice.EXTRA_DEVICE
            )
        }

        device?.let(onDeviceFound)
    }
}
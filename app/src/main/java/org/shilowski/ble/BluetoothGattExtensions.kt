package org.shilowski.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.util.Log
import java.util.UUID

fun ByteArray.parseToTemperatureAndHumidityData(): String {
    if (size < 5) return "Unable to read"

    try {
        val tempRaw = (get(1).toInt() shl 8) or (get(0).toInt() and 0xFF)
        val temperature = (tempRaw.toShort().toFloat()) / 100.0f

        val humidityRaw = (get(3).toInt() and 0xFF shl 8) or (get(2).toInt() and 0xFF)
        val humidity = humidityRaw.toFloat() / 100.0f

        val batteryValue = get(4).toInt() and 0xFF
        val battery = when (batteryValue) {
            in 0..100 -> batteryValue
            0x0A, 0x0B -> 100
            else -> minOf(batteryValue, 100)
        }

        return "Temperature: ${"%.1f".format(temperature)}°C \nHumidity: ${"%.1f".format(humidity)}% \nBattery: $battery%"
    } catch (e: Exception) {
        return "Error when parsing data: ${e.message}"
    }
}

@SuppressLint("MissingPermission")
fun BluetoothGatt.disconnectCharacteristic(characteristic: BluetoothGattCharacteristic, uuid: String){
    val cccdUuid = UUID.fromString(uuid)
    characteristic.getDescriptor(cccdUuid)?.let { cccdDescriptor ->
        if(setCharacteristicNotification(characteristic,false).not()){
            Log.d("TempHumidReceiveManager","set charateristics notification failed")
            return
        }
        writeDescription(cccdDescriptor, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
    }
}

@SuppressLint("MissingPermission")
fun BluetoothGatt.enableNotification(characteristic: BluetoothGattCharacteristic, uuid: String){
    val cccdUuid = UUID.fromString(uuid)
    val payload = when {
        characteristic.isIndicatable() -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        characteristic.isNotifiable() -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        else -> return
    }

    characteristic.getDescriptor(cccdUuid)?.let { cccdDescriptor ->
        if(!setCharacteristicNotification(characteristic, true)){
            Log.d("BLEReceiveManager","set characteristics notification failed")
            return
        }
        this.writeDescription(cccdDescriptor, payload)
    }
}

@SuppressLint("MissingPermission")
fun BluetoothGatt.writeDescription(descriptor: BluetoothGattDescriptor, payload: ByteArray) {
    descriptor.value = payload
    writeDescriptor(descriptor)
}

fun BluetoothGatt.findCharacteristics(
    serviceUUID: String,
    characteristicsUUID:String
): BluetoothGattCharacteristic? {
    return services?.find { service ->
        service.uuid.toString() == serviceUUID
    }?.characteristics?.find { characteristics ->
        characteristics.uuid.toString() == characteristicsUUID
    }
}

fun BluetoothGatt.printGattTable() {
    if (services.isEmpty()) {
        Log.d("BluetoothGatt","No service and characteristic available, call discoverServices() first?")
        return
    }
    services.forEach { service ->
        val characteristicsTable = service.characteristics.joinToString(
            separator = "\n|--",
            prefix = "|--"
        ) { char ->
            var description = "${char.uuid}: ${char.printProperties()}"
            if (char.descriptors.isNotEmpty()) {
                description += "\n" + char.descriptors.joinToString(
                    separator = "\n|------",
                    prefix = "|------"
                ) { descriptor ->
                    "${descriptor.uuid}: ${descriptor.printProperties()}"
                }
            }
            description
        }
        Log.d("BluetoothGatt","Service ${service.uuid}\nCharacteristics:\n$characteristicsTable")
    }
}
fun BluetoothGattCharacteristic.printProperties(): String = mutableListOf<String>().apply {
    if (isReadable()) add("READABLE")
    if (isWritable()) add("WRITABLE")
    if (isWritableWithoutResponse()) add("WRITABLE WITHOUT RESPONSE")
    if (isIndicatable()) add("INDICATABLE")
    if (isNotifiable()) add("NOTIFIABLE")
    if (isEmpty()) add("EMPTY")
}.joinToString()

fun BluetoothGattCharacteristic.isReadable(): Boolean =
    containsProperty(BluetoothGattCharacteristic.PROPERTY_READ)

fun BluetoothGattCharacteristic.isWritable(): Boolean =
    containsProperty(BluetoothGattCharacteristic.PROPERTY_WRITE)

fun BluetoothGattCharacteristic.isWritableWithoutResponse(): Boolean =
    containsProperty(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)

fun BluetoothGattCharacteristic.isIndicatable(): Boolean =
    containsProperty(BluetoothGattCharacteristic.PROPERTY_INDICATE)

fun BluetoothGattCharacteristic.isNotifiable(): Boolean =
    containsProperty(BluetoothGattCharacteristic.PROPERTY_NOTIFY)

fun BluetoothGattCharacteristic.containsProperty(property: Int): Boolean =
    properties and property != 0

fun BluetoothGattDescriptor.printProperties(): String = mutableListOf<String>().apply {
    if (isReadable()) add("READABLE")
    if (isWritable()) add("WRITABLE")
    if (isEmpty()) add("EMPTY")
}.joinToString()

fun BluetoothGattDescriptor.isReadable(): Boolean =
    containsPermission(BluetoothGattDescriptor.PERMISSION_READ)

fun BluetoothGattDescriptor.isWritable(): Boolean =
    containsPermission(BluetoothGattDescriptor.PERMISSION_WRITE)

fun BluetoothGattDescriptor.containsPermission(permission: Int): Boolean =
    permissions and permission != 0
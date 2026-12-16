package dev.bikenav.turnrelay

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * A BLE peripheral that looks like the Komoot app's "BLE Connect" service, so the T-Display
 * firmware connects to it unchanged. GATT callbacks arrive on binder threads.
 */
@SuppressLint("MissingPermission") // checked in start()
class KomootPeripheral(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onChange: () -> Unit,
) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    @Volatile private var server: BluetoothGattServer? = null
    private var navChar: BluetoothGattCharacteristic? = null

    @Volatile var advertising = false; private set
    @Volatile private var advertisingSet: AdvertisingSet? = null
    val connected: MutableSet<BluetoothDevice> = Collections.newSetFromMap(ConcurrentHashMap())
    val subscribed: MutableSet<BluetoothDevice> = Collections.newSetFromMap(ConcurrentHashMap())

    /** Current read value (Komoot.packet). */
    @Volatile var value: ByteArray = Komoot.packet(0, Dir.UNKNOWN, 0, "")

    /** A long read comes in several requests: keep the value of the first one per device. */
    private val readSnapshots = ConcurrentHashMap<String, ByteArray>()

    val running get() = server != null

    fun hasPermissions(): Boolean = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        .all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun start(): Boolean {
        if (server != null) return true
        if (!hasPermissions()) { log("Bluetooth permission missing: open TurnRelay and allow Nearby devices"); return false }
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) { log("Bluetooth is off"); return false }

        val gatt = manager.openGattServer(context, callback) ?: run { log("openGattServer failed"); return false }
        val ch = BluetoothGattCharacteristic(
            Komoot.NAV_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        ch.addDescriptor(BluetoothGattDescriptor(
            Komoot.CCCD_UUID,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
        ))
        val service = BluetoothGattService(Komoot.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(ch)
        navChar = ch
        server = gatt
        gatt.addService(service) // advertising starts in onServiceAdded
        log("GATT server opened")
        return true
    }

    fun stop() {
        val gatt = server ?: return
        stopAdvertising()
        for (d in connected) gatt.cancelConnection(d)
        gatt.close()
        server = null
        connected.clear()
        subscribed.clear()
        readSnapshots.clear()
        log("GATT server closed")
        onChange()
    }

    /** Notifies the 4-byte id to every subscribed device. */
    fun notifyId(idBytes: ByteArray) {
        val gatt = server ?: return
        val ch = navChar ?: return
        for (d in subscribed) {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.notifyCharacteristicChanged(d, ch, false, idBytes)
            } else {
                @Suppress("DEPRECATION")
                run { ch.value = idBytes; gatt.notifyCharacteristicChanged(d, ch, false) }
            }
        }
    }

    /**
     * One advertising set for the whole session. The controller stops legacy advertising when a
     * central connects, and the phone then can't be found again, so the same set is re-enabled
     * after every connect and disconnect. Reusing the set (instead of starting a new one) should
     * keep its random address until Android rotates it, so the firmware's "reconnect to the
     * same address" step can work.
     */
    private fun startAdvertising() {
        if (advertisingSet != null) { reenableAdvertising(); return }
        val advertiser = manager?.adapter?.bluetoothLeAdvertiser ?: run { log("This phone can't advertise BLE"); return }
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)      // plain ADV_IND, what the ESP32 scan expects
            .setConnectable(true)
            .setScannable(true)       // legacy connectable advertising must be scannable
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW) // 100 ms
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM)
            .build()
        // Flags + the 128-bit service UUID = 21 of 31 bytes; the firmware looks for this UUID.
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(Komoot.SERVICE_UUID))
            .build()
        advertiser.startAdvertisingSet(params, data, null, null, null, advertisingCallback)
    }

    private fun reenableAdvertising() {
        if (server == null) return
        advertisingSet?.enableAdvertising(true, 0, 0)
    }

    private fun stopAdvertising() {
        manager?.adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(advertisingCallback)
        advertisingSet = null
        advertising = false
    }

    private val advertisingCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
            if (status == ADVERTISE_SUCCESS && set != null) {
                if (server == null) { manager?.adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(this); return }
                advertisingSet = set
                advertising = true
                log("Advertising the Komoot service")
            } else {
                advertising = false
                log("Advertising failed, status $status")
            }
            onChange()
        }

        override fun onAdvertisingEnabled(set: AdvertisingSet?, enable: Boolean, status: Int) {
            if (status == ADVERTISE_SUCCESS) advertising = enable
            onChange()
        }

        override fun onAdvertisingSetStopped(set: AdvertisingSet?) {
            advertising = false
            onChange()
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising() else log("addService failed: $status")
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected += device
                log("Connected: ${device.address}")
            } else {
                connected -= device
                subscribed -= device
                readSnapshots.remove(device.address)
                log("Disconnected: ${device.address} (status $status)")
            }
            reenableAdvertising() // the connection ended the advertising; stay findable
            onChange()
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic) {
            val gatt = server ?: return
            val v = if (offset == 0) value.also { readSnapshots[device.address] = it } else readSnapshots[device.address] ?: value
            if (offset > v.size) {
                gatt.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                return
            }
            // The stack sends at most MTU-1 bytes; the client asks for the rest with a higher offset.
            gatt.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, v.copyOfRange(offset, v.size))
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            val v = if (device in subscribed) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, v)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (descriptor.uuid == Komoot.CCCD_UUID) {
                val on = value != null && value.isNotEmpty() && (value[0].toInt() and 1) != 0
                if (on) subscribed += device else subscribed -= device
                log("${device.address} ${if (on) "subscribed" else "unsubscribed"}")
                onChange()
            }
            // Always answer: the firmware waits for this response with no timeout, so a
            // missing answer freezes it (possibly what froze it with the real Komoot app).
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            log("${device.address} MTU $mtu")
        }
    }
}

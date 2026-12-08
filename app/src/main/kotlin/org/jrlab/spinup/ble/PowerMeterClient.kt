package org.jrlab.spinup.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.jrlab.spinup.core.CadenceCalculator
import org.jrlab.spinup.core.CyclingPowerParser
import java.util.UUID

/**
 * Connects to the pedals over GATT and streams power + cadence.
 * Reconnects on its own if the link drops (pedals briefly out of range, etc.).
 *
 * The Assiomas can hold a limited number of simultaneous BLE connections; ANT+ to a
 * Garmin head unit is unaffected. If this fails to connect while another phone app is
 * connected, that's the likely reason.
 */
@SuppressLint("MissingPermission") // checked in MainActivity before anything runs
class PowerMeterClient(
    private val ctx: Context,
    private val mac: String,
    private val onReading: (powerW: Int, cadenceRpm: Int) -> Unit,
    private val onConnectionChange: (connected: Boolean) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val cadence = CadenceCalculator()
    private var gatt: BluetoothGatt? = null
    private var closed = false

    fun connect() {
        val adapter = ctx.getSystemService(BluetoothManager::class.java).adapter
        val device: BluetoothDevice = adapter.getRemoteDevice(mac)
        gatt = device.connectGatt(ctx, /* autoConnect = */ false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        gatt?.close()
        gatt = null
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.i(TAG, "connected")
                onConnectionChange(true)
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "disconnected status=$status")
                onConnectionChange(false)
                g.close()
                gatt = null
                if (!closed) handler.postDelayed({ if (!closed) connect() }, RECONNECT_DELAY_MS)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val ch = g.getService(CPS_SERVICE)?.getCharacteristic(CPS_MEASUREMENT)
            if (ch == null) {
                Log.w(TAG, "no Cycling Power Measurement characteristic")
                return
            }
            g.setCharacteristicNotification(ch, true)
            val cccd = ch.getDescriptor(CCCD) ?: return
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid != CPS_MEASUREMENT) return
            val m = CyclingPowerParser.parse(value) ?: return
            val rpm = if (m.crankRevs != null && m.crankEventTime1024 != null) {
                cadence.update(m.crankRevs!!, m.crankEventTime1024!!, System.currentTimeMillis())
            } else 0
            onReading(m.powerWatts.coerceAtLeast(0), rpm)
        }
    }

    companion object {
        private const val TAG = "PowerMeter"
        private const val RECONNECT_DELAY_MS = 3_000L
        val CPS_SERVICE: UUID = UUID.fromString("00001818-0000-1000-8000-00805f9b34fb")
        val CPS_MEASUREMENT: UUID = UUID.fromString("00002a63-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

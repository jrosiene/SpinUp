package org.jrlab.spinup.pairing

import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import org.jrlab.spinup.Prefs
import java.util.UUID

/**
 * One-time pairing of the pedals as a "companion device". After this, Android watches
 * for them over BLE and wakes PedalPresenceService when they appear, even if our
 * process is dead. That's the whole trick that makes auto-start possible.
 */
object PedalPairing {
    private const val TAG = "PedalPairing"
    val CYCLING_POWER_SERVICE: UUID = UUID.fromString("00001818-0000-1000-8000-00805f9b34fb")

    /**
     * Shows the system device picker filtered to BLE power meters. [launch] must start
     * the IntentSender (via ActivityResultContracts.StartIntentSenderForResult).
     */
    fun associate(ctx: Context, launch: (IntentSender) -> Unit, onDone: (String) -> Unit) {
        val cdm = ctx.getSystemService(CompanionDeviceManager::class.java)
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setServiceUuid(ParcelUuid(CYCLING_POWER_SERVICE)).build())
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(false)
            .build()

        cdm.associate(request, ctx.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = launch(intentSender)

            override fun onAssociationCreated(info: AssociationInfo) {
                val mac = info.deviceMacAddress?.toString()?.uppercase()
                Prefs(ctx).apply {
                    pedalAssociationId = info.id
                    pedalMac = mac
                }
                startObserving(ctx)
                onDone("Paired ${info.displayName ?: mac}")
            }

            override fun onFailure(error: CharSequence?) {
                Log.w(TAG, "associate failed: $error")
                onDone("Pairing failed: $error")
            }
        })
    }

    /** Ask the system to wake us on presence changes. Safe to call repeatedly. */
    fun startObserving(ctx: Context) {
        val prefs = Prefs(ctx)
        val cdm = ctx.getSystemService(CompanionDeviceManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 36 && prefs.pedalAssociationId >= 0) {
                cdm.startObservingDevicePresence(
                    ObservingDevicePresenceRequest.Builder().setAssociationId(prefs.pedalAssociationId).build()
                )
            } else {
                val mac = prefs.pedalMac ?: return
                @Suppress("DEPRECATION")
                cdm.startObservingDevicePresence(mac)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startObservingDevicePresence failed", e)
        }
    }

    fun isPaired(ctx: Context) = Prefs(ctx).pedalMac != null
}

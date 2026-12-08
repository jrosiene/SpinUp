package org.jrlab.spinup.presence

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.util.Log
import org.jrlab.spinup.Prefs
import org.jrlab.spinup.recorder.RideRecorderService

/**
 * Bound by the system (not by us) when the paired pedals appear or disappear.
 * Pedals waking up = "you might be riding": start the recorder in ARMED mode and let
 * RideDetector decide if it's a real ride.
 *
 * API 36+ delivers onDevicePresenceEvent; 33–35 deliver onDeviceAppeared/Disappeared.
 * RideRecorderService.arm() is idempotent, so double delivery is harmless.
 */
class PedalPresenceService : CompanionDeviceService() {

    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        Log.i(TAG, "presence event ${event.event} assoc=${event.associationId}")
        when (event.event) {
            DevicePresenceEvent.EVENT_BLE_APPEARED -> appeared()
            DevicePresenceEvent.EVENT_BLE_DISAPPEARED -> disappeared()
        }
    }

    @Deprecated("API < 36 path")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        Log.i(TAG, "appeared ${associationInfo.deviceMacAddress}")
        appeared()
    }

    @Deprecated("API < 36 path")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        Log.i(TAG, "disappeared ${associationInfo.deviceMacAddress}")
        disappeared()
    }

    private fun appeared() {
        if (!Prefs(this).autoRecordEnabled) {
            Log.i(TAG, "auto-record paused; ignoring")
            return
        }
        RideRecorderService.arm(this)
    }

    private fun disappeared() = RideRecorderService.pedalsGone(this)

    companion object {
        private const val TAG = "PedalPresence"
    }
}

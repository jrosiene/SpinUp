package org.jrlab.spinup.recorder

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.jrlab.spinup.Prefs
import org.jrlab.spinup.R
import org.jrlab.spinup.RideFiles
import org.jrlab.spinup.SpinUpApp
import org.jrlab.spinup.ble.PowerMeterClient
import org.jrlab.spinup.core.Decision
import org.jrlab.spinup.core.RideDetector
import org.jrlab.spinup.core.Sample
import org.jrlab.spinup.fit.FitExporter
import org.jrlab.spinup.location.LocationSource
import org.jrlab.spinup.ui.MainActivity
import org.jrlab.spinup.upload.UploadScheduler
import java.io.BufferedWriter
import java.io.File

/**
 * Foreground service that owns one ride attempt:
 *   arm() -> GPS + pedals streaming, RideDetector buffering
 *         -> Start: open journal, write pre-roll
 *         -> Append each second
 *         -> Stop: close journal, trim, export FIT, hand off to upload
 *         -> or Abandon: nothing saved
 *
 * Samples go to an append-only journal so a crash or OS kill loses at most a second.
 */
class RideRecorderService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    private var detector: RideDetector? = null
    private var location: LocationSource? = null
    private var power: PowerMeterClient? = null
    private var journal: BufferedWriter? = null
    private var journalFile: File? = null
    private var rideStartMs: Long = 0

    // Latest readings, merged into a Sample once per second.
    private var lastLoc: Location? = null
    private var lastLocAt = 0L
    private var lastPower: Int? = null
    private var lastCadence: Int? = null
    private var lastPowerAt = 0L
    private var pedalsPresent = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ARM -> arm()
            ACTION_PEDALS_GONE -> if (detector == null) stopSelf() else pedalsPresent = false
            ACTION_STOP -> handle(detector?.stopNow(System.currentTimeMillis()) ?: Decision.Abandon)
        }
        return START_NOT_STICKY
    }

    private fun arm() {
        pedalsPresent = true
        if (detector != null) return // already armed or recording

        if (!goForeground(notification("Pedals awake — watching for a ride"))) {
            stopSelf()
            return
        }
        Log.i(TAG, "armed")
        detector = RideDetector(wokeAtMs = System.currentTimeMillis())

        location = LocationSource(this) { lastLoc = it; lastLocAt = SystemClock.elapsedRealtime() }
            .also { it.start() }

        Prefs(this).pedalMac?.let { mac ->
            power = PowerMeterClient(
                this, mac,
                onReading = { w, rpm ->
                    lastPower = w; lastCadence = rpm; lastPowerAt = SystemClock.elapsedRealtime()
                    pedalsPresent = true
                },
                onConnectionChange = { connected -> if (connected) pedalsPresent = true },
            ).also { it.connect() }
        }

        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val d = detector ?: return
            handle(d.onSample(currentSample(), pedalsPresent))
            if (detector != null) handler.postDelayed(this, 1_000)
        }
    }

    private fun currentSample(): Sample {
        val now = SystemClock.elapsedRealtime()
        val loc = lastLoc?.takeIf { now - lastLocAt < STALE_MS }
        val pwrFresh = now - lastPowerAt < STALE_MS
        return Sample(
            timeMs = System.currentTimeMillis(),
            lat = loc?.latitude,
            lon = loc?.longitude,
            altM = loc?.takeIf { it.hasAltitude() }?.altitude,
            speedMps = loc?.takeIf { it.hasSpeed() }?.speed,
            powerW = if (pwrFresh) lastPower else null,
            cadenceRpm = if (pwrFresh) lastCadence else null,
        )
    }

    private fun handle(decision: Decision) {
        when (decision) {
            Decision.None -> Unit
            is Decision.Start -> {
                rideStartMs = decision.backfill.firstOrNull()?.timeMs ?: System.currentTimeMillis()
                val f = RideFiles.journal(this, rideStartMs)
                journalFile = f
                journal = f.bufferedWriter().also { w ->
                    decision.backfill.forEach { w.appendLine(it.toJournalLine()) }
                    w.flush()
                }
                updateNotification(notification("Recording ride"))
                Log.i(TAG, "ride confirmed, backfill=${decision.backfill.size}")
            }
            is Decision.Append -> journal?.apply {
                appendLine(decision.sample.toJournalLine())
                flush()
            }
            is Decision.Stop -> finishRide(decision.endMs)
            Decision.Abandon -> {
                Log.i(TAG, "abandoned (never confirmed)")
                shutdown()
            }
        }
    }

    private fun finishRide(endMs: Long) {
        journal?.close()
        journal = null
        val jf = journalFile
        shutdownSensors()
        if (jf == null) { shutdown(); return }

        // Export off the main thread; it's a few thousand records, but still.
        Thread {
            val samples = FitExporter.readJournal(jf).filter { it.timeMs <= endMs }
            val fit = RideFiles.fit(this, rideStartMs)
            val summary = runCatching { FitExporter.export(samples, fit) }
                .onFailure { Log.e(TAG, "FIT export failed; journal kept", it) }
                .getOrNull()
            handler.post {
                if (summary != null) {
                    jf.delete()
                    postRideNotification("Ride saved: %.1f mi".format(summary.distanceM / 1609.344))
                    UploadScheduler.enqueue(this, fit, samples)
                } else if (fit.exists().not()) {
                    jf.delete() // too short to keep
                }
                shutdown()
            }
        }.start()
    }

    private fun shutdownSensors() {
        handler.removeCallbacks(tick)
        location?.stop(); location = null
        power?.close(); power = null
    }

    private fun shutdown() {
        shutdownSensors()
        detector = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        journal?.close()
        shutdownSensors()
        super.onDestroy()
    }

    // ---- notifications / foreground ----

    private fun goForeground(n: Notification): Boolean = try {
        ServiceCompat.startForeground(
            this, NOTIF_ID, n,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        true
    } catch (e: Exception) {
        // Most likely ForegroundServiceStartNotAllowedException or a SecurityException
        // from the while-in-use location rule. This is THE thing to debug first on-device.
        Log.e(TAG, "startForeground failed", e)
        postRideNotification("Spin/Up couldn't start recording: ${e.javaClass.simpleName}")
        false
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RideRecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SpinUpApp.CH_RECORDING)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Spin/Up")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    private fun updateNotification(n: Notification) =
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)

    private fun postRideNotification(text: String) {
        val n = NotificationCompat.Builder(this, SpinUpApp.CH_RIDES)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Spin/Up")
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(System.currentTimeMillis().toInt(), n)
    }

    companion object {
        private const val TAG = "RideRecorder"
        private const val NOTIF_ID = 1
        private const val STALE_MS = 3_000L
        const val ACTION_ARM = "org.jrlab.spinup.ARM"
        const val ACTION_PEDALS_GONE = "org.jrlab.spinup.PEDALS_GONE"
        const val ACTION_STOP = "org.jrlab.spinup.STOP"

        fun arm(ctx: Context) = ctx.startForegroundService(
            Intent(ctx, RideRecorderService::class.java).setAction(ACTION_ARM)
        )

        /** Meaningful only while armed/recording; a cold start just stops itself. */
        fun pedalsGone(ctx: Context) {
            runCatching {
                ctx.startService(Intent(ctx, RideRecorderService::class.java).setAction(ACTION_PEDALS_GONE))
            }
        }
    }
}

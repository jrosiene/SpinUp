package org.jrlab.spinup

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import java.io.File

class SpinUpApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RECORDING, "Recording", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_RIDES, "Finished rides", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    companion object {
        const val CH_RECORDING = "recording"
        const val CH_RIDES = "rides"
    }
}

/** Small key-value settings. Swap for DataStore if this grows. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("spinup", Context.MODE_PRIVATE)

    var pedalAssociationId: Int
        get() = sp.getInt("assoc_id", -1)
        set(v) = sp.edit().putInt("assoc_id", v).apply()

    var pedalMac: String?
        get() = sp.getString("pedal_mac", null)
        set(v) = sp.edit().putString("pedal_mac", v).apply()

    /** Epoch ms until which auto-recording is paused (Quick Settings tile, TODO). */
    var pausedUntilMs: Long
        get() = sp.getLong("paused_until", 0)
        set(v) = sp.edit().putLong("paused_until", v).apply()

    val autoRecordEnabled: Boolean get() = System.currentTimeMillis() >= pausedUntilMs
}

/** Where journals (in-progress) and FIT files (finished) live. */
object RideFiles {
    fun dir(ctx: Context) = File(ctx.filesDir, "rides").apply { mkdirs() }
    fun journal(ctx: Context, startMs: Long) = File(dir(ctx), "ride-$startMs.journal")
    fun fit(ctx: Context, startMs: Long) = File(dir(ctx), "ride-$startMs.fit")
    fun finished(ctx: Context) = dir(ctx).listFiles { f -> f.extension == "fit" }
        ?.sortedByDescending { it.lastModified() }.orEmpty()
    /** Journals left behind by a crash; recover them on next launch (TODO). */
    fun orphans(ctx: Context) = dir(ctx).listFiles { f -> f.extension == "journal" }.orEmpty()
}

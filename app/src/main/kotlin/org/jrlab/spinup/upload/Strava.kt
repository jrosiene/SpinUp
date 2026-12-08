package org.jrlab.spinup.upload

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.jrlab.spinup.BuildConfig
import org.jrlab.spinup.core.CommuteRule
import org.jrlab.spinup.core.Place
import org.jrlab.spinup.core.Sample
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/*
 * PHASE 2. Compiles and is wired in, but does nothing until you've connected Strava
 * (the OAuth screen is still a TODO) and saved places exist.
 *
 * Flow: ride finishes -> UploadScheduler decides commute vs not
 *   commute     -> WorkManager job uploads when there's network, retries with backoff
 *   not commute -> (TODO) notification "Upload this ride?" with an action
 */

object UploadScheduler {
    private const val TAG = "UploadScheduler"

    fun enqueue(ctx: Context, fit: File, samples: List<Sample>) {
        val places = SavedPlaces.load(ctx)
        val store = StravaTokens(ctx)
        if (!store.isConnected) {
            Log.i(TAG, "Strava not connected; keeping ${fit.name} local")
            return
        }
        if (!CommuteRule.isCommute(samples, places)) {
            Log.i(TAG, "not a commute; TODO ask before uploading ${fit.name}")
            return
        }
        val req = OneTimeWorkRequestBuilder<StravaUploadWorker>()
            .setInputData(workDataOf("path" to fit.absolutePath, "commute" to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
    }
}

/** TODO: UI to add home / UW / moonlighting sites. Stored as "name|lat|lon" lines. */
object SavedPlaces {
    fun load(ctx: Context): List<Place> =
        ctx.getSharedPreferences("places", Context.MODE_PRIVATE).getStringSet("places", emptySet())!!
            .mapNotNull { line ->
                line.split("|").takeIf { it.size == 3 }?.let { Place(it[0], it[1].toDouble(), it[2].toDouble()) }
            }
}

class StravaTokens(ctx: Context) {
    private val sp = ctx.getSharedPreferences("strava", Context.MODE_PRIVATE)
    var accessToken: String? by StringPref("access")
    var refreshToken: String? by StringPref("refresh")
    var expiresAtS: Long
        get() = sp.getLong("expires_at", 0)
        set(v) = sp.edit().putLong("expires_at", v).apply()
    val isConnected get() = refreshToken != null

    private inner class StringPref(val key: String) {
        operator fun getValue(t: Any?, p: Any?): String? = sp.getString(key, null)
        operator fun setValue(t: Any?, p: Any?, v: String?) = sp.edit().putString(key, v).apply()
    }
}

class StravaApi(private val tokens: StravaTokens, private val http: OkHttpClient = OkHttpClient()) {

    /** Refreshes the short-lived access token if it expires within 5 minutes. */
    fun validAccessToken(): String {
        val now = System.currentTimeMillis() / 1000
        tokens.accessToken?.let { if (tokens.expiresAtS - now > 300) return it }

        val body = FormBody.Builder()
            .add("client_id", BuildConfig.STRAVA_CLIENT_ID)
            .add("client_secret", BuildConfig.STRAVA_CLIENT_SECRET)
            .add("grant_type", "refresh_token")
            .add("refresh_token", tokens.refreshToken ?: error("Strava not connected"))
            .build()
        http.newCall(Request.Builder().url("https://www.strava.com/oauth/token").post(body).build()).execute().use { r ->
            check(r.isSuccessful) { "token refresh ${r.code}" }
            val j = JSONObject(r.body.string())
            tokens.accessToken = j.getString("access_token")
            tokens.refreshToken = j.getString("refresh_token")
            tokens.expiresAtS = j.getLong("expires_at")
            return tokens.accessToken!!
        }
    }

    /** Needs the activity:write scope. Returns the upload id; Strava processes async. */
    fun uploadFit(fit: File, commute: Boolean): Long {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fit.name, fit.asRequestBody("application/octet-stream".toMediaType()))
            .addFormDataPart("data_type", "fit")
            .addFormDataPart("external_id", fit.nameWithoutExtension) // dedupes re-uploads
            .apply { if (commute) addFormDataPart("commute", "1") }
            .build()
        val req = Request.Builder()
            .url("https://www.strava.com/api/v3/uploads")
            .header("Authorization", "Bearer ${validAccessToken()}")
            .post(body)
            .build()
        http.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "upload ${r.code}: ${r.body.string()}" }
            return JSONObject(r.body.string()).getLong("id")
        }
    }
}

class StravaUploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val fit = File(inputData.getString("path") ?: return Result.failure())
        if (!fit.exists()) return Result.failure()
        return try {
            val id = StravaApi(StravaTokens(applicationContext))
                .uploadFit(fit, inputData.getBoolean("commute", false))
            Log.i("StravaUpload", "uploaded ${fit.name} as upload $id")
            Result.success()
        } catch (e: Exception) {
            Log.w("StravaUpload", "upload failed, will retry", e)
            if (runAttemptCount < 8) Result.retry() else Result.failure()
        }
    }
}

package org.jrlab.spinup.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.jrlab.spinup.RideFiles
import org.jrlab.spinup.pairing.PedalPairing
import org.jrlab.spinup.recorder.RideRecorderService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bare-bones control panel. Phase 1 goal: pair, grant permissions, and see FIT files
 * appear after a commute (shareable to Strava by hand until upload is wired).
 */
class MainActivity : ComponentActivity() {
    private var status by mutableStateOf("")
    private var rides by mutableStateOf(emptyList<File>())

    private val foregroundPerms = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private val bgLocLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    private val pairLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PedalPairing.isPaired(this)) PedalPairing.startObserving(this)
        setContent { MaterialTheme { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val missing = foregroundPerms.filterNot(::has).map { it.substringAfterLast('.') }
        val bg = has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        status = buildString {
            appendLine(if (PedalPairing.isPaired(this@MainActivity)) "Pedals: paired" else "Pedals: not paired")
            appendLine(if (missing.isEmpty()) "Permissions: OK" else "Missing: ${missing.joinToString()}")
            append(if (bg) "Background location: allowed" else "Background location: not allowed")
        }
        rides = RideFiles.finished(this)
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Spin/Up", style = MaterialTheme.typography.headlineMedium)
            Text(status)

            Button(onClick = { permLauncher.launch(foregroundPerms) }, Modifier.fillMaxWidth()) {
                Text("1. Grant permissions")
            }
            Button(
                onClick = { bgLocLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                Modifier.fillMaxWidth(),
            ) { Text("2. Allow location all the time") }
            Button(onClick = {
                PedalPairing.associate(
                    this@MainActivity,
                    launch = { pairLauncher.launch(IntentSenderRequest.Builder(it).build()) },
                    onDone = { status = it; refresh() },
                )
            }, Modifier.fillMaxWidth()) { Text("3. Pair pedals (spin a crank first)") }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { RideRecorderService.arm(this@MainActivity) }) { Text("Arm now (test)") }
                OutlinedButton(onClick = {
                    startService(Intent(this@MainActivity, RideRecorderService::class.java)
                        .setAction(RideRecorderService.ACTION_STOP))
                }) { Text("Stop") }
            }

            Text("Rides", style = MaterialTheme.typography.titleMedium)
            LazyColumn {
                items(rides) { f ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label(f), Modifier.weight(1f))
                        TextButton(onClick = { share(f) }) { Text("Share") }
                    }
                }
            }
        }
    }

    private fun label(f: File): String {
        val start = f.nameWithoutExtension.removePrefix("ride-").toLongOrNull() ?: f.lastModified()
        return SimpleDateFormat("EEE MMM d, h:mm a", Locale.US).format(Date(start))
    }

    private fun share(f: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share ride",
        ))
    }
}

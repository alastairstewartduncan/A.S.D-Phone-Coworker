@file:OptIn(ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.asd.coworker.data.Trigger
import com.asd.coworker.data.Workflow
import com.asd.coworker.data.encodeMap
import com.asd.coworker.work.TriggerManager
import com.asd.coworker.work.TriggerTypes
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

@Composable
fun TriggersDialog(workflow: Workflow, vm: WorkflowsViewModel, onDismiss: () -> Unit) {
    val all by vm.triggers.collectAsState(initial = emptyList())
    val triggers = all.filter { it.workflowId == workflow.id }
    var adding by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Triggers: ${workflow.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (triggers.isEmpty()) Text("No triggers yet. Add one to start this workflow automatically.", style = MaterialTheme.typography.bodySmall)
                triggers.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(TriggerManager.describe(t), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = t.enabled, onCheckedChange = { vm.saveTrigger(t.copy(enabled = it)) })
                        IconButton(onClick = { vm.deleteTrigger(t) }) { Icon(Icons.Outlined.Delete, "Delete trigger") }
                    }
                }
                OutlinedButton(onClick = { adding = true }) { Text("+ Add trigger") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
    if (adding) AddTriggerDialog(workflow, vm, onDismiss = { adding = false })
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
private suspend fun currentLocation(context: Context): Pair<Double, Double>? = suspendCancellableCoroutine { cont ->
    LocationServices.getFusedLocationProviderClient(context)
        .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
        .addOnSuccessListener { loc -> cont.resume(loc?.let { it.latitude to it.longitude }) }
        .addOnFailureListener { cont.resume(null) }
}

@Composable
private fun AddTriggerDialog(workflow: Workflow, vm: WorkflowsViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(TriggerTypes.ARRIVE) }
    var label by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf("") }
    var lng by remember { mutableStateOf("") }
    var radius by remember { mutableStateOf("150") }
    var cooldown by remember { mutableStateOf("60") }
    var appName by remember { mutableStateOf("") }
    var contains by remember { mutableStateOf("") }
    var autoRun by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var fine by remember { mutableStateOf(granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) }
    var background by remember { mutableStateOf(granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) }

    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { fine = it }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { background = it }
    val place = type == TriggerTypes.ARRIVE || type == TriggerTypes.LEAVE

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add trigger") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TriggerTypes.all.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(TriggerTypes.label(t)) })
                    }
                }
                when {
                    place -> {
                        OutlinedTextField(label, { label = it }, label = { Text("Place name (e.g. Office)") }, singleLine = true)
                        if (!fine) {
                            OutlinedButton(onClick = { fineLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) }) { Text("Allow location") }
                        } else {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    status = "Finding you…"
                                    val here = currentLocation(context)
                                    if (here != null) {
                                        lat = "%.6f".format(here.first)
                                        lng = "%.6f".format(here.second)
                                        status = "Using your current location"
                                    } else status = "Couldn't get a location fix; type coordinates instead"
                                }
                            }) { Text("Use where I am now") }
                            if (!background) {
                                Text(
                                    "Place triggers need location \"Allow all the time\".",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                OutlinedButton(onClick = { bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
                                    Text("Allow all the time")
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(lat, { lat = it }, label = { Text("Lat") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                            OutlinedTextField(lng, { lng = it }, label = { Text("Lng") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        }
                        OutlinedTextField(radius, { radius = it }, label = { Text("Radius (m, 100+)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                    type == TriggerTypes.CHARGING || type == TriggerTypes.WIFI -> {
                        Text(
                            if (type == TriggerTypes.CHARGING) "Runs when the phone is charging." else "Runs when you're on Wi-Fi (unmetered).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(cooldown, { cooldown = it }, label = { Text("At most once every (minutes)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                    type == TriggerTypes.NOTIFICATION -> {
                        OutlinedTextField(appName, { appName = it }, label = { Text("From app (optional, e.g. Gmail)") }, singleLine = true)
                        OutlinedTextField(contains, { contains = it }, label = { Text("Containing (optional, comma-separated)") }, singleLine = true)
                        Text("The notification text is passed to the workflow as {{previous}}.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Allow notification access") }
                    }
                    type == TriggerTypes.LINK -> {
                        val link = TriggerTypes.linkFor(workflow.id)
                        Text(
                            "Write this link to an NFC tag (with any NFC writer app, as a URI record), or open it from Tasker, " +
                                "a browser bookmark or another app:",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(link, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", link))
                            status = "Link copied"
                        }) { Text("Copy link") }
                    }
                }
                if (type != TriggerTypes.LINK) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Run automatically")
                            Text(
                                if (autoRun) "Runs in the background; phone actions that open apps may be blocked, and Ask-first tools are declined."
                                else "Shows a notification; tap it to run on screen.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoRun, onCheckedChange = { autoRun = it })
                    }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            val valid = !place || (lat.toDoubleOrNull() != null && lng.toDoubleOrNull() != null)
            TextButton(enabled = valid, onClick = {
                val config = when {
                    place -> mapOf("label" to label.ifBlank { "place" }, "lat" to lat, "lng" to lng, "radius" to radius)
                    type == TriggerTypes.CHARGING || type == TriggerTypes.WIFI -> mapOf("cooldown" to cooldown.ifBlank { "60" })
                    type == TriggerTypes.NOTIFICATION -> buildMap {
                        if (appName.isNotBlank()) put("app", appName.trim())
                        if (contains.isNotBlank()) put("contains", contains.trim())
                    }
                    else -> emptyMap()
                }
                vm.saveTrigger(Trigger(workflowId = workflow.id, type = type, config = encodeMap(config), autoRun = autoRun && type != TriggerTypes.LINK))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

package com.asd.coworker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.asd.coworker.agent.TravelKeys
import com.asd.coworker.app
import kotlinx.coroutines.launch

/** Settings → Travel: optional free keys that switch on live traffic and live flight data. */
@Composable
fun TravelKeysCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tomtom by remember { mutableStateOf("") }
    var flights by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        tomtom = context.app.settings.secret(TravelKeys.TOMTOM)
        flights = context.app.settings.secret(TravelKeys.AERODATABOX)
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("🧳 Travel", style = MaterialTheme.typography.titleSmall)
            Text("Maps, offline maps, hotels and drive times work without keys. These free keys add live data:",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("• Road traffic and delays: free key from developer.tomtom.com (2,500 requests a day free).\n" +
                "• Live flights (gate, delay, where the plane is): AeroDataBox on rapidapi.com, Basic free plan.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(tomtom, { tomtom = it; saved = false }, label = { Text("TomTom key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(flights, { flights = it; saved = false }, label = { Text("RapidAPI key (AeroDataBox)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            TextButton(onClick = {
                scope.launch {
                    context.app.settings.setSecret(TravelKeys.TOMTOM, tomtom)
                    context.app.settings.setSecret(TravelKeys.AERODATABOX, flights)
                    saved = true
                }
            }) { Text(if (saved) "Saved ✓" else "Save keys") }
        }
    }
}

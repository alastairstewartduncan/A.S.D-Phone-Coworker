package com.asd.coworker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.asd.coworker.app
import com.asd.coworker.work.UpdateState
import com.asd.coworker.work.Updater
import kotlinx.coroutines.launch

/** Settings: check, download and install new builds without leaving the app. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    var token by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasToken = context.app.settings.updateToken().isNotBlank() }
    val current = remember { Updater.currentBuild(context) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("App updates", style = MaterialTheme.typography.titleSmall)
                    Text("You're on build $current. New builds install over this one and keep everything.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            UpdateActions(state, onCheck = { scope.launch { Updater.check(context) } })

            if (!hasToken || editing) {
                Text("The repo is private, so the app needs a GitHub token to see new builds: on github.com go to Settings → Developer settings → " +
                    "Fine-grained tokens, choose only the A.S.D-Phone-Coworker repo, and give Contents read-only access.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(token, { token = it }, label = { Text("GitHub token") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            context.app.settings.setUpdateToken(token); hasToken = token.isNotBlank(); editing = false; token = ""
                            Updater.check(context)
                        }
                    }, enabled = token.isNotBlank()) { Text("Save and check") }
                    if (editing) TextButton(onClick = { editing = false }) { Text("Cancel") }
                }
            } else {
                Row {
                    TextButton(onClick = { editing = true }) { Text("Change token") }
                    TextButton(onClick = { scope.launch { context.app.settings.setUpdateToken(""); hasToken = false } }) { Text("Remove token") }
                }
            }
        }
    }
}

@Composable
private fun UpdateActions(state: UpdateState, onCheck: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    when (state) {
        UpdateState.Idle -> OutlinedButton(onClick = onCheck) { Text("Check for updates") }
        UpdateState.Checking -> { Text("Checking GitHub…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        is UpdateState.UpToDate -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("✅ Up to date", Modifier.weight(1f)); TextButton(onClick = onCheck) { Text("Check again") }
        }
        is UpdateState.Available -> {
            Text("🎉 Build ${state.info.build} is ready (%.0f MB)".format(state.info.size / 1_048_576.0), fontWeight = FontWeight.SemiBold)
            if (state.info.notes.isNotBlank()) Text("What's new: ${state.info.notes}", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { scope.launch { Updater.download(context, state.info) } }) { Text("Download and install") }
        }
        is UpdateState.Downloading -> {
            Text("Downloading build ${state.info.build}… ${(state.progress * 100).toInt()}%")
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }
        is UpdateState.Ready -> {
            Text("Build ${state.info.build} downloaded.")
            Text("The first time, Android asks you to allow installs from A.S.D Coworker: switch it on, come back and tap Install again.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { Updater.install(context, state.file) }) { Text("Install now") }
        }
        is UpdateState.Failed -> {
            Text("⚠️ ${state.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onCheck) { Text("Try again") }
        }
    }
}

/** A pill on the home screen when a newer build is waiting. Checks quietly every few hours. */
@Composable
fun UpdatePill(onOpen: () -> Unit) {
    val context = LocalContext.current
    val state by Updater.state.collectAsState()
    LaunchedEffect(Unit) { Updater.check(context, quiet = true) }
    val text = when (val s = state) {
        is UpdateState.Available -> "Update to build ${s.info.build}"
        is UpdateState.Downloading -> "Downloading update ${(s.progress * 100).toInt()}%"
        is UpdateState.Ready -> "Tap to install build ${s.info.build}"
        else -> return
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.22f))
            .clickable { if (state is UpdateState.Ready) Updater.install(context, (state as UpdateState.Ready).file) else onOpen() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.SystemUpdate, null, tint = Color.White, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

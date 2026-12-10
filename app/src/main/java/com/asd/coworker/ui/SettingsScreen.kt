@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.asd.coworker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import com.asd.coworker.settings.ToolAccess
import com.asd.coworker.data.UsageTotal
import com.asd.coworker.agent.costGbp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asd.coworker.ai.NanoProvider
import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.Job
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import com.asd.coworker.settings.ProviderSettings

@Composable
fun SettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { UpdateCard() }
            item { ModelGuideCard() }
            item { TravelKeysCard() }
            item { UsageCard(vm, state) }
            item {
                Text("Model for each job", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Pick a provider and model per job. Tap Fetch to list the models your key can use.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(Job.entries, key = { it.name }) { job ->
                val current = state.jobs[job]
                if (current != null) {
                    JobCard(
                        job = job,
                        current = current,
                        models = state.models,
                        loading = state.loadingModels,
                        configured = state.providers,
                        onFetch = { vm.fetchModels(it) },
                        onSave = { vm.saveJob(job, it) },
                    )
                }
            }
            item { RoutingCard(state, vm) }
            item { NudgesCard(state, vm) }
            item { MemoryCard(state, vm) }
            item { TranscriptionCard(state, vm) }
            item { McpCard(vm) }
            item { PhoneAccessCard() }
            item {
                Text("Tool access", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "What agents may do, app-wide. Ask first shows you an Allow/Deny prompt each time; Off hides the tool. " +
                        "Individual agents can override these. Scheduled runs can't ask, so Ask first means no there.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(vm.toolSpecs, key = { "t_" + it.name }) { spec ->
                ToolAccessRow(
                    name = spec.name,
                    description = spec.description,
                    current = state.toolAccess[spec.name] ?: ToolAccess.default(spec.name),
                    options = ToolAccess.entries.map { it to it.label },
                    onChange = { vm.setToolAccess(spec.name, it!!) },
                )
            }
            item {
                Text("Providers", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "API keys are encrypted with the Android Keystore and only sent to the provider they belong to.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(ProviderKind.entries, key = { "p_" + it.name }) { kind ->
                if (kind.style == ApiStyle.ON_DEVICE) {
                    NanoCard(state.nanoStatus, state.nanoBusy, onCheck = { vm.checkNano() })
                } else {
                    val saved = state.providers[kind]
                    if (saved != null) ProviderCard(saved, onSave = { vm.saveProvider(it) })
                }
            }
            item { BackupCard(vm) }
            item { LockCard(state, vm) }
        }
    }
}

private fun isReady(settings: ProviderSettings?): Boolean =
    settings != null && (!settings.kind.keyRequired || settings.apiKey.isNotBlank())

@Composable
private fun JobCard(
    job: Job,
    current: JobModel,
    models: Map<ProviderKind, List<String>>,
    loading: ProviderKind?,
    configured: Map<ProviderKind, ProviderSettings>,
    onFetch: (ProviderKind) -> Unit,
    onSave: (JobModel) -> Unit,
) {
    var provider by remember(current) { mutableStateOf(current.provider) }
    var model by remember(current) { mutableStateOf(current.model) }
    var providerMenu by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    val available = models[provider].orEmpty()

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(job.label, style = MaterialTheme.typography.titleSmall)
            Text(job.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Box {
                OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(provider.label, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.ArrowDropDown, null)
                }
                DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                    ProviderKind.entries.forEach { kind ->
                        DropdownMenuItem(
                            text = { Text(kind.label + if (isReady(configured[kind])) "" else "  (no key)") },
                            onClick = {
                                if (kind != provider) model = if (kind.style == ApiStyle.ON_DEVICE) NanoProvider.MODEL_ID else ""
                                provider = kind
                                providerMenu = false
                            },
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("Model") },
                        singleLine = true,
                        trailingIcon = {
                            if (available.isNotEmpty()) {
                                IconButton(onClick = { modelMenu = true }) { Icon(Icons.Filled.ArrowDropDown, "Choose model") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(
                        expanded = modelMenu,
                        onDismissRequest = { modelMenu = false },
                        modifier = Modifier.heightIn(max = 360.dp),
                    ) {
                        available.forEach { id ->
                            DropdownMenuItem(text = { Text(id) }, onClick = { model = id; modelMenu = false })
                        }
                    }
                }
                TextButton(onClick = { onFetch(provider) }, enabled = loading == null && isReady(configured[provider])) {
                    if (loading == provider) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Fetch")
                }
            }

            if (provider.style == ApiStyle.ON_DEVICE) {
                Text(
                    if (job == Job.SCHEDULED) "Gemini Nano only runs while the app is open, so scheduled runs will fail with it. Pick a cloud or home-server model here."
                    else "Runs offline on the phone. Can use the phone tools for simple actions; short memory (about 4K tokens), so use Claude for bigger jobs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (job == Job.SCHEDULED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = { onSave(JobModel(provider, model)) },
                enabled = model.isNotBlank() && (provider != current.provider || model != current.model),
                modifier = Modifier.align(Alignment.End),
            ) { Text("Save") }
        }
    }
}

@Composable
private fun PhoneAccessCard() {
    val context = LocalContext.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    var calendar by remember { mutableStateOf(granted()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { calendar = granted() }
    val photoPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    fun photosGranted() = ContextCompat.checkSelfPermission(context, photoPermission) == PackageManager.PERMISSION_GRANTED
    var photos by remember { mutableStateOf(photosGranted()) }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { photos = photosGranted() }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phone access", style = MaterialTheme.typography.titleSmall)
            Text(
                "In chat the agent can set alarms and timers, open apps and links, draft texts and emails for you to send, " +
                    "start directions, use the torch and create scheduled tasks. Reading your calendar needs permission.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Calendar", modifier = Modifier.weight(1f))
                if (calendar) Icon(Icons.Outlined.CheckCircle, "Allowed", tint = MaterialTheme.colorScheme.primary)
                else OutlinedButton(onClick = { launcher.launch(Manifest.permission.READ_CALENDAR) }) { Text("Allow") }
            }
            ScreenControlRows()
            PermissionRow("Microphone", "Meetings, voice, listening and sound monitoring", Manifest.permission.RECORD_AUDIO)
            PermissionRow("Contacts", "Find people to call or message", Manifest.permission.READ_CONTACTS)
            PermissionRow("Location", "Where am I, and place triggers", Manifest.permission.ACCESS_FINE_LOCATION)
            PermissionRow("Physical activity", "Step count in sensor readings", Manifest.permission.ACTIVITY_RECOGNITION)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Photos")
                    Text("Lets the agent look at your recent photos when you ask", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (photos) Icon(Icons.Outlined.CheckCircle, "Allowed", tint = MaterialTheme.colorScheme.primary)
                else OutlinedButton(onClick = { photoLauncher.launch(photoPermission) }) { Text("Allow") }
            }
        }
    }
}

@Composable
private fun NanoCard(status: String?, busy: Boolean, onCheck: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ProviderKind.GEMINI_NANO.label, style = MaterialTheme.typography.titleSmall)
            Text(
                "Google's on-device model (via AICore). No API key, works without signal. Chat also switches to it automatically when you're offline.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (status != null) Text(status, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onCheck, enabled = !busy, modifier = Modifier.align(Alignment.End)) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Check / download")
            }
        }
    }
}

@Composable
private fun ProviderCard(saved: ProviderSettings, onSave: (ProviderSettings) -> Unit) {
    val kind = saved.kind
    var url by remember(saved) { mutableStateOf(saved.baseUrl) }
    var key by remember(saved) { mutableStateOf(saved.apiKey) }
    var showKey by remember { mutableStateOf(false) }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(kind.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (isReady(saved)) Icon(Icons.Outlined.CheckCircle, "Ready", tint = MaterialTheme.colorScheme.primary)
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Base URL") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text(if (kind.keyRequired) "API key" else "API key (optional)") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, "Show key")
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                TextButton(onClick = { url = kind.defaultBaseUrl }) { Text("Default URL") }
                Button(
                    onClick = { onSave(ProviderSettings(kind, url, key)) },
                    enabled = url.isNotBlank() && (url != saved.baseUrl || key != saved.apiKey),
                ) { Text("Save") }
            }
        }
    }
}

/** One tool with a dropdown of access levels. [options] pairs a value (null = inherit) with its label. */
@Composable
fun ToolAccessRow(
    name: String,
    description: String,
    current: ToolAccess?,
    options: List<Pair<ToolAccess?, String>>,
    onChange: (ToolAccess?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(name.replace('_', ' '), style = MaterialTheme.typography.bodyMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text(options.firstOrNull { it.first == current }?.second ?: "Default")
                Icon(Icons.Filled.ArrowDropDown, null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { onChange(value); open = false })
                }
            }
        }
    }
}

@Composable
private fun UsageCard(vm: SettingsViewModel, state: SettingsState) {
    val all by vm.usageAll.collectAsState(initial = UsageTotal(0, 0, 0))
    val month by vm.usageMonth.collectAsState(initial = UsageTotal(0, 0, 0))
    val byModel by vm.usageByModel.collectAsState(initial = emptyList())
    val bySource by vm.usageByModelAndSource.collectAsState(initial = emptyList())
    val monthByModel by vm.usageMonthByModel.collectAsState(initial = emptyList())
    var confirmReset by remember { mutableStateOf(false) }
    var pricing by remember { mutableStateOf<String?>(null) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Token usage", style = MaterialTheme.typography.titleMedium)
            Row {
                Column(Modifier.weight(1f)) {
                    Text("This month", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(fmtTokens(month.tokensIn + month.tokensOut), style = MaterialTheme.typography.headlineSmall)
                    Text("${fmtTokens(month.tokensIn)} in · ${fmtTokens(month.tokensOut)} out", style = MaterialTheme.typography.labelSmall)
                }
                Column(Modifier.weight(1f)) {
                    Text("All time", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(fmtTokens(all.tokensIn + all.tokensOut), style = MaterialTheme.typography.headlineSmall)
                    Text("${all.turns} runs", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (byModel.isNotEmpty()) {
                Text("By model and type of use", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                byModel.forEach { m ->
                    val est = isEstimated(m.provider)
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text("${m.model}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${m.provider} · ${usageLine(m.tokensIn, m.tokensOut, est)} · ${m.turns} runs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!est) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val cost = costGbp(state.prices, m.model, m.tokensIn, m.tokensOut)
                                Text(
                                    cost?.let { "Cost so far £%.2f".format(it) } ?: "No price set",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { pricing = m.model }) { Text(if (cost == null) "Set price" else "Edit price") }
                            }
                        }
                        bySource.filter { it.provider == m.provider && it.model == m.model }
                            .sortedByDescending { it.tokensIn + it.tokensOut }
                            .forEach { u ->
                                Row(Modifier.padding(start = 12.dp, top = 2.dp)) {
                                    Text(sourceLabel(u.source), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    Text(
                                        "${if (est) "≈" else ""}${fmtTokens(u.tokensIn + u.tokensOut)} · ${u.turns}×",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                    }
                }
            }
            val monthCost = monthByModel.sumOf { costGbp(state.prices, it.model, it.tokensIn, it.tokensOut) ?: 0.0 }
            if (state.prices.isNotEmpty()) {
                Text(
                    "This month: £%.2f".format(monthCost) + (state.budget?.let { " of £%.2f budget".format(it) } ?: ""),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            BudgetRow(state, vm)
            Text(
                "Counts come from each provider's reply. ≈ marks estimates: Gemini Nano runs on the phone and doesn't report usage.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { confirmReset = true }, modifier = Modifier.align(Alignment.End)) { Text("Reset counters") }
        }
    }
    pricing?.let { model ->
        PriceDialog(model, state.prices[model], onSave = { i, o -> vm.setPrice(model, i, o); pricing = null }, onDismiss = { pricing = null })
    }
    if (confirmReset) {
        ConfirmDialog("Reset token counters?", "All usage totals go back to zero. Chats and files aren't affected.", "Reset",
            onConfirm = { vm.resetUsage(); confirmReset = false }, onDismiss = { confirmReset = false })
    }
}

@Composable
private fun PermissionRow(title: String, why: String, permission: String) {
    val context = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = check() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) Icon(Icons.Outlined.CheckCircle, "Allowed", tint = MaterialTheme.colorScheme.primary)
        else OutlinedButton(onClick = { launcher.launch(permission) }) { Text("Allow") }
    }
}

@Composable
private fun ScreenControlRows() {
    val context = LocalContext.current
    var screenOn by remember { mutableStateOf(com.asd.coworker.work.ScreenAgentService.isEnabled(context)) }
    var overlayOk by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    var bubble by remember { mutableStateOf(context.getSharedPreferences("app", 0).getBoolean("bubble", false)) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1500)
            screenOn = com.asd.coworker.work.ScreenAgentService.isEnabled(context)
            overlayOk = android.provider.Settings.canDrawOverlays(context)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Screen control")
            Text("Let the agent read the screen and tap, type and scroll in other apps (asks first by default)",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (screenOn) Icon(Icons.Outlined.CheckCircle, "On", tint = MaterialTheme.colorScheme.primary)
        else OutlinedButton(onClick = {
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Text("Turn on") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Floating bubble")
            Text("A bubble over every app: tap to ask about what's on screen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!overlayOk) {
            OutlinedButton(onClick = {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + context.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Allow") }
        } else {
            androidx.compose.material3.Switch(checked = bubble, onCheckedChange = {
                bubble = it
                context.getSharedPreferences("app", 0).edit().putBoolean("bubble", it).apply()
                if (it) com.asd.coworker.share.BubbleService.start(context) else com.asd.coworker.share.BubbleService.stop(context)
            })
        }
    }
}

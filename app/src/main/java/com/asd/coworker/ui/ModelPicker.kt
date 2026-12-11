package com.asd.coworker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asd.coworker.agent.ModelRoutes
import com.asd.coworker.ai.CatalogModel
import com.asd.coworker.ai.ModelCatalog
import com.asd.coworker.ai.TaskKind
import com.asd.coworker.ai.Tier
import com.asd.coworker.app
import com.asd.coworker.settings.JobModel
import kotlinx.coroutines.launch

private fun tierBrush(t: Tier) = when (t) {
    Tier.FREE -> Brand.palette[5]
    Tier.CHEAP -> Brand.palette[3]
    Tier.BALANCED -> Brand.palette[1]
    Tier.BEST -> Brand.palette[2]
}

/** The small pill under a chat's title: which model answers, and why. Tap to choose. */
@Composable
fun ModelChip(projectId: Long, modifier: Modifier = Modifier, forceOpen: Boolean = false, onClosed: () -> Unit = {}) {
    val context = LocalContext.current
    val routes by ModelRoutes.last.collectAsState()
    var choice by remember { mutableStateOf<JobModel?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(projectId, open) { choice = context.app.settings.chatChoice(projectId) }
    LaunchedEffect(forceOpen) { if (forceOpen) open = true }
    val route = routes[projectId]
    val label = when {
        choice != null -> ModelCatalog.find(choice!!.provider, choice!!.model)?.name ?: choice!!.model
        route != null -> "Auto · ${route.name}"
        else -> "Auto · free first"
    }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (choice == null) Brand.mintViolet else Brand.cool)
            .clickable { open = true }
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(androidx.compose.material.icons.Icons.Filled.ArrowDropDown, "Switch model", tint = Color.White, modifier = Modifier.size(16.dp))
    }
    if (open) ModelPickerDialog(projectId, route?.reason, onDismiss = { open = false; onClosed() })
}

@Composable
fun ModelPickerDialog(projectId: Long, lastReason: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var available by remember { mutableStateOf<List<CatalogModel>?>(null) }
    var choice by remember { mutableStateOf<JobModel?>(null) }
    LaunchedEffect(Unit) {
        choice = context.app.settings.chatChoice(projectId)
        available = runCatching { context.app.runner.router.available() }.getOrDefault(emptyList())
    }
    fun pick(m: JobModel?) = scope.launch {
        context.app.settings.setChatChoice(projectId, m)
        val name = m?.let { ModelCatalog.find(it.provider, it.model)?.name ?: it.model } ?: "Auto"
        android.widget.Toast.makeText(context, "Next replies in this chat use $name", android.widget.Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Switch model for this chat") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    ModelRow(
                        title = "✨ Auto (recommended)",
                        subtitle = "Starts free, then steps up only when the task needs it: phone actions, photos, writing or deep analysis. " +
                            "If a free model runs out, the next one takes over." + (lastReason?.let { "\nLast: $it" } ?: ""),
                        price = "Pay only when needed",
                        tier = null, selected = choice == null, enabled = true,
                    ) { pick(null) }
                }
                val avail = available.orEmpty()
                Tier.entries.forEach { tier ->
                    val inTier = ModelCatalog.models.filter { it.tier == tier }
                    item { Text(tier.emoji + " " + tier.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp)) }
                    items(inTier) { m ->
                        val ready = avail.firstOrNull { it.provider == m.provider && (it.id == m.id || m.id.isEmpty()) }
                        val id = ready?.id ?: m.id
                        ModelRow(
                            title = ready?.name ?: m.name,
                            subtitle = m.typeLabel + "\n" + m.bestFor + if (m.note.isNotBlank()) "\n${m.note}" else "",
                            price = m.priceLabel + if (!m.free) " · ≈%.2fp a message".format(m.pencePerTurn) else "",
                            tier = tier,
                            selected = choice?.provider == m.provider && choice?.model == id,
                            enabled = ready != null,
                            disabledText = if (available == null) "Checking…" else "Set up ${m.provider.label} in Settings to use this",
                        ) { pick(JobModel(m.provider, id)) }
                    }
                }
            }
        },
    )
}

@Composable
private fun ModelRow(
    title: String, subtitle: String, price: String, tier: Tier?, selected: Boolean, enabled: Boolean,
    disabledText: String = "", onClick: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Box(
                Modifier.size(10.dp).clip(RoundedCornerShape(50))
                    .background(if (tier == null) Brand.hero else tierBrush(tier))
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.outline)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (enabled) price else disabledText, style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
            if (selected) Icon(Icons.Filled.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Settings: Auto on or off, how far it may step up, and the cost guide. */
@Composable
fun ModelGuideCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(true) }
    var maxTier by remember { mutableStateOf(Tier.BALANCED) }
    var showGuide by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { auto = context.app.settings.autoModels(); maxTier = context.app.settings.autoMaxTier() }
    fun save() = scope.launch { context.app.settings.setAuto(auto, maxTier) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("✨ Auto model choice", style = MaterialTheme.typography.titleSmall)
                    Text("Free first, then the right model for each task. Any chat can pick its own model from the pill under its title.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(auto, onCheckedChange = { auto = it; save() })
            }
            Text("Step up to at most", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tier.entries.drop(1).forEach { t ->
                    FilterChip(selected = maxTier == t, onClick = { maxTier = t; save() }, label = { Text(t.label) })
                }
            }
            Text("How Auto decides", style = MaterialTheme.typography.labelLarge)
            TaskKind.entries.forEach { k ->
                val needs = when (k) {
                    TaskKind.CHAT -> "any free model, Nano included"
                    TaskKind.ACTION -> "a model that's reliable with tools (free Gemini, then Haiku)"
                    TaskKind.VISION -> "a model that can see photos"
                    TaskKind.WRITING -> "a cloud model (Nano's window is too small)"
                    TaskKind.DEEP -> "Balanced or better, e.g. Sonnet"
                }
                Text("• ${k.label}: $needs", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { showGuide = !showGuide }) { Text(if (showGuide) "Hide model costs" else "Show model costs and best uses") }
            if (showGuide) {
                ModelCatalog.models.forEach { m ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(RoundedCornerShape(50)).background(tierBrush(m.tier)))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(m.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(m.priceLabel + if (!m.free) " · ≈%.2fp a message".format(m.pencePerTurn) else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(m.bestFor, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text("List prices in US dollars, December 2026; they change often. A message ≈ 3,000 tokens in and 500 out.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

/** A drop-down row for a model: its id, then its type and what it's good for. */
@Composable
fun ModelOptionText(provider: com.asd.coworker.settings.ProviderKind, id: String) {
    val (type, use) = remember(provider, id) { ModelCatalog.describe(provider, id) }
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(ModelCatalog.find(provider, id)?.takeIf { it.id == id }?.name?.let { "$it  ·  $id" } ?: id, fontWeight = FontWeight.SemiBold)
        Text(type, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Text(use, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Model id box with a drop-down of suggested (and fetched) models, each showing type and use case. */
@Composable
fun ModelIdField(
    provider: com.asd.coworker.settings.ProviderKind,
    model: String,
    onChange: (String) -> Unit,
    label: String = "Model",
    fetched: List<String> = emptyList(),
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val options = remember(provider, fetched) {
        (ModelCatalog.forProvider(provider).map { it.id } + fetched).distinct()
    }
    Column(modifier) {
        Box {
            androidx.compose.material3.OutlinedTextField(
                value = model, onValueChange = onChange, label = { Text(label) }, singleLine = true,
                trailingIcon = {
                    if (options.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { open = true }) {
                        Icon(androidx.compose.material.icons.Icons.Filled.ArrowDropDown, "Choose model")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            androidx.compose.material3.DropdownMenu(open, { open = false }, Modifier.heightIn(max = 420.dp)) {
                options.forEach { id ->
                    androidx.compose.material3.DropdownMenuItem(text = { ModelOptionText(provider, id) }, onClick = { onChange(id); open = false })
                }
            }
        }
        if (model.isNotBlank()) {
            val (type, use) = remember(provider, model) { ModelCatalog.describe(provider, model) }
            Text("$type — $use", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp))
        }
    }
}

package com.asd.coworker.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asd.coworker.app
import com.asd.coworker.data.BrandPack
import com.asd.coworker.data.BrandStore
import com.asd.coworker.data.Exporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun hexColor(hex: String): Color = runCatching { Color(android.graphics.Color.parseColor(hex.trim())) }.getOrDefault(Color.Gray)

private val fonts = listOf("Aptos", "Calibri", "Arial", "Segoe UI", "Helvetica", "Verdana", "Roboto", "Montserrat", "Lato",
    "Open Sans", "Georgia", "Garamond", "Cambria", "Times New Roman")

private fun fontFamily(name: String) = if (listOf("georgia", "garamond", "cambria", "times").any { it in name.lowercase() }) FontFamily.Serif else FontFamily.SansSerif

/** Brand packs: list, default, edit with AI help, preview and test exports. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val brands by BrandStore.brands.collectAsState()
    var defaultId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<BrandPack?>(null) }
    LaunchedEffect(Unit) { BrandStore.load(context); defaultId = BrandStore.defaultId(context) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Brand packs") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { editing = BrandPack() }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New brand") })
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("A brand pack styles everything the AI makes: PDF, Word and web exports get your colours, fonts, logo and footer, " +
                    "and writing follows your tone of voice. Set a default, or pick one per project from its ⋮ menu.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (brands.isEmpty()) item {
                ElevatedCard(Modifier.fillMaxWidth().clickable { editing = BrandPack() }) {
                    Column(Modifier.padding(20.dp)) {
                        Text("✨ Create your first brand", style = MaterialTheme.typography.titleMedium)
                        Text("Describe it, add a logo or a website, and the AI suggests colours, fonts and a tone of voice.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            items(brands, key = { it.id }) { b ->
                BrandCard(b, isDefault = b.id == defaultId, onEdit = { editing = b }, onDefault = {
                    BrandStore.setDefault(context, if (b.id == defaultId) null else b.id); defaultId = BrandStore.defaultId(context)
                })
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }
    editing?.let { b -> BrandEditor(b, onDone = { editing = null; defaultId = BrandStore.defaultId(context) }) }
}

@Composable
private fun BrandCard(b: BrandPack, isDefault: Boolean, onEdit: () -> Unit, onDefault: () -> Unit) {
    val context = LocalContext.current
    val logo = remember(b.logo) { BrandStore.logoFile(context, b)?.let { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Column {
            Row(Modifier.fillMaxWidth().background(hexColor(b.primary)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp, fontFamily = fontFamily(b.headingFont))
                    if (b.tagline.isNotBlank()) Text(b.tagline, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
                logo?.let { Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White).padding(6.dp)) { Image(it, "Logo", Modifier.heightIn(max = 36.dp)) } }
            }
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(b.primary, b.secondary, b.accent, b.text).forEach { c ->
                    Box(Modifier.size(22.dp).clip(CircleShape).background(hexColor(c)).border(1.dp, Color.LightGray, CircleShape))
                    Spacer(Modifier.width(6.dp))
                }
                Text("${b.headingFont} / ${b.bodyFont}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onDefault) {
                    Icon(Icons.Filled.Star, null, Modifier.size(16.dp), tint = if (isDefault) Brand.Amber else Color.Gray)
                    Spacer(Modifier.width(4.dp)); Text(if (isDefault) "Default" else "Make default")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrandEditor(start: BrandPack, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var b by remember { mutableStateOf(start) }
    var describe by remember { mutableStateOf("") }
    var website by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var logoVersion by remember { mutableStateOf(0) }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            runCatching { BrandStore.importLogo(context, b.id, uri) }
                .onSuccess { name ->
                    b = b.copy(logo = name); logoVersion++
                    // Offer the logo's colours straight away.
                    val cols = withContext(Dispatchers.IO) { BrandStore.logoColours(File(BrandStore.dir(context), name)) }
                    if (cols.isNotEmpty() && start.logo == null) b = b.copy(primary = cols[0], secondary = cols.getOrElse(1) { b.secondary }, accent = cols.getOrElse(2) { b.accent })
                }
                .onFailure { Toast.makeText(context, "Couldn't use that image", Toast.LENGTH_SHORT).show() }
        }
    }
    fun aiBuild() {
        busy = "Designing your brand…"
        scope.launch {
            runCatching {
                val hints = buildString {
                    BrandStore.logoFile(context, b)?.let { f ->
                        val cols = withContext(Dispatchers.IO) { BrandStore.logoColours(f) }
                        if (cols.isNotEmpty()) append("Logo colours (most used first): ${cols.joinToString(", ")}\n")
                    }
                    if (website.isNotBlank()) append(runCatching { BrandStore.websiteHints(website) }
                        .getOrElse { "(Couldn't read the website: ${it.message})" })
                }
                BrandStore.buildWithAi(context.app, b, describe.ifBlank { "Refine this brand so it looks professional and consistent." }, hints)
            }.onSuccess { b = it }.onFailure { Toast.makeText(context, "AI couldn't design it: ${it.message}", Toast.LENGTH_LONG).show() }
            busy = null
        }
    }
    fun preview(format: String) {
        busy = "Making a sample…"
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val md = """
                        ## Summary
                        This is how documents look in the ${b.name} brand. Headings, tables and footers all follow the brand pack.
                        ## Key points
                        - Clear headings in the primary colour
                        - Sub-headings in the secondary colour
                        - Tables with branded header rows
                        | Item | Owner | Due |
                        |---|---|---|
                        | Agree scope | Alastair | 15 Jan |
                        | Design review | Architect | 22 Jan |
                        ## Next steps
                        1. Apply the brand to a project
                        2. Export notes as PDF, Word or web page
                    """.trimIndent()
                    val dir = File(context.cacheDir, "share").apply { mkdirs() }
                    val logo = BrandStore.logoFile(context, b)
                    val f = File(dir, "brand-sample.$format")
                    when (format) {
                        "pdf" -> Exporter.toPdf(md, "${b.name} sample", f, b, logo)
                        "docx" -> f.writeBytes(Exporter.toDocx(md, "${b.name} sample", b, logo))
                        else -> f.writeText(Exporter.toHtml(md, "${b.name} sample", b, logo))
                    }
                    f
                }
            }.onSuccess { Exporter.share(context, it, "${b.name} sample") }
                .onFailure { Toast.makeText(context, "Preview failed: ${it.message}", Toast.LENGTH_SHORT).show() }
            busy = null
        }
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (BrandStore.brands.value.any { it.id == b.id }) "Edit brand" else "New brand") },
        confirmButton = { Button(onClick = { BrandStore.save(context, b); onDone() }, enabled = b.name.isNotBlank()) { Text("Save") } },
        dismissButton = {
            Row {
                if (BrandStore.brands.value.any { it.id == b.id }) TextButton(onClick = { BrandStore.delete(context, b.id); onDone() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDone) { Text("Cancel") }
            }
        },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Live preview
                Surface(shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Color.LightGray), color = hexColor(b.background)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f)) {
                                Text(b.name.ifBlank { "Brand name" }, color = hexColor(b.primary), fontWeight = FontWeight.Bold, fontSize = 20.sp, fontFamily = fontFamily(b.headingFont))
                                if (b.tagline.isNotBlank()) Text(b.tagline, color = hexColor(b.secondary), fontSize = 12.sp)
                            }
                            val logo = remember(b.logo, logoVersion) { BrandStore.logoFile(context, b)?.let { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
                            logo?.let { Image(it, "Logo", Modifier.heightIn(max = 40.dp)) }
                        }
                        Box(Modifier.padding(vertical = 6.dp).width(48.dp).height(3.dp).background(hexColor(b.accent)))
                        Text("Heading", color = hexColor(b.secondary), fontWeight = FontWeight.SemiBold, fontFamily = fontFamily(b.headingFont))
                        Text("Body text in ${b.bodyFont}. ${b.voice.take(90)}", color = hexColor(b.text), fontSize = 12.sp, fontFamily = fontFamily(b.bodyFont))
                    }
                }
                // AI builder
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("✨ Build with AI", fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(describe, { describe = it }, label = { Text("Describe the brand") },
                            placeholder = { Text("e.g. Calm, expert IT consultancy for manufacturers; trustworthy, modern") },
                            minLines = 2, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(website, { website = it }, label = { Text("Website to learn from (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { aiBuild() }, enabled = busy == null) { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Design it") }
                            OutlinedButton(onClick = { pickLogo.launch("image/*") }) { Text(if (b.logo == null) "Add logo" else "Change logo") }
                        }
                        busy?.let { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) } }
                    }
                }
                OutlinedTextField(b.name, { b = b.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(b.tagline, { b = b.copy(tagline = it) }, label = { Text("Tagline") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Colours", style = MaterialTheme.typography.labelLarge)
                ColourField("Primary (headings)", b.primary) { b = b.copy(primary = it) }
                ColourField("Secondary (sub-headings)", b.secondary) { b = b.copy(secondary = it) }
                ColourField("Accent (highlights)", b.accent) { b = b.copy(accent = it) }
                ColourField("Text", b.text) { b = b.copy(text = it) }
                ColourField("Background", b.background) { b = b.copy(background = it) }
                contrastNote(b)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                FontPicker("Heading font", b.headingFont) { b = b.copy(headingFont = it) }
                FontPicker("Body font", b.bodyFont) { b = b.copy(bodyFont = it) }
                OutlinedTextField(b.voice, { b = b.copy(voice = it) }, label = { Text("Tone of voice") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(b.rules, { b = b.copy(rules = it) }, label = { Text("Brand rules (do's and don'ts)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(b.footer, { b = b.copy(footer = it) }, label = { Text("Document footer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Try it", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { preview("pdf") }, enabled = busy == null) { Text("Sample PDF") }
                    OutlinedButton(onClick = { preview("docx") }, enabled = busy == null) { Text("Sample Word") }
                    OutlinedButton(onClick = { preview("html") }, enabled = busy == null) { Text("Sample web page") }
                }
            }
        },
    )
}

private fun luminance(hex: String): Double {
    val c = runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0)
    fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
    return 0.2126 * ch(android.graphics.Color.red(c)) + 0.7152 * ch(android.graphics.Color.green(c)) + 0.0722 * ch(android.graphics.Color.blue(c))
}

private fun contrastNote(b: BrandPack): String? {
    val l1 = luminance(b.text); val l2 = luminance(b.background)
    val ratio = (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    return if (ratio < 4.5) "Text on background contrast is %.1f:1, below 4.5:1, so it may be hard to read.".format(ratio) else null
}

private val presets = listOf("#0F1B2D", "#1F3A93", "#4F7BFF", "#7C5CFF", "#0E7C66", "#3DDC97", "#E4572E", "#F2A541", "#C0392B", "#2D3436", "#FFFFFF")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColourField(label: String, value: String, onChange: (String) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(hexColor(value)).border(1.dp, Color.LightGray, CircleShape))
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(value, { onChange(it) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        FlowRow(Modifier.padding(start = 36.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            presets.forEach { p ->
                Box(Modifier.size(18.dp).clip(CircleShape).background(hexColor(p)).border(1.dp, Color.LightGray, CircleShape).clickable { onChange(p) })
            }
        }
    }
}

@Composable
private fun FontPicker(label: String, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: $value", Modifier.weight(1f), fontFamily = fontFamily(value)); Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(open, { open = false }) {
            fonts.forEach { f -> DropdownMenuItem(text = { Text(f, fontFamily = fontFamily(f)) }, onClick = { onChange(f); open = false }) }
        }
    }
}

/** Chat/project ⋮ menu: choose which brand this project's outputs use. */
@Composable
fun ProjectBrandDialog(projectId: Long, onDismiss: () -> Unit, onManage: () -> Unit) {
    val context = LocalContext.current
    val brands = remember { BrandStore.load(context) }
    val current = remember { BrandStore.projectChoice(context, projectId) }
    fun pick(id: String?) { BrandStore.setProjectChoice(context, projectId, id); onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Brand for this project") },
        confirmButton = { TextButton(onClick = onManage) { Text("Manage brands") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val defName = BrandStore.defaultId(context)?.let { id -> brands.firstOrNull { it.id == id }?.name }
                TextButton(onClick = { pick(null) }) { Text((if (current == null) "✓ " else "") + "Default" + (defName?.let { " ($it)" } ?: " (none set)")) }
                TextButton(onClick = { pick("none") }) { Text((if (current == "none") "✓ " else "") + "No brand") }
                brands.forEach { b ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { pick(b.id) }.padding(8.dp)) {
                        Box(Modifier.size(16.dp).clip(CircleShape).background(hexColor(b.primary)))
                        Spacer(Modifier.width(8.dp))
                        Text((if (current == b.id) "✓ " else "") + b.name)
                    }
                }
            }
        },
    )
}

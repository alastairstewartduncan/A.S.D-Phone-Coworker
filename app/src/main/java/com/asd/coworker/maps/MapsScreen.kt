package com.asd.coworker.maps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.asd.coworker.ai.Http
import com.asd.coworker.app
import com.asd.coworker.data.Project
import com.asd.coworker.work.RouteService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.Request
import org.osmdroid.config.Configuration
import org.osmdroid.mapsforge.MapsForgeTileProvider
import org.osmdroid.mapsforge.MapsForgeTileSource
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.views.overlay.compass.InternalCompassOrientationProvider
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.net.URLEncoder

data class Place(val name: String, val lat: Double, val lon: Double, val kind: String, val stars: String?, val website: String?, val phone: String?)

private var forgeReady = false

private fun setTiles(context: Context, map: MapView, offline: Boolean): Boolean {
    val files = OfflineMaps.downloaded(context)
    if (offline && files.isNotEmpty()) {
        if (!forgeReady) { MapsForgeTileSource.createInstance(context.applicationContext as android.app.Application); forgeReady = true }
        val source = MapsForgeTileSource.createFromFiles(files.toTypedArray())
        map.setTileProvider(MapsForgeTileProvider(SimpleRegisterReceiver(context), source, null))
        map.invalidate()
        return true
    }
    map.setTileProvider(MapTileProviderBasic(context, TileSourceFactory.MAPNIK))
    map.invalidate()
    return false
}

/** Finds a place by name (needs signal). */
private suspend fun geocode(query: String): Place? = withContext(Dispatchers.IO) {
    val url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" + URLEncoder.encode(query, "UTF-8")
    val req = Request.Builder().url(url).header("User-Agent", "ASD-Coworker/1.0 (Android)").build()
    Http.client.newCall(req).execute().use { r ->
        val arr = Http.json.parseToJsonElement(r.body?.string().orEmpty()) as? JsonArray ?: return@use null
        val o = arr.firstOrNull()?.jsonObject ?: return@use null
        Place(
            (o["display_name"] as? JsonPrimitive)?.contentOrNull?.substringBefore(",") ?: query,
            (o["lat"] as JsonPrimitive).content.toDouble(), (o["lon"] as JsonPrimitive).content.toDouble(), "place", null, null, null,
        )
    }
}

/** Hotels, guest houses and hostels near a point, from OpenStreetMap (needs signal). */
suspend fun hotelsNear(lat: Double, lon: Double, radiusM: Int = 2_500): List<Place> = withContext(Dispatchers.IO) {
    val q = """[out:json][timeout:25];nwr["tourism"~"^(hotel|guest_house|hostel|apartment|motel)$"](around:$radiusM,$lat,$lon);out center 60;"""
    val req = Request.Builder().url("https://overpass-api.de/api/interpreter")
        .header("User-Agent", "ASD-Coworker/1.0 (Android)")
        .post(FormBody.Builder().add("data", q).build()).build()
    Http.client.newCall(req).execute().use { r ->
        val root = Http.json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
        root["elements"]?.jsonArray?.mapNotNull { el ->
            val o = el.jsonObject
            val tags = o["tags"] as? JsonObject ?: return@mapNotNull null
            fun tag(k: String) = (tags[k] as? JsonPrimitive)?.contentOrNull
            val name = tag("name") ?: return@mapNotNull null
            val center = o["center"] as? JsonObject
            val la = (o["lat"] as? JsonPrimitive)?.doubleOrNull ?: (center?.get("lat") as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val lo = (o["lon"] as? JsonPrimitive)?.doubleOrNull ?: (center?.get("lon") as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            Place(name, la, lo, tag("tourism") ?: "hotel", tag("stars"), tag("website") ?: tag("contact:website"), tag("phone") ?: tag("contact:phone"))
        }.orEmpty()
    }
}

private suspend fun travelProject(context: Context): Long {
    val app = context.app
    return app.db.projects().all().firstOrNull { it.name == "Travel" }?.id
        ?: app.db.projects().insert(Project(name = "Travel", instructions = "Trips, routes, bookings and travel plans."))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val route by RouteService.state.collectAsState()
    var offline by remember { mutableStateOf(OfflineMaps.downloaded(context).isNotEmpty()) }
    var usingOffline by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(OfflineMaps.downloaded(context).isEmpty()) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Place?>(null) }
    var hasLocation by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        hasLocation = res[Manifest.permission.ACCESS_FINE_LOCATION] == true || res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }
    LaunchedEffect(Unit) {
        if (!hasLocation) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    val map = remember {
        Configuration.getInstance().apply {
            load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = context.packageName
            osmdroidBasePath = java.io.File(context.getExternalFilesDir(null), "osmdroid").apply { mkdirs() }
            osmdroidTileCache = java.io.File(osmdroidBasePath, "tiles").apply { mkdirs() }
        }
        MapView(context).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            controller.setZoom(13.0)
            controller.setCenter(GeoPoint(53.80, -2.66)) // Preston until GPS has a fix
            overlays.add(RotationGestureOverlay(this).apply { isEnabled = true })
            overlays.add(ScaleBarOverlay(this).apply { setAlignBottom(true); setScaleBarOffset(40, 40) })
            overlays.add(CompassOverlay(context, InternalCompassOrientationProvider(context), this).apply { enableCompass() })
        }
    }
    val me = remember { MyLocationNewOverlay(GpsMyLocationProvider(context), map) }
    val track = remember { Polyline(map).apply { outlinePaint.color = AColor.parseColor("#7C5CFF"); outlinePaint.strokeWidth = 12f } }
    LaunchedEffect(hasLocation) {
        if (hasLocation && me !in map.overlays) {
            me.enableMyLocation()
            me.runOnFirstFix { map.post { me.myLocation?.let { map.controller.animateTo(it); map.controller.setZoom(15.0) } } }
            map.overlays.add(me)
        }
    }
    LaunchedEffect(offline, showDownloads) { usingOffline = setTiles(context, map, offline) }
    LaunchedEffect(route.points.size) {
        if (track !in map.overlays) map.overlays.add(0, track)
        track.setPoints(route.points.map { GeoPoint(it.lat, it.lng) })
        map.invalidate()
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> { map.onResume(); if (hasLocation) me.enableMyLocation() }
                Lifecycle.Event.ON_PAUSE -> { map.onPause(); me.disableMyLocation() }
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); me.disableMyLocation(); map.onDetach() }
    }

    fun showPlaces(places: List<Place>) {
        map.overlays.removeAll { it is Marker }
        places.forEach { p ->
            map.overlays.add(Marker(map).apply {
                position = GeoPoint(p.lat, p.lon)
                title = p.name
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                setOnMarkerClickListener { _, _ -> selected = p; true }
            })
        }
        map.invalidate()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Maps")
                        Text(if (usingOffline) "Offline map · works with no signal" else "Online map",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = { showDownloads = true }) { Icon(Icons.Outlined.CloudDownload, "Offline maps") } },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(onClick = {
                    if (!hasLocation) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
                    else { me.enableFollowLocation(); me.myLocation?.let { map.controller.animateTo(it) } }
                }) { Icon(Icons.Filled.MyLocation, "My location") }
                FloatingActionButton(onClick = {
                    if (route.recording) RouteService.stop(context)
                    else if (!hasLocation) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
                    else scope.launch { RouteService.start(context, travelProject(context), "Walk") }
                }, containerColor = if (route.recording) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer) {
                    Icon(if (route.recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, if (route.recording) "Stop recording" else "Record route")
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            AndroidView({ map }, Modifier.fillMaxSize())
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ElevatedCard(shape = RoundedCornerShape(28.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
                        Icon(Icons.Outlined.Search, null)
                        OutlinedTextField(query, { query = it }, placeholder = { Text("Search a place (needs signal)") }, singleLine = true,
                            modifier = Modifier.weight(1f).padding(4.dp))
                        TextButton(onClick = {
                            val q = query.trim(); if (q.isEmpty()) return@TextButton
                            busy = "Searching…"
                            scope.launch {
                                runCatching { geocode(q) }.getOrNull()?.let { p ->
                                    me.disableFollowLocation(); map.controller.animateTo(GeoPoint(p.lat, p.lon)); map.controller.setZoom(15.0)
                                    showPlaces(listOf(p)); selected = p
                                } ?: Toast.makeText(context, "Couldn't find that (are you online?)", Toast.LENGTH_SHORT).show()
                                busy = null
                            }
                        }) { Text("Go") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(offline, { offline = !offline }, label = { Text("Offline map") })
                    FilterChip(false, {
                        busy = "Finding hotels…"
                        val c = map.mapCenter
                        scope.launch {
                            val list = runCatching { hotelsNear(c.latitude, c.longitude) }.getOrDefault(emptyList())
                            showPlaces(list); busy = null
                            Toast.makeText(context, if (list.isEmpty()) "No hotels found here (needs signal)" else "${list.size} places to stay", Toast.LENGTH_SHORT).show()
                        }
                    }, label = { Text("Hotels here") }, leadingIcon = { Icon(Icons.Outlined.Hotel, null, Modifier.size(16.dp)) })
                }
                if (route.recording) ElevatedCard {
                    Text("● Recording · ${RouteService.summary(route)}", Modifier.padding(10.dp), color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold)
                }
                busy?.let { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text(it) } }
            }
            selected?.let { p ->
                ElevatedCard(Modifier.align(Alignment.BottomStart).padding(12.dp).fillMaxWidth(0.8f)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(p.kind.replace('_', ' ').replaceFirstChar { it.uppercase() }, p.stars?.let { "$it★" }, p.phone).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${p.lat},${p.lon}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) { Text("Directions") }
                            if (p.kind != "place") OutlinedButton(onClick = {
                                val url = p.website ?: ("https://www.booking.com/searchresults.html?ss=" + URLEncoder.encode(p.name, "UTF-8"))
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) { Text(if (p.website != null) "Website" else "Book") }
                            TextButton(onClick = { selected = null }) { Text("Close") }
                        }
                    }
                }
            }
        }
    }

    if (showDownloads) DownloadsDialog(onDismiss = { showDownloads = false; offline = OfflineMaps.downloaded(context).isNotEmpty() || offline })
}

@Composable
private fun DownloadsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var mobileData by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val have = remember(tick) { OfflineMaps.downloaded(context).map { it.name }.toSet() }
    val active = remember(tick) { OfflineMaps.activeDownloads(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Offline maps") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("Download a region once and the map, your GPS position and route recording all work with no signal. " +
                        "Maps © OpenStreetMap contributors, via mapsforge.org.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Allow mobile data", Modifier.weight(1f))
                        Switch(mobileData, { mobileData = it })
                    }
                }
                items(OfflineMaps.regions) { r ->
                    val progress = active[r.fileName]
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.name, fontWeight = FontWeight.SemiBold)
                                Text("${r.group} · ${r.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                            }
                            when {
                                progress != null -> TextButton(onClick = { OfflineMaps.cancel(context, r.fileName); tick++ }) { Text("Cancel") }
                                r.fileName in have -> TextButton(onClick = {
                                    OfflineMaps.delete(context, java.io.File(OfflineMaps.dir(context), r.fileName)); tick++
                                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                                else -> Button(onClick = {
                                    OfflineMaps.download(context, r, mobileData); tick++
                                    Toast.makeText(context, if (mobileData) "Downloading ${r.name}" else "Downloading ${r.name} on Wi-Fi", Toast.LENGTH_SHORT).show()
                                }) { Text("Get") }
                            }
                        }
                    }
                }
            }
        },
    )
}

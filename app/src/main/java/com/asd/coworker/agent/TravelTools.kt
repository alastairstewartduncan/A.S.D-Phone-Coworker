package com.asd.coworker.agent

import android.content.Intent
import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.Http
import com.asd.coworker.maps.OfflineMaps
import com.asd.coworker.maps.hotelsNear
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.net.URLEncoder
import java.time.LocalDate

/** Names of the travel data keys kept in Settings. */
object TravelKeys {
    const val TOMTOM = "tomtom"
    const val AERODATABOX = "aerodatabox"
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull
private fun JsonObject.path(vararg keys: String): JsonElement? = keys.fold(this as JsonElement?) { e, k -> e.obj()?.get(k) }

private suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement = withContext(Dispatchers.IO) {
    val req = Request.Builder().url(url).header("User-Agent", "ASD-Coworker/1.0 (Android)")
        .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
    Http.client.newCall(req).execute().use { r ->
        val body = r.body?.string().orEmpty()
        if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}: ${body.take(160)}")
        Http.json.parseToJsonElement(body)
    }
}

/** Turns a place name (or "lat,lon") into coordinates via OpenStreetMap. */
suspend fun geocodePlace(q: String): Triple<Double, Double, String>? {
    Regex("""^\s*(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)\s*$""").find(q)?.let { m ->
        return Triple(m.groupValues[1].toDouble(), m.groupValues[2].toDouble(), q)
    }
    val arr = getJson("https://nominatim.openstreetmap.org/search?format=json&limit=1&q=${enc(q)}") as? JsonArray ?: return null
    val o = arr.firstOrNull().obj() ?: return null
    return Triple(o["lat"].str()!!.toDouble(), o["lon"].str()!!.toDouble(), o["display_name"].str()?.substringBefore(",") ?: q)
}

private fun mins(sec: Int) = if (sec >= 3600) "${sec / 3600} h ${sec / 60 % 60} min" else "${sec / 60} min"

fun travelTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "road_journey",
        "Drive time between two places with live traffic: delay, distance and arrival time. Use for 'how long to drive', roads and traffic.",
        schema("from" to "Start (place, postcode or 'here')", "to" to "Destination", required = listOf("to")),
    ) { args ->
        val to = geocodePlace(args.arg("to")) ?: return@tool "Couldn't find ${args.arg("to")}."
        val fromText = args.optArg("from")?.takeIf { !it.equals("here", true) && it.isNotBlank() }
        val from = if (fromText != null) geocodePlace(fromText) ?: return@tool "Couldn't find $fromText." else {
            val loc = runCatching { currentLocation(app) }.getOrNull() ?: return@tool "I need your location (or say where you're starting from)."
            Triple(loc.latitude, loc.longitude, "your location")
        }
        val link = "https://www.google.com/maps/dir/?api=1&origin=${from.first},${from.second}&destination=${to.first},${to.second}&travelmode=driving"
        val key = app.settings.secret(TravelKeys.TOMTOM)
        if (key.isNotBlank()) {
            val url = "https://api.tomtom.com/routing/1/calculateRoute/${from.first},${from.second}:${to.first},${to.second}/json" +
                "?key=$key&traffic=true&travelMode=car&computeTravelTimeFor=all&sectionType=traffic"
            val route = getJson(url).obj()?.get("routes")?.jsonArray?.firstOrNull().obj() ?: return@tool "No route found. $link"
            val sum = route["summary"].obj()!!
            val time = sum["travelTimeInSeconds"].str()!!.toInt()
            val delay = sum["trafficDelayInSeconds"].str()?.toIntOrNull() ?: 0
            val noTraffic = sum["noTrafficTravelTimeInSeconds"].str()?.toIntOrNull()
            val km = (sum["lengthInMeters"].str()?.toIntOrNull() ?: 0) / 1000.0
            val arrive = sum["arrivalTime"].str()?.substringAfter('T')?.take(5)
            val jams = route["sections"]?.jsonArray?.mapNotNull { s ->
                val o = s.obj() ?: return@mapNotNull null
                if (o["sectionType"].str() != "TRAFFIC") return@mapNotNull null
                val d = o["effectiveSpeedInKmh"].str()
                val cat = o["simpleCategory"].str() ?: "JAM"
                val delaySec = o["delayInSeconds"].str()?.toIntOrNull() ?: 0
                "$cat${if (delaySec > 0) " +${mins(delaySec)}" else ""}${d?.let { " ($it km/h)" } ?: ""}"
            }.orEmpty()
            buildString {
                append("${from.third} → ${to.third}: ${mins(time)} by car with traffic (%.0f miles)".format(km * 0.621))
                if (delay > 60) append(", including ${mins(delay)} of traffic delay") else append(", traffic is light")
                noTraffic?.let { append("; ${mins(it)} with clear roads") }
                arrive?.let { append(". Arrive about $it") }
                append(".")
                if (jams.isNotEmpty()) append("\nHold-ups: ${jams.take(6).joinToString("; ")}.")
                append("\nNavigate: $link")
            }
        } else {
            val url = "https://router.project-osrm.org/route/v1/driving/${from.second},${from.first};${to.second},${to.first}?overview=false"
            val r = getJson(url).obj()?.get("routes")?.jsonArray?.firstOrNull().obj() ?: return@tool "No route found. $link"
            val sec = r["duration"].str()!!.toDouble().toInt()
            val km = r["distance"].str()!!.toDouble() / 1000
            "${from.third} → ${to.third}: about ${mins(sec)} by car on clear roads (%.0f miles). No live traffic: add a free TomTom key in Settings → Travel for jams and delays.\nNavigate (Google Maps shows traffic): $link".format(km * 0.621)
        }
    },
    tool(
        "flight_status",
        "Live status of a flight by number (e.g. BA1442, EZY1907): times, delay, terminal, gate, baggage belt and where the plane is.",
        schema("flight" to "Flight number", "date" to "Date yyyy-mm-dd (default today)", required = listOf("flight")),
    ) { args ->
        val flight = args.arg("flight").replace(" ", "").uppercase()
        val date = args.optArg("date")?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: LocalDate.now().toString()
        val track = "https://www.flightradar24.com/data/flights/${flight.lowercase()}"
        val key = app.settings.secret(TravelKeys.AERODATABOX)
        if (key.isBlank()) return@tool "Live flight data needs a free AeroDataBox key (Settings → Travel). Meanwhile, track it here: $track"
        val arr = getJson(
            "https://aerodatabox.p.rapidapi.com/flights/number/$flight/$date?withAircraftImage=false&withLocation=true",
            mapOf("X-RapidAPI-Key" to key, "X-RapidAPI-Host" to "aerodatabox.p.rapidapi.com"),
        ) as? JsonArray
        if (arr.isNullOrEmpty()) return@tool "No flight $flight found on $date. $track"
        arr.take(2).joinToString("\n\n") { el ->
            val f = el.jsonObject
            fun end(side: String): String {
                val e = f[side].obj() ?: return "?"
                val ap = e["airport"].obj()
                val sched = e.path("scheduledTime", "local").str()?.substring(11, 16)
                val revised = (e.path("revisedTime", "local") ?: e.path("predictedTime", "local")).str()?.substring(11, 16)
                val actual = (e.path("runwayTime", "local")).str()?.substring(11, 16)
                return buildString {
                    append("${ap?.get("name").str() ?: ap?.get("iata").str()} (${ap?.get("iata").str()})")
                    sched?.let { append(" scheduled $it") }
                    if (revised != null && revised != sched) append(", now $revised")
                    actual?.let { append(", actual $it") }
                    e["terminal"].str()?.let { append(", terminal $it") }
                    e["gate"].str()?.let { append(", gate $it") }
                    e["checkInDesk"].str()?.let { append(", check-in $it") }
                    e["baggageBelt"].str()?.let { append(", baggage belt $it") }
                }
            }
            val loc = f["location"].obj()
            buildString {
                append("✈️ ${f.path("airline", "name").str() ?: ""} $flight — ${f["status"].str() ?: "Unknown"}\n")
                append("From: ${end("departure")}\nTo: ${end("arrival")}")
                f.path("aircraft", "model").str()?.let { append("\nAircraft: $it") }
                if (loc != null) {
                    val alt = loc.path("altitude", "feet").str()
                    val spd = loc.path("groundSpeed", "kt").str()
                    append("\nNow at ${loc["lat"].str()}, ${loc["lon"].str()}${alt?.let { ", $it ft" } ?: ""}${spd?.let { ", $it knots" } ?: ""}")
                }
                append("\nLive map: $track")
            }
        }
    },
    tool(
        "train_times",
        "UK trains between two stations: links to live departures with platforms, delays and cancellations. Use station CRS codes, e.g. PRE Preston, EUS London Euston, MAN Manchester Piccadilly.",
        schema("from" to "From station CRS code", "to" to "To station CRS code (optional)", required = listOf("from")),
    ) { args ->
        val from = args.arg("from").trim().uppercase().take(3)
        val to = args.optArg("to")?.trim()?.uppercase()?.take(3)?.takeIf { it.length == 3 }
        val nr = "https://www.nationalrail.co.uk/live-trains/departures/$from" + (to?.let { "/$it" } ?: "")
        val rtt = "https://www.realtimetrains.co.uk/search/simple/gb-nr:$from" + (to?.let { "/to/gb-nr:$it" } ?: "")
        "Live departures from $from${to?.let { " to $it" } ?: ""} (platforms, delays, cancellations):\n• National Rail: $nr\n• Realtime Trains: $rtt\n" +
            "Open one with open_url to show the board."
    },
    tool(
        "hotels_near",
        "Hotels, guest houses and hostels near a place, from OpenStreetMap, with star ratings, websites and booking links.",
        schema("place" to "Town, address, postcode, landmark or 'here'", required = listOf("place")),
    ) { args ->
        val q = args.arg("place")
        val (lat, lon, name) = if (q.equals("here", true)) {
            val l = currentLocation(app) ?: return@tool "I need your location."
            Triple(l.latitude, l.longitude, "you")
        } else geocodePlace(q) ?: return@tool "Couldn't find $q."
        val list = hotelsNear(lat, lon)
        if (list.isEmpty()) return@tool "No hotels found within 2.5 km of $name in OpenStreetMap. Try: https://www.booking.com/searchresults.html?ss=${enc(q)}"
        "Places to stay near $name (${list.size}):\n" + list.take(15).joinToString("\n") { p ->
            "• ${p.name}${p.stars?.let { " ($it★)" } ?: ""} — ${p.kind.replace('_', ' ')}${p.website?.let { " · $it" } ?: ""}"
        } + "\nCompare prices: https://www.booking.com/searchresults.html?ss=${enc(q)} · Map: open the Maps screen and tap Hotels here."
    },
    tool(
        "offline_maps_status",
        "Which offline map regions are downloaded on the phone (for travelling with no signal).",
        schema(),
    ) {
        val have = OfflineMaps.downloaded(app).map { OfflineMaps.label(it.name) }
        val active = OfflineMaps.activeDownloads(app).map { (f, p) -> "${OfflineMaps.label(f)} ${(p * 100).toInt()}%" }
        buildString {
            append(if (have.isEmpty()) "No offline maps yet." else "Offline maps: ${have.joinToString(", ")}.")
            if (active.isNotEmpty()) append(" Downloading: ${active.joinToString(", ")}.")
            append(" Add regions from Home → Maps → download icon.")
        }
    },
    tool(
        "open_maps",
        "Open the app's Maps screen (offline maps, GPS position, route recording, hotels).",
        schema(),
    ) {
        app.startActivity(Intent(app, com.asd.coworker.MainActivity::class.java)
            .putExtra("open_maps", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        "Opened Maps."
    },
)

/** The phone's current GPS position, or null without permission or a fix. */
@android.annotation.SuppressLint("MissingPermission")
suspend fun currentLocation(app: CoworkerApp): android.location.Location? {
    if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.ACCESS_FINE_LOCATION) !=
        android.content.pm.PackageManager.PERMISSION_GRANTED &&
        androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.ACCESS_COARSE_LOCATION) !=
        android.content.pm.PackageManager.PERMISSION_GRANTED
    ) return null
    return kotlinx.coroutines.withTimeoutOrNull(15_000) {
        kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
            com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(app)
                .getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { if (cont.isActive) cont.resumeWith(Result.success(it)) }
                .addOnFailureListener { if (cont.isActive) cont.resumeWith(Result.success(null)) }
        }
    }
}

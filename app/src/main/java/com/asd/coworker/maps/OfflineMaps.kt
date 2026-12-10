package com.asd.coworker.maps

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File

/** A downloadable offline map region (Mapsforge vector maps from OpenStreetMap data). */
data class MapRegion(val name: String, val group: String, val path: String, val size: String) {
    val fileName get() = path.substringAfterLast('/')
    val url get() = "https://download.mapsforge.org/maps/v5/$path"
}

/**
 * Offline maps: whole regions downloaded once (on Wi-Fi), then the map, your GPS position and
 * recorded routes all work with no signal. Downloads are proper map files, not scraped tiles.
 */
object OfflineMaps {
    val regions = listOf(
        MapRegion("Wales", "UK & Ireland", "europe/united-kingdom/wales.map", "111 MB"),
        MapRegion("Scotland", "UK & Ireland", "europe/united-kingdom/scotland.map", "276 MB"),
        MapRegion("England", "UK & Ireland", "europe/united-kingdom/england.map", "1.1 GB"),
        MapRegion("Ireland & Northern Ireland", "UK & Ireland", "europe/ireland-and-northern-ireland.map", "323 MB"),
        MapRegion("Great Britain (all)", "UK & Ireland", "europe/great-britain.map", "1.5 GB"),
        MapRegion("Andalucía (Nerja, Málaga, Seville)", "Spain", "europe/spain/andalucia.map", "172 MB"),
        MapRegion("Balearic Islands", "Spain", "europe/spain/islas-baleares.map", "38 MB"),
        MapRegion("Valencia & Costa Blanca", "Spain", "europe/spain/valencia.map", "111 MB"),
        MapRegion("Catalonia (Barcelona)", "Spain", "europe/spain/cataluna.map", "203 MB"),
        MapRegion("Madrid", "Spain", "europe/spain/madrid.map", "62 MB"),
        MapRegion("Murcia", "Spain", "europe/spain/murcia.map", "27 MB"),
        MapRegion("Galicia", "Spain", "europe/spain/galicia.map", "83 MB"),
        MapRegion("Spain (all)", "Spain", "europe/spain.map", "1.1 GB"),
        MapRegion("Portugal", "Europe", "europe/portugal.map", "365 MB"),
        MapRegion("Italy", "Europe", "europe/italy.map", "1.6 GB"),
        MapRegion("France", "Europe", "europe/france.map", "3.3 GB"),
        MapRegion("Germany", "Europe", "europe/germany.map", "3.0 GB"),
    )

    fun dir(context: Context): File = File(context.getExternalFilesDir(null), "maps").apply { mkdirs() }

    private fun prefs(context: Context) = context.getSharedPreferences("offline_maps", Context.MODE_PRIVATE)

    /** Map files that have finished downloading. */
    fun downloaded(context: Context): List<File> {
        val active = activeDownloads(context).keys
        return dir(context).listFiles { f -> f.extension == "map" && f.length() > 0 && f.name !in active }?.sortedBy { it.name }.orEmpty()
    }

    /** file name -> progress 0..1, for downloads still running. */
    fun activeDownloads(context: Context): Map<String, Float> {
        val dm = context.getSystemService(DownloadManager::class.java)
        val out = mutableMapOf<String, Float>()
        prefs(context).all.forEach { (name, id) ->
            val downloadId = (id as? Long) ?: return@forEach
            dm.query(DownloadManager.Query().setFilterById(downloadId))?.use { c ->
                if (!c.moveToFirst()) { prefs(context).edit().remove(name).apply(); return@use }
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> prefs(context).edit().remove(name).apply()
                    DownloadManager.STATUS_FAILED -> {
                        prefs(context).edit().remove(name).apply()
                        File(dir(context), name).delete()
                    }
                    else -> {
                        val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        out[name] = if (total > 0) done.toFloat() / total else 0f
                    }
                }
            }
        }
        return out
    }

    /** Starts downloading a region. Wi-Fi only unless [allowMobileData]. */
    fun download(context: Context, region: MapRegion, allowMobileData: Boolean = false) {
        val target = File(dir(context), region.fileName)
        if (target.exists()) target.delete()
        val request = DownloadManager.Request(Uri.parse(region.url))
            .setTitle("Offline map: ${region.name}")
            .setDescription("${region.size} · A.S.D Coworker")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(target))
            .setAllowedOverMetered(allowMobileData)
            .setAllowedOverRoaming(false)
        val id = context.getSystemService(DownloadManager::class.java).enqueue(request)
        prefs(context).edit().putLong(region.fileName, id).apply()
    }

    fun cancel(context: Context, fileName: String) {
        (prefs(context).all[fileName] as? Long)?.let { context.getSystemService(DownloadManager::class.java).remove(it) }
        prefs(context).edit().remove(fileName).apply()
        File(dir(context), fileName).delete()
    }

    fun delete(context: Context, file: File) { file.delete() }

    fun label(fileName: String) = regions.firstOrNull { it.fileName == fileName }?.name
        ?: fileName.removeSuffix(".map").replace('-', ' ').replaceFirstChar { it.uppercase() }
}

package com.geofield.maps.osm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.geofield.maps.geopdf.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

enum class OsmBasemapStyle(
    val id: String,
    val label: String,
    val attribution: String,
    val maxZoom: Int
) {
    OSM_STANDARD("osm", "OSM", "© OpenStreetMap", 19),
    TOPO("topo", "Topo", "© OpenTopoMap", 17),
    SATELLITE("sat", "Satelit", "© Esri World Imagery", 18);

    fun tileUrl(z: Int, x: Int, y: Int): String = when (this) {
        OSM_STANDARD -> "https://tile.openstreetmap.org/$z/$x/$y.png"
        TOPO -> "https://tile.opentopomap.org/$z/$x/$y.png"
        SATELLITE -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
    }
}

/**
 * Pure Kotlin Web Mercator slippy-map math (EPSG:3857 XYZ tiles, 256px base tile size).
 */
object OsmProjection {
    const val TILE_SIZE = 256.0
    private const val MAX_LAT = 85.05112878

    fun latLonToWorldPixel(lat: Double, lon: Double, zoom: Double): Pair<Double, Double> {
        val clampedLat = lat.coerceIn(-MAX_LAT, MAX_LAT)
        val worldSize = TILE_SIZE * 2.0.pow(zoom)
        val x = (lon + 180.0) / 360.0 * worldSize
        val latRad = Math.toRadians(clampedLat)
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * worldSize
        return x to y
    }

    fun worldPixelToLatLon(px: Double, py: Double, zoom: Double): GeoPoint {
        val worldSize = TILE_SIZE * 2.0.pow(zoom)
        val lon = ((px / worldSize) * 360.0 - 180.0).coerceIn(-180.0, 180.0)
        val n = PI - 2.0 * PI * (py / worldSize)
        val lat = Math.toDegrees(atan(sinh(n))).coerceIn(-MAX_LAT, MAX_LAT)
        return GeoPoint(latitude = lat, longitude = lon)
    }

    fun metersPerPixel(lat: Double, zoom: Double): Double {
        val clampedLat = lat.coerceIn(-MAX_LAT, MAX_LAT)
        return 156543.03392 * cos(Math.toRadians(clampedLat)) / 2.0.pow(zoom)
    }
}

/**
 * Asynchronous OpenStreetMap / Topo / Satellite tile loader with 2-level cache:
 * 1) In-memory LruCache (instant 60fps Canvas draws)
 * 2) Disk cache in app cacheDir/osm_tiles/ (tiles remain viewable offline in the field!)
 */
class OsmTileManager(context: Context) {

    private val diskCacheDir = File(context.applicationContext.cacheDir, "osm_tiles").apply { mkdirs() }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    private val memoryCache = object : LruCache<String, Bitmap>(160) {}

    fun key(style: OsmBasemapStyle, z: Int, x: Int, y: Int): String = "${style.id}_${z}_${x}_${y}"

    fun getMemoryTile(style: OsmBasemapStyle, z: Int, x: Int, y: Int): Bitmap? {
        val bmp = memoryCache.get(key(style, z, x, y))
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun isFetching(style: OsmBasemapStyle, z: Int, x: Int, y: Int): Boolean {
        return inFlight.contains(key(style, z, x, y))
    }

    /**
     * Loads a tile from memory -> disk -> network, caching it on disk for offline reuse.
     */
    suspend fun loadTile(style: OsmBasemapStyle, z: Int, x: Int, y: Int): Bitmap? = withContext(Dispatchers.IO) {
        val k = key(style, z, x, y)
        getMemoryTile(style, z, x, y)?.let { return@withContext it }
        if (!inFlight.add(k)) return@withContext null

        try {
            val tileFile = File(diskCacheDir, "${style.id}/$z/$x/$y.png")
            if (tileFile.exists() && tileFile.length() > 100) {
                val decoded = BitmapFactory.decodeFile(tileFile.absolutePath)
                if (decoded != null) {
                    memoryCache.put(k, decoded)
                    return@withContext decoded
                }
            }

            // Download over HTTP with compliant User-Agent
            val url = URL(style.tileUrl(z, x, y))
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "AMM-Maps/5.0.0 (PT Antareja Mahada Makmur; Android)")
                setRequestProperty("Accept", "image/png,image/jpeg,image/*")
            }
            try {
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (decoded != null) {
                        memoryCache.put(k, decoded)
                        runCatching {
                            tileFile.parentFile?.mkdirs()
                            FileOutputStream(tileFile).use { it.write(bytes) }
                        }
                        return@withContext decoded
                    }
                }
            } finally {
                conn.disconnect()
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            inFlight.remove(k)
        }
    }

    /**
     * Pre-downloads tiles around a geographic bounding box (radius ~2.5 km) across zoom levels
     * so field teams can work 100% offline inside the mining pit.
     */
    suspend fun downloadRegionTiles(
        style: OsmBasemapStyle,
        center: GeoPoint,
        radiusDegrees: Double = 0.022,
        minZoom: Int = 12,
        maxZoom: Int = 16,
        onProgress: (OfflineCacheProgress) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val zMin = minZoom.coerceIn(8, style.maxZoom)
        val zMax = maxZoom.coerceIn(zMin, style.maxZoom)
        val tasks = mutableListOf<Triple<Int, Int, Int>>()
        for (z in zMin..zMax) {
            val n = 1 shl z
            val (px1, py1) = OsmProjection.latLonToWorldPixel(center.latitude + radiusDegrees, center.longitude - radiusDegrees, z.toDouble())
            val (px2, py2) = OsmProjection.latLonToWorldPixel(center.latitude - radiusDegrees, center.longitude + radiusDegrees, z.toDouble())
            val xStart = (minOf(px1, px2) / OsmProjection.TILE_SIZE).toInt().coerceIn(0, n - 1)
            val xEnd = (maxOf(px1, px2) / OsmProjection.TILE_SIZE).toInt().coerceIn(0, n - 1)
            val yStart = (minOf(py1, py2) / OsmProjection.TILE_SIZE).toInt().coerceIn(0, n - 1)
            val yEnd = (maxOf(py1, py2) / OsmProjection.TILE_SIZE).toInt().coerceIn(0, n - 1)
            for (x in xStart..xEnd) {
                for (y in yStart..yEnd) {
                    tasks.add(Triple(z, x, y))
                    if (tasks.size >= 450) break
                }
                if (tasks.size >= 450) break
            }
            if (tasks.size >= 450) break
        }
        var done = 0
        var downloaded = 0
        onProgress(OfflineCacheProgress(isRunning = true, done = 0, total = tasks.size))
        for ((z, x, y) in tasks) {
            val f = File(diskCacheDir, "${style.id}/$z/$x/$y.png")
            if (f.exists() && f.length() > 100) {
                downloaded++
            } else if (loadTile(style, z, x, y) != null) {
                downloaded++
            }
            done++
            if (done % 5 == 0 || done == tasks.size) {
                onProgress(OfflineCacheProgress(isRunning = done < tasks.size, done = done, total = tasks.size))
            }
        }
        downloaded
    }

    fun getCacheSizeBytes(): Long {
        fun walk(f: File): Long = if (f.isDirectory) f.listFiles()?.sumOf { walk(it) } ?: 0L else f.length()
        return runCatching { walk(diskCacheDir) }.getOrDefault(0L)
    }

    fun clearDiskCache() {
        runCatching {
            memoryCache.evictAll()
            diskCacheDir.deleteRecursively()
            diskCacheDir.mkdirs()
        }
    }
}

data class OfflineCacheProgress(
    val isRunning: Boolean = false,
    val done: Int = 0,
    val total: Int = 0
)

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
                setRequestProperty("User-Agent", "AMM-Maps/3.0.0 (PT Antareja Mahada Makmur; Android)")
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
}

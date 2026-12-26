package com.geofield.maps.wear.geo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight, memory-safe OpenStreetMap tile fetcher + disk/memory cache for Wear OS.
 * Uses RGB_565 bitmaps and a small 28-tile LRU cache to stay very gentle on smartwatch RAM.
 */
class WearOsmTileStore(context: Context) {

    private val cacheDir = File(context.cacheDir, "wear_osm_tiles").apply { mkdirs() }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    private val memoryCache = object : LruCache<String, Bitmap>(28) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun getMemoryCached(z: Int, x: Int, y: Int): Bitmap? {
        val bmp = memoryCache.get(tileKey(z, x, y))
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    suspend fun loadTile(z: Int, x: Int, y: Int): Bitmap? {
        val key = tileKey(z, x, y)
        getMemoryCached(z, x, y)?.let { return it }

        val maxIdx = 1 shl z
        if (y < 0 || y >= maxIdx) return null
        val wrappedX = ((x % maxIdx) + maxIdx) % maxIdx

        if (!inFlight.add(key)) return null
        return try {
            withContext(Dispatchers.IO) {
                val diskFile = File(cacheDir, "${z}_${wrappedX}_${y}.png")
                if (diskFile.exists() && diskFile.length() > 120L) {
                    decodeSafe(diskFile.readBytes())?.also { memoryCache.put(key, it) }
                } else {
                    val bytes = downloadTileBytes(z, wrappedX, y) ?: return@withContext null
                    runCatching { diskFile.writeBytes(bytes) }
                    decodeSafe(bytes)?.also { memoryCache.put(key, it) }
                }
            }
        } catch (_: Throwable) {
            null
        } finally {
            inFlight.remove(key)
        }
    }

    private fun downloadTileBytes(z: Int, x: Int, y: Int): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://tile.openstreetmap.org/$z/$x/$y.png")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "AMM-Maps-WearOS/3.0.0 (PT Antareja Mahada Makmur)")
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                conn.inputStream.use { it.readBytes() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun decodeSafe(bytes: ByteArray): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun tileKey(z: Int, x: Int, y: Int): String = "$z/$x/$y"
}

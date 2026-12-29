package com.geofield.maps.wearsync

import android.content.Context
import android.graphics.Bitmap
import com.geofield.maps.data.PdfMapRecord
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.PdfTileSession
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

data class WearConnectionStatus(
    val connectedWatchNames: List<String> = emptyList(),
    val isAvailable: Boolean = true
) {
    val isConnected: Boolean get() = connectedWatchNames.isNotEmpty()
    val summary: String
        get() = when {
            !isAvailable -> "Layanan Wear OS tidak tersedia"
            connectedWatchNames.isEmpty() -> "Jam Wear OS belum terhubung"
            else -> "Terhubung: ${connectedWatchNames.joinToString(", ")}"
        }
}

/**
 * Synchronizes active map metadata, GeoPDF watch-optimized map image asset,
 * georeference affine anchor points, Indonesia UTM zone, and placemarks
 * from the smartphone AMM Maps app to paired Wear OS watches via Wearable DataClient.
 */
class PhoneWearSyncManager(private val context: Context) {

    @Volatile
    private var lastPushedImageMapId: String? = null

    suspend fun checkConnectedWatches(): WearConnectionStatus = withContext(Dispatchers.IO) {
        try {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            WearConnectionStatus(
                connectedWatchNames = nodes.map { it.displayName },
                isAvailable = true
            )
        } catch (_: Exception) {
            WearConnectionStatus(connectedWatchNames = emptyList(), isAvailable = false)
        }
    }

    suspend fun sendGeofenceAlertToWatch(
        zoneName: String,
        kindLabel: String,
        isInside: Boolean,
        distanceMeters: Double
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            val payload = JSONObject().apply {
                put("zoneName", zoneName)
                put("kind", kindLabel)
                put("isInside", isInside)
                put("distanceMeters", distanceMeters)
                put("timestamp", System.currentTimeMillis())
            }.toString().toByteArray(Charsets.UTF_8)
            for (n in nodes) {
                Wearable.getMessageClient(context).sendMessage(n.id, WearSyncPaths.MSG_GEOFENCE_ALERT, payload).await()
            }
        }
    }

    /**
     * Pushes the active map, georeference anchor points, up to 80 placemarks,
     * and (for GeoPDF maps) a watch-sized JPEG Asset so the user can view the map on the watch.
     */
    suspend fun pushMapStateToWatch(
        map: PdfMapRecord?,
        placemarks: List<UserPlacemark>,
        utmZone: IndonesiaUtmZone,
        activeBitmap: Bitmap? = null,
        forcePushImage: Boolean = false,
        stakeoutTarget: com.geofield.maps.geopdf.StakeoutTarget? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val now = System.currentTimeMillis()
            val payload = JSONObject().apply {
                put("hasMap", map != null)
                put("mapId", map?.id ?: "")
                put("mapName", map?.name ?: "Belum ada peta dibuka")
                put("isOsm", map?.isOsmMap ?: false)
                put("isGeoreferenced", map?.let { it.isOsmMap || it.transform.isGeoreferenced } ?: false)
                put("utmZoneId", utmZone.id)
                put("utmZoneShort", utmZone.shortCode)
                put("totalPointCount", placemarks.size)
                put("updatedAt", now)

                if (map != null && !map.isOsmMap && map.transform.isGeoreferenced) {
                    val vp = map.transform.viewportRect
                    val g0 = map.transform.pageToGeo(vp.left, vp.top)
                    val g1 = map.transform.pageToGeo(vp.right, vp.top)
                    val g2 = map.transform.pageToGeo(vp.left, vp.bottom)
                    if (g0 != null && g1 != null && g2 != null) {
                        put(
                            "geoRef",
                            JSONObject().apply {
                                put("x0", vp.left); put("y0", vp.top); put("lat0", g0.latitude); put("lon0", g0.longitude)
                                put("x1", vp.right); put("y1", vp.top); put("lat1", g1.latitude); put("lon1", g1.longitude)
                                put("x2", vp.left); put("y2", vp.bottom); put("lat2", g2.latitude); put("lon2", g2.longitude)
                            }
                        )
                    }
                    map.transform.centerGeo()?.let { c ->
                        put("centerLat", c.latitude)
                        put("centerLon", c.longitude)
                    }
                } else if (placemarks.isNotEmpty()) {
                    put("centerLat", placemarks.first().latitude)
                    put("centerLon", placemarks.first().longitude)
                }

                if (stakeoutTarget != null) {
                    val stPage = if (map != null && !map.isOsmMap && map.transform.isGeoreferenced) {
                        map.transform.geoToPage(stakeoutTarget.geoPoint.latitude, stakeoutTarget.geoPoint.longitude)
                    } else null
                    put(
                        "stakeoutTarget",
                        JSONObject().apply {
                            put("id", "stakeout_active")
                            put("title", stakeoutTarget.label.ifBlank { "Target Stakeout" })
                            put("description", stakeoutTarget.inputSummary)
                            put("lat", stakeoutTarget.geoPoint.latitude)
                            put("lon", stakeoutTarget.geoPoint.longitude)
                            if (stakeoutTarget.geoPoint.altitude != null) {
                                put("alt", stakeoutTarget.geoPoint.altitude)
                            }
                            if (stPage != null) {
                                put("pageX", stPage.x)
                                put("pageY", stPage.y)
                            }
                        }
                    )
                }

                val ptsArr = JSONArray()
                placemarks.take(80).forEach { pm ->
                    val pagePt = if (map != null && !map.isOsmMap) {
                        if (map.transform.isGeoreferenced) {
                            map.transform.geoToPage(pm.latitude, pm.longitude)
                        } else if (pm.pageX != null && pm.pageY != null) {
                            com.geofield.maps.geopdf.PagePoint(pm.pageX, pm.pageY)
                        } else null
                    } else null

                    ptsArr.put(
                        JSONObject().apply {
                            put("id", pm.id)
                            put("title", pm.title)
                            put("description", pm.description.take(160))
                            put("symbolId", pm.symbolId)
                            put("colorHex", pm.colorHex)
                            put("oreGrade", pm.oreGrade)
                            put("miningMethod", pm.miningMethod)
                            put("assayValue", pm.assayValue)
                            put("lat", pm.latitude)
                            put("lon", pm.longitude)
                            if (pm.altitude != null) {
                                put("alt", pm.altitude)
                            }
                            if (pagePt != null) {
                                put("pageX", pagePt.x)
                                put("pageY", pagePt.y)
                            }
                        }
                    )
                }
                put("points", ptsArr)
            }

            val req = PutDataMapRequest.create(WearSyncPaths.DATA_MAP_STATE).apply {
                dataMap.putString(WearSyncPaths.KEY_PAYLOAD, payload.toString())
                dataMap.putLong(WearSyncPaths.KEY_TIMESTAMP, now)
            }.asPutDataRequest().setUrgent()

            Wearable.getDataClient(context).putDataItem(req).await()

            // For GeoPDF maps, also push a crisp watch-sized JPEG Asset for offline map viewing on the watch
            if (map != null && !map.isOsmMap) {
                if (forcePushImage || lastPushedImageMapId != map.id) {
                    val pushed = pushGeoPdfImageAsset(map, activeBitmap, now)
                    if (pushed) {
                        lastPushedImageMapId = map.id
                    }
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun pushGeoPdfImageAsset(
        map: PdfMapRecord,
        activeBitmap: Bitmap?,
        timestamp: Long
    ): Boolean {
        return try {
            val jpegBytes = encodeWatchMapJpeg(map, activeBitmap) ?: return false
            val asset = Asset.createFromBytes(jpegBytes)
            val req = PutDataMapRequest.create(WearSyncPaths.DATA_MAP_IMAGE).apply {
                dataMap.putString(WearSyncPaths.KEY_MAP_ID, map.id)
                dataMap.putAsset(WearSyncPaths.KEY_MAP_IMAGE_ASSET, asset)
                dataMap.putLong(WearSyncPaths.KEY_TIMESTAMP, timestamp)
            }.asPutDataRequest().setUrgent()

            Wearable.getDataClient(context).putDataItem(req).await()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun encodeWatchMapJpeg(map: PdfMapRecord, activeBitmap: Bitmap?): ByteArray? {
        val maxDim = 1600
        var ownedBitmap: Bitmap? = null
        val source: Bitmap = if (activeBitmap != null && !activeBitmap.isRecycled) {
            activeBitmap
        } else {
            val pdfFile = File(map.filePath)
            if (!pdfFile.exists()) return null
            val session = PdfTileSession(pdfFile, pageIndex = 0)
            try {
                ownedBitmap = session.renderBasePage(maxDimensionPx = maxDim).bitmap
                ownedBitmap
            } finally {
                session.close()
            }
        }

        var scaled: Bitmap? = null
        return try {
            val w = source.width
            val h = source.height
            val longest = max(w, h)
            val target = if (longest > maxDim && longest > 0) {
                val ratio = maxDim.toFloat() / longest.toFloat()
                val nw = (w * ratio).roundToInt().coerceAtLeast(1)
                val nh = (h * ratio).roundToInt().coerceAtLeast(1)
                scaled = Bitmap.createScaledBitmap(source, nw, nh, true)
                scaled
            } else {
                source
            }
            val out = ByteArrayOutputStream()
            target.compress(Bitmap.CompressFormat.JPEG, 82, out)
            out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== source) {
                runCatching { scaled.recycle() }
            }
            if (ownedBitmap != null) {
                runCatching { ownedBitmap.recycle() }
            }
        }
    }
}

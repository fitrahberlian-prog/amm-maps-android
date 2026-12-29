package com.geofield.maps.wearsync

import android.content.Context
import android.graphics.Bitmap
import com.geofield.maps.data.MapDatabase
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.geopdf.NormalizedRect
import com.geofield.maps.geopdf.PdfTileSession
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID

/**
 * Background WearableListenerService on the smartphone.
 * - Receives points logged from the Wear OS watch (even when phone is locked)
 * - Renders & streams razor-sharp vector GeoPDF viewport tiles when the watch zooms in!
 */
class PhoneWearListenerService : WearableListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        val jsonStr = String(messageEvent.data, Charsets.UTF_8)
        when (messageEvent.path) {
            WearSyncPaths.MSG_ADD_POINT -> {
                serviceScope.launch { handleIncomingWatchPoint(jsonStr) }
            }
            WearSyncPaths.MSG_REQUEST_SYNC -> {
                WearSyncEventBus.emit(PhoneWearEvent.SyncRequested)
                serviceScope.launch { pushLatestStateFromDb(forcePushImage = true) }
            }
            WearSyncPaths.MSG_FOCUS_POINT -> {
                runCatching {
                    val obj = JSONObject(jsonStr)
                    val mapId = obj.optString("mapId")
                    val pointId = obj.optString("pointId")
                    if (pointId.isNotBlank()) {
                        WearSyncEventBus.emit(PhoneWearEvent.FocusPointRequested(mapId, pointId))
                    }
                }
            }
            WearSyncPaths.MSG_REQUEST_MAP_TILE -> {
                val sourceNodeId = messageEvent.sourceNodeId
                serviceScope.launch { handleMapTileRequest(sourceNodeId, jsonStr) }
            }
            WearSyncPaths.MSG_REMOTE_CAMERA -> {
                runCatching {
                    val obj = JSONObject(jsonStr)
                    val title = obj.optString("title", "Quick Tag Watch")
                    val grade = obj.optString("grade", "")
                    WearSyncEventBus.emit(PhoneWearEvent.RemoteCameraRequested(title, grade))
                }
            }
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED) {
                val path = event.dataItem.uri.path.orEmpty()
                if (path.startsWith(WearSyncPaths.DATA_PENDING_POINT_PREFIX)) {
                    val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                    val payload = dataMap.getString(WearSyncPaths.KEY_PAYLOAD)
                    if (!payload.isNullOrBlank()) {
                        serviceScope.launch { handleIncomingWatchPoint(payload) }
                    }
                }
            }
        }
    }

    /**
     * Renders a crisp native-vector PDF viewport tile for the zoomed region on the Wear OS watch
     * and streams it back over Bluetooth via MessageClient (< 80 KB JPEG payload).
     */
    private suspend fun handleMapTileRequest(sourceNodeId: String, jsonStr: String) {
        var session: PdfTileSession? = null
        var tileBitmap: Bitmap? = null
        try {
            val req = JSONObject(jsonStr)
            val mapId = req.optString("mapId")
            val left = req.optDouble("left", 0.0).coerceIn(0.0, 0.99)
            val top = req.optDouble("top", 0.0).coerceIn(0.0, 0.99)
            val right = req.optDouble("right", 1.0).coerceIn(left + 0.01, 1.0)
            val bottom = req.optDouble("bottom", 1.0).coerceIn(top + 0.01, 1.0)
            val sizePx = req.optInt("sizePx", 520).coerceIn(256, 640)

            val db = MapDatabase(applicationContext)
            val map = db.getAllMaps().firstOrNull { it.id == mapId } ?: return
            if (map.isOsmMap) return
            val pdfFile = File(map.filePath)
            if (!pdfFile.exists()) return

            session = PdfTileSession(pdfFile, pageIndex = 0)
            val tile = session.renderViewportTile(
                region = NormalizedRect(left, top, right, bottom),
                maxTileWidthPx = sizePx,
                maxTileHeightPx = sizePx
            ) ?: return
            tileBitmap = tile.bitmap

            // Adaptive JPEG quality so response stays comfortably within Wear MessageClient limit (~90 KB)
            var quality = 82
            var jpegBytes: ByteArray
            do {
                val jpegOut = ByteArrayOutputStream()
                tile.bitmap.compress(Bitmap.CompressFormat.JPEG, quality, jpegOut)
                jpegBytes = jpegOut.toByteArray()
                quality -= 12
            } while (jpegBytes.size > 82_000 && quality >= 45)

            val headerJson = JSONObject().apply {
                put("mapId", map.id)
                put("left", tile.region.left)
                put("top", tile.region.top)
                put("right", tile.region.right)
                put("bottom", tile.region.bottom)
            }.toString().toByteArray(Charsets.UTF_8)

            val packet = ByteArrayOutputStream(4 + headerJson.size + jpegBytes.size)
            DataOutputStream(packet).use { dos ->
                dos.writeInt(headerJson.size)
                dos.write(headerJson)
                dos.write(jpegBytes)
            }

            Wearable.getMessageClient(applicationContext)
                .sendMessage(sourceNodeId, WearSyncPaths.MSG_MAP_TILE_RESPONSE, packet.toByteArray())
                .await()
        } catch (_: Throwable) {
        } finally {
            runCatching { tileBitmap?.recycle() }
            runCatching { session?.close() }
        }
    }

    private suspend fun handleIncomingWatchPoint(jsonStr: String) {
        try {
            val obj = JSONObject(jsonStr)
            val db = MapDatabase(applicationContext)
            val maps = db.getAllMaps()
            if (maps.isEmpty()) return

            val requestedMapId = obj.optString("mapId")
            val targetMap = maps.firstOrNull { it.id == requestedMapId } ?: maps.first()

            val lat = obj.getDouble("lat")
            val lon = obj.getDouble("lon")
            val alt = if (obj.has("alt") && !obj.isNull("alt")) obj.getDouble("alt") else null
            val acc = if (obj.has("accuracy") && !obj.isNull("accuracy")) obj.getDouble("accuracy").toFloat() else null
            val symbolId = AvenzaSymbolCatalog.byId(obj.optString("symbolId", "red_pin")).id
            val sym = AvenzaSymbolCatalog.byId(symbolId)

            val pointId = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val title = obj.optString("title").trim().ifBlank {
                "Titik Watch ${db.getPlacemarksForMap(targetMap.id).size + 1}"
            }
            val desc = obj.optString("description", "").trim().ifBlank { "Dicatat dari Jam Wear OS" }
            val oreGrade = obj.optString("oreGrade", "").trim()
            val miningMethod = obj.optString("miningMethod", "").trim()
            val assayValue = obj.optString("assayValue", "").trim()

            val pagePt = if (!targetMap.isOsmMap && targetMap.transform.isGeoreferenced) {
                targetMap.transform.geoToPage(lat, lon)
            } else null

            val now = System.currentTimeMillis()
            val pm = UserPlacemark(
                id = pointId,
                mapId = targetMap.id,
                title = title,
                description = desc,
                category = if (oreGrade.isNotBlank()) "Test Pit / Dome" else "Titik Survei",
                colorHex = sym.fallbackColorHex,
                symbolId = sym.id,
                sourceLayerId = null,
                folderPath = "Wear OS",
                oreGrade = oreGrade,
                miningMethod = miningMethod,
                assayValue = assayValue,
                latitude = lat,
                longitude = lon,
                altitude = alt,
                pageX = pagePt?.x,
                pageY = pagePt?.y,
                gpsAccuracyMeters = acc,
                photoPath = null,
                createdAt = obj.optLong("createdAt", now),
                updatedAt = now
            )

            db.upsertPlacemark(pm)
            WearSyncEventBus.emit(PhoneWearEvent.PointAddedFromWatch(targetMap.id, pm.id, pm.title))

            // Push updated state back to watch immediately (without re-uploading full map image)
            pushLatestStateFromDb(targetMap.id, forcePushImage = false)
        } catch (_: Exception) {
        }
    }

    private suspend fun pushLatestStateFromDb(
        preferredMapId: String? = null,
        forcePushImage: Boolean = false
    ) {
        val db = MapDatabase(applicationContext)
        val maps = db.getAllMaps()
        val targetMap = if (!preferredMapId.isNullOrBlank()) {
            maps.firstOrNull { it.id == preferredMapId } ?: maps.firstOrNull()
        } else {
            maps.firstOrNull()
        }
        val prefs = applicationContext.getSharedPreferences("amm_maps_prefs", Context.MODE_PRIVATE)
        val utmZone = IndonesiaUtmCatalog.byId(prefs.getString("utm_zone_id", "AUTO"))
        val placemarks = targetMap?.let { db.getPlacemarksForMap(it.id) }.orEmpty()
        PhoneWearSyncManager(applicationContext).pushMapStateToWatch(
            map = targetMap,
            placemarks = placemarks,
            utmZone = utmZone,
            forcePushImage = forcePushImage
        )
    }
}

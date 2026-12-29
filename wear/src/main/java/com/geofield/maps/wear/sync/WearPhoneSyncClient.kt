package com.geofield.maps.wear.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.geofield.maps.wear.geo.WearGeoPdfAffine
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.NodeClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.util.UUID

object WearProtocolPaths {
    const val DATA_MAP_STATE = "/amm/map_state"
    const val DATA_MAP_IMAGE = "/amm/map_image"
    const val DATA_PENDING_POINT_PREFIX = "/amm/pending_point/"
    const val MSG_ADD_POINT = "/amm/add_point"
    const val MSG_REQUEST_SYNC = "/amm/request_sync"
    const val MSG_FOCUS_POINT = "/amm/focus_point"
    const val MSG_REQUEST_MAP_TILE = "/amm/request_map_tile"
    const val MSG_MAP_TILE_RESPONSE = "/amm/map_tile_response"
    const val MSG_REMOTE_CAMERA = "/amm/remote_camera"
    const val MSG_GEOFENCE_ALERT = "/amm/geofence_alert"
    const val KEY_PAYLOAD = "payload_json"
    const val KEY_TIMESTAMP = "updated_at"
    const val KEY_MAP_ID = "map_id"
    const val KEY_MAP_IMAGE_ASSET = "map_image_asset"
}

data class WearGeofenceAlert(
    val zoneName: String,
    val kind: String,
    val isInside: Boolean,
    val distanceMeters: Double,
    val timestampMs: Long = System.currentTimeMillis()
)

data class SyncedPoint(
    val id: String,
    val title: String,
    val description: String,
    val symbolId: String,
    val colorHex: String = "#E53935",
    val oreGrade: String,
    val miningMethod: String,
    val assayValue: String,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val pageX: Double? = null,
    val pageY: Double? = null
) {
    val miningBadge: String
        get() = listOfNotNull(
            oreGrade.takeIf { it.isNotBlank() },
            miningMethod.takeIf { it.isNotBlank() },
            assayValue.takeIf { it.isNotBlank() }?.let { "Assay $it" }
        ).joinToString(" • ")
}

data class SyncedMapState(
    val hasMap: Boolean = false,
    val mapId: String = "",
    val mapName: String = "Belum sinkron",
    val isOsm: Boolean = false,
    val isGeoreferenced: Boolean = false,
    val centerLat: Double? = null,
    val centerLon: Double? = null,
    val geoPdfAffine: WearGeoPdfAffine? = null,
    val utmZoneId: String = "AUTO",
    val utmZoneShort: String = "Auto",
    val totalPointCount: Int = 0,
    val updatedAt: Long = 0L,
    val points: List<SyncedPoint> = emptyList(),
    val stakeoutTarget: SyncedPoint? = null
)

data class SyncedMapImage(
    val mapId: String,
    val bitmap: Bitmap,
    val updatedAt: Long
)

data class SyncedDetailTile(
    val mapId: String,
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
    val bitmap: Bitmap
)

data class PhoneLinkState(
    val isConnected: Boolean = false,
    val phoneName: String = "",
    val isPlayServicesAvailable: Boolean = true
)

data class WatchPointPayload(
    val id: String = UUID.randomUUID().toString(),
    val mapId: String,
    val title: String,
    val description: String,
    val symbolId: String,
    val oreGrade: String,
    val miningMethod: String,
    val assayValue: String,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double?,
    val accuracyMeters: Float?
)

enum class PointSendResult {
    SENT_IMMEDIATELY,
    QUEUED_OFFLINE,
    FAILED
}

/**
 * Wearable Data Layer client on the Wear OS watch.
 * Receives map state, 1600px offline GeoPDF asset, and on-demand high-res vector tiles from the phone.
 */
class WearPhoneSyncClient(context: Context) :
    DataClient.OnDataChangedListener,
    MessageClient.OnMessageReceivedListener {

    private val appContext = context.applicationContext
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val cachedImageFile = File(appContext.filesDir, "wear_cached_map.jpg")
    private val cachedImageMetaFile = File(appContext.filesDir, "wear_cached_map_id.txt")

    private val dataClient: DataClient? by lazy {
        try { Wearable.getDataClient(appContext) } catch (_: Throwable) { null }
    }

    private val messageClient: MessageClient? by lazy {
        try { Wearable.getMessageClient(appContext) } catch (_: Throwable) { null }
    }

    private val nodeClient: NodeClient? by lazy {
        try { Wearable.getNodeClient(appContext) } catch (_: Throwable) { null }
    }

    private val _mapState = MutableStateFlow(SyncedMapState())
    val mapState: StateFlow<SyncedMapState> = _mapState.asStateFlow()

    private val _mapImage = MutableStateFlow<SyncedMapImage?>(null)
    val mapImage: StateFlow<SyncedMapImage?> = _mapImage.asStateFlow()

    private val _detailTile = MutableStateFlow<SyncedDetailTile?>(null)
    val detailTile: StateFlow<SyncedDetailTile?> = _detailTile.asStateFlow()

    private val _phoneLink = MutableStateFlow(PhoneLinkState())
    val phoneLink: StateFlow<PhoneLinkState> = _phoneLink.asStateFlow()

    private val _geofenceAlert = MutableStateFlow<WearGeofenceAlert?>(null)
    val geofenceAlert: StateFlow<WearGeofenceAlert?> = _geofenceAlert.asStateFlow()

    private var listening = false

    init {
        ioScope.launch { loadLocalCachedMapImage() }
    }

    fun dismissGeofenceAlert() {
        _geofenceAlert.value = null
    }

    suspend fun sendRemoteCameraTrigger(title: String, grade: String): Boolean = withContext(Dispatchers.IO) {
        val nClient = nodeClient ?: return@withContext false
        val mClient = messageClient ?: return@withContext false
        try {
            val nodes = nClient.connectedNodes.await()
            if (nodes.isEmpty()) return@withContext false
            val payload = JSONObject().apply {
                put("title", title)
                put("grade", grade)
            }.toString().toByteArray(Charsets.UTF_8)
            var ok = false
            for (n in nodes) {
                runCatching {
                    mClient.sendMessage(n.id, WearProtocolPaths.MSG_REMOTE_CAMERA, payload).await()
                    ok = true
                }
            }
            ok
        } catch (_: Throwable) {
            false
        }
    }

    fun startListening() {
        if (listening) return
        try {
            dataClient?.addListener(this)?.addOnFailureListener { }
            messageClient?.addListener(this)?.addOnFailureListener { }
            listening = true
        } catch (_: Throwable) {
            listening = false
        }
    }

    fun stopListening() {
        if (!listening) return
        try {
            dataClient?.removeListener(this)?.addOnFailureListener { }
            messageClient?.removeListener(this)?.addOnFailureListener { }
        } catch (_: Throwable) {
        } finally {
            listening = false
        }
    }

    fun clearDetailTile() {
        _detailTile.value = null
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        try {
            when (messageEvent.path) {
                WearProtocolPaths.MSG_MAP_TILE_RESPONSE -> {
                    val raw = messageEvent.data
                    ioScope.launch { decodeDetailTilePacket(raw) }
                }
                WearProtocolPaths.MSG_GEOFENCE_ALERT -> {
                    val obj = JSONObject(String(messageEvent.data, Charsets.UTF_8))
                    _geofenceAlert.value = WearGeofenceAlert(
                        zoneName = obj.optString("zoneName", "Zona Bahaya"),
                        kind = obj.optString("kind", "Blasting"),
                        isInside = obj.optBoolean("isInside", true),
                        distanceMeters = obj.optDouble("distanceMeters", 0.0),
                        timestampMs = obj.optLong("timestamp", System.currentTimeMillis())
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun decodeDetailTilePacket(raw: ByteArray) {
        try {
            if (raw.size < 8) return
            val dis = DataInputStream(ByteArrayInputStream(raw))
            val headerLen = dis.readInt()
            if (headerLen <= 0 || headerLen > raw.size - 4) return
            val headerBytes = ByteArray(headerLen)
            dis.readFully(headerBytes)
            val jpegOffset = 4 + headerLen
            val jpegLen = raw.size - jpegOffset
            if (jpegLen <= 0) return

            val header = JSONObject(String(headerBytes, Charsets.UTF_8))
            val mapId = header.optString("mapId")
            val left = header.optDouble("left")
            val top = header.optDouble("top")
            val right = header.optDouble("right")
            val bottom = header.optDouble("bottom")
            if (mapId.isBlank() || right <= left || bottom <= top) return

            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeByteArray(raw, jpegOffset, jpegLen, opts) ?: return
            _detailTile.value = SyncedDetailTile(
                mapId = mapId,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                bitmap = bmp
            )
        } catch (_: Throwable) {
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        // Play Services manages DataEventBuffer lifecycle in OnDataChangedListener — do NOT release() manually
        try {
            for (event in dataEvents) {
                if (event.type != DataEvent.TYPE_CHANGED) continue
                when (event.dataItem.uri.path) {
                    WearProtocolPaths.DATA_MAP_STATE -> {
                        val payload = DataMapItem.fromDataItem(event.dataItem).dataMap
                            .getString(WearProtocolPaths.KEY_PAYLOAD)
                        if (!payload.isNullOrBlank()) {
                            parseAndApplyMapState(payload)
                        }
                    }
                    WearProtocolPaths.DATA_MAP_IMAGE -> {
                        val dm = DataMapItem.fromDataItem(event.dataItem).dataMap
                        val mapId = dm.getString(WearProtocolPaths.KEY_MAP_ID).orEmpty()
                        val ts = dm.getLong(WearProtocolPaths.KEY_TIMESTAMP, System.currentTimeMillis())
                        val asset = dm.getAsset(WearProtocolPaths.KEY_MAP_IMAGE_ASSET)
                        if (asset != null && mapId.isNotBlank()) {
                            ioScope.launch { fetchAndApplyMapAsset(mapId, asset, ts) }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    suspend fun requestHighResMapTile(
        mapId: String,
        left: Double,
        top: Double,
        right: Double,
        bottom: Double,
        sizePx: Int = 520
    ): Boolean = withContext(Dispatchers.IO) {
        val nClient = nodeClient ?: return@withContext false
        val mClient = messageClient ?: return@withContext false
        try {
            val nodes = nClient.connectedNodes.await()
            if (nodes.isEmpty()) return@withContext false
            val payload = JSONObject().apply {
                put("mapId", mapId)
                put("left", left.coerceIn(0.0, 0.99))
                put("top", top.coerceIn(0.0, 0.99))
                put("right", right.coerceIn(left + 0.01, 1.0))
                put("bottom", bottom.coerceIn(top + 0.01, 1.0))
                put("sizePx", sizePx)
            }.toString().toByteArray(Charsets.UTF_8)

            var ok = false
            for (node in nodes) {
                try {
                    mClient.sendMessage(node.id, WearProtocolPaths.MSG_REQUEST_MAP_TILE, payload).await()
                    ok = true
                } catch (_: Throwable) {
                }
            }
            ok
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun refreshConnectionAndLoadCache(): PhoneLinkState = withContext(Dispatchers.IO) {
        if (_mapImage.value == null) {
            loadLocalCachedMapImage()
        }

        val nClient = nodeClient
        val dClient = dataClient
        if (nClient == null || dClient == null) {
            val unavailable = PhoneLinkState(
                isConnected = false,
                phoneName = "",
                isPlayServicesAvailable = false
            )
            _phoneLink.value = unavailable
            return@withContext unavailable
        }

        val link = try {
            val nodes = nClient.connectedNodes.await()
            val primary = nodes.firstOrNull()
            PhoneLinkState(
                isConnected = primary != null,
                phoneName = primary?.displayName.orEmpty(),
                isPlayServicesAvailable = true
            )
        } catch (_: Throwable) {
            PhoneLinkState(isConnected = false, phoneName = "", isPlayServicesAvailable = false)
        }
        _phoneLink.value = link

        var pendingAsset: Triple<String, Asset, Long>? = null
        try {
            val items = dClient.dataItems.await()
            try {
                for (item in items) {
                    when (item.uri.path) {
                        WearProtocolPaths.DATA_MAP_STATE -> {
                            val payload = DataMapItem.fromDataItem(item).dataMap
                                .getString(WearProtocolPaths.KEY_PAYLOAD)
                            if (!payload.isNullOrBlank()) {
                                parseAndApplyMapState(payload)
                            }
                        }
                        WearProtocolPaths.DATA_MAP_IMAGE -> {
                            val dm = DataMapItem.fromDataItem(item).dataMap
                            val mapId = dm.getString(WearProtocolPaths.KEY_MAP_ID).orEmpty()
                            val ts = dm.getLong(WearProtocolPaths.KEY_TIMESTAMP, 0L)
                            val asset = dm.getAsset(WearProtocolPaths.KEY_MAP_IMAGE_ASSET)
                            if (asset != null && mapId.isNotBlank()) {
                                pendingAsset = Triple(mapId, asset, ts)
                            }
                        }
                    }
                }
            } finally {
                try { items.release() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        }

        pendingAsset?.let { (mapId, asset, ts) ->
            val current = _mapImage.value
            if (current == null || current.mapId != mapId || ts > current.updatedAt) {
                fetchAndApplyMapAsset(mapId, asset, ts)
            }
        }
        link
    }

    private suspend fun fetchAndApplyMapAsset(mapId: String, asset: Asset, timestamp: Long) {
        val dClient = dataClient ?: return
        try {
            val fdResp = dClient.getFdForAsset(asset).await()
            val bytes = try {
                fdResp.inputStream.use { it.readBytes() }
            } finally {
                try { fdResp.release() } catch (_: Throwable) {}
            }
            if (bytes.isEmpty()) return

            runCatching {
                cachedImageFile.writeBytes(bytes)
                cachedImageMetaFile.writeText("$mapId\n$timestamp")
            }

            val bmp = decodeWatchBitmap(bytes) ?: return
            _mapImage.value = SyncedMapImage(mapId = mapId, bitmap = bmp, updatedAt = timestamp)
        } catch (_: Throwable) {
        }
    }

    private fun loadLocalCachedMapImage() {
        try {
            if (!cachedImageFile.exists() || !cachedImageMetaFile.exists()) return
            val lines = cachedImageMetaFile.readLines()
            val mapId = lines.firstOrNull().orEmpty()
            val ts = lines.getOrNull(1)?.toLongOrNull() ?: 0L
            if (mapId.isBlank()) return
            val bytes = cachedImageFile.readBytes()
            val bmp = decodeWatchBitmap(bytes) ?: return
            _mapImage.value = SyncedMapImage(mapId = mapId, bitmap = bmp, updatedAt = ts)
        } catch (_: Throwable) {
        }
    }

    private fun decodeWatchBitmap(bytes: ByteArray): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / sample > 1600) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun requestSyncFromPhone(): Boolean = withContext(Dispatchers.IO) {
        val nClient = nodeClient ?: return@withContext false
        val mClient = messageClient ?: return@withContext false
        try {
            val nodes = nClient.connectedNodes.await()
            _phoneLink.value = PhoneLinkState(
                isConnected = nodes.isNotEmpty(),
                phoneName = nodes.firstOrNull()?.displayName.orEmpty(),
                isPlayServicesAvailable = true
            )
            if (nodes.isEmpty()) return@withContext false
            var anyOk = false
            for (node in nodes) {
                try {
                    mClient.sendMessage(
                        node.id,
                        WearProtocolPaths.MSG_REQUEST_SYNC,
                        ByteArray(0)
                    ).await()
                    anyOk = true
                } catch (_: Throwable) {
                }
            }
            anyOk
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun sendFocusPointToPhone(mapId: String, pointId: String): Boolean = withContext(Dispatchers.IO) {
        val nClient = nodeClient ?: return@withContext false
        val mClient = messageClient ?: return@withContext false
        try {
            val nodes = nClient.connectedNodes.await()
            if (nodes.isEmpty()) return@withContext false
            val payload = JSONObject().apply {
                put("mapId", mapId)
                put("pointId", pointId)
            }.toString().toByteArray(Charsets.UTF_8)

            var anyOk = false
            for (node in nodes) {
                try {
                    mClient.sendMessage(node.id, WearProtocolPaths.MSG_FOCUS_POINT, payload).await()
                    anyOk = true
                } catch (_: Throwable) {
                }
            }
            anyOk
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun sendPointToPhone(point: WatchPointPayload): PointSendResult = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("id", point.id)
            put("mapId", point.mapId)
            put("title", point.title)
            put("description", point.description)
            put("symbolId", point.symbolId)
            put("oreGrade", point.oreGrade)
            put("miningMethod", point.miningMethod)
            put("assayValue", point.assayValue)
            put("lat", point.latitude)
            put("lon", point.longitude)
            if (point.altitude != null) put("alt", point.altitude)
            if (point.accuracyMeters != null) put("accuracy", point.accuracyMeters.toDouble())
            put("createdAt", System.currentTimeMillis())
        }.toString()

        val nClient = nodeClient
        val mClient = messageClient
        if (nClient != null && mClient != null) {
            try {
                val nodes = nClient.connectedNodes.await()
                if (nodes.isNotEmpty()) {
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    var sent = false
                    for (node in nodes) {
                        try {
                            mClient.sendMessage(node.id, WearProtocolPaths.MSG_ADD_POINT, bytes).await()
                            sent = true
                        } catch (_: Throwable) {
                        }
                    }
                    if (sent) return@withContext PointSendResult.SENT_IMMEDIATELY
                }
            } catch (_: Throwable) {
            }
        }

        val dClient = dataClient ?: return@withContext PointSendResult.FAILED
        return@withContext try {
            val req = PutDataMapRequest.create("${WearProtocolPaths.DATA_PENDING_POINT_PREFIX}${point.id}").apply {
                dataMap.putString(WearProtocolPaths.KEY_PAYLOAD, json)
                dataMap.putLong(WearProtocolPaths.KEY_TIMESTAMP, System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            dClient.putDataItem(req).await()
            PointSendResult.QUEUED_OFFLINE
        } catch (_: Throwable) {
            PointSendResult.FAILED
        }
    }

    private fun parseAndApplyMapState(jsonStr: String) {
        try {
            val obj = JSONObject(jsonStr)
            val geoRefObj = obj.optJSONObject("geoRef")
            val affine = if (geoRefObj != null) {
                WearGeoPdfAffine(
                    x0 = geoRefObj.optDouble("x0"),
                    y0 = geoRefObj.optDouble("y0"),
                    lat0 = geoRefObj.optDouble("lat0"),
                    lon0 = geoRefObj.optDouble("lon0"),
                    x1 = geoRefObj.optDouble("x1"),
                    y1 = geoRefObj.optDouble("y1"),
                    lat1 = geoRefObj.optDouble("lat1"),
                    lon1 = geoRefObj.optDouble("lon1"),
                    x2 = geoRefObj.optDouble("x2"),
                    y2 = geoRefObj.optDouble("y2"),
                    lat2 = geoRefObj.optDouble("lat2"),
                    lon2 = geoRefObj.optDouble("lon2")
                )
            } else null

            val ptsArray = obj.optJSONArray("points")
            val pts = mutableListOf<SyncedPoint>()
            if (ptsArray != null) {
                for (i in 0 until ptsArray.length()) {
                    val p = ptsArray.optJSONObject(i) ?: continue
                    pts.add(
                        SyncedPoint(
                            id = p.optString("id"),
                            title = p.optString("title"),
                            description = p.optString("description"),
                            symbolId = p.optString("symbolId", "red_pin"),
                            colorHex = p.optString("colorHex", "#E53935"),
                            oreGrade = p.optString("oreGrade"),
                            miningMethod = p.optString("miningMethod"),
                            assayValue = p.optString("assayValue"),
                            latitude = p.optDouble("lat"),
                            longitude = p.optDouble("lon"),
                            altitude = if (p.has("alt") && !p.isNull("alt")) p.optDouble("alt") else null,
                            pageX = if (p.has("pageX") && !p.isNull("pageX")) p.optDouble("pageX") else null,
                            pageY = if (p.has("pageY") && !p.isNull("pageY")) p.optDouble("pageY") else null
                        )
                    )
                }
            }
            val stObj = obj.optJSONObject("stakeoutTarget")
            val stakeoutPt = if (stObj != null) {
                SyncedPoint(
                    id = stObj.optString("id", "stakeout_active"),
                    title = stObj.optString("title", "Target Stakeout"),
                    description = stObj.optString("description"),
                    symbolId = "orange_pin",
                    colorHex = "#F97316",
                    oreGrade = "",
                    miningMethod = "",
                    assayValue = "",
                    latitude = stObj.optDouble("lat"),
                    longitude = stObj.optDouble("lon"),
                    altitude = if (stObj.has("alt") && !stObj.isNull("alt")) stObj.optDouble("alt") else null,
                    pageX = if (stObj.has("pageX") && !stObj.isNull("pageX")) stObj.optDouble("pageX") else null,
                    pageY = if (stObj.has("pageY") && !stObj.isNull("pageY")) stObj.optDouble("pageY") else null
                )
            } else null

            _mapState.value = SyncedMapState(
                hasMap = obj.optBoolean("hasMap", false),
                mapId = obj.optString("mapId"),
                mapName = obj.optString("mapName", "Belum ada peta"),
                isOsm = obj.optBoolean("isOsm", false),
                isGeoreferenced = obj.optBoolean("isGeoreferenced", false),
                centerLat = if (obj.has("centerLat") && !obj.isNull("centerLat")) obj.optDouble("centerLat") else null,
                centerLon = if (obj.has("centerLon") && !obj.isNull("centerLon")) obj.optDouble("centerLon") else null,
                geoPdfAffine = affine,
                utmZoneId = obj.optString("utmZoneId", "AUTO"),
                utmZoneShort = obj.optString("utmZoneShort", "Auto"),
                totalPointCount = obj.optInt("totalPointCount", pts.size),
                updatedAt = obj.optLong("updatedAt", 0L),
                points = pts,
                stakeoutTarget = stakeoutPt
            )
        } catch (_: Throwable) {
        }
    }
}

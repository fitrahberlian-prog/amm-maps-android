package com.geofield.maps.field

import android.content.Context
import android.net.Uri
import com.geofield.maps.data.UserPlacemark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

const val DEFAULT_COLLAB_SERVER_URL = "https://amm-maps-collab-8700482015.asia-southeast1.run.app"

data class CollabConfig(
    val userName: String = "",
    val areaName: String = "Barat",
    val roomCode: String = "",
    val serverUrl: String = DEFAULT_COLLAB_SERVER_URL,
    val autoSyncLocalOnJoin: Boolean = true
) {
    val cleanRoomCode: String
        get() = roomCode.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9_-]"), "").take(32)

    companion object {
        private const val PREF_NAME = "amm_live_collab_v72"
        val areaPresets = listOf("Barat", "Timur", "Selatan", "Utara", "Tengah")

        fun generateRoomCode(): String {
            val num = (1000..9999).random()
            return "GC-$num"
        }

        fun load(context: Context): CollabConfig {
            val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return CollabConfig(
                userName = sp.getString("userName", "") ?: "",
                areaName = sp.getString("areaName", "Barat") ?: "Barat",
                roomCode = sp.getString("roomCode", "") ?: "",
                serverUrl = sp.getString("serverUrl", DEFAULT_COLLAB_SERVER_URL)
                    ?.takeIf { it.isNotBlank() } ?: DEFAULT_COLLAB_SERVER_URL,
                autoSyncLocalOnJoin = sp.getBoolean("autoSyncLocalOnJoin", true)
            )
        }

        fun save(context: Context, cfg: CollabConfig) {
            context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString("userName", cfg.userName.trim())
                .putString("areaName", cfg.areaName.trim())
                .putString("roomCode", cfg.cleanRoomCode)
                .putString("serverUrl", cfg.serverUrl.trim().ifBlank { DEFAULT_COLLAB_SERVER_URL })
                .putBoolean("autoSyncLocalOnJoin", cfg.autoSyncLocalOnJoin)
                .apply()
        }
    }
}

data class CollabMember(
    val clientId: String,
    val user: String,
    val area: String,
    val device: String,
    val lat: Double? = null,
    val lon: Double? = null
)

data class CollabActivityItem(
    val id: String,
    val user: String,
    val area: String,
    val action: String, // "add" | "edit" | "move" | "delete"
    val pointId: String,
    val pointTitle: String,
    val summary: String,
    val timestampMs: Long
) {
    fun actionVerbIndonesian(): String = when (action) {
        "add" -> "menambah"
        "move" -> "menggeser"
        "delete" -> "menghapus"
        else -> "mengubah"
    }

    fun formattedHeadline(): String {
        val actor = if (area.isNotBlank()) "$user ($area)" else user
        val extra = if (summary.isNotBlank()) " • $summary" else ""
        return "$actor ${actionVerbIndonesian()} \"$pointTitle\"$extra"
    }
}

data class CollabRemotePoint(
    val id: String,
    val title: String,
    val description: String,
    val category: String,
    val colorHex: String,
    val symbolId: String,
    val folderPath: String,
    val oreGrade: String,
    val miningMethod: String,
    val assayValue: String,
    val attributes: Map<String, String>,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double?,
    val gpsAccuracyMeters: Float?,
    val createdAt: Long,
    val updatedAt: Long,
    val createdBy: String,
    val updatedBy: String,
    val updatedByArea: String
)

data class CollabStatus(
    val isActive: Boolean = false,
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val roomCode: String = "",
    val userName: String = "",
    val areaName: String = "",
    val members: List<CollabMember> = emptyList(),
    val activity: List<CollabActivityItem> = emptyList(),
    val pendingQueueCount: Int = 0,
    val statusText: String = "Offline (belum gabung room)"
)

/**
 * Real-time Multi-Device Shift Grade Control Collaboration Client (WebSocket + Offline Queue + Auto-Reconnect).
 * Connects Android Phone, iPhone, and iPad in the same Shift Room so all 5+ geologists split across
 * Barat/Timur/Selatan/Utara see live point updates and author attribution in real time.
 */
class LiveCollabSyncManager(
    context: Context,
    private val onRemoteSnapshot: (points: List<CollabRemotePoint>, deletedIds: Set<String>) -> Unit,
    private val onRemotePointUpserted: (point: CollabRemotePoint, event: CollabActivityItem?) -> Unit,
    private val onRemotePointDeleted: (pointId: String, event: CollabActivityItem?) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clientId = "and_${UUID.randomUUID().toString().take(8)}"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Required for persistent WebSocket
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow(CollabStatus())
    val status: StateFlow<CollabStatus> = _status.asStateFlow()

    @Volatile
    private var activeConfig: CollabConfig? = null
    @Volatile
    private var activeWs: WebSocket? = null
    @Volatile
    private var shouldStayConnected: Boolean = false
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0

    // Offline-first mutation queues flushed automatically upon reconnect
    private val pendingUpserts = ConcurrentHashMap<String, JSONObject>()
    private val pendingDeletes = ConcurrentHashMap<String, Long>()
    private var pendingInitialLocalPoints: List<UserPlacemark> = emptyList()

    fun joinRoom(config: CollabConfig, localMapPoints: List<UserPlacemark> = emptyList()) {
        val cleanRoom = config.cleanRoomCode
        val cleanUser = config.userName.trim()
        if (cleanRoom.isBlank() || cleanUser.isBlank()) return

        leaveRoom(clearPending = false)
        CollabConfig.save(appContext, config)
        activeConfig = config.copy(roomCode = cleanRoom, userName = cleanUser)
        shouldStayConnected = true
        reconnectAttempt = 0
        pendingInitialLocalPoints = if (config.autoSyncLocalOnJoin) localMapPoints else emptyList()

        _status.value = CollabStatus(
            isActive = true,
            isConnected = false,
            isConnecting = true,
            roomCode = cleanRoom,
            userName = cleanUser,
            areaName = config.areaName.trim(),
            pendingQueueCount = pendingUpserts.size + pendingDeletes.size,
            statusText = "Menghubungkan ke Room $cleanRoom..."
        )
        openWebSocket()
    }

    fun leaveRoom(clearPending: Boolean = true) {
        shouldStayConnected = false
        reconnectJob?.cancel()
        reconnectJob = null
        val ws = activeWs
        activeWs = null
        runCatching { ws?.close(1000, "User left room") }
        activeConfig = null
        pendingInitialLocalPoints = emptyList()
        if (clearPending) {
            pendingUpserts.clear()
            pendingDeletes.clear()
        }
        _status.value = CollabStatus(
            isActive = false,
            isConnected = false,
            isConnecting = false,
            statusText = "Offline (keluar dari room)"
        )
    }

    fun pushUpsert(pm: UserPlacemark) {
        val cfg = activeConfig ?: return
        val pointJson = placemarkToJson(pm, cfg)
        val payload = JSONObject().apply {
            put("type", "upsert")
            put("user", cfg.userName)
            put("area", cfg.areaName)
            put("point", pointJson)
        }
        val ws = activeWs
        if (ws != null && _status.value.isConnected && ws.send(payload.toString())) {
            pendingUpserts.remove(pm.id)
            pendingDeletes.remove(pm.id)
        } else {
            pendingDeletes.remove(pm.id)
            pendingUpserts[pm.id] = pointJson
        }
        updateQueueBadge()
    }

    fun pushDelete(pointId: String) {
        val cfg = activeConfig ?: return
        val now = System.currentTimeMillis()
        val payload = JSONObject().apply {
            put("type", "delete")
            put("pointId", pointId)
            put("user", cfg.userName)
            put("area", cfg.areaName)
            put("deletedAt", now)
        }
        val ws = activeWs
        if (ws != null && _status.value.isConnected && ws.send(payload.toString())) {
            pendingUpserts.remove(pointId)
            pendingDeletes.remove(pointId)
        } else {
            pendingUpserts.remove(pointId)
            pendingDeletes[pointId] = now
        }
        updateQueueBadge()
    }

    fun pushManualBatchSync(localPoints: List<UserPlacemark>) {
        val cfg = activeConfig ?: return
        val ws = activeWs ?: return
        if (!_status.value.isConnected) return
        sendSyncBatch(ws, cfg, localPoints)
    }

    private fun openWebSocket() {
        val cfg = activeConfig ?: return
        if (!shouldStayConnected) return

        val baseHttp = cfg.serverUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
        val wsBase = when {
            baseHttp.startsWith("https://") -> "wss://" + baseHttp.removePrefix("https://")
            baseHttp.startsWith("http://") -> "ws://" + baseHttp.removePrefix("http://")
            baseHttp.startsWith("wss://") || baseHttp.startsWith("ws://") -> baseHttp
            else -> "wss://$baseHttp"
        }

        val uri = Uri.parse("$wsBase/ws").buildUpon()
            .appendQueryParameter("room", cfg.cleanRoomCode)
            .appendQueryParameter("user", cfg.userName)
            .appendQueryParameter("area", cfg.areaName)
            .appendQueryParameter("device", "android")
            .appendQueryParameter("clientId", clientId)
            .build()
            .toString()

        val req = Request.Builder().url(uri).build()
        _status.value = _status.value.copy(
            isActive = true,
            isConnecting = true,
            statusText = "Menghubungkan ke Room ${cfg.cleanRoomCode}..."
        )

        activeWs = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                _status.value = _status.value.copy(
                    isActive = true,
                    isConnected = true,
                    isConnecting = false,
                    statusText = "LIVE • Room ${cfg.cleanRoomCode}"
                )
                flushPendingAndInitial(webSocket, cfg)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, null) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeWs === webSocket) activeWs = null
                if (shouldStayConnected) scheduleReconnect("Koneksi terputus — menyambung ulang...")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeWs === webSocket) activeWs = null
                if (shouldStayConnected) {
                    scheduleReconnect("Offline di lapangan — antre ${pendingUpserts.size + pendingDeletes.size} perubahan")
                }
            }
        })
    }

    private fun scheduleReconnect(reason: String) {
        reconnectJob?.cancel()
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(6)
        val backoffMs = (2000L * reconnectAttempt).coerceAtMost(12_000L)
        _status.value = _status.value.copy(
            isConnected = false,
            isConnecting = true,
            pendingQueueCount = pendingUpserts.size + pendingDeletes.size,
            statusText = reason
        )
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (isActive && shouldStayConnected) {
                openWebSocket()
            }
        }
    }

    private fun flushPendingAndInitial(ws: WebSocket, cfg: CollabConfig) {
        val initial = pendingInitialLocalPoints
        pendingInitialLocalPoints = emptyList()

        val ptsArr = JSONArray()
        val seenIds = HashSet<String>()
        for ((id, jsonObj) in pendingUpserts) {
            ptsArr.put(jsonObj)
            seenIds.add(id)
        }
        for (pm in initial) {
            if (pm.id !in seenIds && !pendingDeletes.containsKey(pm.id)) {
                ptsArr.put(placemarkToJson(pm, cfg))
                seenIds.add(pm.id)
            }
        }
        val delArr = JSONArray()
        for (id in pendingDeletes.keys) {
            delArr.put(id)
        }

        if (ptsArr.length() > 0 || delArr.length() > 0) {
            val batch = JSONObject().apply {
                put("type", "sync_batch")
                put("points", ptsArr)
                put("deletedIds", delArr)
            }
            if (ws.send(batch.toString())) {
                pendingUpserts.clear()
                pendingDeletes.clear()
                updateQueueBadge()
            }
        }
    }

    private fun sendSyncBatch(ws: WebSocket, cfg: CollabConfig, localPoints: List<UserPlacemark>) {
        val ptsArr = JSONArray()
        for (pm in localPoints.take(500)) {
            ptsArr.put(placemarkToJson(pm, cfg))
        }
        val batch = JSONObject().apply {
            put("type", "sync_batch")
            put("points", ptsArr)
        }
        ws.send(batch.toString())
    }

    private fun handleIncomingMessage(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = obj.optString("type")
        val members = parseMembers(obj.optJSONArray("members"))

        when (type) {
            "snapshot" -> {
                val pts = parsePoints(obj.optJSONArray("points"))
                val delIds = parseStringSet(obj.optJSONArray("deletedIds"))
                val acts = parseActivity(obj.optJSONArray("activity"))
                _status.value = _status.value.copy(
                    isConnected = true,
                    isConnecting = false,
                    members = members,
                    activity = acts,
                    statusText = "LIVE • Room ${_status.value.roomCode} (${members.size} online)"
                )
                onRemoteSnapshot(pts, delIds)
            }
            "presence" -> {
                _status.value = _status.value.copy(
                    members = members,
                    statusText = "LIVE • Room ${_status.value.roomCode} (${members.size} online)"
                )
            }
            "point_upserted" -> {
                val ptObj = obj.optJSONObject("point") ?: return
                val pt = parseSinglePoint(ptObj) ?: return
                val evt = obj.optJSONObject("event")?.let { parseSingleActivity(it) }
                val nextActs = if (evt != null) (listOf(evt) + _status.value.activity).take(30) else _status.value.activity
                _status.value = _status.value.copy(
                    members = if (members.isNotEmpty()) members else _status.value.members,
                    activity = nextActs
                )
                onRemotePointUpserted(pt, evt)
            }
            "point_deleted" -> {
                val pointId = obj.optString("pointId").takeIf { it.isNotBlank() } ?: return
                val evt = obj.optJSONObject("event")?.let { parseSingleActivity(it) }
                val nextActs = if (evt != null) (listOf(evt) + _status.value.activity).take(30) else _status.value.activity
                _status.value = _status.value.copy(
                    members = if (members.isNotEmpty()) members else _status.value.members,
                    activity = nextActs
                )
                onRemotePointDeleted(pointId, evt)
            }
        }
    }

    private fun updateQueueBadge() {
        _status.value = _status.value.copy(pendingQueueCount = pendingUpserts.size + pendingDeletes.size)
    }

    private fun placemarkToJson(pm: UserPlacemark, cfg: CollabConfig): JSONObject {
        val attrsObj = JSONObject()
        pm.attributes.forEach { (k, v) -> attrsObj.put(k, v) }
        val updatedBy = pm.collabUpdatedBy.ifBlank { cfg.userName }
        val createdBy = pm.collabCreatedBy.ifBlank { updatedBy }
        val area = pm.collabUpdatedByArea.ifBlank { cfg.areaName }
        attrsObj.put("collab_created_by", createdBy)
        attrsObj.put("collab_updated_by", updatedBy)
        if (area.isNotBlank()) attrsObj.put("collab_updated_by_area", area)
        attrsObj.put("collab_room_code", cfg.cleanRoomCode)

        return JSONObject().apply {
            put("id", pm.id)
            put("title", pm.title)
            put("description", pm.description)
            put("category", pm.category)
            put("colorHex", pm.colorHex)
            put("symbolId", pm.symbolId)
            put("folderPath", pm.folderPath)
            put("oreGrade", pm.oreGrade)
            put("miningMethod", pm.miningMethod)
            put("assayValue", pm.assayValue)
            put("attributes", attrsObj)
            put("latitude", pm.latitude)
            put("longitude", pm.longitude)
            if (pm.altitude != null) put("altitude", pm.altitude)
            if (pm.gpsAccuracyMeters != null) put("gpsAccuracyMeters", pm.gpsAccuracyMeters.toDouble())
            put("createdAt", pm.createdAt)
            put("updatedAt", pm.updatedAt)
            put("createdBy", createdBy)
            put("updatedBy", updatedBy)
            put("updatedByArea", area)
        }
    }

    private fun parsePoints(arr: JSONArray?): List<CollabRemotePoint> {
        if (arr == null) return emptyList()
        val list = ArrayList<CollabRemotePoint>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { parseSinglePoint(it) }?.let { list.add(it) }
        }
        return list
    }

    private fun parseSinglePoint(o: JSONObject): CollabRemotePoint? {
        val id = o.optString("id").trim()
        val lat = o.optDouble("latitude", Double.NaN)
        val lon = o.optDouble("longitude", Double.NaN)
        if (id.isBlank() || !lat.isFinite() || !lon.isFinite()) return null

        val attrs = mutableMapOf<String, String>()
        o.optJSONObject("attributes")?.let { a ->
            val keys = a.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                attrs[k] = a.optString(k, "")
            }
        }
        val updatedBy = o.optString("updatedBy", attrs["collab_updated_by"].orEmpty())
        val createdBy = o.optString("createdBy", attrs["collab_created_by"].orEmpty().ifBlank { updatedBy })
        val area = o.optString("updatedByArea", attrs["collab_updated_by_area"].orEmpty())
        if (createdBy.isNotBlank()) attrs["collab_created_by"] = createdBy
        if (updatedBy.isNotBlank()) attrs["collab_updated_by"] = updatedBy
        if (area.isNotBlank()) attrs["collab_updated_by_area"] = area

        val alt = if (o.has("altitude") && !o.isNull("altitude")) o.optDouble("altitude") else null
        val acc = if (o.has("gpsAccuracyMeters") && !o.isNull("gpsAccuracyMeters")) o.optDouble("gpsAccuracyMeters").toFloat() else null
        val now = System.currentTimeMillis()
        return CollabRemotePoint(
            id = id,
            title = o.optString("title", "Titik GC"),
            description = o.optString("description", ""),
            category = o.optString("category", "Titik Survei"),
            colorHex = o.optString("colorHex", "#E53935"),
            symbolId = o.optString("symbolId", "red_pin"),
            folderPath = o.optString("folderPath", ""),
            oreGrade = o.optString("oreGrade", ""),
            miningMethod = o.optString("miningMethod", ""),
            assayValue = o.optString("assayValue", ""),
            attributes = attrs,
            latitude = lat,
            longitude = lon,
            altitude = alt?.takeIf { it.isFinite() },
            gpsAccuracyMeters = acc?.takeIf { it.isFinite() },
            createdAt = o.optLong("createdAt", now),
            updatedAt = o.optLong("updatedAt", now),
            createdBy = createdBy,
            updatedBy = updatedBy,
            updatedByArea = area
        )
    }

    private fun parseMembers(arr: JSONArray?): List<CollabMember> {
        if (arr == null) return emptyList()
        val list = ArrayList<CollabMember>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                CollabMember(
                    clientId = o.optString("clientId", ""),
                    user = o.optString("user", "Tim"),
                    area = o.optString("area", ""),
                    device = o.optString("device", "mobile"),
                    lat = if (o.has("lat") && !o.isNull("lat")) o.optDouble("lat") else null,
                    lon = if (o.has("lon") && !o.isNull("lon")) o.optDouble("lon") else null
                )
            )
        }
        return list
    }

    private fun parseActivity(arr: JSONArray?): List<CollabActivityItem> {
        if (arr == null) return emptyList()
        val list = ArrayList<CollabActivityItem>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { parseSingleActivity(it) }?.let { list.add(it) }
        }
        return list
    }

    private fun parseSingleActivity(o: JSONObject): CollabActivityItem {
        return CollabActivityItem(
            id = o.optString("id", UUID.randomUUID().toString()),
            user = o.optString("user", "Tim"),
            area = o.optString("area", ""),
            action = o.optString("action", "edit"),
            pointId = o.optString("pointId", ""),
            pointTitle = o.optString("pointTitle", "Titik"),
            summary = o.optString("summary", ""),
            timestampMs = o.optLong("ts", System.currentTimeMillis())
        )
    }

    private fun parseStringSet(arr: JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        val out = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    fun shutdown() {
        leaveRoom(clearPending = true)
        httpClient.dispatcher.executorService.shutdown()
    }
}

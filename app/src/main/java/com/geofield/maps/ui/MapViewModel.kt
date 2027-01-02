package com.geofield.maps.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geofield.maps.data.DxfNeedsUtmZoneException
import com.geofield.maps.data.KmlImportResult
import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.data.MapRepository
import com.geofield.maps.data.PdfMapRecord
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.CoordFormat
import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.NormalizedRect
import com.geofield.maps.geopdf.PagePoint
import com.geofield.maps.geopdf.PdfTileSession
import com.geofield.maps.geopdf.RenderedPdfTile
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.KmlFeature
import com.geofield.maps.location.GpsLocationState
import com.geofield.maps.location.LocationTracker
import com.geofield.maps.osm.OsmBasemapStyle
import com.geofield.maps.wearsync.PhoneWearEvent
import com.geofield.maps.wearsync.PhoneWearSyncManager
import com.geofield.maps.wearsync.WearConnectionStatus
import com.geofield.maps.wearsync.WearSyncEventBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class MapToolMode {
    NORMAL,
    DROP_PIN_CROSSHAIR,
    MEASURE_DISTANCE,
    CALIBRATE_POINT_1,
    CALIBRATE_POINT_2
}

data class CameraJumpRequest(
    val targetPagePoint: PagePoint,
    val targetZoom: Float? = null,
    val nonce: Long = System.nanoTime()
)

data class CalibrationDraft(
    val p1Page: PagePoint? = null,
    val p1Geo: GeoPoint? = null,
    val p2Page: PagePoint? = null
)

data class PendingDxfImport(
    val layerId: String,
    val displayName: String,
    val stagedFile: File
)

data class MapUiState(
    val maps: List<PdfMapRecord> = emptyList(),
    val isLoadingLibrary: Boolean = true,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,

    // Active viewer state (supports both GeoPDF and OSM maps)
    val activeMap: PdfMapRecord? = null,
    val activeBitmap: Bitmap? = null,
    val activeTile: RenderedPdfTile? = null,
    val osmBasemapStyle: OsmBasemapStyle = OsmBasemapStyle.OSM_STANDARD,
    val osmCrosshairGeo: GeoPoint = GeoPoint(-2.55, 118.0),
    val osmMeasurePoints: List<GeoPoint> = emptyList(),
    val osmJump: OsmJumpRequest? = null,

    val placemarks: List<UserPlacemark> = emptyList(),
    val kmlLayers: List<KmlLayerRecord> = emptyList(),
    val showUserPlacemarks: Boolean = true,
    val recentSymbolIds: List<String> = listOf("Alert", "Parking", "red_pin", "green_pin", "yellow_pin", "blue_pin"),

    // Interactive map tools & Indonesia WGS84 UTM setting
    val toolMode: MapToolMode = MapToolMode.NORMAL,
    val coordFormat: CoordFormat = CoordFormat.UTM,
    val selectedUtmZone: IndonesiaUtmZone = IndonesiaUtmCatalog.AUTO,
    val crosshairPagePoint: PagePoint = PagePoint(0.5, 0.5),
    val measurePoints: List<PagePoint> = emptyList(),
    val cameraJump: CameraJumpRequest? = null,
    val calibrationDraft: CalibrationDraft = CalibrationDraft(),

    // Selection state
    val selectedPlacemark: UserPlacemark? = null,
    val selectedKmlFeature: Pair<String, KmlFeature>? = null,
    val editingPlacemarkDraft: PlacemarkDraft? = null,
    val pendingDxfImport: PendingDxfImport? = null,

    // Active Stakeout (Go-To XY coordinate) target
    val stakeoutTarget: com.geofield.maps.geopdf.StakeoutTarget? = null,

    // Wear OS Companion sync state
    val wearStatus: WearConnectionStatus = WearConnectionStatus(),

    // Appearance (Light / Night Dark Mode / System)
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,

    // Location Source (Internal Phone GPS + Barometer vs External RTK Mock vs Built-in NTRIP/BT RTK)
    val locationSourceMode: com.geofield.maps.location.LocationSourceMode = com.geofield.maps.location.LocationSourceMode.PHONE_GPS,

    // v5.1.0 Field Features
    val showMapLabels: Boolean = true,
    val autoWatermarkEnabled: Boolean = true,
    val hazardZones: List<com.geofield.maps.field.HazardZone> = emptyList(),
    val geofenceAlert: com.geofield.maps.field.GeofenceAlertState? = null,
    val unsafeRadiusMuted: Boolean = false,
    val ntripConfig: com.geofield.maps.location.NtripConfig = com.geofield.maps.location.NtripConfig(),
    val ntripStatus: com.geofield.maps.location.NtripClientStatus = com.geofield.maps.location.NtripClientStatus(),
    val btDiscovery: com.geofield.maps.location.BtDiscoveryState = com.geofield.maps.location.BtDiscoveryState(),
    val rtkVoiceEnabled: Boolean = true,
    val stakeoutVoiceEnabled: Boolean = true,
    val showBullseyeMode: Boolean = false,

    // v5.3.0 Field Upgrades
    val isTouchLocked: Boolean = false,
    val showBingSatelliteUnderlay: Boolean = false,
    val pdfOpacity: Float = 1.0f,
    val outOfBoundsGpsBanner: Boolean = false,
    val stakeoutQueue: List<com.geofield.maps.geopdf.StakeoutTarget> = emptyList(),
    val stakeoutQueueIndex: Int = 0,
    val completedStakeoutLabels: Set<String> = emptySet(),
    // v7.0.0 Follow GPS & Instant Viewport Resume
    val isFollowingGps: Boolean = false,
    val restoredPdfZoom: Float = 1f,
    val restoredPdfPanX: Float = 0f,
    val restoredPdfPanY: Float = 0f,
    val restoredOsmLat: Double? = null,
    val restoredOsmLon: Double? = null,
    val restoredOsmZoom: Double? = null,
    // v7.2.0 Real-Time Online Shift Grade Control Collaboration
    val collabConfig: com.geofield.maps.field.CollabConfig = com.geofield.maps.field.CollabConfig(),
    val collabStatus: com.geofield.maps.field.CollabStatus = com.geofield.maps.field.CollabStatus()
) {
    fun visiblePlacemarks(): List<UserPlacemark> {
        val visibleLayerIds = kmlLayers.filter { it.isVisible }.map { it.id }.toSet()
        return placemarks.filter { pm ->
            if (pm.sourceLayerId == null) showUserPlacemarks
            else pm.sourceLayerId in visibleLayerIds
        }
    }
}

data class PlacemarkDraft(
    val existingId: String? = null,
    val title: String = "",
    val description: String = "",
    val category: String = "Titik Survei",
    val colorHex: String = "#E53935",
    val symbolId: String = "red_pin",
    val sourceLayerId: String? = null,
    val folderPath: String = "",
    val oreGrade: String = "",
    val miningMethod: String = "",
    val assayValue: String = "",
    val attributes: Map<String, String> = emptyMap(),
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Double? = null,
    val pageX: Double? = null,
    val pageY: Double? = null,
    val gpsAccuracyMeters: Float? = null,
    val photoPath: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

enum class ExportDestination {
    SAVE_TO_DEVICE,
    QUICK_SHARE,
    WHATSAPP,
    OTHER_PLATFORMS
}

sealed interface UiEvent {
    data class Toast(val message: String) : UiEvent
    data class ShareFile(
        val file: File,
        val mimeType: String,
        val destination: ExportDestination = ExportDestination.OTHER_PLATFORMS
    ) : UiEvent
    data object OpenMockLocationSettings : UiEvent
}

class MapViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MapRepository(application)
    private val locationTracker = LocationTracker(application)
    private val compassTracker = com.geofield.maps.location.CompassTracker(application)
    private val wearSyncManager = PhoneWearSyncManager(application)
    private val stakeoutVoiceCoach = StakeoutVoiceCoach(application)
    private val liveIslandManager = com.geofield.maps.field.LiveIslandNotificationManager(application)
    private val ntripClient = com.geofield.maps.location.NtripGnssClient(application) { fix ->
        locationTracker.injectExternalNmeaFix(fix)
    }
    private val collabManager = com.geofield.maps.field.LiveCollabSyncManager(
        context = application,
        onRemoteSnapshot = { points, deletedIds -> applyRemoteCollabSnapshot(points, deletedIds) },
        onRemotePointUpserted = { point, event -> applyRemoteCollabUpsert(point, event) },
        onRemotePointDeleted = { pointId, event -> applyRemoteCollabDelete(pointId, event) }
    )
    private val prefs = application.getSharedPreferences("amm_maps_prefs", Context.MODE_PRIVATE)
    private var lastStakeoutIslandPushMs = 0L

    private var tileSession: PdfTileSession? = null
    private var tileRenderJob: Job? = null

    private val initialLocationSource = com.geofield.maps.location.LocationSourceMode.fromPref(
        prefs.getString("location_source_mode", "PHONE_GPS")
    )

    private val _uiState = MutableStateFlow(
        MapUiState(
            selectedUtmZone = IndonesiaUtmCatalog.byId(prefs.getString("utm_zone_id", "AUTO")),
            themeMode = AppThemeMode.fromPref(prefs.getString("theme_mode", "SYSTEM")),
            locationSourceMode = initialLocationSource,
            showMapLabels = prefs.getBoolean("show_map_labels", true),
            autoWatermarkEnabled = prefs.getBoolean("auto_watermark", true),
            rtkVoiceEnabled = prefs.getBoolean("rtk_voice_enabled", true),
            stakeoutVoiceEnabled = prefs.getBoolean("stakeout_voice", true)
        )
    )
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    val gpsState: StateFlow<GpsLocationState> = locationTracker.state
    val compassState: StateFlow<com.geofield.maps.location.CompassState> = compassTracker.state

    private var lastGeofenceWatchPushMs = 0L
    private var lastSpokenRtkQuality: com.geofield.maps.location.RtkFixQuality? = null

    fun startCompass() = compassTracker.start()
    fun stopCompass() = compassTracker.stop()

    fun setLocationSourceMode(
        mode: com.geofield.maps.location.LocationSourceMode,
        openSettingsIfExternal: Boolean = true
    ) {
        prefs.edit().putString("location_source_mode", mode.prefValue).apply()
        locationTracker.setLocationSourceMode(mode)
        _uiState.update { it.copy(locationSourceMode = mode) }
        when (mode) {
            com.geofield.maps.location.LocationSourceMode.EXTERNAL_RTK_MOCK -> {
                if (openSettingsIfExternal) {
                    _events.tryEmit(UiEvent.OpenMockLocationSettings)
                }
                emitToast("Sumber lokasi: Alat Eksternal (RTK GNSS / Mock Location)")
            }
            com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT -> {
                emitToast("Sumber lokasi: Klien NTRIP / Bluetooth RTK Bawaan")
            }
            com.geofield.maps.location.LocationSourceMode.PHONE_GPS -> {
                ntripClient.disconnect()
                emitToast("Sumber lokasi: GPS HP (Internal + Barometer)")
            }
        }
    }

    fun requestOpenMockLocationSettings() {
        _events.tryEmit(UiEvent.OpenMockLocationSettings)
    }

    fun shareActivePdfMap() {
        val map = _uiState.value.activeMap ?: return
        if (map.isOsmMap) {
            emitToast("Peta OSM tidak memiliki file PDF")
            return
        }
        val pdfFile = File(map.filePath)
        if (!pdfFile.exists()) {
            emitToast("File PDF tidak ditemukan di perangkat")
            return
        }
        _events.tryEmit(UiEvent.ShareFile(pdfFile, "application/pdf", ExportDestination.OTHER_PLATFORMS))
    }

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    init {
        locationTracker.setLocationSourceMode(initialLocationSource)
        refreshLibrary(autoResumeLastMap = true)
        refreshWearStatus()
        observeWearEvents()
        observeNtripAndLiveFieldEngines()
    }

    private fun observeNtripAndLiveFieldEngines() {
        // 1) Observe Stonex NTRIP / Internal Radio RTK status + speak Fix/Float/Single changes + base change alerts
        _uiState.update {
            it.copy(
                ntripConfig = com.geofield.maps.location.NtripConfig.load(getApplication()),
                collabConfig = com.geofield.maps.field.CollabConfig.load(getApplication())
            )
        }
        viewModelScope.launch {
            collabManager.status.collect { st ->
                _uiState.update { it.copy(collabStatus = st) }
            }
        }
        viewModelScope.launch {
            var lastNotifiedBaseAlert: String? = null
            ntripClient.status.collect { st ->
                _uiState.update { it.copy(ntripStatus = st) }
                val q = st.latestFix?.fixQuality
                if (q != null && q != lastSpokenRtkQuality) {
                    lastSpokenRtkQuality = q
                    if (_uiState.value.rtkVoiceEnabled) {
                        stakeoutVoiceCoach.speakRtkStatus(q)
                    }
                }
                val bAlert = st.baseChangeAlert
                if (bAlert != null && bAlert != lastNotifiedBaseAlert) {
                    lastNotifiedBaseAlert = bAlert
                    emitToast(bAlert)
                }
            }
        }

        // 1B) Observe live Bluetooth RTK GNSS discovery & pairing state
        viewModelScope.launch {
            ntripClient.btDiscovery.collect { bt ->
                _uiState.update { it.copy(btDiscovery = bt) }
            }
        }

        // 2A) SPAM PANIC VIBRATION loop (rapid-fire bursts every 1.15s while inside unsafe radius & unmuted)
        viewModelScope.launch {
            while (true) {
                delay(1150L)
                val st = _uiState.value
                val alert = st.geofenceAlert
                if (st.hazardZones.any { it.isEnabled } && alert != null && alert.isInside && !st.unsafeRadiusMuted) {
                    stakeoutVoiceCoach.triggerPanicVibrationBurst()
                }
            }
        }

        // 2B) Repeating Unsafe Radius TTS + Wear OS alert loop
        viewModelScope.launch {
            while (true) {
                delay(4200L)
                val st = _uiState.value
                val alert = st.geofenceAlert
                if (st.hazardZones.any { it.isEnabled } && alert != null && alert.isInside && !st.unsafeRadiusMuted) {
                    stakeoutVoiceCoach.speakUnsafeRadiusAlert()
                    wearSyncManager.sendGeofenceAlertToWatch(
                        zoneName = alert.zoneName,
                        kindLabel = alert.kind.label,
                        isInside = true,
                        distanceMeters = 0.0
                    )
                }
            }
        }

        // 3) Live GPS Stakeout guidance + Auto-Next Multi-Point Stakeout + Background Foreground Service + Hyper Island + Instant Unsafe Radius evaluation
        viewModelScope.launch {
            var arrivedSinceMs = 0L
            gpsState.collect { gps ->
                val state = _uiState.value
                val activeMap = state.activeMap
                if (gps.hasFix && activeMap != null && !activeMap.isOsmMap && activeMap.transform.isGeoreferenced) {
                    val pt = activeMap.transform.geoToPage(gps.latitude!!, gps.longitude!!)
                    val outside = pt == null || !activeMap.transform.viewportRect.contains(pt, 0.08)
                    if (!outside && state.outOfBoundsGpsBanner) {
                        _uiState.update { it.copy(outOfBoundsGpsBanner = false) }
                    }
                }

                if (state.stakeoutTarget != null && gps.hasFix) {
                    stakeoutVoiceCoach.updateGuidance(
                        enabled = state.stakeoutVoiceEnabled,
                        target = state.stakeoutTarget,
                        gps = gps,
                        headingDeg = compassState.value.azimuthDeg
                    )
                    val userGeo = GeoPoint(gps.latitude!!, gps.longitude!!, gps.altitude)
                    val dist = com.geofield.maps.geopdf.GeoMath.distanceMeters(userGeo, state.stakeoutTarget.geoPoint)
                    val brg = com.geofield.maps.geopdf.GeoMath.bearingDegrees(userGeo, state.stakeoutTarget.geoPoint)
                    val distStr = if (dist < 1.0) String.format(java.util.Locale.US, "%.0f cm", dist * 100.0)
                    else com.geofield.maps.geopdf.GeoMath.formatDistance(dist)

                    // Multi-Point Auto-Next when within <= 20 cm for 2 seconds
                    if (state.stakeoutQueue.size > 1 && dist <= 0.20) {
                        val nowMs = System.currentTimeMillis()
                        if (arrivedSinceMs == 0L) arrivedSinceMs = nowMs
                        else if (nowMs - arrivedSinceMs >= 2000L) {
                            arrivedSinceMs = 0L
                            advanceStakeoutQueue(markCurrentDone = true)
                        }
                    } else {
                        arrivedSinceMs = 0L
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastStakeoutIslandPushMs >= 1500L) {
                        lastStakeoutIslandPushMs = now
                        val queuePrefix = if (state.stakeoutQueue.size > 1) {
                            "[${state.stakeoutQueueIndex + 1}/${state.stakeoutQueue.size}] "
                        } else ""
                        liveIslandManager.updateStakeoutIsland(
                            targetLabel = "$queuePrefix${state.stakeoutTarget.label}",
                            distanceLabel = distStr,
                            directionSummary = String.format(java.util.Locale.US, "Az %.0f° (%s)", brg, com.geofield.maps.geopdf.GeoMath.cardinalDirection(brg)),
                            arrived = dist <= 1.5
                        )
                        syncBackgroundForegroundService()
                    }
                } else {
                    arrivedSinceMs = 0L
                    liveIslandManager.clearStakeoutIsland()
                }

                reEvaluateHazardZonesNow(gps)
            }
        }
    }

    private fun syncBackgroundForegroundService() {
        val st = _uiState.value
        val app = getApplication<Application>()
        val alert = st.geofenceAlert
        val hasEnabledZones = st.hazardZones.any { it.isEnabled }
        val target = st.stakeoutTarget

        when {
            alert != null && alert.isInside && hasEnabledZones -> {
                com.geofield.maps.field.FieldAlertForegroundService.startOrUpdate(
                    context = app,
                    title = "ZONA TIDAK AMAN!",
                    body = "Anda berada di ${alert.zoneName} — segera menjauh!",
                    chip = "BAHAYA",
                    urgent = true
                )
            }
            target != null -> {
                val gps = gpsState.value
                val distStr = if (gps.hasFix) {
                    val d = com.geofield.maps.geopdf.GeoMath.distanceMeters(
                        GeoPoint(gps.latitude!!, gps.longitude!!, gps.altitude),
                        target.geoPoint
                    )
                    if (d < 1.0) String.format(java.util.Locale.US, "%.0f cm", d * 100.0)
                    else com.geofield.maps.geopdf.GeoMath.formatDistance(d)
                } else "Cari GPS"
                com.geofield.maps.field.FieldAlertForegroundService.startOrUpdate(
                    context = app,
                    title = "STAKEOUT • $distStr",
                    body = target.label,
                    chip = distStr,
                    urgent = false
                )
            }
            hasEnabledZones -> {
                com.geofield.maps.field.FieldAlertForegroundService.startOrUpdate(
                    context = app,
                    title = "Pemantauan Radius Tidak Aman",
                    body = "${st.hazardZones.count { it.isEnabled }} zona dipantau di background",
                    chip = "PANTAU",
                    urgent = false
                )
            }
            else -> {
                com.geofield.maps.field.FieldAlertForegroundService.stop(app)
            }
        }
    }

    /** Immediately evaluates active unsafe radius zones with zero delay and clears all alerts/vibrations/notifications when removed or exited. */
    private fun reEvaluateHazardZonesNow(gps: GpsLocationState = gpsState.value) {
        val state = _uiState.value
        val activeZones = state.hazardZones.filter { it.isEnabled }
        if (gps.hasFix && activeZones.isNotEmpty()) {
            val alert = com.geofield.maps.field.GeofenceHazardEngine.evaluate(
                userGeo = GeoPoint(gps.latitude!!, gps.longitude!!, gps.altitude),
                zones = activeZones,
                layers = state.kmlLayers
            )
            val prev = state.geofenceAlert
            if (alert != prev) {
                val leavingUnsafe = prev?.isInside == true && alert?.isInside != true
                _uiState.update {
                    it.copy(
                        geofenceAlert = alert,
                        unsafeRadiusMuted = if (leavingUnsafe) false else it.unsafeRadiusMuted
                    )
                }
                if (leavingUnsafe || alert == null) {
                    stakeoutVoiceCoach.stopAllAlerts()
                    liveIslandManager.clearUnsafeRadiusIsland()
                    viewModelScope.launch {
                        wearSyncManager.sendGeofenceAlertToWatch(
                            zoneName = prev?.zoneName ?: "",
                            kindLabel = prev?.kind?.label ?: "",
                            isInside = false,
                            distanceMeters = 999.0
                        )
                    }
                }
                syncBackgroundForegroundService()
            }
            if (alert != null) {
                liveIslandManager.showUnsafeRadiusIsland(
                    zoneName = alert.zoneName,
                    isInside = alert.isInside,
                    distanceMeters = alert.distanceToEdgeMeters
                )
                if (alert.isInside) {
                    if (prev?.isInside != true && !_uiState.value.unsafeRadiusMuted) {
                        stakeoutVoiceCoach.speakUnsafeRadiusAlert()
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastGeofenceWatchPushMs > 4000L || prev?.isInside != true) {
                        lastGeofenceWatchPushMs = now
                        viewModelScope.launch {
                            wearSyncManager.sendGeofenceAlertToWatch(
                                zoneName = alert.zoneName,
                                kindLabel = alert.kind.label,
                                isInside = true,
                                distanceMeters = 0.0
                            )
                        }
                    }
                }
            } else {
                liveIslandManager.clearUnsafeRadiusIsland()
            }
        } else {
            val hadAlert = state.geofenceAlert != null
            if (hadAlert || state.unsafeRadiusMuted) {
                _uiState.update { it.copy(geofenceAlert = null, unsafeRadiusMuted = false) }
            }
            stakeoutVoiceCoach.stopAllAlerts()
            liveIslandManager.clearUnsafeRadiusIsland()
            syncBackgroundForegroundService()
            if (hadAlert) {
                viewModelScope.launch {
                    wearSyncManager.sendGeofenceAlertToWatch(
                        zoneName = "",
                        kindLabel = "",
                        isInside = false,
                        distanceMeters = 999.0
                    )
                }
            }
        }
    }

    private fun observeWearEvents() {
        viewModelScope.launch {
            WearSyncEventBus.events.collect { event ->
                when (event) {
                    is PhoneWearEvent.PointAddedFromWatch -> {
                        val active = _uiState.value.activeMap
                        if (active != null && active.id == event.mapId) {
                            var updated = repository.getPlacemarks(active.id)
                            val cSt = _uiState.value.collabStatus
                            if (cSt.isActive) {
                                val newest = updated.maxByOrNull { it.createdAt }
                                if (newest != null && newest.collabUpdatedBy.isBlank()) {
                                    val tagged = newest.withCollabAuthor(cSt.userName, cSt.areaName, cSt.roomCode, isNew = true)
                                    repository.savePlacemark(tagged)
                                    collabManager.pushUpsert(tagged)
                                    updated = repository.getPlacemarks(active.id)
                                }
                            }
                            _uiState.update { it.copy(placemarks = updated) }
                        }
                        refreshLibrary()
                        emitToast("Titik baru dari Wear OS: ${event.title}")
                    }
                    is PhoneWearEvent.FocusPointRequested -> {
                        val active = _uiState.value.activeMap
                        if (active != null && active.id == event.mapId) {
                            val target = _uiState.value.placemarks.firstOrNull { it.id == event.pointId }
                                ?: repository.getPlacemarks(active.id).firstOrNull { it.id == event.pointId }
                            if (target != null) {
                                jumpCameraToPlacemark(target)
                                emitToast("Fokus dari Wear OS: ${target.title}")
                            }
                        } else {
                            val mapToOpen = repository.getAllMaps().firstOrNull { it.id == event.mapId }
                            if (mapToOpen != null) {
                                openMap(mapToOpen)
                                delay(400L)
                                val target = repository.getPlacemarks(mapToOpen.id).firstOrNull { it.id == event.pointId }
                                if (target != null) {
                                    jumpCameraToPlacemark(target)
                                    emitToast("Fokus dari Wear OS: ${target.title}")
                                }
                            }
                        }
                    }
                    is PhoneWearEvent.SyncRequested -> {
                        syncActiveMapToWatch(forcePushImage = true)
                    }
                }
            }
        }
    }

    fun refreshWearStatus() {
        viewModelScope.launch {
            val status = wearSyncManager.checkConnectedWatches()
            _uiState.update { it.copy(wearStatus = status) }
        }
    }

    fun manualSyncToWatch() {
        viewModelScope.launch {
            val status = wearSyncManager.checkConnectedWatches()
            _uiState.update { it.copy(wearStatus = status) }
            val ok = pushCurrentStateToWatch(forcePushImage = true)
            emitToast(
                when {
                    !status.isAvailable -> "Layanan Google Play Wear OS tidak tersedia"
                    !status.isConnected -> "Data siap disinkron saat jam Wear OS terhubung"
                    ok -> "Peta & titik disinkron ke ${status.connectedWatchNames.first()}"
                    else -> "Gagal menyinkronkan ke Wear OS"
                }
            )
        }
    }

    private fun syncActiveMapToWatch(forcePushImage: Boolean = false) {
        viewModelScope.launch {
            pushCurrentStateToWatch(forcePushImage = forcePushImage)
        }
    }

    private suspend fun pushCurrentStateToWatch(forcePushImage: Boolean = false): Boolean {
        val state = _uiState.value
        val targetMap = state.activeMap ?: state.maps.firstOrNull() ?: repository.getAllMaps().firstOrNull()
        val placemarks = if (state.activeMap != null) {
            state.placemarks
        } else {
            targetMap?.let { repository.getPlacemarks(it.id) }.orEmpty()
        }
        return wearSyncManager.pushMapStateToWatch(
            map = targetMap,
            placemarks = placemarks,
            utmZone = state.selectedUtmZone,
            activeBitmap = if (state.activeMap?.id == targetMap?.id) state.activeBitmap else null,
            forcePushImage = forcePushImage,
            stakeoutTarget = state.stakeoutTarget
        )
    }

    private fun pdfBaseCacheFile(mapId: String): File {
        val dir = File(getApplication<Application>().cacheDir, "pdf_base_cache")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$mapId.jpg")
    }

    fun persistPdfCameraState(mapId: String, zoom: Float, panX: Float, panY: Float) {
        if (!zoom.isFinite() || !panX.isFinite() || !panY.isFinite()) return
        prefs.edit()
            .putFloat("pdf_zoom_$mapId", zoom.coerceIn(0.85f, 25f))
            .putFloat("pdf_panx_$mapId", panX)
            .putFloat("pdf_pany_$mapId", panY)
            .apply()
    }

    fun persistOsmCameraState(mapId: String, lat: Double, lon: Double, zoom: Double) {
        if (!lat.isFinite() || !lon.isFinite() || !zoom.isFinite()) return
        prefs.edit()
            .putString("osm_lat_$mapId", lat.toString())
            .putString("osm_lon_$mapId", lon.toString())
            .putString("osm_zoom_$mapId", zoom.toString())
            .apply()
    }

    fun refreshLibrary(autoResumeLastMap: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingLibrary = true) }
            val list = repository.getAllMaps()
            _uiState.update { it.copy(maps = list, isLoadingLibrary = false) }
            if (autoResumeLastMap && _uiState.value.activeMap == null) {
                val lastId = prefs.getString("last_open_map_id", null)
                if (!lastId.isNullOrBlank()) {
                    val lastRecord = list.firstOrNull { it.id == lastId }
                    if (lastRecord != null) {
                        openMap(lastRecord)
                    }
                }
            }
        }
    }

    fun importPdf(uri: Uri, openAfterImport: Boolean = true) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Membaca PDF & metadata georeference...") }
            try {
                val imported = repository.importPdfFromUri(uri)
                val updatedList = repository.getAllMaps()
                _uiState.update { it.copy(maps = updatedList, isBusy = false, busyMessage = null) }
                val geoNote = if (imported.transform.isGeoreferenced) {
                    "GeoPDF terdeteksi (${imported.transform.crsName})"
                } else {
                    "PDF dibuka (tanpa georeference — bisa dikalibrasi manual)"
                }
                emitToast(geoNote)
                if (openAfterImport) {
                    openMap(imported)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal mengimpor PDF: ${e.message ?: "kesalahan tidak diketahui"}")
            }
        }
    }

    fun createAndOpenOsmMap(customName: String) {
        viewModelScope.launch {
            try {
                val created = repository.createOsmMap(customName)
                val updatedList = repository.getAllMaps()
                _uiState.update { it.copy(maps = updatedList) }
                openMap(created)
            } catch (e: Exception) {
                emitToast("Gagal membuat peta OSM: ${e.message}")
            }
        }
    }

    fun openMap(record: PdfMapRecord) {
        viewModelScope.launch {
            tileRenderJob?.cancel()
            tileSession?.close()
            tileSession = null

            prefs.edit().putString("last_open_map_id", record.id).apply()

            if (record.isOsmMap) {
                repository.touchMapOpened(record.id)
                val placemarks = repository.getPlacemarks(record.id)
                val layers = repository.getLoadedLayers(record.id)
                val savedLat = prefs.getString("osm_lat_${record.id}", null)?.toDoubleOrNull()
                val savedLon = prefs.getString("osm_lon_${record.id}", null)?.toDoubleOrNull()
                val savedZoom = prefs.getString("osm_zoom_${record.id}", null)?.toDoubleOrNull()
                _uiState.update {
                    it.copy(
                        activeMap = record,
                        activeBitmap = null,
                        activeTile = null,
                        placemarks = placemarks,
                        kmlLayers = layers,
                        toolMode = MapToolMode.NORMAL,
                        measurePoints = emptyList(),
                        osmMeasurePoints = emptyList(),
                        selectedPlacemark = null,
                        selectedKmlFeature = null,
                        isFollowingGps = false,
                        restoredOsmLat = savedLat,
                        restoredOsmLon = savedLon,
                        restoredOsmZoom = savedZoom,
                        isBusy = false,
                        busyMessage = null
                    )
                }
                syncActiveMapToWatch()
                return@launch
            }

            val savedZoom = prefs.getFloat("pdf_zoom_${record.id}", 1f).coerceIn(0.85f, 25f)
            val savedPanX = prefs.getFloat("pdf_panx_${record.id}", 0f)
            val savedPanY = prefs.getFloat("pdf_pany_${record.id}", 0f)
            val pdfFile = File(record.filePath)
            val cacheFile = pdfBaseCacheFile(record.id)

            // Instant Resume Path: if cached base bitmap exists, open IMMEDIATELY without "Membuka peta PDF..." spinner!
            val cachedBmp: android.graphics.Bitmap? = withContext(Dispatchers.IO) {
                if (cacheFile.exists() && cacheFile.length() > 4096L &&
                    (!pdfFile.exists() || cacheFile.lastModified() >= pdfFile.lastModified())
                ) {
                    runCatching { android.graphics.BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
                } else null
            }

            if (cachedBmp != null) {
                repository.touchMapOpened(record.id)
                val placemarks = repository.getPlacemarks(record.id)
                val layers = repository.getLoadedLayers(record.id)
                _uiState.update {
                    it.copy(
                        activeMap = record,
                        activeBitmap = cachedBmp,
                        activeTile = null,
                        placemarks = placemarks,
                        kmlLayers = layers,
                        toolMode = MapToolMode.NORMAL,
                        measurePoints = emptyList(),
                        osmMeasurePoints = emptyList(),
                        selectedPlacemark = null,
                        selectedKmlFeature = null,
                        isFollowingGps = false,
                        restoredPdfZoom = savedZoom,
                        restoredPdfPanX = savedPanX,
                        restoredPdfPanY = savedPanY,
                        isBusy = false,
                        busyMessage = null
                    )
                }
                // Silently attach PdfTileSession in background so deep zoom stays vector-sharp
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        if (pdfFile.exists()) {
                            val bgSession = PdfTileSession(pdfFile, pageIndex = 0)
                            if (_uiState.value.activeMap?.id == record.id) {
                                tileSession = bgSession
                            } else {
                                bgSession.close()
                            }
                        }
                    }
                }
                syncActiveMapToWatch()
                return@launch
            }

            // First-time open path: render PDF base page and persist fast JPEG cache for instant future opens
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Membuka peta PDF...",
                    activeTile = null,
                    toolMode = MapToolMode.NORMAL,
                    measurePoints = emptyList(),
                    osmMeasurePoints = emptyList(),
                    selectedPlacemark = null,
                    selectedKmlFeature = null
                )
            }
            try {
                repository.touchMapOpened(record.id)
                val session = PdfTileSession(pdfFile, pageIndex = 0)
                val rendered = session.renderBasePage(maxDimensionPx = 2200)
                tileSession = session

                // Save base bitmap to disk cache asynchronously so reopening never re-renders PDF
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        java.io.FileOutputStream(cacheFile).use { fos ->
                            rendered.bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, fos)
                        }
                    }
                }

                val placemarks = repository.getPlacemarks(record.id)
                val layers = repository.getLoadedLayers(record.id)

                _uiState.update {
                    it.copy(
                        activeMap = record,
                        activeBitmap = rendered.bitmap,
                        activeTile = null,
                        placemarks = placemarks,
                        kmlLayers = layers,
                        crosshairPagePoint = PagePoint(0.5, 0.5),
                        isFollowingGps = false,
                        restoredPdfZoom = savedZoom,
                        restoredPdfPanX = savedPanX,
                        restoredPdfPanY = savedPanY,
                        isBusy = false,
                        busyMessage = null
                    )
                }
                syncActiveMapToWatch()
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal membuka PDF: ${e.message}")
            }
        }
    }

    fun onMapViewportChanged(
        visiblePageRect: NormalizedRect,
        zoom: Float,
        canvasWidthPx: Int,
        canvasHeightPx: Int
    ) {
        if (zoom <= 1.35f) {
            tileRenderJob?.cancel()
            if (_uiState.value.activeTile != null) {
                _uiState.update { it.copy(activeTile = null) }
            }
            return
        }

        val session = tileSession ?: return
        tileRenderJob?.cancel()
        tileRenderJob = viewModelScope.launch {
            delay(110L)
            val maxW = (canvasWidthPx * 1.25f).toInt().coerceIn(720, 1920)
            val maxH = (canvasHeightPx * 1.25f).toInt().coerceIn(720, 1920)
            val tile = runCatching {
                session.renderViewportTile(
                    region = visiblePageRect,
                    maxTileWidthPx = maxW,
                    maxTileHeightPx = maxH
                )
            }.getOrNull()
            if (tile != null) {
                _uiState.update { it.copy(activeTile = tile) }
            }
        }
    }

    fun closeActiveMap() {
        prefs.edit().remove("last_open_map_id").apply()
        locationTracker.stopTracking()
        tileRenderJob?.cancel()
        tileSession?.close()
        tileSession = null
        _uiState.update {
            it.copy(
                activeMap = null,
                activeBitmap = null,
                activeTile = null,
                placemarks = emptyList(),
                kmlLayers = emptyList(),
                selectedPlacemark = null,
                selectedKmlFeature = null,
                editingPlacemarkDraft = null,
                toolMode = MapToolMode.NORMAL,
                measurePoints = emptyList(),
                osmMeasurePoints = emptyList(),
                isFollowingGps = false
            )
        }
        refreshLibrary(autoResumeLastMap = false)
    }

    fun deleteMap(record: PdfMapRecord) {
        viewModelScope.launch {
            repository.deleteMap(record)
            emitToast("Peta \"${record.name}\" dihapus")
            refreshLibrary()
        }
    }

    // --- OSM Basemap Switcher ---

    fun selectOsmBasemap(style: OsmBasemapStyle) {
        _uiState.update { it.copy(osmBasemapStyle = style) }
        emitToast("Peta dasar: ${style.label}")
    }

    fun cycleOsmBasemap() {
        val styles = OsmBasemapStyle.entries
        _uiState.update { state ->
            val next = styles[(styles.indexOf(state.osmBasemapStyle) + 1) % styles.size]
            emitToast("Peta dasar: ${next.label}")
            state.copy(osmBasemapStyle = next)
        }
    }

    fun updateOsmCrosshairGeo(geo: GeoPoint) {
        _uiState.update { it.copy(osmCrosshairGeo = geo) }
    }

    // --- Indonesia WGS 1984 UTM Zone Selection ---

    fun setSelectedUtmZone(zone: IndonesiaUtmZone) {
        prefs.edit().putString("utm_zone_id", zone.id).apply()
        _uiState.update {
            it.copy(
                selectedUtmZone = zone,
                coordFormat = CoordFormat.UTM
            )
        }
        emitToast("Zona koordinat diatur ke ${zone.label}")
        syncActiveMapToWatch()
    }

    // --- KML / KMZ / DXF Import ---

    fun importKmlOrKmz(uri: Uri) {
        val map = _uiState.value.activeMap ?: return
        val resolver = getApplication<Application>().contentResolver
        val uriLower = uri.toString().lowercase()
        val mime = resolver.getType(uri)?.lowercase().orEmpty()
        var displayNameLower = ""
        runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) displayNameLower = c.getString(0)?.lowercase().orEmpty()
            }
        }
        if (displayNameLower.endsWith(".csv") || displayNameLower.endsWith(".txt") ||
            uriLower.endsWith(".csv") || mime.contains("csv") || mime == "text/comma-separated-values"
        ) {
            importCsvPoints(uri)
            return
        }
        val utmPref = _uiState.value.selectedUtmZone
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Membaca file KML/KMZ/DXF...") }
            try {
                val result = repository.importKmlOrKmzFromUri(map.id, map.transform, uri, utmPref)
                finishLayerImport(map, result)
            } catch (needsUtm: DxfNeedsUtmZoneException) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = null,
                        pendingDxfImport = PendingDxfImport(
                            layerId = needsUtm.layerId,
                            displayName = needsUtm.displayName,
                            stagedFile = needsUtm.stagedFile
                        )
                    )
                }
                emitToast("File DXF menggunakan koordinat UTM — pilih Zona UTM Indonesia")
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal membaca KML/KMZ/DXF: ${e.message ?: "format tidak valid"}")
            }
        }
    }

    fun confirmPendingDxfUtmZone(zone: IndonesiaUtmZone) {
        val map = _uiState.value.activeMap ?: return
        val pending = _uiState.value.pendingDxfImport ?: return
        setSelectedUtmZone(zone)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    pendingDxfImport = null,
                    isBusy = true,
                    busyMessage = "Mengonversi DXF (${zone.shortCode})..."
                )
            }
            try {
                val result = repository.completePendingDxfImport(
                    mapId = map.id,
                    transform = map.transform,
                    layerId = pending.layerId,
                    displayName = pending.displayName,
                    stagedFile = pending.stagedFile,
                    chosenUtmZone = zone
                )
                finishLayerImport(map, result)
            } catch (e: Exception) {
                runCatching { pending.stagedFile.delete() }
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal memuat DXF: ${e.message ?: "format tidak valid"}")
            }
        }
    }

    fun cancelPendingDxfImport() {
        val pending = _uiState.value.pendingDxfImport
        _uiState.update { it.copy(pendingDxfImport = null) }
        if (pending != null) {
            runCatching { pending.stagedFile.delete() }
        }
    }

    private suspend fun finishLayerImport(map: PdfMapRecord, result: KmlImportResult) {
        val updatedLayers = repository.getLoadedLayers(map.id)
        val updatedPlacemarks = repository.getPlacemarks(map.id)
        _uiState.update {
            it.copy(
                kmlLayers = updatedLayers,
                placemarks = updatedPlacemarks,
                isBusy = false,
                busyMessage = null
            )
        }
        syncActiveMapToWatch()

        val summary = buildString {
            append("Layer \"${result.layer.name}\" dimuat")
            if (result.importedPointsCount > 0) {
                append(" (${result.importedPointsCount} titik siap diedit)")
            }
            if (result.vectorShapesCount > 0) {
                append(" + ${result.vectorShapesCount} garis/poligon")
            }
        }

        val firstGeo = result.layer.document?.features?.firstOrNull()?.primaryGeoPoint()
        if (map.isOsmMap) {
            emitToast(summary)
            if (firstGeo != null) {
                jumpOsmTo(firstGeo, 15.5)
            }
        } else if (!map.transform.isGeoreferenced) {
            emitToast("$summary. Kalibrasi PDF agar tampil tepat!")
        } else {
            emitToast(summary)
            if (firstGeo != null) {
                val pt = map.transform.geoToPage(firstGeo.latitude, firstGeo.longitude)
                if (pt != null && map.transform.viewportRect.contains(pt, 0.15)) {
                    jumpCameraTo(pt, 2.0f)
                }
            }
        }
    }

    fun toggleLayerVisibility(layerId: String, visible: Boolean) {
        viewModelScope.launch {
            repository.setLayerVisibility(layerId, visible)
            _uiState.update { state ->
                state.copy(
                    kmlLayers = state.kmlLayers.map {
                        if (it.id == layerId) it.copy(isVisible = visible) else it
                    }
                )
            }
        }
    }

    fun deleteLayer(layer: KmlLayerRecord) {
        val map = _uiState.value.activeMap ?: return
        viewModelScope.launch {
            val layerPoints = _uiState.value.placemarks.filter { it.sourceLayerId == layer.id }
            if (_uiState.value.collabStatus.isActive) {
                layerPoints.forEach { pm -> collabManager.pushDelete(pm.id) }
            }
            repository.deleteLayer(layer)
            val updatedPlacemarks = repository.getPlacemarks(map.id)
            _uiState.update { state ->
                state.copy(
                    kmlLayers = state.kmlLayers.filterNot { it.id == layer.id },
                    placemarks = updatedPlacemarks,
                    selectedPlacemark = if (state.selectedPlacemark?.sourceLayerId == layer.id) null else state.selectedPlacemark
                )
            }
            emitToast(
                if (layerPoints.isNotEmpty()) "Layer \"${layer.name}\" & ${layerPoints.size} titik dihapus"
                else "Layer \"${layer.name}\" dihapus"
            )
            syncActiveMapToWatch()
        }
    }

    fun toggleUserPlacemarksVisible(visible: Boolean) {
        _uiState.update { it.copy(showUserPlacemarks = visible) }
    }

    // --- Placemarks ---

    fun openAddPlacemarkAtPagePoint(pagePoint: PagePoint) {
        val map = _uiState.value.activeMap ?: return
        val geo = map.transform.pageToGeo(pagePoint.x, pagePoint.y)
        val count = _uiState.value.placemarks.count { !it.isImportedFromKmz } + 1
        _uiState.update {
            it.copy(
                editingPlacemarkDraft = PlacemarkDraft(
                    title = "Titik $count",
                    symbolId = "red_pin",
                    colorHex = "#E53935",
                    latitude = geo?.latitude ?: 0.0,
                    longitude = geo?.longitude ?: 0.0,
                    pageX = pagePoint.x,
                    pageY = pagePoint.y
                )
            )
        }
    }

    fun openAddPlacemarkAtGeoPoint(geo: GeoPoint) {
        val count = _uiState.value.placemarks.count { !it.isImportedFromKmz } + 1
        _uiState.update {
            it.copy(
                editingPlacemarkDraft = PlacemarkDraft(
                    title = "Titik $count",
                    symbolId = "red_pin",
                    colorHex = "#E53935",
                    latitude = geo.latitude,
                    longitude = geo.longitude,
                    altitude = geo.altitude
                )
            )
        }
    }

    fun openAddPlacemarkAtGps() {
        val map = _uiState.value.activeMap ?: return
        val gps = gpsState.value
        if (!gps.hasFix) {
            emitToast("Menunggu sinyal GPS... pastikan izin lokasi & GPS aktif")
            return
        }
        val lat = gps.latitude!!
        val lon = gps.longitude!!
        val pagePt = if (!map.isOsmMap) map.transform.geoToPage(lat, lon) else null
        val count = _uiState.value.placemarks.count { !it.isImportedFromKmz } + 1
        _uiState.update {
            it.copy(
                editingPlacemarkDraft = PlacemarkDraft(
                    title = "Titik GPS $count",
                    symbolId = "blue_pin",
                    colorHex = "#2196F3",
                    latitude = lat,
                    longitude = lon,
                    altitude = gps.altitude,
                    pageX = pagePt?.x,
                    pageY = pagePt?.y,
                    gpsAccuracyMeters = gps.accuracyMeters
                )
            )
        }
    }

    fun openEditPlacemark(pm: UserPlacemark) {
        _uiState.update {
            it.copy(
                selectedPlacemark = null,
                editingPlacemarkDraft = PlacemarkDraft(
                    existingId = pm.id,
                    title = pm.title,
                    description = pm.description,
                    category = pm.category,
                    colorHex = pm.colorHex,
                    symbolId = pm.symbolId,
                    sourceLayerId = pm.sourceLayerId,
                    folderPath = pm.folderPath,
                    oreGrade = pm.oreGrade,
                    miningMethod = pm.miningMethod,
                    assayValue = pm.assayValue,
                    attributes = pm.attributes,
                    latitude = pm.latitude,
                    longitude = pm.longitude,
                    altitude = pm.altitude,
                    pageX = pm.pageX,
                    pageY = pm.pageY,
                    gpsAccuracyMeters = pm.gpsAccuracyMeters,
                    photoPath = pm.photoPath,
                    createdAt = pm.createdAt
                )
            )
        }
    }

    fun dismissPlacemarkEditor() {
        _uiState.update { it.copy(editingPlacemarkDraft = null) }
    }

    fun createCameraPhotoFile(): File = repository.createCameraPhotoFile()

    fun attachCameraPhotoPath(path: String) {
        val draft = _uiState.value.editingPlacemarkDraft
        if (draft != null && _uiState.value.autoWatermarkEnabled) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                applyWatermarkIfEnabled(path, draft)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    _uiState.update { state ->
                        state.copy(editingPlacemarkDraft = state.editingPlacemarkDraft?.copy(photoPath = path))
                    }
                    emitToast("Foto tersimpan dengan Watermark Survey PT AMM")
                }
            }
        } else {
            _uiState.update { state ->
                state.copy(editingPlacemarkDraft = state.editingPlacemarkDraft?.copy(photoPath = path))
            }
        }
    }

    fun attachPhotoToDraft(uri: Uri) {
        viewModelScope.launch {
            try {
                val path = repository.importPhotoFromUri(uri)
                _uiState.update { state ->
                    state.copy(editingPlacemarkDraft = state.editingPlacemarkDraft?.copy(photoPath = path))
                }
            } catch (e: Exception) {
                emitToast("Gagal melampirkan foto: ${e.message}")
            }
        }
    }

    fun removePhotoFromDraft() {
        _uiState.update { state ->
            state.copy(editingPlacemarkDraft = state.editingPlacemarkDraft?.copy(photoPath = null))
        }
    }

    fun savePlacemarkDraft(draft: PlacemarkDraft) {
        val map = _uiState.value.activeMap ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val computedPage = if (!map.isOsmMap && map.transform.isGeoreferenced) {
                map.transform.geoToPage(draft.latitude, draft.longitude)
            } else null

            val sym = AvenzaSymbolCatalog.byId(draft.symbolId)
            val basePm = UserPlacemark(
                id = draft.existingId ?: UUID.randomUUID().toString(),
                mapId = map.id,
                title = draft.title.trim().ifBlank { "Titik Tanpa Nama" },
                description = draft.description.trim(),
                category = draft.category,
                colorHex = sym.fallbackColorHex,
                symbolId = sym.id,
                sourceLayerId = draft.sourceLayerId,
                folderPath = draft.folderPath.trim(),
                oreGrade = draft.oreGrade.trim(),
                miningMethod = draft.miningMethod.trim(),
                assayValue = draft.assayValue.trim(),
                attributes = draft.attributes,
                latitude = draft.latitude,
                longitude = draft.longitude,
                altitude = draft.altitude,
                pageX = computedPage?.x ?: draft.pageX,
                pageY = computedPage?.y ?: draft.pageY,
                gpsAccuracyMeters = draft.gpsAccuracyMeters,
                photoPath = draft.photoPath,
                createdAt = draft.createdAt,
                updatedAt = now
            )
            val collabSt = _uiState.value.collabStatus
            val pm = if (collabSt.isActive) {
                basePm.withCollabAuthor(
                    userName = collabSt.userName,
                    areaName = collabSt.areaName,
                    roomCode = collabSt.roomCode,
                    isNew = draft.existingId == null
                )
            } else basePm

            repository.savePlacemark(pm)
            if (collabSt.isActive) {
                collabManager.pushUpsert(pm)
            }
            val updated = repository.getPlacemarks(map.id)
            _uiState.update { state ->
                val newRecents = (listOf(sym.id) + state.recentSymbolIds.filterNot { it == sym.id }).take(8)
                state.copy(
                    placemarks = updated,
                    recentSymbolIds = newRecents,
                    editingPlacemarkDraft = null,
                    toolMode = MapToolMode.NORMAL
                )
            }
            emitToast(if (draft.existingId == null) "Titik \"${pm.title}\" disimpan" else "Perubahan titik disimpan")
            syncActiveMapToWatch()
        }
    }

    fun deletePlacemark(pm: UserPlacemark) {
        val map = _uiState.value.activeMap ?: return
        viewModelScope.launch {
            repository.deletePlacemark(pm)
            if (_uiState.value.collabStatus.isActive) {
                collabManager.pushDelete(pm.id)
            }
            val updated = repository.getPlacemarks(map.id)
            _uiState.update {
                it.copy(
                    placemarks = updated,
                    selectedPlacemark = if (it.selectedPlacemark?.id == pm.id) null else it.selectedPlacemark
                )
            }
            emitToast("Titik \"${pm.title}\" dihapus")
            syncActiveMapToWatch()
        }
    }

    fun deletePlacemarksBatch(ids: Set<String>) {
        val map = _uiState.value.activeMap ?: return
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val isCollab = _uiState.value.collabStatus.isActive
            if (isCollab) {
                ids.forEach { id -> collabManager.pushDelete(id) }
            }
            repository.deletePlacemarksByIds(ids)
            val updated = repository.getPlacemarks(map.id)
            _uiState.update { state ->
                state.copy(
                    placemarks = updated,
                    selectedPlacemark = if (state.selectedPlacemark?.id in ids) null else state.selectedPlacemark
                )
            }
            emitToast("${ids.size} titik dihapus" + if (isCollab) " (tersinkron ke tim)" else "")
            syncActiveMapToWatch()
        }
    }

    fun deleteAllPlacemarks() {
        val ids = _uiState.value.placemarks.map { it.id }.toSet()
        deletePlacemarksBatch(ids)
    }

    fun installDownloadedWeeklyPdf(
        pdfFile: File,
        displayTitle: String,
        copyPointsFromMapId: String?,
        openAfterInstall: Boolean = true
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Memasang Peta Weekly \"$displayTitle\"...") }
            try {
                val newMap = repository.importPdfFromLocalFile(pdfFile, displayTitle)
                var copiedCount = 0
                if (!copyPointsFromMapId.isNullOrBlank()) {
                    copiedCount = repository.copyPlacemarksToMap(copyPointsFromMapId, newMap)
                }
                runCatching { pdfFile.delete() }
                val allMaps = repository.getAllMaps()
                _uiState.update { it.copy(maps = allMaps, isBusy = false, busyMessage = null) }
                val suffix = if (copiedCount > 0) " + $copiedCount titik Grade Control disalin" else ""
                emitToast("Peta Weekly \"${newMap.name}\" terpasang$suffix")
                if (openAfterInstall) {
                    openMap(newMap)
                }
            } catch (t: Throwable) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal memasang Peta Weekly: ${t.message ?: "Error tidak diketahui"}")
            }
        }
    }

    fun selectPlacemark(pm: UserPlacemark?) {
        _uiState.update { it.copy(selectedPlacemark = pm, selectedKmlFeature = null) }
    }

    fun selectKmlFeature(layerName: String, feature: KmlFeature?) {
        _uiState.update {
            it.copy(
                selectedKmlFeature = if (feature != null) layerName to feature else null,
                selectedPlacemark = null
            )
        }
    }

    // --- Export ---

    fun exportPlacemarks(
        asKmz: Boolean,
        destination: ExportDestination = ExportDestination.OTHER_PLATFORMS
    ) {
        val map = _uiState.value.activeMap ?: return
        val visiblePts = _uiState.value.visiblePlacemarks()
        val visibleLayers = _uiState.value.kmlLayers.filter { it.isVisible }
        if (visiblePts.isEmpty() && visibleLayers.isEmpty()) {
            emitToast("Belum ada titik aktif untuk diekspor")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Mengekspor ${if (asKmz) "KMZ" else "KML"}..."
                )
            }
            try {
                val outFile = repository.exportPlacemarks(
                    mapName = map.name,
                    placemarks = visiblePts,
                    vectorLayers = visibleLayers,
                    asKmz = asKmz
                )
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                val mime = if (asKmz) "application/vnd.google-earth.kmz" else "application/vnd.google-earth.kml+xml"
                _events.tryEmit(UiEvent.ShareFile(outFile, mime, destination))
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal mengekspor: ${e.message}")
            }
        }
    }

    // --- Tools, Coordinates, GPS & Manual Calibration ---

    fun setToolMode(mode: MapToolMode) {
        _uiState.update {
            it.copy(
                toolMode = mode,
                measurePoints = if (mode == MapToolMode.MEASURE_DISTANCE) it.measurePoints else emptyList(),
                osmMeasurePoints = if (mode == MapToolMode.MEASURE_DISTANCE) it.osmMeasurePoints else emptyList(),
                selectedPlacemark = null,
                selectedKmlFeature = null
            )
        }
    }

    fun cycleCoordFormat() {
        val formats = CoordFormat.entries
        _uiState.update { state ->
            val nextIdx = (formats.indexOf(state.coordFormat) + 1) % formats.size
            state.copy(coordFormat = formats[nextIdx])
        }
    }

    fun updateCrosshairPagePoint(pt: PagePoint) {
        _uiState.update { it.copy(crosshairPagePoint = pt) }
    }

    fun addMeasurePoint(pt: PagePoint) {
        _uiState.update { it.copy(measurePoints = it.measurePoints + pt) }
    }

    fun addOsmMeasurePoint(geo: GeoPoint) {
        _uiState.update { it.copy(osmMeasurePoints = it.osmMeasurePoints + geo) }
    }

    fun undoMeasurePoint() {
        val isOsm = _uiState.value.activeMap?.isOsmMap == true
        _uiState.update { state ->
            if (isOsm) {
                if (state.osmMeasurePoints.isEmpty()) state
                else state.copy(osmMeasurePoints = state.osmMeasurePoints.dropLast(1))
            } else {
                if (state.measurePoints.isEmpty()) state
                else state.copy(measurePoints = state.measurePoints.dropLast(1))
            }
        }
    }

    fun clearMeasurePoints() {
        _uiState.update { it.copy(measurePoints = emptyList(), osmMeasurePoints = emptyList()) }
    }

    fun jumpCameraTo(pagePoint: PagePoint, zoom: Float? = null) {
        _uiState.update { it.copy(cameraJump = CameraJumpRequest(pagePoint, zoom)) }
    }

    fun jumpOsmTo(geo: GeoPoint, zoom: Double? = null) {
        _uiState.update { it.copy(osmJump = OsmJumpRequest(geo, zoom)) }
    }

    fun jumpCameraToPlacemark(pm: UserPlacemark) {
        val map = _uiState.value.activeMap ?: return
        if (map.isOsmMap) {
            jumpOsmTo(GeoPoint(pm.latitude, pm.longitude), 17.0)
            selectPlacemark(pm)
            return
        }
        val pt = if (map.transform.isGeoreferenced) {
            map.transform.geoToPage(pm.latitude, pm.longitude)
        } else {
            if (pm.pageX != null && pm.pageY != null) PagePoint(pm.pageX, pm.pageY) else null
        }
        if (pt != null) {
            jumpCameraTo(pt, 4.0f)
            selectPlacemark(pm)
        }
    }

    fun toggleDarkMode(currentlyDark: Boolean) {
        val next = if (currentlyDark) AppThemeMode.LIGHT else AppThemeMode.DARK
        setThemeMode(next)
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString("theme_mode", mode.prefValue).apply()
        _uiState.update { it.copy(themeMode = mode) }
        emitToast(mode.label)
    }

    fun calibrateManualElevation(knownElevationMeters: Double) {
        locationTracker.calibrateManualElevation(knownElevationMeters)
        emitToast("Elevasi dikalibrasi ke ${String.format(java.util.Locale.US, "%.1f", knownElevationMeters)} m")
    }

    fun resetElevationToAutoGps() {
        locationTracker.resetElevationToAutoGps()
        emitToast("Kalibrasi elevasi kembali otomatis (GPS + Barometer)")
    }

    // --- Stakeout / Cari Koordinat (XY) ---

    fun startStakeout(target: com.geofield.maps.geopdf.StakeoutTarget, preserveQueue: Boolean = false) {
        compassTracker.start()
        locationTracker.startTracking()
        _uiState.update {
            it.copy(
                stakeoutTarget = target,
                stakeoutQueue = if (preserveQueue) it.stakeoutQueue else emptyList(),
                stakeoutQueueIndex = if (preserveQueue) it.stakeoutQueueIndex else 0,
                toolMode = MapToolMode.NORMAL,
                selectedPlacemark = null,
                selectedKmlFeature = null
            )
        }
        focusStakeoutTarget(silentIfOutside = false)
        syncBackgroundForegroundService()
        syncActiveMapToWatch()
        emitToast("Stakeout aktif: ${target.label}")
    }

    fun startMultiPointStakeout(placemarks: List<UserPlacemark>) {
        if (placemarks.isEmpty()) {
            emitToast("Pilih minimal 1 titik untuk Multi-Stakeout")
            return
        }
        val zone = _uiState.value.selectedUtmZone
        val queue = placemarks.map { pm ->
            val geo = GeoPoint(pm.latitude, pm.longitude, pm.altitude)
            com.geofield.maps.geopdf.StakeoutTarget(
                label = pm.title,
                geoPoint = geo,
                inputSummary = com.geofield.maps.geopdf.GeoMath.formatCoordinate(geo, CoordFormat.UTM, zone),
                utmZone = zone
            )
        }
        _uiState.update {
            it.copy(
                stakeoutQueue = queue,
                stakeoutQueueIndex = 0,
                completedStakeoutLabels = emptySet()
            )
        }
        startStakeout(queue.first(), preserveQueue = true)
        emitToast("Multi-Stakeout dimulai: ${queue.size} patok berurutan")
    }

    fun advanceStakeoutQueue(markCurrentDone: Boolean = true) {
        val state = _uiState.value
        val cur = state.stakeoutTarget
        val updatedDone = if (markCurrentDone && cur != null) state.completedStakeoutLabels + cur.label else state.completedStakeoutLabels
        val nextIdx = state.stakeoutQueueIndex + 1
        if (nextIdx < state.stakeoutQueue.size) {
            val nextTarget = state.stakeoutQueue[nextIdx]
            _uiState.update {
                it.copy(
                    stakeoutQueueIndex = nextIdx,
                    completedStakeoutLabels = updatedDone
                )
            }
            startStakeout(nextTarget, preserveQueue = true)
            emitToast("Patok ${nextIdx + 1}/${state.stakeoutQueue.size}: ${nextTarget.label}")
        } else {
            _uiState.update {
                it.copy(
                    stakeoutTarget = null,
                    stakeoutQueue = emptyList(),
                    stakeoutQueueIndex = 0,
                    completedStakeoutLabels = updatedDone
                )
            }
            liveIslandManager.clearStakeoutIsland()
            syncBackgroundForegroundService()
            syncActiveMapToWatch()
            emitToast("Semua ${state.stakeoutQueue.size} patok selesai di-stakeout!")
        }
    }

    fun startStakeoutToPlacemark(pm: UserPlacemark) {
        val zone = _uiState.value.selectedUtmZone
        val geo = GeoPoint(pm.latitude, pm.longitude, pm.altitude)
        val summary = com.geofield.maps.geopdf.GeoMath.formatCoordinate(geo, CoordFormat.UTM, zone)
        startStakeout(
            com.geofield.maps.geopdf.StakeoutTarget(
                label = pm.title,
                geoPoint = geo,
                inputSummary = summary,
                utmZone = zone
            )
        )
    }

    fun focusStakeoutTarget(silentIfOutside: Boolean = false) {
        val map = _uiState.value.activeMap ?: return
        val target = _uiState.value.stakeoutTarget ?: return
        if (map.isOsmMap) {
            jumpOsmTo(target.geoPoint, 17.0)
            return
        }
        if (!map.transform.isGeoreferenced) {
            if (!silentIfOutside) emitToast("Peta PDF belum tergeoreferensi; arah & jarak tetap aktif via GPS")
            return
        }
        val pt = map.transform.geoToPage(target.geoPoint.latitude, target.geoPoint.longitude)
        if (pt == null || !map.transform.viewportRect.contains(pt, 0.15)) {
            if (!silentIfOutside) emitToast("Target di luar batas PDF ini; arah & jarak tetap dipandu GPS")
        } else {
            jumpCameraTo(pt, 5.0f)
        }
    }

    fun saveStakeoutTargetAsPlacemark() {
        val map = _uiState.value.activeMap ?: return
        val target = _uiState.value.stakeoutTarget ?: return
        val geo = target.geoPoint
        val pagePt = if (!map.isOsmMap && map.transform.isGeoreferenced) {
            map.transform.geoToPage(geo.latitude, geo.longitude)
        } else null
        _uiState.update {
            it.copy(
                editingPlacemarkDraft = PlacemarkDraft(
                    title = target.label.ifBlank { "Titik Stakeout" },
                    description = if (target.inputSummary.isNotBlank()) "Target Stakeout: ${target.inputSummary}" else "Target Stakeout",
                    symbolId = "orange_pin",
                    colorHex = "#FB8C00",
                    latitude = geo.latitude,
                    longitude = geo.longitude,
                    altitude = geo.altitude,
                    pageX = pagePt?.x,
                    pageY = pagePt?.y
                )
            )
        }
    }

    fun clearStakeout() {
        _uiState.update { it.copy(stakeoutTarget = null, stakeoutQueue = emptyList(), stakeoutQueueIndex = 0) }
        liveIslandManager.clearStakeoutIsland()
        syncBackgroundForegroundService()
        syncActiveMapToWatch()
        emitToast("Stakeout selesai")
    }

    fun startGpsTracking() {
        locationTracker.startTracking()
    }

    fun setFollowingGps(enabled: Boolean) {
        if (_uiState.value.isFollowingGps != enabled) {
            _uiState.update { it.copy(isFollowingGps = enabled) }
        }
    }

    fun onUserManualPan() {
        if (_uiState.value.isFollowingGps) {
            _uiState.update { it.copy(isFollowingGps = false) }
        }
    }

    fun centerOnGps() {
        val map = _uiState.value.activeMap ?: return
        val gps = gpsState.value
        if (!gps.isTracking) {
            locationTracker.startTracking()
        }
        if (!gps.hasFix) {
            _uiState.update { it.copy(isFollowingGps = true) }
            emitToast("Mencari sinyal GPS (mode Ikuti aktif)...")
            return
        }
        if (map.isOsmMap) {
            _uiState.update { it.copy(outOfBoundsGpsBanner = false, isFollowingGps = true) }
            jumpOsmTo(GeoPoint(gps.latitude!!, gps.longitude!!), zoom = null)
            return
        }
        if (!map.transform.isGeoreferenced) {
            emitToast("PDF ini belum memiliki georeference")
            return
        }
        val pt = map.transform.geoToPage(gps.latitude!!, gps.longitude!!)
        if (pt == null || !map.transform.viewportRect.contains(pt, 0.05)) {
            _uiState.update { it.copy(outOfBoundsGpsBanner = true) }
            emitToast("Peta di luar lokasi GPS")
        } else {
            _uiState.update { it.copy(outOfBoundsGpsBanner = false, isFollowingGps = true) }
            jumpCameraTo(pt, zoom = null)
        }
    }

    fun dismissOutOfBoundsBanner() {
        _uiState.update { it.copy(outOfBoundsGpsBanner = false) }
    }

    fun toggleTouchLock() {
        val next = !_uiState.value.isTouchLocked
        _uiState.update { it.copy(isTouchLocked = next) }
        emitToast(if (next) "Layar peta dikunci (Mode Hujan/Sarung Tangan)" else "Kunci layar dibuka")
    }

    fun toggleBingSatelliteUnderlay() {
        val next = !_uiState.value.showBingSatelliteUnderlay
        _uiState.update {
            it.copy(
                showBingSatelliteUnderlay = next,
                pdfOpacity = if (next && it.pdfOpacity > 0.92f) 0.72f else if (!next) 1.0f else it.pdfOpacity
            )
        }
        emitToast(if (next) "Underlay Satelit Bing aktif" else "Underlay Satelit Bing dimatikan")
    }

    fun setPdfOpacity(opacity: Float) {
        _uiState.update { it.copy(pdfOpacity = opacity.coerceIn(0f, 1f)) }
    }

    fun importCsvPoints(uri: Uri) {
        val map = _uiState.value.activeMap ?: return
        val zone = _uiState.value.selectedUtmZone
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Membaca file CSV / Excel...") }
            try {
                val rawText = getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalStateException("File tidak bisa dibaca")
                val parsed = com.geofield.maps.field.CsvExcelPointCodec.parseCsvText(
                    rawText = rawText,
                    mapId = map.id,
                    transform = map.transform,
                    selectedUtmZone = zone
                )
                if (parsed.placemarks.isEmpty()) {
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    emitToast("Tidak ada koordinat valid ditemukan pada file CSV")
                    return@launch
                }
                parsed.placemarks.forEach { repository.savePlacemark(it) }
                val updated = repository.getPlacemarks(map.id)
                _uiState.update { it.copy(placemarks = updated, isBusy = false, busyMessage = null) }
                syncActiveMapToWatch()
                emitToast("${parsed.placemarks.size} titik CSV dimuat (${parsed.detectedMode})")
                val first = parsed.placemarks.first()
                if (map.isOsmMap) {
                    jumpOsmTo(GeoPoint(first.latitude, first.longitude), 15.5)
                } else if (map.transform.isGeoreferenced) {
                    val pt = map.transform.geoToPage(first.latitude, first.longitude)
                    if (pt != null && map.transform.viewportRect.contains(pt, 0.15)) jumpCameraTo(pt, 2.5f)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal impor CSV: ${e.message ?: "format tidak didukung"}")
            }
        }
    }

    fun exportPlacemarksCsv(destination: ExportDestination = ExportDestination.OTHER_PLATFORMS) {
        val map = _uiState.value.activeMap ?: return
        val visiblePts = _uiState.value.visiblePlacemarks()
        if (visiblePts.isEmpty()) {
            emitToast("Belum ada titik aktif untuk diekspor ke CSV")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Mengekspor CSV (Excel)...") }
            try {
                val safeName = map.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(36)
                val outDir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
                val outFile = File(outDir, "${safeName}_AMM_Points.csv")
                com.geofield.maps.field.CsvExcelPointCodec.exportToCsvFile(
                    outFile = outFile,
                    placemarks = visiblePts,
                    selectedUtmZone = _uiState.value.selectedUtmZone
                )
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                _events.tryEmit(UiEvent.ShareFile(outFile, "text/csv", destination))
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                emitToast("Gagal ekspor CSV: ${e.message}")
            }
        }
    }

    fun startManualCalibration() {
        _uiState.update {
            it.copy(
                toolMode = MapToolMode.CALIBRATE_POINT_1,
                calibrationDraft = CalibrationDraft()
            )
        }
        emitToast("Arahkan crosshair ke Titik Acuan 1")
    }

    fun setCalibrationPoint1(pagePoint: PagePoint, geoPoint: GeoPoint) {
        _uiState.update {
            it.copy(
                calibrationDraft = CalibrationDraft(p1Page = pagePoint, p1Geo = geoPoint),
                toolMode = MapToolMode.CALIBRATE_POINT_2
            )
        }
        emitToast("Arahkan crosshair ke Titik Acuan 2 (diagonal)")
    }

    fun completeCalibrationPoint2(pagePoint: PagePoint, geoPoint: GeoPoint) {
        val map = _uiState.value.activeMap ?: return
        val draft = _uiState.value.calibrationDraft
        val p1Page = draft.p1Page ?: return
        val p1Geo = draft.p1Geo ?: return

        val newTransform = GeoPdfTransform.fromTwoPointCalibration(
            p1Page = p1Page,
            p1Geo = p1Geo,
            p2Page = pagePoint,
            p2Geo = geoPoint,
            pageWidthPt = map.transform.pageWidthPt,
            pageHeightPt = map.transform.pageHeightPt
        )
        if (newTransform == null) {
            emitToast("Titik kalibrasi terlalu dekat atau sejajar. Pilih 2 titik diagonal.")
            return
        }

        viewModelScope.launch {
            repository.updateMapTransform(map.id, newTransform)
            val updatedMap = map.copy(transform = newTransform)
            _uiState.update {
                it.copy(
                    activeMap = updatedMap,
                    toolMode = MapToolMode.NORMAL,
                    calibrationDraft = CalibrationDraft()
                )
            }
            emitToast("Kalibrasi berhasil diterapkan")
        }
    }

    // MARK: - v5.0.0 Field Pro Actions

    fun toggleShowMapLabels() {
        val next = !_uiState.value.showMapLabels
        prefs.edit().putBoolean("show_map_labels", next).apply()
        _uiState.update { it.copy(showMapLabels = next) }
        emitToast(if (next) "Label peta ditampilkan" else "Label peta disembunyikan")
    }

    fun setAutoWatermarkEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_watermark", enabled).apply()
        _uiState.update { it.copy(autoWatermarkEnabled = enabled) }
    }

    fun applyWatermarkIfEnabled(photoPath: String?, draft: PlacemarkDraft) {
        if (!_uiState.value.autoWatermarkEnabled || photoPath.isNullOrBlank()) return
        val file = File(photoPath)
        if (!file.exists()) return
        val gps = gpsState.value
        val tpl = com.geofield.maps.field.FieldFormTemplate.fromId(draft.attributes["_template"])
        val extraSummary = draft.attributes
            .filterKeys { !it.startsWith("_") }
            .entries.take(3)
            .joinToString(" • ") { "${it.key}: ${it.value}" }
        val info = com.geofield.maps.field.PhotoWatermarkInfo(
            title = draft.title,
            templateLabel = tpl.shortLabel,
            latitude = draft.latitude,
            longitude = draft.longitude,
            altitudeMeters = draft.altitude ?: gps.altitude,
            utmZone = _uiState.value.selectedUtmZone,
            azimuthDeg = compassState.value.azimuthDeg,
            oreGrade = draft.oreGrade,
            miningMethod = draft.miningMethod,
            assayValue = draft.assayValue,
            extraSummary = extraSummary,
            rtkBadge = gps.rtkFixQuality?.shortBadge
        )
        val logoBmp = runCatching {
            android.graphics.BitmapFactory.decodeResource(
                getApplication<Application>().resources,
                com.geofield.maps.R.drawable.amm_maps_logo
            )
        }.getOrNull()
        com.geofield.maps.field.PhotoWatermarkEngine.applySurveyWatermark(file, info, logoBmp)
        logoBmp?.recycle()
    }

    fun toggleStakeoutVoice() {
        val next = !_uiState.value.stakeoutVoiceEnabled
        prefs.edit().putBoolean("stakeout_voice", next).apply()
        _uiState.update { it.copy(stakeoutVoiceEnabled = next) }
        emitToast(if (next) "Panduan suara Stakeout aktif" else "Panduan suara Stakeout dimatikan")
    }

    fun toggleBullseyeMode() {
        val next = !_uiState.value.showBullseyeMode
        if (next) compassTracker.start()
        _uiState.update { it.copy(showBullseyeMode = next) }
    }

    fun setRtkVoiceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("rtk_voice_enabled", enabled).apply()
        _uiState.update { it.copy(rtkVoiceEnabled = enabled) }
        emitToast(if (enabled) "Suara status RTK: Aktif" else "Suara status RTK: Nonaktif")
    }

    fun toggleUnsafeRadiusMute() {
        val next = !_uiState.value.unsafeRadiusMuted
        if (next) {
            stakeoutVoiceCoach.stopAllAlerts()
        }
        _uiState.update { it.copy(unsafeRadiusMuted = next) }
    }

    // Long-Press Drag-to-Move Pin (Auto-save immediately)
    fun movePlacemarkOnPdf(pm: UserPlacemark, newPagePoint: PagePoint) {
        val map = _uiState.value.activeMap ?: return
        val newGeo = if (map.transform.isGeoreferenced) {
            map.transform.pageToGeo(newPagePoint.x, newPagePoint.y)
        } else null
        val updated = pm.copy(
            latitude = newGeo?.latitude ?: pm.latitude,
            longitude = newGeo?.longitude ?: pm.longitude,
            pageX = newPagePoint.x,
            pageY = newPagePoint.y
        )
        persistMovedPlacemark(updated)
    }

    fun movePlacemarkOnOsm(pm: UserPlacemark, newGeo: GeoPoint) {
        val updated = pm.copy(
            latitude = newGeo.latitude,
            longitude = newGeo.longitude
        )
        persistMovedPlacemark(updated)
    }

    private fun persistMovedPlacemark(updated: UserPlacemark) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val collabSt = _uiState.value.collabStatus
            val baseMoved = updated.copy(updatedAt = now)
            val finalPm = if (collabSt.isActive) {
                baseMoved.withCollabAuthor(
                    userName = collabSt.userName,
                    areaName = collabSt.areaName,
                    roomCode = collabSt.roomCode,
                    isNew = false
                )
            } else baseMoved
            repository.savePlacemark(finalPm)
            if (collabSt.isActive) {
                collabManager.pushUpsert(finalPm)
            }
            val list = repository.getPlacemarks(finalPm.mapId)
            _uiState.update {
                it.copy(
                    placemarks = list,
                    selectedPlacemark = if (it.selectedPlacemark?.id == finalPm.id) finalPm else it.selectedPlacemark
                )
            }
            syncActiveMapToWatch()
            emitToast("Posisi pin diperbarui")
        }
    }

    // v7.2.0 Real-Time Online Shift Grade Control Collaboration
    fun joinCollabRoom(config: com.geofield.maps.field.CollabConfig) {
        val cleanUser = config.userName.trim()
        val cleanRoom = config.cleanRoomCode
        if (cleanUser.isBlank() || cleanRoom.isBlank()) {
            emitToast("Isi Nama User dan Kode Room terlebih dahulu")
            return
        }
        val normalized = config.copy(userName = cleanUser, roomCode = cleanRoom)
        _uiState.update { it.copy(collabConfig = normalized) }
        val localPoints = if (normalized.autoSyncLocalOnJoin) {
            _uiState.value.placemarks.map { pm ->
                if (pm.collabUpdatedBy.isBlank()) {
                    pm.withCollabAuthor(cleanUser, normalized.areaName, cleanRoom, isNew = true)
                } else pm
            }
        } else emptyList()
        collabManager.joinRoom(normalized, localPoints)
        emitToast("Menghubungkan ke Room $cleanRoom (${normalized.areaName})...")
    }

    fun leaveCollabRoom() {
        collabManager.leaveRoom(clearPending = true)
        emitToast("Keluar dari Room Kolaborasi")
    }

    fun syncCollabBatchNow() {
        val st = _uiState.value.collabStatus
        if (!st.isActive) return
        val pts = _uiState.value.placemarks.map { pm ->
            if (pm.collabUpdatedBy.isBlank()) {
                pm.withCollabAuthor(st.userName, st.areaName, st.roomCode, isNew = true)
            } else pm
        }
        collabManager.pushManualBatchSync(pts)
        emitToast("Sinkronisasi ${pts.size} titik ke Room ${st.roomCode}...")
    }

    private fun remoteToLocalPlacemark(
        remote: com.geofield.maps.field.CollabRemotePoint,
        map: PdfMapRecord,
        roomCode: String,
        existing: UserPlacemark?
    ): UserPlacemark {
        val computedPage = if (!map.isOsmMap && map.transform.isGeoreferenced) {
            map.transform.geoToPage(remote.latitude, remote.longitude)
        } else null
        val sym = AvenzaSymbolCatalog.byId(remote.symbolId)
        val mergedAttrs = remote.attributes.toMutableMap()
        if (remote.createdBy.isNotBlank()) mergedAttrs["collab_created_by"] = remote.createdBy
        if (remote.updatedBy.isNotBlank()) mergedAttrs["collab_updated_by"] = remote.updatedBy
        if (remote.updatedByArea.isNotBlank()) mergedAttrs["collab_updated_by_area"] = remote.updatedByArea
        if (roomCode.isNotBlank()) mergedAttrs["collab_room_code"] = roomCode

        return UserPlacemark(
            id = remote.id,
            mapId = map.id,
            title = remote.title.ifBlank { "Titik GC" },
            description = remote.description,
            category = remote.category.ifBlank { "Grade Control" },
            colorHex = remote.colorHex.ifBlank { sym.fallbackColorHex },
            symbolId = sym.id,
            sourceLayerId = existing?.sourceLayerId,
            folderPath = remote.folderPath,
            oreGrade = remote.oreGrade,
            miningMethod = remote.miningMethod,
            assayValue = remote.assayValue,
            attributes = mergedAttrs,
            latitude = remote.latitude,
            longitude = remote.longitude,
            altitude = remote.altitude,
            pageX = computedPage?.x ?: existing?.pageX,
            pageY = computedPage?.y ?: existing?.pageY,
            gpsAccuracyMeters = remote.gpsAccuracyMeters,
            photoPath = existing?.photoPath,
            createdAt = if (remote.createdAt > 0L) remote.createdAt else (existing?.createdAt ?: System.currentTimeMillis()),
            updatedAt = if (remote.updatedAt > 0L) remote.updatedAt else System.currentTimeMillis()
        )
    }

    private fun applyRemoteCollabSnapshot(
        points: List<com.geofield.maps.field.CollabRemotePoint>,
        deletedIds: Set<String>
    ) {
        viewModelScope.launch {
            val map = _uiState.value.activeMap ?: return@launch
            val roomCode = _uiState.value.collabStatus.roomCode
            val existingById = repository.getPlacemarks(map.id).associateBy { it.id }
            var changed = 0

            for (delId in deletedIds) {
                val ex = existingById[delId]
                if (ex != null) {
                    repository.deletePlacemark(ex)
                    changed++
                }
            }
            for (pt in points) {
                val ex = existingById[pt.id]
                if (ex == null || pt.updatedAt >= ex.updatedAt) {
                    val mapped = remoteToLocalPlacemark(pt, map, roomCode, ex)
                    repository.savePlacemark(mapped)
                    changed++
                }
            }
            if (changed > 0) {
                val refreshed = repository.getPlacemarks(map.id)
                _uiState.update { state ->
                    val selId = state.selectedPlacemark?.id
                    state.copy(
                        placemarks = refreshed,
                        selectedPlacemark = if (selId != null) refreshed.firstOrNull { it.id == selId } else null
                    )
                }
                syncActiveMapToWatch()
            }
        }
    }

    private fun applyRemoteCollabUpsert(
        point: com.geofield.maps.field.CollabRemotePoint,
        event: com.geofield.maps.field.CollabActivityItem?
    ) {
        viewModelScope.launch {
            val map = _uiState.value.activeMap ?: return@launch
            val roomCode = _uiState.value.collabStatus.roomCode
            val existing = _uiState.value.placemarks.firstOrNull { it.id == point.id }
            if (existing != null && existing.updatedAt > point.updatedAt) return@launch
            val mapped = remoteToLocalPlacemark(point, map, roomCode, existing)
            repository.savePlacemark(mapped)
            val refreshed = repository.getPlacemarks(map.id)
            _uiState.update { state ->
                val selId = state.selectedPlacemark?.id
                state.copy(
                    placemarks = refreshed,
                    selectedPlacemark = if (selId != null) refreshed.firstOrNull { it.id == selId } else null
                )
            }
            syncActiveMapToWatch()
            if (event != null) {
                emitToast("Live: ${event.formattedHeadline()}")
            }
        }
    }

    private fun applyRemoteCollabDelete(
        pointId: String,
        event: com.geofield.maps.field.CollabActivityItem?
    ) {
        viewModelScope.launch {
            val map = _uiState.value.activeMap ?: return@launch
            val existing = _uiState.value.placemarks.firstOrNull { it.id == pointId }
            if (existing != null) {
                repository.deletePlacemark(existing)
                val refreshed = repository.getPlacemarks(map.id)
                _uiState.update { state ->
                    state.copy(
                        placemarks = refreshed,
                        selectedPlacemark = if (state.selectedPlacemark?.id == pointId) null else state.selectedPlacemark
                    )
                }
                syncActiveMapToWatch()
            }
            if (event != null) {
                emitToast("Live: ${event.formattedHeadline()}")
            }
        }
    }

    // Radius Tidak Aman (instant evaluation & immediate clear on delete/disable)
    fun addCircularHazardZone(name: String, kind: com.geofield.maps.field.HazardZoneKind, center: GeoPoint, radiusMeters: Double) {
        val z = com.geofield.maps.field.HazardZone(
            name = name,
            kind = kind,
            center = center,
            radiusMeters = radiusMeters
        )
        _uiState.update { it.copy(hazardZones = it.hazardZones + z) }
        reEvaluateHazardZonesNow()
        val rLabel = if (radiusMeters < 1.0) "${(radiusMeters * 100.0).toInt()} cm" else "${radiusMeters.toInt()} m"
        emitToast("Radius tidak aman \"$name\" ($rLabel) aktif")
    }

    fun addLayerHazardZone(layer: KmlLayerRecord, kind: com.geofield.maps.field.HazardZoneKind) {
        val z = com.geofield.maps.field.HazardZone(
            name = layer.name,
            kind = kind,
            sourceLayerId = layer.id
        )
        _uiState.update { it.copy(hazardZones = it.hazardZones + z) }
        reEvaluateHazardZonesNow()
        emitToast("Layer \"${layer.name}\" ditandai tidak aman")
    }

    fun toggleHazardZone(zoneId: String) {
        _uiState.update { state ->
            state.copy(hazardZones = state.hazardZones.map { if (it.id == zoneId) it.copy(isEnabled = !it.isEnabled) else it })
        }
        reEvaluateHazardZonesNow()
    }

    fun deleteHazardZone(zoneId: String) {
        _uiState.update { state ->
            state.copy(hazardZones = state.hazardZones.filterNot { it.id == zoneId })
        }
        reEvaluateHazardZonesNow()
    }

    // Stonex / Universal NTRIP & Bluetooth RTK Client
    fun listPairedBluetoothDevices(): List<Pair<String, String>> = ntripClient.listPairedBluetoothDevices()
    fun refreshBluetoothDevices() { ntripClient.refreshPairedBluetoothDevices() }
    fun startBluetoothScan() { ntripClient.startBluetoothScan() }
    fun stopBluetoothScan() { ntripClient.stopBluetoothScan(keepList = true) }
    fun pairBluetoothDevice(address: String) { ntripClient.pairBluetoothDevice(address) }
    fun requiredBluetoothPermissions(): Array<String> = ntripClient.requiredBluetoothPermissions()

    suspend fun fetchNtripMountpoints(
        host: String,
        port: Int,
        username: String,
        password: String,
        ntripVersion: String
    ): Result<List<String>> = ntripClient.fetchMountpointList(host, port, username, password, ntripVersion)

    fun connectNtripRtk(config: com.geofield.maps.location.NtripConfig) {
        lastSpokenRtkQuality = null
        _uiState.update { it.copy(ntripConfig = config) }
        setLocationSourceMode(com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT, openSettingsIfExternal = false)
        ntripClient.connect(config)
    }

    fun applyNtripRtkConfig(config: com.geofield.maps.location.NtripConfig) {
        _uiState.update { it.copy(ntripConfig = config) }
        ntripClient.applyConfigLive(config)
        val msg = if (config.correctionMode == com.geofield.maps.location.RtkCorrectionMode.RADIO_BASE_UHF) {
            "Radio Ch ${config.radioChannel} (${String.format(java.util.Locale.US, "%.5f", config.radioFrequencyMhz)} MHz • ${config.radioProtocol.label}) • Antena ${String.format(java.util.Locale.US, "%.3f", config.effectiveAntennaHeightMeters)} m diterapkan"
        } else {
            "Konfigurasi RTK & Tinggi Antena ${String.format(java.util.Locale.US, "%.3f", config.effectiveAntennaHeightMeters)} m diterapkan"
        }
        emitToast(msg)
    }

    fun disconnectNtripRtk() {
        lastSpokenRtkQuality = null
        ntripClient.disconnect()
        emitToast("Koneksi RTK diputuskan")
    }

    private fun emitToast(msg: String) {
        _events.tryEmit(UiEvent.Toast(msg))
    }

    override fun onCleared() {
        super.onCleared()
        locationTracker.stopTracking()
        compassTracker.stop()
        ntripClient.shutdown()
        collabManager.shutdown()
        stakeoutVoiceCoach.shutdown()
        liveIslandManager.clearAll()
        com.geofield.maps.field.FieldAlertForegroundService.stop(getApplication())
        tileRenderJob?.cancel()
        tileSession?.close()
        tileSession = null
    }
}

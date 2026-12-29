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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

    // v5.0.0 Field Pro Features
    val showMapLabels: Boolean = true,
    val autoWatermarkEnabled: Boolean = true,
    val trackSession: com.geofield.maps.field.TrackSession = com.geofield.maps.field.TrackSession(),
    val hazardZones: List<com.geofield.maps.field.HazardZone> = emptyList(),
    val geofenceAlert: com.geofield.maps.field.GeofenceAlertState? = null,
    val ntripConfig: com.geofield.maps.location.NtripConfig = com.geofield.maps.location.NtripConfig(),
    val ntripStatus: com.geofield.maps.location.NtripClientStatus = com.geofield.maps.location.NtripClientStatus(),
    val stakeoutVoiceEnabled: Boolean = true,
    val showBullseyeMode: Boolean = false,
    val offlineCacheProgress: com.geofield.maps.osm.OfflineCacheProgress? = null,
    val offlineCacheSizeMb: Double = 0.0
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
    data object LaunchRemoteCamera : UiEvent
}

class MapViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MapRepository(application)
    private val locationTracker = LocationTracker(application)
    private val compassTracker = com.geofield.maps.location.CompassTracker(application)
    private val wearSyncManager = PhoneWearSyncManager(application)
    private val osmTileManager = com.geofield.maps.osm.OsmTileManager(application)
    private val stakeoutVoiceCoach = StakeoutVoiceCoach(application)
    private val ntripClient = com.geofield.maps.location.NtripGnssClient(application) { fix ->
        locationTracker.injectExternalNmeaFix(fix)
    }
    private val prefs = application.getSharedPreferences("amm_maps_prefs", Context.MODE_PRIVATE)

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
            stakeoutVoiceEnabled = prefs.getBoolean("stakeout_voice", true)
        )
    )
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    val gpsState: StateFlow<GpsLocationState> = locationTracker.state
    val compassState: StateFlow<com.geofield.maps.location.CompassState> = compassTracker.state

    private var lastGeofenceWatchPushMs = 0L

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
        refreshLibrary()
        refreshWearStatus()
        refreshOfflineCacheSize()
        observeWearEvents()
        observeNtripAndLiveFieldEngines()
    }

    private fun observeNtripAndLiveFieldEngines() {
        viewModelScope.launch {
            ntripClient.status.collect { st ->
                _uiState.update { it.copy(ntripStatus = st) }
            }
        }
        viewModelScope.launch {
            gpsState.collect { gps ->
                val state = _uiState.value
                // 1) Live Stakeout Voice Coach + Haptics
                if (state.stakeoutTarget != null && gps.hasFix) {
                    stakeoutVoiceCoach.updateGuidance(
                        enabled = state.stakeoutVoiceEnabled,
                        target = state.stakeoutTarget,
                        gps = gps,
                        headingDeg = compassState.value.azimuthDeg
                    )
                }

                // 2) Live Track Recording (with optional Auto-Pause)
                val trk = state.trackSession
                if (trk.isRecording && !trk.isPaused && gps.hasFix) {
                    val lat = gps.latitude!!
                    val lon = gps.longitude!!
                    val speed = gps.speedMps
                    val autoPaused = trk.autoPauseEnabled && speed != null && speed < 0.4f && trk.points.isNotEmpty()
                    if (autoPaused) {
                        if (!trk.isAutoPausedNow) {
                            _uiState.update { it.copy(trackSession = it.trackSession.copy(isAutoPausedNow = true)) }
                        }
                    } else {
                        val last = trk.points.lastOrNull()
                        val moved = if (last == null) 999.0 else com.geofield.maps.geopdf.GeoMath.distanceMeters(
                            GeoPoint(last.latitude, last.longitude),
                            GeoPoint(lat, lon)
                        )
                        if (moved >= 2.0) {
                            val pt = com.geofield.maps.field.TrackPoint(
                                latitude = lat,
                                longitude = lon,
                                altitude = gps.altitude,
                                accuracyMeters = gps.accuracyMeters,
                                speedMps = speed
                            )
                            _uiState.update {
                                it.copy(
                                    trackSession = it.trackSession.copy(
                                        isAutoPausedNow = false,
                                        points = it.trackSession.points + pt
                                    )
                                )
                            }
                        }
                    }
                }

                // 3) Live Geofencing / Hazard Zone evaluation
                if (gps.hasFix && state.hazardZones.isNotEmpty()) {
                    val alert = com.geofield.maps.field.GeofenceHazardEngine.evaluate(
                        userGeo = GeoPoint(gps.latitude!!, gps.longitude!!, gps.altitude),
                        zones = state.hazardZones,
                        layers = state.kmlLayers
                    )
                    val prev = state.geofenceAlert
                    if (alert != prev) {
                        _uiState.update { it.copy(geofenceAlert = alert) }
                    }
                    if (alert != null) {
                        val now = System.currentTimeMillis()
                        if (now - lastGeofenceWatchPushMs > 8000L) {
                            lastGeofenceWatchPushMs = now
                            launch {
                                wearSyncManager.sendGeofenceAlertToWatch(
                                    zoneName = alert.zoneName,
                                    kindLabel = alert.kind.label,
                                    isInside = alert.isInside,
                                    distanceMeters = alert.distanceToEdgeMeters
                                )
                            }
                        }
                    }
                } else if (state.geofenceAlert != null) {
                    _uiState.update { it.copy(geofenceAlert = null) }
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
                            val updated = repository.getPlacemarks(active.id)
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
                    is PhoneWearEvent.RemoteCameraRequested -> {
                        val gps = gpsState.value
                        val lat = gps.latitude ?: _uiState.value.osmCrosshairGeo.latitude
                        val lon = gps.longitude ?: _uiState.value.osmCrosshairGeo.longitude
                        _uiState.update {
                            it.copy(
                                editingPlacemarkDraft = PlacemarkDraft(
                                    title = event.pointTitle,
                                    oreGrade = event.grade,
                                    symbolId = if (event.grade.equals("Hazard", ignoreCase = true)) "Alert" else "red_pin",
                                    latitude = lat,
                                    longitude = lon,
                                    altitude = gps.altitude,
                                    gpsAccuracyMeters = gps.accuracyMeters
                                )
                            )
                        }
                        _events.tryEmit(UiEvent.LaunchRemoteCamera)
                        emitToast("Pemicu kamera dari Wear OS: ${event.pointTitle}")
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

    fun refreshLibrary() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingLibrary = true) }
            val list = repository.getAllMaps()
            _uiState.update { it.copy(maps = list, isLoadingLibrary = false) }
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

            if (record.isOsmMap) {
                repository.touchMapOpened(record.id)
                val placemarks = repository.getPlacemarks(record.id)
                val layers = repository.getLoadedLayers(record.id)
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
                        isBusy = false,
                        busyMessage = null
                    )
                }
                syncActiveMapToWatch()
                return@launch
            }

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
                val session = PdfTileSession(File(record.filePath), pageIndex = 0)
                val rendered = session.renderBasePage(maxDimensionPx = 2200)
                tileSession = session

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
                osmMeasurePoints = emptyList()
            )
        }
        refreshLibrary()
    }

    fun deleteMap(record: PdfMapRecord) {
        viewModelScope.launch {
            repository.deleteMap(record)
            emitToast("Peta \"${record.name}\" dihapus")
            refreshLibrary()
        }
    }

    // --- OSM Basemap Switcher ---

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
            repository.deleteLayer(layer)
            val updatedPlacemarks = repository.getPlacemarks(map.id)
            _uiState.update { state ->
                state.copy(
                    kmlLayers = state.kmlLayers.filterNot { it.id == layer.id },
                    placemarks = updatedPlacemarks,
                    selectedPlacemark = if (state.selectedPlacemark?.sourceLayerId == layer.id) null else state.selectedPlacemark
                )
            }
            emitToast("Layer \"${layer.name}\" dihapus")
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
            val pm = UserPlacemark(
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
            repository.savePlacemark(pm)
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

    fun startStakeout(target: com.geofield.maps.geopdf.StakeoutTarget) {
        _uiState.update {
            it.copy(
                stakeoutTarget = target,
                toolMode = MapToolMode.NORMAL,
                selectedPlacemark = null,
                selectedKmlFeature = null
            )
        }
        focusStakeoutTarget(silentIfOutside = false)
        syncActiveMapToWatch()
        emitToast("Stakeout aktif: ${target.label}")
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
        _uiState.update { it.copy(stakeoutTarget = null) }
        syncActiveMapToWatch()
        emitToast("Stakeout selesai")
    }

    fun startGpsTracking() {
        locationTracker.startTracking()
    }

    fun centerOnGps() {
        val map = _uiState.value.activeMap ?: return
        val gps = gpsState.value
        if (!gps.isTracking) {
            locationTracker.startTracking()
        }
        if (!gps.hasFix) {
            emitToast("Mencari sinyal GPS...")
            return
        }
        if (map.isOsmMap) {
            // Pertahankan skala zoom saat ini (jangan zoom out saat klik lokasi GPS)
            jumpOsmTo(GeoPoint(gps.latitude!!, gps.longitude!!), zoom = null)
            return
        }
        if (!map.transform.isGeoreferenced) {
            emitToast("PDF ini belum memiliki georeference")
            return
        }
        val pt = map.transform.geoToPage(gps.latitude!!, gps.longitude!!)
        if (pt == null || !map.transform.viewportRect.contains(pt, 0.05)) {
            emitToast("Lokasi GPS Anda berada di luar area peta ini")
        } else {
            // Pertahankan skala zoom saat ini (jangan zoom out saat klik lokasi GPS)
            jumpCameraTo(pt, zoom = null)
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
        com.geofield.maps.field.PhotoWatermarkEngine.applySurveyWatermark(file, info)
    }

    fun toggleStakeoutVoice() {
        val next = !_uiState.value.stakeoutVoiceEnabled
        prefs.edit().putBoolean("stakeout_voice", next).apply()
        _uiState.update { it.copy(stakeoutVoiceEnabled = next) }
        emitToast(if (next) "Panduan suara Stakeout aktif" else "Panduan suara Stakeout dimatikan")
    }

    fun toggleBullseyeMode() {
        _uiState.update { it.copy(showBullseyeMode = !it.showBullseyeMode) }
    }

    // Track Recorder
    fun startOrResumeTrack() {
        locationTracker.startTracking()
        _uiState.update { state ->
            val cur = state.trackSession
            val next = if (!cur.isRecording) {
                com.geofield.maps.field.TrackSession(
                    isRecording = true,
                    isPaused = false,
                    autoPauseEnabled = cur.autoPauseEnabled
                )
            } else {
                cur.copy(isRecording = true, isPaused = false, isAutoPausedNow = false)
            }
            state.copy(trackSession = next)
        }
        emitToast("Perekaman jejak GPS aktif")
    }

    fun pauseTrack() {
        _uiState.update { it.copy(trackSession = it.trackSession.copy(isPaused = true)) }
        emitToast("Perekaman jejak dijeda")
    }

    fun resetTrack() {
        val autoP = _uiState.value.trackSession.autoPauseEnabled
        _uiState.update { it.copy(trackSession = com.geofield.maps.field.TrackSession(autoPauseEnabled = autoP)) }
        emitToast("Jejak direset")
    }

    fun setTrackAutoPause(enabled: Boolean) {
        _uiState.update { it.copy(trackSession = it.trackSession.copy(autoPauseEnabled = enabled)) }
    }

    fun exportTrackGpx() {
        val session = _uiState.value.trackSession
        if (session.points.size < 2) {
            emitToast("Minimal 2 titik track untuk ekspor GPX")
            return
        }
        viewModelScope.launch {
            val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
            val safe = session.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val file = com.geofield.maps.field.TrackExporter.exportGpx(session, File(dir, "$safe.gpx"))
            _events.tryEmit(UiEvent.ShareFile(file, "application/gpx+xml", ExportDestination.OTHER_PLATFORMS))
        }
    }

    fun exportTrackKml() {
        val session = _uiState.value.trackSession
        if (session.points.size < 2) {
            emitToast("Minimal 2 titik track untuk ekspor KML")
            return
        }
        viewModelScope.launch {
            val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
            val safe = session.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val file = com.geofield.maps.field.TrackExporter.exportKml(session, File(dir, "$safe.kml"))
            _events.tryEmit(UiEvent.ShareFile(file, "application/vnd.google-earth.kml+xml", ExportDestination.OTHER_PLATFORMS))
        }
    }

    // Geofencing Hazard Zones
    fun addCircularHazardZone(name: String, kind: com.geofield.maps.field.HazardZoneKind, center: GeoPoint, radiusMeters: Double) {
        val z = com.geofield.maps.field.HazardZone(
            name = name,
            kind = kind,
            center = center,
            radiusMeters = radiusMeters
        )
        _uiState.update { it.copy(hazardZones = it.hazardZones + z) }
        emitToast("Zona bahaya \"$name\" (${radiusMeters.toInt()}m) aktif")
    }

    fun addLayerHazardZone(layer: KmlLayerRecord, kind: com.geofield.maps.field.HazardZoneKind) {
        val z = com.geofield.maps.field.HazardZone(
            name = layer.name,
            kind = kind,
            sourceLayerId = layer.id
        )
        _uiState.update { it.copy(hazardZones = it.hazardZones + z) }
        emitToast("Layer \"${layer.name}\" ditandai sebagai Zona Bahaya")
    }

    fun toggleHazardZone(zoneId: String) {
        _uiState.update { state ->
            state.copy(hazardZones = state.hazardZones.map { if (it.id == zoneId) it.copy(isEnabled = !it.isEnabled) else it })
        }
    }

    fun deleteHazardZone(zoneId: String) {
        _uiState.update { state ->
            state.copy(hazardZones = state.hazardZones.filterNot { it.id == zoneId })
        }
    }

    // Built-in NTRIP / Bluetooth RTK Client
    fun listPairedBluetoothDevices(): List<Pair<String, String>> = ntripClient.listPairedBluetoothDevices()

    fun connectNtripRtk(config: com.geofield.maps.location.NtripConfig) {
        _uiState.update { it.copy(ntripConfig = config) }
        setLocationSourceMode(com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT, openSettingsIfExternal = false)
        ntripClient.connect(config)
    }

    fun disconnectNtripRtk() {
        ntripClient.disconnect()
        emitToast("Koneksi NTRIP/RTK diputuskan")
    }

    // Bluetooth Laser Rangefinder Offset
    fun readBluetoothLaserShot(address: String, onParsed: (com.geofield.maps.field.LaserMeasurement) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val res = ntripClient.readSingleBluetoothLaserShot(address)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                res.onSuccess { line ->
                    val parsed = com.geofield.maps.field.LaserOffsetMath.parseNmeaLaserSentence(line)
                    if (parsed != null) {
                        onParsed(parsed)
                    } else {
                        emitToast("Format laser tidak dikenali: ${line.take(40)}")
                    }
                }.onFailure {
                    emitToast("Gagal membaca laser Bluetooth: ${it.message}")
                }
            }
        }
    }

    fun createLaserOffsetPlacemark(
        result: com.geofield.maps.field.LaserOffsetResult,
        shot: com.geofield.maps.field.LaserMeasurement
    ) {
        val map = _uiState.value.activeMap ?: return
        val gp = result.targetGeoPoint
        val pagePt = if (!map.isOsmMap && map.transform.isGeoreferenced) {
            map.transform.geoToPage(gp.latitude, gp.longitude)
        } else null
        val desc = String.format(
            java.util.Locale.US,
            "Offset Laser: SD %.2fm | Az %.1f° | Slope %.1f° | HD %.2fm | ΔZ %+.2fm",
            shot.slopeDistanceM, shot.azimuthDeg, shot.inclinationDeg,
            result.horizontalDistanceM, result.deltaElevationM
        )
        _uiState.update {
            it.copy(
                editingPlacemarkDraft = PlacemarkDraft(
                    title = "Laser Offset #${it.placemarks.size + 1}",
                    description = desc,
                    category = "Pit Survey",
                    symbolId = "blue_pin",
                    colorHex = "#2196F3",
                    attributes = mapOf(
                        "_template" to com.geofield.maps.field.FieldFormTemplate.PIT_SURVEY.id,
                        "Laser_SD_m" to String.format(java.util.Locale.US, "%.2f", shot.slopeDistanceM),
                        "Laser_Az_deg" to String.format(java.util.Locale.US, "%.1f", shot.azimuthDeg),
                        "Laser_Inc_deg" to String.format(java.util.Locale.US, "%.1f", shot.inclinationDeg)
                    ),
                    latitude = gp.latitude,
                    longitude = gp.longitude,
                    altitude = gp.altitude,
                    pageX = pagePt?.x,
                    pageY = pagePt?.y
                )
            )
        }
    }

    // Offline Basemap Tile Caching
    fun refreshOfflineCacheSize() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val mb = osmTileManager.getCacheSizeBytes() / (1024.0 * 1024.0)
            _uiState.update { it.copy(offlineCacheSizeMb = mb) }
        }
    }

    fun downloadOfflineTiles(style: OsmBasemapStyle, minZoom: Int, maxZoom: Int) {
        val state = _uiState.value
        val center = when {
            state.activeMap?.isOsmMap == true -> state.osmCrosshairGeo
            gpsState.value.hasFix -> GeoPoint(gpsState.value.latitude!!, gpsState.value.longitude!!)
            state.activeMap?.transform?.centerGeo() != null -> state.activeMap.transform.centerGeo()!!
            else -> GeoPoint(-2.55, 118.0)
        }
        viewModelScope.launch {
            val count = osmTileManager.downloadRegionTiles(
                style = style,
                center = center,
                minZoom = minZoom,
                maxZoom = maxZoom
            ) { prog ->
                _uiState.update { it.copy(offlineCacheProgress = prog) }
            }
            refreshOfflineCacheSize()
            emitToast("$count tile offline (${style.label}) tersimpan untuk area pit!")
        }
    }

    fun clearOfflineTileCache() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            osmTileManager.clearDiskCache()
            _uiState.update { it.copy(offlineCacheSizeMb = 0.0, offlineCacheProgress = null) }
            emitToast("Cache tile offline dibersihkan")
        }
    }

    private fun emitToast(msg: String) {
        _events.tryEmit(UiEvent.Toast(msg))
    }

    override fun onCleared() {
        super.onCleared()
        locationTracker.stopTracking()
        compassTracker.stop()
        ntripClient.disconnect()
        stakeoutVoiceCoach.shutdown()
        tileRenderJob?.cancel()
        tileSession?.close()
        tileSession = null
    }
}

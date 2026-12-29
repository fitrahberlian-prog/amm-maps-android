package com.geofield.maps.wear.ui

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geofield.maps.wear.geo.WearElevationSnapshot
import com.geofield.maps.wear.geo.WearElevationSource
import com.geofield.maps.wear.geo.WearGpsFix
import com.geofield.maps.wear.geo.WearLocationCompassTracker
import com.geofield.maps.wear.geo.WearOsmTileStore
import com.geofield.maps.wear.sync.PhoneLinkState
import com.geofield.maps.wear.sync.PointSendResult
import com.geofield.maps.wear.sync.SyncedDetailTile
import com.geofield.maps.wear.sync.SyncedMapImage
import com.geofield.maps.wear.sync.SyncedMapState
import com.geofield.maps.wear.sync.SyncedPoint
import com.geofield.maps.wear.sync.WatchPointPayload
import com.geofield.maps.wear.sync.WearPhoneSyncClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

enum class WearScreen {
    DASHBOARD,
    MAP_VIEWER,
    QUICK_ADD,
    GLOVE_QUICK_TAG,
    POINT_LIST,
    COMPASS_NAV
}

data class WearSymbolChoice(
    val id: String,
    val label: String,
    val colorLong: Long
)

object WearFieldChoices {
    val symbols = listOf(
        WearSymbolChoice("red_pin", "Red Pin", 0xFFE53935),
        WearSymbolChoice("green_pin", "Green Pin", 0xFF2E7D32),
        WearSymbolChoice("yellow_pin", "Yellow Pin", 0xFFFBC02D),
        WearSymbolChoice("blue_pin", "Blue Pin", 0xFF2196F3),
        WearSymbolChoice("orange_pin", "Orange Pin", 0xFFFB8C00),
        WearSymbolChoice("Alert", "Alert", 0xFFF97316),
        WearSymbolChoice("Parking", "Parking", 0xFF38BDF8)
    )

    val grades = listOf("", "SAP 1", "SAP 2", "SAP 3", "Low grade")
    val methods = listOf("", "Selective", "Non Selective")
}

data class WearUiState(
    val screen: WearScreen = WearScreen.DASHBOARD,
    val batterySaverEnabled: Boolean = false,
    val isAmbientAod: Boolean = false,
    val aodTick: Int = 0,
    val isAcquiringSingleFix: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val gpsFix: WearGpsFix? = null,
    val elevation: WearElevationSnapshot = WearElevationSnapshot(),
    val azimuthDeg: Float? = null,
    val showUtm: Boolean = true,
    val mapState: SyncedMapState = SyncedMapState(),
    val mapImage: SyncedMapImage? = null,
    val detailTile: SyncedDetailTile? = null,
    val preferOsmOnWatch: Boolean = false,
    val focusedMapPoint: SyncedPoint? = null,
    val phoneLink: PhoneLinkState = PhoneLinkState(),
    val isSyncing: Boolean = false,
    val isSendingPoint: Boolean = false,
    val statusBanner: String? = null,
    // Quick Add draft fields
    val draftSymbolIdx: Int = 0,
    val draftGradeIdx: Int = 0,
    val draftMethodIdx: Int = 0,
    val draftAssayCenti: Int? = null,
    // Active navigation target
    val navTarget: SyncedPoint? = null,
    // v5.1 Unsafe Radius & Quick Tap
    val geofenceAlert: com.geofield.maps.wear.sync.WearGeofenceAlert? = null,
    val hapticRadarEnabled: Boolean = true
) {
    val draftSymbol: WearSymbolChoice get() = WearFieldChoices.symbols[draftSymbolIdx % WearFieldChoices.symbols.size]
    val draftGrade: String get() = WearFieldChoices.grades[draftGradeIdx % WearFieldChoices.grades.size]
    val draftMethod: String get() = WearFieldChoices.methods[draftMethodIdx % WearFieldChoices.methods.size]
    val draftAssayText: String
        get() = draftAssayCenti?.let { String.format(Locale.US, "%.2f", it / 100.0) } ?: ""

    val hasActiveGeoPdfBitmap: Boolean
        get() {
            val img = mapImage ?: return false
            if (img.bitmap.isRecycled) return false
            if (mapState.hasMap && mapState.isOsm) return false
            return mapState.mapId.isBlank() || img.mapId == mapState.mapId
        }
}

class WearViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("amm_wear_prefs", Context.MODE_PRIVATE)
    private val tracker = WearLocationCompassTracker(application)
    private val syncClient = WearPhoneSyncClient(application)
    val osmTileStore = WearOsmTileStore(application)

    private val initialBatterySaver = prefs.getBoolean("battery_saver", false)
    private val _uiState = MutableStateFlow(WearUiState(batterySaverEnabled = initialBatterySaver))
    val uiState: StateFlow<WearUiState> = _uiState.asStateFlow()

    private var watchForeground = false
    private var lastRadarPulseMs = 0L
    private var watchTts: android.speech.tts.TextToSpeech? = null
    private var watchTtsReady = false

    init {
        runCatching {
            watchTts = android.speech.tts.TextToSpeech(application.applicationContext) { status ->
                if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                    val res = watchTts?.setLanguage(Locale("id", "ID"))
                    watchTtsReady = (res != android.speech.tts.TextToSpeech.LANG_MISSING_DATA &&
                        res != android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED)
                    if (!watchTtsReady) {
                        watchTts?.setLanguage(Locale.US)
                        watchTtsReady = true
                    }
                }
            }
        }
        if (!initialBatterySaver) {
            syncClient.startListening()
        }

        viewModelScope.launch {
            combine(
                tracker.gpsFix,
                tracker.azimuthDeg,
                tracker.isAcquiringSingleFix,
                syncClient.mapState,
                syncClient.phoneLink
            ) { gps, az, singleFix, map, link ->
                SensorSyncTuple(gps, az, singleFix, map, link)
            }.collect { (gps, az, singleFix, map, link) ->
                if (gps != null) {
                    val utm = com.geofield.maps.wear.geo.WearGeoMath.wgs84ToUtm(gps.latitude, gps.longitude)
                    val utmStr = String.format(Locale.US, "%d%s %.0fE %.0fN", utm.zone, if (utm.isSouthern) "S" else "N", utm.easting, utm.northing)
                    val elevStr = (gps.altitude ?: _uiState.value.elevation.elevationMeters)?.let { String.format(Locale.US, "RL %.1f m", it) } ?: "RL —"
                    prefs.edit()
                        .putString("tile_last_utm", utmStr)
                        .putString("tile_last_elev", elevStr)
                        .putString("tile_last_map", map.mapName)
                        .apply()
                }

                _uiState.update { state ->
                    val updatedNav = state.navTarget?.let { target ->
                        if (target.id == "stakeout_active") {
                            map.stakeoutTarget ?: target
                        } else {
                            map.points.firstOrNull { it.id == target.id } ?: target
                        }
                    }
                    state.copy(
                        gpsFix = gps,
                        azimuthDeg = az,
                        isAcquiringSingleFix = singleFix,
                        mapState = map,
                        phoneLink = link,
                        navTarget = updatedNav
                    )
                }

                val cur = _uiState.value
                val tgt = cur.navTarget
                if (cur.screen == WearScreen.COMPASS_NAV && cur.hapticRadarEnabled && !cur.batterySaverEnabled && gps != null && tgt != null) {
                    val dist = com.geofield.maps.wear.geo.WearGeoMath.distanceMeters(gps.latitude, gps.longitude, tgt.latitude, tgt.longitude)
                    maybePulseHapticRadar(dist)
                }
            }
        }

        viewModelScope.launch {
            syncClient.geofenceAlert.collect { alert ->
                val valid = alert?.takeIf { it.isInside }
                _uiState.update { it.copy(geofenceAlert = valid) }
                if (valid != null) {
                    vibrateGeofenceSos()
                    speakWatchUnsafeAlert()
                } else {
                    cancelWatchVibration()
                    runCatching { watchTts?.stop() }
                }
            }
        }

        // SPAM PANIC VIBRATION on Wear OS every 1.1s while inside unsafe radius
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(1100L)
                val alert = _uiState.value.geofenceAlert
                if (alert != null && alert.isInside) {
                    vibrateGeofenceSos()
                }
            }
        }

        viewModelScope.launch {
            tracker.elevation.collect { elev ->
                _uiState.update { it.copy(elevation = elev) }
            }
        }

        viewModelScope.launch {
            combine(syncClient.mapImage, syncClient.detailTile) { img, tile -> img to tile }
                .collect { (img, tile) ->
                    _uiState.update { it.copy(mapImage = img, detailTile = tile) }
                }
        }

        if (!initialBatterySaver) {
            refreshSync(silent = true)
        } else {
            // Load local cache only without waking Bluetooth
            viewModelScope.launch { syncClient.refreshConnectionAndLoadCache() }
        }
    }

    /**
     * Enters burn-in-safe pure-black AOD mode (triggered by palm-cover on Map or Wear OS Ambient Mode).
     * Immediately pauses heavy sensors (compass, live GPS, barometer, tile fetching) to save battery.
     */
    fun enterAodMode() {
        if (_uiState.value.isAmbientAod) return
        _uiState.update { it.copy(isAmbientAod = true, aodTick = it.aodTick + 1) }
        tracker.stopCompass()
        tracker.stopGps()
        tracker.stopBarometer()
    }

    fun exitAodMode() {
        if (!_uiState.value.isAmbientAod) return
        _uiState.update { it.copy(isAmbientAod = false) }
        applySmartPowerState()
    }

    fun tickAodClock() {
        _uiState.update { it.copy(aodTick = it.aodTick + 1) }
    }

    /**
     * Enables or disables Battery Saver Mode on Wear OS.
     * When enabled: disables compass, continuous GPS, continuous barometer, map viewer, live BT sync,
     * and haptics, leaving only essential field tools (on-demand 1-shot GPS+Baro, Quick Mark, Grade/Assay, manual sync).
     */
    fun toggleBatterySaver() {
        val next = !_uiState.value.batterySaverEnabled
        prefs.edit().putBoolean("battery_saver", next).apply()

        _uiState.update { state ->
            val safeScreen = if (next && (state.screen == WearScreen.MAP_VIEWER || state.screen == WearScreen.COMPASS_NAV || state.screen == WearScreen.POINT_LIST)) {
                WearScreen.DASHBOARD
            } else {
                state.screen
            }
            state.copy(
                batterySaverEnabled = next,
                isAmbientAod = false,
                screen = safeScreen,
                focusedMapPoint = if (next) null else state.focusedMapPoint
            )
        }

        if (next) {
            tracker.stopCompass()
            tracker.stopGps()
            tracker.stopBarometer()
            syncClient.stopListening()
            syncClient.clearDetailTile()
            showBanner("Hemat Baterai AKTIF (GPS manual, peta & kompas nonaktif)")
        } else {
            syncClient.startListening()
            applySmartPowerState()
            refreshSync(silent = true)
            showBanner("Mode Penuh aktif (Peta, Kompas & Live GPS)")
        }
    }

    /**
     * One-shot GPS acquisition for Battery Saver mode: powers GPS (+ brief barometer sample)
     * just until 1 fix, then auto-offs.
     */
    fun requestOneShotGps() {
        if (!_uiState.value.hasLocationPermission) {
            showBanner("Izinkan GPS jam terlebih dahulu")
            return
        }
        tracker.requestSingleFix(timeoutMs = 15_000L)
        showBanner("Mengambil posisi & elevasi GPS sekali...")
    }

    fun onLocationPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(hasLocationPermission = granted) }
        if (granted) {
            tracker.seedLastKnownLocation()
            applySmartPowerState()
        }
    }

    fun onResumeWatch() {
        watchForeground = true
        if (!_uiState.value.batterySaverEnabled) {
            syncClient.startListening()
            refreshSync(silent = true)
        } else {
            tracker.seedLastKnownLocation()
        }
        applySmartPowerState()
    }

    fun onPauseWatch() {
        watchForeground = false
        tracker.stopCompass()
        tracker.stopGps()
        tracker.stopBarometer()
        if (_uiState.value.batterySaverEnabled) {
            syncClient.stopListening()
        }
    }

    /**
     * Ensures sensors only draw power when genuinely needed:
     * - Everything pauses immediately during AOD / Ambient mode.
     * - Compass ONLY runs on MAP_VIEWER / COMPASS_NAV in Normal mode (OFF everywhere else!).
     * - Continuous GPS & Barometer ONLY run in Normal mode while foregrounded (OFF in Battery Saver!).
     */
    private fun applySmartPowerState() {
        val state = _uiState.value
        if (!watchForeground || state.batterySaverEnabled || state.isAmbientAod) {
            tracker.stopCompass()
            if (!state.isAcquiringSingleFix) {
                tracker.stopGps()
                tracker.stopBarometer()
            }
            return
        }

        val needsCompass = state.screen == WearScreen.MAP_VIEWER || state.screen == WearScreen.COMPASS_NAV
        if (needsCompass) {
            tracker.startCompass()
        } else {
            tracker.stopCompass()
        }

        if (state.hasLocationPermission) {
            tracker.startGps(minTimeMs = 4500L, minDistanceM = 2f)
        } else {
            tracker.startBarometer()
        }
    }

    fun navigateTo(screen: WearScreen) {
        if (_uiState.value.batterySaverEnabled &&
            (screen == WearScreen.MAP_VIEWER || screen == WearScreen.COMPASS_NAV || screen == WearScreen.POINT_LIST)
        ) {
            showBanner("Nonaktifkan Hemat Baterai untuk membuka fitur ini")
            return
        }
        _uiState.update { it.copy(screen = screen) }
        applySmartPowerState()
    }

    fun openMapViewer(focusPoint: SyncedPoint? = null) {
        if (_uiState.value.batterySaverEnabled) {
            showBanner("Peta dinonaktifkan saat Hemat Baterai")
            return
        }
        _uiState.update {
            it.copy(
                screen = WearScreen.MAP_VIEWER,
                focusedMapPoint = focusPoint,
                preferOsmOnWatch = if (it.mapState.isOsm) true else it.preferOsmOnWatch
            )
        }
        applySmartPowerState()
        if (!_uiState.value.hasActiveGeoPdfBitmap && !_uiState.value.mapState.isOsm) {
            refreshSync(silent = true)
        }
    }

    fun requestHighResMapTile(mapId: String, left: Double, top: Double, right: Double, bottom: Double) {
        if (_uiState.value.batterySaverEnabled) return
        viewModelScope.launch {
            syncClient.requestHighResMapTile(mapId, left, top, right, bottom, sizePx = 520)
        }
    }

    fun clearHighResTile() {
        syncClient.clearDetailTile()
    }

    fun toggleWatchMapMode() {
        _uiState.update { state ->
            state.copy(preferOsmOnWatch = !state.preferOsmOnWatch)
        }
    }

    fun openCompassNav(point: SyncedPoint) {
        if (_uiState.value.batterySaverEnabled) {
            showBanner("Kompas dinonaktifkan saat Hemat Baterai")
            return
        }
        _uiState.update { it.copy(navTarget = point, screen = WearScreen.COMPASS_NAV) }
        applySmartPowerState()
    }

    fun goBack(): Boolean {
        val current = _uiState.value.screen
        val handled = when (current) {
            WearScreen.DASHBOARD -> false
            WearScreen.COMPASS_NAV -> {
                _uiState.update { it.copy(screen = WearScreen.POINT_LIST) }
                true
            }
            WearScreen.MAP_VIEWER, WearScreen.QUICK_ADD, WearScreen.GLOVE_QUICK_TAG, WearScreen.POINT_LIST -> {
                syncClient.clearDetailTile()
                _uiState.update { it.copy(screen = WearScreen.DASHBOARD, focusedMapPoint = null) }
                true
            }
        }
        if (handled) applySmartPowerState()
        return handled
    }

    fun toggleCoordFormat() {
        _uiState.update { it.copy(showUtm = !it.showUtm) }
    }

    fun cycleSymbol() {
        _uiState.update {
            it.copy(draftSymbolIdx = (it.draftSymbolIdx + 1) % WearFieldChoices.symbols.size)
        }
    }

    fun cycleGrade() {
        _uiState.update {
            it.copy(draftGradeIdx = (it.draftGradeIdx + 1) % WearFieldChoices.grades.size)
        }
    }

    fun cycleMethod() {
        _uiState.update {
            it.copy(draftMethodIdx = (it.draftMethodIdx + 1) % WearFieldChoices.methods.size)
        }
    }

    fun adjustAssay(deltaCenti: Int) {
        _uiState.update { state ->
            val current = state.draftAssayCenti
            val next = if (current == null) {
                if (deltaCenti > 0) 170 else 150
            } else {
                (current + deltaCenti).coerceIn(50, 350)
            }
            state.copy(draftAssayCenti = next)
        }
    }

    fun clearAssay() {
        _uiState.update { it.copy(draftAssayCenti = null) }
    }

    fun refreshSync(silent: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true) }
            val link = syncClient.refreshConnectionAndLoadCache()
            val requested = if (link.isConnected) syncClient.requestSyncFromPhone() else false
            _uiState.update { it.copy(isSyncing = false) }
            if (!silent) {
                showBanner(
                    when {
                        requested -> "Sinkronisasi diminta ke HP"
                        link.isConnected -> "Terhubung ke ${link.phoneName}"
                        else -> "HP belum terhubung via Bluetooth"
                    }
                )
            }
        }
    }

    fun quickMarkCurrentGps() {
        submitPoint(useDraftAttributes = false, overrideLatLon = null)
    }

    fun quickMarkFromMap(lat: Double, lon: Double) {
        submitPoint(useDraftAttributes = false, overrideLatLon = lat to lon)
    }

    fun submitDraftPoint() {
        submitPoint(useDraftAttributes = true, overrideLatLon = null)
    }

    private fun submitPoint(
        useDraftAttributes: Boolean,
        overrideLatLon: Pair<Double, Double>?
    ) {
        val state = _uiState.value
        val gps = state.gpsFix
        val targetLat: Double
        val targetLon: Double
        val targetAlt: Double?
        val targetAcc: Float?

        if (overrideLatLon != null) {
            targetLat = overrideLatLon.first
            targetLon = overrideLatLon.second
            targetAlt = gps?.altitude
            targetAcc = null
        } else {
            if (gps == null) {
                if (state.batterySaverEnabled && state.hasLocationPermission) {
                    requestOneShotGps()
                    showBanner("Mengambil GPS dulu... ketuk lagi setelah terkunci")
                } else {
                    showBanner("Tunggu sinyal GPS jam terkunci")
                }
                return
            }
            targetLat = gps.latitude
            targetLon = gps.longitude
            targetAlt = gps.altitude
            targetAcc = gps.accuracyMeters.takeIf { it > 0f }
        }

        if (state.isSendingPoint) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSendingPoint = true) }

            val nextNumber = state.mapState.totalPointCount + 1
            val symbolId = if (useDraftAttributes) state.draftSymbol.id else "red_pin"
            val grade = if (useDraftAttributes) state.draftGrade else ""
            val method = if (useDraftAttributes) state.draftMethod else ""
            val assay = if (useDraftAttributes) state.draftAssayText else ""

            val title = buildString {
                if (grade.isNotBlank()) {
                    append(grade)
                    if (assay.isNotBlank()) append(" ($assay)")
                } else {
                    append("Watch #$nextNumber")
                }
            }
            val desc = buildString {
                append(if (overrideLatLon != null) "Ditandai dari Peta Wear OS" else "Dicatat via Wear OS")
                if (targetAlt != null) {
                    val src = state.elevation.source.takeIf { it != WearElevationSource.NONE }?.shortLabel ?: "GPS"
                    append(String.format(Locale.US, " • Elev %.1fm (%s)", targetAlt, src))
                }
                if (targetAcc != null && targetAcc > 0f) {
                    append(" • ±${targetAcc.toInt()}m")
                }
            }

            val payload = WatchPointPayload(
                mapId = state.mapState.mapId,
                title = title,
                description = desc,
                symbolId = symbolId,
                oreGrade = grade,
                miningMethod = method,
                assayValue = assay,
                latitude = targetLat,
                longitude = targetLon,
                altitude = targetAlt,
                accuracyMeters = targetAcc
            )

            val result = syncClient.sendPointToPhone(payload)
            _uiState.update { it.copy(isSendingPoint = false) }

            when (result) {
                PointSendResult.SENT_IMMEDIATELY -> {
                    vibrateConfirm()
                    showBanner("Terkirim ke HP: $title")
                    if (useDraftAttributes) {
                        _uiState.update { it.copy(screen = WearScreen.DASHBOARD) }
                        applySmartPowerState()
                    }
                }
                PointSendResult.QUEUED_OFFLINE -> {
                    vibrateConfirm()
                    showBanner("Disimpan (antre kirim ke HP)")
                    if (useDraftAttributes) {
                        _uiState.update { it.copy(screen = WearScreen.DASHBOARD) }
                        applySmartPowerState()
                    }
                }
                PointSendResult.FAILED -> {
                    showBanner("Gagal mengirim titik")
                }
            }
        }
    }

    fun focusPointOnPhone(point: SyncedPoint? = _uiState.value.navTarget) {
        val state = _uiState.value
        val target = point ?: return
        viewModelScope.launch {
            val ok = syncClient.sendFocusPointToPhone(state.mapState.mapId, target.id)
            if (ok) {
                vibrateConfirm()
                showBanner("Membuka titik di layar HP")
            } else {
                showBanner("HP tidak terhubung")
            }
        }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
        viewModelScope.launch {
            delay(2800L)
            _uiState.update { current ->
                if (current.statusBanner == message) current.copy(statusBanner = null) else current
            }
        }
    }

    fun toggleHapticRadar() {
        _uiState.update { it.copy(hapticRadarEnabled = !it.hapticRadarEnabled) }
    }

    fun dismissGeofenceAlert() {
        cancelWatchVibration()
        runCatching { watchTts?.stop() }
        syncClient.dismissGeofenceAlert()
        _uiState.update { it.copy(geofenceAlert = null) }
    }

    private fun speakWatchUnsafeAlert() {
        if (!watchTtsReady) return
        runCatching {
            watchTts?.speak(
                "Anda berada di zona tidak aman",
                android.speech.tts.TextToSpeech.QUEUE_FLUSH,
                null,
                "amm_wear_unsafe"
            )
        }
    }

    /**
     * Quick Tap: logs GPS point with preset Grade/Hazard directly from Wear OS.
     */
    fun quickGloveTag(presetLabel: String, symbolId: String) {
        val state = _uiState.value
        val gps = state.gpsFix
        if (gps == null) {
            if (state.hasLocationPermission) requestOneShotGps()
            showBanner("Mengunci GPS jam... coba lagi")
            return
        }
        viewModelScope.launch {
            val grade = if (presetLabel == "Hazard") "" else presetLabel
            val title = "$presetLabel #${state.mapState.totalPointCount + 1}"
            val payload = WatchPointPayload(
                mapId = state.mapState.mapId,
                title = title,
                description = "Quick Tap Wear OS",
                symbolId = symbolId,
                oreGrade = grade,
                miningMethod = "",
                assayValue = "",
                latitude = gps.latitude,
                longitude = gps.longitude,
                altitude = state.elevation.elevationMeters ?: gps.altitude,
                accuracyMeters = gps.accuracyMeters.takeIf { it > 0f }
            )
            val res = syncClient.sendPointToPhone(payload)
            vibrateConfirm()
            showBanner(
                if (res == PointSendResult.SENT_IMMEDIATELY) "$title tersimpan"
                else "$title antre kirim ke HP"
            )
        }
    }

    private fun maybePulseHapticRadar(distanceMeters: Double) {
        if (distanceMeters > 25.0) return
        val intervalMs = when {
            distanceMeters < 2.0 -> 700L
            distanceMeters < 6.0 -> 1200L
            distanceMeters < 15.0 -> 2000L
            else -> 3200L
        }
        val now = System.currentTimeMillis()
        if (now - lastRadarPulseMs < intervalMs) return
        lastRadarPulseMs = now
        val dur = if (distanceMeters < 2.0) 260L else 60L
        vibrateCustom(dur)
    }

    private fun vibrateGeofenceSos() {
        runCatching {
            val vibrator = getWatchVibrator() ?: return
            val timings = longArrayOf(0L, 260L, 65L, 260L, 65L, 380L)
            val amps = intArrayOf(0, 255, 0, 255, 0, 255)
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
        }
    }

    private fun cancelWatchVibration() {
        runCatching { getWatchVibrator()?.cancel() }
    }

    private fun getWatchVibrator(): Vibrator? {
        val ctx = getApplication<Application>()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun vibrateCustom(durationMs: Long) {
        runCatching {
            val ctx = getApplication<Application>()
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun vibrateConfirm() {
        if (_uiState.value.batterySaverEnabled) return
        vibrateCustom(65L)
    }

    override fun onCleared() {
        super.onCleared()
        runCatching {
            watchTts?.stop()
            watchTts?.shutdown()
        }
        syncClient.stopListening()
        tracker.stopGps()
        tracker.stopBarometer()
        tracker.stopCompass()
    }

    private data class SensorSyncTuple(
        val gps: WearGpsFix?,
        val az: Float?,
        val singleFix: Boolean,
        val map: SyncedMapState,
        val link: PhoneLinkState
    )
}

package com.geofield.maps.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.location.CompassState
import com.geofield.maps.location.ElevationSource
import com.geofield.maps.location.GpsLocationState
import com.geofield.maps.location.LocationSourceMode
import java.util.Locale

@Composable
fun MapViewerScreen(
    state: MapUiState,
    gpsState: GpsLocationState,
    compassState: CompassState,
    onBack: () -> Unit,
    onImportKmlClick: () -> Unit,
    onRequestGpsClick: () -> Unit,
    onTakeCameraPhotoClick: () -> Unit,
    onPickGalleryPhotoClick: () -> Unit,
    onShowToast: (String) -> Unit,
    viewModel: MapViewModel
) {
    val map = state.activeMap ?: return
    val isOsm = map.isOsmMap
    val bitmap = state.activeBitmap
    if (!isOsm && bitmap == null) return
    val transform = map.transform
    val isDark = LocalIsDarkTheme.current

    DisposableEffect(Unit) {
        viewModel.startCompass()
        onDispose { viewModel.stopCompass() }
    }

    var showMenu by remember { mutableStateOf(false) }
    var showLayersSheet by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showWearDialog by remember { mutableStateOf(false) }
    var showUtmZoneDialog by remember { mutableStateOf(false) }
    var showElevationDialog by remember { mutableStateOf(false) }
    var showStakeoutDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showBasemapDialog by remember { mutableStateOf(false) }
    var showCompassDialog by remember { mutableStateOf(false) }
    var showLocationSourceDialog by remember { mutableStateOf(false) }
    var showNtripDialog by remember { mutableStateOf(false) }
    var showGeofenceDialog by remember { mutableStateOf(false) }
    var showArStakeoutDialog by remember { mutableStateOf(false) }
    var showCollabDialog by remember { mutableStateOf(false) }
    var showWeeklyMapsDialog by remember { mutableStateOf(false) }
    var showCheckUpdateDialog by remember { mutableStateOf(false) }
    var dismissedCompassAlert by remember { mutableStateOf(false) }
    var showCalibrationCoordDialogForPoint by remember { mutableIntStateOf(0) }
    var zoomCommand by remember { mutableStateOf(0 to 1f) }

    val visiblePlacemarks = remember(state.placemarks, state.kmlLayers, state.showUserPlacemarks) {
        state.visiblePlacemarks()
    }

    val crosshairGeo = remember(isOsm, state.osmCrosshairGeo, state.crosshairPagePoint, transform) {
        if (isOsm) {
            state.osmCrosshairGeo
        } else if (transform.isGeoreferenced) {
            transform.pageToGeo(state.crosshairPagePoint.x, state.crosshairPagePoint.y)
        } else null
    }

    val measureCount = if (isOsm) state.osmMeasurePoints.size else state.measurePoints.size

    val totalMeasureMeters = remember(isOsm, state.osmMeasurePoints, state.measurePoints, transform) {
        if (isOsm) {
            if (state.osmMeasurePoints.size < 2) 0.0
            else {
                var sum = 0.0
                for (i in 1 until state.osmMeasurePoints.size) {
                    sum += GeoMath.distanceMeters(state.osmMeasurePoints[i - 1], state.osmMeasurePoints[i])
                }
                sum
            }
        } else {
            if (!transform.isGeoreferenced || state.measurePoints.size < 2) 0.0
            else {
                var sum = 0.0
                for (i in 1 until state.measurePoints.size) {
                    val a = transform.pageToGeo(state.measurePoints[i - 1].x, state.measurePoints[i - 1].y)
                    val b = transform.pageToGeo(state.measurePoints[i].x, state.measurePoints[i].y)
                    if (a != null && b != null) sum += GeoMath.distanceMeters(a, b)
                }
                sum
            }
        }
    }

    val lastSegmentBearing = remember(isOsm, state.osmMeasurePoints, state.measurePoints, transform) {
        if (isOsm) {
            if (state.osmMeasurePoints.size < 2) null
            else GeoMath.bearingDegrees(
                state.osmMeasurePoints[state.osmMeasurePoints.size - 2],
                state.osmMeasurePoints.last()
            )
        } else {
            if (!transform.isGeoreferenced || state.measurePoints.size < 2) null
            else {
                val a = transform.pageToGeo(
                    state.measurePoints[state.measurePoints.size - 2].x,
                    state.measurePoints[state.measurePoints.size - 2].y
                )
                val b = transform.pageToGeo(state.measurePoints.last().x, state.measurePoints.last().y)
                if (a != null && b != null) GeoMath.bearingDegrees(a, b) else null
            }
        }
    }

    // Compute ΔRL (Elevation Difference) & Slope % between first and last measure points (snapping to nearest placemark with elevation within 20m, or GPS)
    val measureElevStats = remember(isOsm, state.osmMeasurePoints, state.measurePoints, visiblePlacemarks, transform, totalMeasureMeters) {
        val startGeo: com.geofield.maps.geopdf.GeoPoint? = if (isOsm) {
            state.osmMeasurePoints.firstOrNull()
        } else {
            state.measurePoints.firstOrNull()?.let { transform.pageToGeo(it.x, it.y) }
        }
        val endGeo: com.geofield.maps.geopdf.GeoPoint? = if (isOsm) {
            state.osmMeasurePoints.lastOrNull()
        } else {
            state.measurePoints.lastOrNull()?.let { transform.pageToGeo(it.x, it.y) }
        }
        if (startGeo != null && endGeo != null && measureCount >= 2 && totalMeasureMeters > 0.1) {
            fun resolveElev(g: com.geofield.maps.geopdf.GeoPoint): Double? {
                if (g.altitude != null) return g.altitude
                var bestDist = 25.0
                var bestAlt: Double? = null
                for (pm in visiblePlacemarks) {
                    val alt = pm.altitude ?: continue
                    val d = GeoMath.distanceMeters(g, com.geofield.maps.geopdf.GeoPoint(pm.latitude, pm.longitude))
                    if (d < bestDist) {
                        bestDist = d
                        bestAlt = alt
                    }
                }
                return bestAlt
            }
            val z1 = resolveElev(startGeo)
            val z2 = resolveElev(endGeo)
            if (z1 != null && z2 != null) {
                val dRl = z2 - z1
                val slopePct = (kotlin.math.abs(dRl) / totalMeasureMeters) * 100.0
                val slopeDeg = Math.toDegrees(kotlin.math.atan2(kotlin.math.abs(dRl), totalMeasureMeters))
                Triple(dRl, slopePct, slopeDeg)
            } else null
        } else null
    }

    var liveMetersPerPixel by remember(map.id) { mutableStateOf<Double?>(null) }
    val baseDensity = LocalDensity.current
    // Prevent HUD text/buttons from clipping on Android phones with Extra-Large font/display settings
    val adaptiveHudDensity = remember(baseDensity) {
        Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale.coerceIn(0.85f, 1.12f)
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isOsm) {
            InteractiveOsmMapCanvas(
                mapId = map.id,
                basemapStyle = state.osmBasemapStyle,
                visiblePlacemarks = visiblePlacemarks,
                kmlLayers = state.kmlLayers,
                gpsState = gpsState,
                toolMode = state.toolMode,
                measureGeoPoints = state.osmMeasurePoints,
                selectedPlacemarkId = state.selectedPlacemark?.id,
                stakeoutTarget = state.stakeoutTarget,
                showLabels = state.showMapLabels,
                hazardZones = state.hazardZones,
                isTouchLocked = state.isTouchLocked,
                compassHeadingDeg = if (compassState.isAvailable) compassState.azimuthDeg else null,
                isFollowingGps = state.isFollowingGps,
                initialCenterLat = state.restoredOsmLat,
                initialCenterLon = state.restoredOsmLon,
                initialZoomLevel = state.restoredOsmZoom,
                jumpRequest = state.osmJump,
                zoomCommandNonce = zoomCommand,
                onUserManualPan = { viewModel.onUserManualPan() },
                onPersistCameraState = { lat, lon, z -> viewModel.persistOsmCameraState(map.id, lat, lon, z) },
                onCrosshairGeoChanged = { viewModel.updateOsmCrosshairGeo(it) },
                onPlacemarkTapped = { viewModel.selectPlacemark(it) },
                onPlacemarkMoved = { pm, newGeo -> viewModel.movePlacemarkOnOsm(pm, newGeo) },
                onKmlFeatureTapped = { layerName, feat -> viewModel.selectKmlFeature(layerName, feat) },
                onLongPressGeoPoint = { viewModel.openAddPlacemarkAtGeoPoint(it) },
                onMeasureTapGeoPoint = { viewModel.addOsmMeasurePoint(it) },
                onMetersPerPixelChanged = { liveMetersPerPixel = it },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            InteractiveGeoMapCanvas(
                bitmap = bitmap!!,
                highResTile = state.activeTile,
                transform = transform,
                visiblePlacemarks = visiblePlacemarks,
                kmlLayers = state.kmlLayers,
                gpsState = gpsState,
                toolMode = state.toolMode,
                measurePoints = state.measurePoints,
                selectedPlacemarkId = state.selectedPlacemark?.id,
                stakeoutTarget = state.stakeoutTarget,
                showLabels = state.showMapLabels,
                hazardZones = state.hazardZones,
                showBingSatelliteUnderlay = state.showBingSatelliteUnderlay,
                pdfOpacity = state.pdfOpacity,
                isTouchLocked = state.isTouchLocked,
                compassHeadingDeg = if (compassState.isAvailable) compassState.azimuthDeg else null,
                isFollowingGps = state.isFollowingGps,
                initialZoom = state.restoredPdfZoom,
                initialPanX = state.restoredPdfPanX,
                initialPanY = state.restoredPdfPanY,
                cameraJump = state.cameraJump,
                zoomCommandNonce = zoomCommand,
                onUserManualPan = { viewModel.onUserManualPan() },
                onPersistCameraState = { z, px, py -> viewModel.persistPdfCameraState(map.id, z, px, py) },
                onCrosshairChanged = { viewModel.updateCrosshairPagePoint(it) },
                onViewportChanged = { rect, z, cw, ch -> viewModel.onMapViewportChanged(rect, z, cw, ch) },
                onPlacemarkTapped = { viewModel.selectPlacemark(it) },
                onPlacemarkMoved = { pm, newPage -> viewModel.movePlacemarkOnPdf(pm, newPage) },
                onKmlFeatureTapped = { layerName, feat -> viewModel.selectKmlFeature(layerName, feat) },
                onLongPressPagePoint = { viewModel.openAddPlacemarkAtPagePoint(it) },
                onMeasureTapPagePoint = { viewModel.addMeasurePoint(it) },
                onMetersPerPixelChanged = { liveMetersPerPixel = it },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Wrap map overlays with adaptive fontScale so Large/Huge Android display settings never clip UI
        CompositionLocalProvider(LocalDensity provides adaptiveHudDensity) {
        Box(modifier = Modifier.fillMaxSize()) {

        // Top Overlay: Header Bar + Live Coordinate & Elevation Strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = (if (isDark) ForestNightHeader else ForestDark).copy(alpha = 0.95f),
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Kembali",
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = map.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                isOsm -> state.osmBasemapStyle.label
                                transform.isGeoreferenced -> transform.crsName
                                else -> "Non-Georef"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOsm || transform.isGeoreferenced) Color(0xFFA7F3D0) else Color(0xFFFDE68A),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { showThemeDialog = true }) {
                        Icon(
                            imageVector = when (state.themeMode) {
                                AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                                AppThemeMode.LIGHT -> Icons.Default.LightMode
                                AppThemeMode.DARK -> Icons.Default.DarkMode
                            },
                            contentDescription = "Tema Tampilan",
                            tint = if (isDark) Color(0xFFFDE047) else Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            viewModel.refreshWearStatus()
                            showWearDialog = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Watch,
                            contentDescription = "Wear OS",
                            tint = if (state.wearStatus.isConnected) Color(0xFF4ADE80) else Color.White
                        )
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, "Menu", tint = Color.White)
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.collabStatus.isActive)
                                            "Kolaborasi Shift (LIVE • ${state.collabStatus.roomCode})"
                                        else "Kolaborasi Shift (Live)"
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    showCollabDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Sumber Lokasi") },
                                onClick = {
                                    showMenu = false
                                    showLocationSourceDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Klien RTK Stonex") },
                                onClick = {
                                    showMenu = false
                                    showNtripDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("AR Stakeout") },
                                onClick = {
                                    showMenu = false
                                    showArStakeoutDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Tambah Radius Tidak Aman") },
                                onClick = {
                                    showMenu = false
                                    showGeofenceDialog = true
                                }
                            )
                            if (isOsm) {
                                DropdownMenuItem(
                                    text = { Text("Peta Dasar") },
                                    onClick = {
                                        showMenu = false
                                        showBasemapDialog = true
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Tema Tampilan") },
                                onClick = {
                                    showMenu = false
                                    showThemeDialog = true
                                }
                            )
                            if (!isOsm && transform.isGeoreferenced) {
                                DropdownMenuItem(
                                    text = { Text(if (state.showBingSatelliteUnderlay) "Matikan Underlay Satelit Bing" else "Underlay Satelit Bing + Opacity") },
                                    onClick = {
                                        showMenu = false
                                        viewModel.toggleBingSatelliteUnderlay()
                                    }
                                )
                            }
                            if (!isOsm) {
                                DropdownMenuItem(
                                    text = { Text("Bagikan Peta PDF") },
                                    onClick = {
                                        showMenu = false
                                        viewModel.shareActivePdfMap()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Info Peta") },
                                onClick = {
                                    showMenu = false
                                    showInfoDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Ekspor KMZ (Kompatibel Avenza)") },
                                onClick = {
                                    showMenu = false
                                    showExportDialog = true
                                }
                            )
                            if (!isOsm) {
                                DropdownMenuItem(
                                    text = { Text("Kalibrasi 2-Titik") },
                                    onClick = {
                                        showMenu = false
                                        viewModel.startManualCalibration()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Update Peta Weekly") },
                                onClick = {
                                    showMenu = false
                                    showWeeklyMapsDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Cek Pembaruan") },
                                onClick = {
                                    showMenu = false
                                    showCheckUpdateDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Tentang Aplikasi") },
                                onClick = {
                                    showMenu = false
                                    showAboutDialog = true
                                }
                            )
                        }
                    }
                }
            }

            if (state.collabStatus.isActive) {
                val cSt = state.collabStatus
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (cSt.isConnected) Color(0xEE065F46) else Color(0xEE92400E),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showCollabDialog = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (cSt.isConnected) {
                                "● LIVE • ${cSt.roomCode} • ${cSt.members.size.coerceAtLeast(1)} tim (${cSt.userName}/${cSt.areaName})"
                            } else {
                                "◌ ${cSt.roomCode} • Offline${if (cSt.pendingQueueCount > 0) " (Antre ${cSt.pendingQueueCount})" else ""}"
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Detail",
                            color = Color(0xFFA7F3D0),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Live Coordinate, Indonesia UTM Zone, GPS / RTK & Elevation HUD
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isDark) Color(0xEE090F1A) else Color(0xDD0F172A),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val isExternalRtk = state.locationSourceMode.isExternalRtk
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewModel.cycleCoordFormat() }
                        ) {
                            Text(
                                text = if (crosshairGeo != null) {
                                    GeoMath.formatCoordinate(crosshairGeo, state.coordFormat, state.selectedUtmZone)
                                } else {
                                    "PDF belum tergeoreferensi (ketuk ⋮ untuk kalibrasi)"
                                },
                                color = Color.White,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (crosshairGeo != null) {
                                Text(
                                    text = "${state.coordFormat.label} (ketuk ganti format)",
                                    color = Color(0xFF94A3B8),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ForestPrimary,
                            modifier = Modifier.clickable { showUtmZoneDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = "Zona UTM Indonesia",
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "UTM ${state.selectedUtmZone.shortCode}",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = when {
                                gpsState.rtkFixQuality != null -> Color(gpsState.rtkFixQuality.colorHex)
                                isExternalRtk && gpsState.hasFix && gpsState.isMockLocation -> Color(0xFF047857)
                                isExternalRtk && gpsState.isTracking -> Color(0xFFB45309)
                                gpsState.hasFix -> Color(0xFF1E3A8A)
                                gpsState.isTracking -> Color(0xFF78350F)
                                else -> Color(0xFF334155)
                            },
                            modifier = Modifier.clickable { showLocationSourceDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (gpsState.hasFix) Icons.Default.GpsFixed else Icons.Default.GpsNotFixed,
                                    contentDescription = "Sumber Lokasi",
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = when {
                                        gpsState.rtkFixQuality != null -> {
                                            val cm = gpsState.accuracyMeters?.let {
                                                if (it < 1f) String.format(Locale.US, " ±%.0fcm", it * 100f) else String.format(Locale.US, " ±%.1fm", it)
                                            } ?: ""
                                            "${gpsState.rtkFixQuality.shortBadge}$cm"
                                        }
                                        isExternalRtk && gpsState.hasFix && gpsState.isMockLocation -> {
                                            val acc = gpsState.accuracyMeters
                                            if (acc != null && acc < 1f) {
                                                String.format(Locale.US, "RTK ±%.2fm", acc)
                                            } else {
                                                "RTK ±${acc?.toInt() ?: 0}m"
                                            }
                                        }
                                        isExternalRtk && gpsState.isTracking -> "RTK Cari"
                                        isExternalRtk -> "RTK"
                                        gpsState.hasFix -> "±${gpsState.accuracyMeters?.toInt() ?: 0}m"
                                        gpsState.isTracking -> "Cari"
                                        else -> "GPS"
                                    },
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }

                    // Live Elevation strip (External RTK GNSS direct OR Phone GPS + Barometer)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (isExternalRtk) {
                                    showLocationSourceDialog = true
                                } else {
                                    if (!gpsState.isTracking) onRequestGpsClick()
                                    showElevationDialog = true
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Terrain,
                                contentDescription = "Elevasi",
                                tint = if (isExternalRtk) Color(0xFF34D399) else Color(0xFF38BDF8),
                                modifier = Modifier.size(14.dp)
                            )
                            val elevText = when {
                                isExternalRtk -> gpsState.altitude?.let { alt ->
                                    String.format(Locale.US, "Elev: %.2f m", alt)
                                } ?: if (gpsState.isTracking) "Elev: Menunggu RTK..." else "Elev: Aktifkan RTK"
                                else -> gpsState.altitude?.let { alt ->
                                    String.format(Locale.US, "Elev: %.1f m", alt)
                                } ?: if (gpsState.isTracking) "Elev: Mengukur..." else "Elev: Aktifkan GPS"
                            }
                            Text(
                                text = elevText,
                                color = if (isExternalRtk) Color(0xFF6EE7B7) else Color(0xFF7DD3FC),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium
                            )
                            val srcChipColor = when (gpsState.elevationSource) {
                                ElevationSource.EXTERNAL_RTK -> Color(0xFF047857)
                                ElevationSource.GPS_BARO_CALIBRATED -> Color(0xFF14532D)
                                ElevationSource.MANUAL_BARO_CALIBRATED -> Color(0xFF78350F)
                                ElevationSource.GPS_ONLY -> Color(0xFF1E3A8A)
                                else -> Color(0xFF334155)
                            }
                            if (gpsState.elevationSource != ElevationSource.NONE) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = srcChipColor
                                ) {
                                    Text(
                                        text = gpsState.elevationSource.shortLabel,
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        val rightMeta = when {
                            isExternalRtk -> "RTK Eksternal (Non-Baro)"
                            gpsState.pressureHpa != null -> String.format(Locale.US, "%.1f hPa • Kalibrasi", gpsState.pressureHpa)
                            gpsState.hasBarometer -> "Barometer siap"
                            else -> "GPS Only"
                        }
                        Text(
                            text = rightMeta,
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Proactive Compass Calibration Notification Banner when compass accuracy is low
            if (compassState.isAvailable && compassState.needsCalibration && !dismissedCompassAlert) {
                CompassCalibrationBanner(
                    onCalibrateClick = { showCompassDialog = true },
                    onDismiss = { dismissedCompassAlert = true }
                )
            }

            // Live Interactive Compass Rose Badge + RTK GNSS Electronic Bullseye Level (Nivo Bulat)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (compassState.isAvailable) {
                    CompassBadgeOverlay(
                        compass = compassState,
                        onClick = { showCompassDialog = true }
                    )
                }
                if (state.locationSourceMode.isExternalRtk) {
                    RtkNivoBulatWidget(rtkTilt = gpsState.rtkTilt)
                }
            }

            // v5.3.0 Out-of-Bounds GPS Notice ("Peta di luar lokasi GPS")
            if (state.outOfBoundsGpsBanner) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xEED97706),
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Peta di luar lokasi GPS",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                        IconButton(
                            onClick = { viewModel.dismissOutOfBoundsBanner() },
                            modifier = Modifier.size(22.dp)
                        ) {
                            Icon(Icons.Default.Close, "Tutup", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Right-side Floating Action Cluster
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // v5.3.0 Rain / Glove Screen Lock toggle
            SmallFloatingActionButton(
                onClick = { viewModel.toggleTouchLock() },
                containerColor = if (state.isTouchLocked) Color(0xFFDC2626) else MaterialTheme.colorScheme.surface,
                contentColor = if (state.isTouchLocked) Color.White else MaterialTheme.colorScheme.onSurface,
                shape = CircleShape
            ) {
                Icon(
                    imageVector = if (state.isTouchLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = "Kunci Layar Hujan / Sarung Tangan"
                )
            }

            if (isOsm) {
                SmallFloatingActionButton(
                    onClick = { viewModel.cycleOsmBasemap() },
                    containerColor = Color(0xFF1D4ED8),
                    contentColor = Color.White,
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.Map, contentDescription = "Ganti Basemap")
                }
            } else if (transform.isGeoreferenced) {
                SmallFloatingActionButton(
                    onClick = { viewModel.toggleBingSatelliteUnderlay() },
                    containerColor = if (state.showBingSatelliteUnderlay) Color(0xFF047857) else MaterialTheme.colorScheme.surface,
                    contentColor = if (state.showBingSatelliteUnderlay) Color.White else Color(0xFF047857),
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.SatelliteAlt, contentDescription = "Underlay Satelit Bing")
                }
            }

            SmallFloatingActionButton(
                onClick = onRequestGpsClick,
                containerColor = when {
                    state.isFollowingGps -> Color(0xFF0284C7)
                    gpsState.isTracking -> Color(0xFF2563EB)
                    else -> MaterialTheme.colorScheme.surface
                },
                contentColor = if (state.isFollowingGps || gpsState.isTracking) Color.White else MaterialTheme.colorScheme.onSurface,
                shape = CircleShape
            ) {
                Icon(Icons.Default.MyLocation, contentDescription = if (state.isFollowingGps) "Mengikuti GPS Aktif" else "Lokasi GPS Saya")
            }

            SmallFloatingActionButton(
                onClick = { showStakeoutDialog = true },
                containerColor = if (state.stakeoutTarget != null) Color(0xFFEA580C) else MaterialTheme.colorScheme.surface,
                contentColor = if (state.stakeoutTarget != null) Color.White else Color(0xFFEA580C),
                shape = CircleShape
            ) {
                Icon(Icons.Default.TrackChanges, contentDescription = "Stakeout / Cari Koordinat XY")
            }

            SmallFloatingActionButton(
                onClick = {
                    val next = if (state.toolMode == MapToolMode.MEASURE_DISTANCE) {
                        MapToolMode.NORMAL
                    } else {
                        MapToolMode.MEASURE_DISTANCE
                    }
                    viewModel.setToolMode(next)
                },
                containerColor = if (state.toolMode == MapToolMode.MEASURE_DISTANCE) AmberAccent else MaterialTheme.colorScheme.surface,
                contentColor = if (state.toolMode == MapToolMode.MEASURE_DISTANCE) Color.White else MaterialTheme.colorScheme.onSurface,
                shape = CircleShape
            ) {
                Icon(Icons.Default.Straighten, contentDescription = "Ukur Jarak")
            }

            Spacer(Modifier.height(4.dp))

            SmallFloatingActionButton(
                onClick = { zoomCommand = (zoomCommand.first + 1) to 1.6f },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = CircleShape
            ) {
                Icon(Icons.Default.Add, contentDescription = "Perbesar")
            }

            SmallFloatingActionButton(
                onClick = { zoomCommand = (zoomCommand.first + 1) to (1f / 1.6f) },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = CircleShape
            ) {
                Icon(Icons.Default.Remove, contentDescription = "Perkecil")
            }

            SmallFloatingActionButton(
                onClick = { zoomCommand = (zoomCommand.first + 1) to 0f },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = CircleShape
            ) {
                Icon(Icons.Default.ZoomOutMap, contentDescription = "Zoom Out ke Seluruh Peta")
            }
        }

        // Bottom Workspace Control Panel
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            when (state.toolMode) {
                MapToolMode.NORMAL -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        liveMetersPerPixel?.let { mpp ->
                            if (mpp > 0.0 && mpp.isFinite()) {
                                CartographicScaleBarChip(metersPerPixel = mpp)
                            }
                        }

                        // v5.3.0 Rain / Glove Lock indicator banner
                        if (state.isTouchLocked) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xEE1E293B),
                                shadowElevation = 6.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.Lock, null, tint = Color(0xFFF87171), modifier = Modifier.size(16.dp))
                                        Text(
                                            text = "Layar Terkunci (Hujan / Sarung Tangan)",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                    TextButton(onClick = { viewModel.toggleTouchLock() }) {
                                        Text("Buka Kunci", color = Color(0xFF4ADE80), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        // v5.3.0 Bing Satellite Underlay + PDF Opacity Slider (0-100%)
                        if (!isOsm && state.showBingSatelliteUnderlay) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xEE0F172A),
                                shadowElevation = 6.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "PDF ${(state.pdfOpacity * 100).toInt()}%",
                                        color = Color(0xFFA7F3D0),
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    Slider(
                                        value = state.pdfOpacity,
                                        onValueChange = { viewModel.setPdfOpacity(it) },
                                        valueRange = 0f..1f,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { viewModel.toggleBingSatelliteUnderlay() },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(Icons.Default.Close, "Tutup Underlay", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        // v5.2 Unsafe Radius Red Banner + Mute Toggle
                        state.geofenceAlert?.let { alert ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xEEB91C1C),
                                shadowElevation = 8.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showGeofenceDialog = true }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (alert.isInside) {
                                            "⚠️ ZONA TIDAK AMAN: ${alert.zoneName.uppercase()}"
                                        } else {
                                            "⚠️ ${alert.distanceToEdgeMeters.toInt()} m dari ${alert.zoneName}"
                                        },
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (alert.isInside) {
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0x44000000),
                                            modifier = Modifier.clickable { viewModel.toggleUnsafeRadiusMute() }
                                        ) {
                                            Text(
                                                text = if (state.unsafeRadiusMuted) "Bunyikan" else "Bisukan",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        state.stakeoutTarget?.let { stTarget ->
                            if (state.stakeoutQueue.size > 1) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xEE047857),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Multi-Stakeout: Patok ${state.stakeoutQueueIndex + 1}/${state.stakeoutQueue.size} (${stTarget.label})",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = Color(0x33FFFFFF),
                                            modifier = Modifier.clickable { viewModel.advanceStakeoutQueue(markCurrentDone = true) }
                                        ) {
                                            Text(
                                                text = if (state.stakeoutQueueIndex + 1 < state.stakeoutQueue.size) "Patok Berikutnya ✓" else "Selesai Semua ✓",
                                                color = Color.White,
                                                fontWeight = FontWeight.ExtraBold,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (state.showBullseyeMode) {
                                StakeoutBullseyeCard(
                                    target = stTarget,
                                    gps = gpsState,
                                    headingDeg = compassState.azimuthDeg,
                                    voiceEnabled = state.stakeoutVoiceEnabled,
                                    onToggleVoice = { viewModel.toggleStakeoutVoice() },
                                    onCloseBullseye = { viewModel.toggleBullseyeMode() }
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xEE0F172A),
                                        modifier = Modifier.clickable { viewModel.toggleBullseyeMode() }
                                    ) {
                                        Text(
                                            text = "🎯 Mode Bullseye (cm)",
                                            color = Color(0xFFFB923C),
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xEE0F172A),
                                        modifier = Modifier.clickable { viewModel.toggleStakeoutVoice() }
                                    ) {
                                        Text(
                                            text = if (state.stakeoutVoiceEnabled) "🔊 Suara: ON" else "🔇 Suara: OFF",
                                            color = if (state.stakeoutVoiceEnabled) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xEE0284C7),
                                        modifier = Modifier.clickable { showArStakeoutDialog = true }
                                    ) {
                                        Text(
                                            text = "📷 AR",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                            StakeoutHudCard(
                                target = stTarget,
                                gpsState = gpsState,
                                selectedUtmZone = state.selectedUtmZone,
                                onRequestGps = onRequestGpsClick,
                                onFocusTarget = { viewModel.focusStakeoutTarget() },
                                onEditTarget = { showStakeoutDialog = true },
                                onSaveAsPlacemark = { viewModel.saveStakeoutTargetAsPlacemark() },
                                onClose = { viewModel.clearStakeout() }
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 8.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BottomMapAction(
                                    icon = Icons.Default.AddLocationAlt,
                                    label = "Titik",
                                    tint = Color(0xFFEF4444),
                                    onClick = { viewModel.setToolMode(MapToolMode.DROP_PIN_CROSSHAIR) },
                                    modifier = Modifier.weight(1f)
                                )
                                BottomMapAction(
                                    icon = Icons.Default.TrackChanges,
                                    label = "Stakeout",
                                    tint = Color(0xFFEA580C),
                                    onClick = { showStakeoutDialog = true },
                                    modifier = Modifier.weight(1f)
                                )
                                BottomMapAction(
                                    icon = Icons.Default.FileOpen,
                                    label = "KMZ/CSV",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    onClick = onImportKmlClick,
                                    modifier = Modifier.weight(1f)
                                )
                                BottomMapAction(
                                    icon = Icons.Default.Layers,
                                    label = "Layer (${state.placemarks.size})",
                                    tint = MaterialTheme.colorScheme.primary,
                                    onClick = { showLayersSheet = true },
                                    modifier = Modifier.weight(1f)
                                )
                                BottomMapAction(
                                    icon = Icons.Default.Share,
                                    label = "Ekspor",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    onClick = { showExportDialog = true },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                MapToolMode.DROP_PIN_CROSSHAIR -> {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Arahkan crosshair (+) ke lokasi titik",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(
                                    onClick = { viewModel.setToolMode(MapToolMode.NORMAL) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Close, "Batal")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        if (isOsm) {
                                            viewModel.openAddPlacemarkAtGeoPoint(state.osmCrosshairGeo)
                                        } else {
                                            viewModel.openAddPlacemarkAtPagePoint(state.crosshairPagePoint)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isDark) Color(0xFF15803D) else ForestPrimary,
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(Icons.Default.AddLocationAlt, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Di Crosshair")
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (!gpsState.isTracking) onRequestGpsClick()
                                        viewModel.openAddPlacemarkAtGps()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Di GPS Saya")
                                }
                            }
                        }
                    }
                }

                MapToolMode.MEASURE_DISTANCE -> {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = if (isOsm || transform.isGeoreferenced) {
                                            "Total Jarak: ${GeoMath.formatDistance(totalMeasureMeters)}"
                                        } else {
                                            "Kalibrasi peta untuk mengukur jarak"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val sub = buildString {
                                        append("Ketuk peta / + Titik ($measureCount)")
                                        lastSegmentBearing?.let { b ->
                                            append(
                                                String.format(
                                                    Locale.US,
                                                    " • Az %.0f° %s",
                                                    b,
                                                    GeoMath.cardinalDirection(b)
                                                )
                                            )
                                        }
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    measureElevStats?.let { (dRl, slopePct, slopeDeg) ->
                                        val sign = if (dRl >= 0.0) "+" else ""
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "ΔRL: %s%.2f m  •  Kemiringan: %.1f%% (%.1f°)",
                                                sign, dRl, slopePct, slopeDeg
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF059669)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.setToolMode(MapToolMode.NORMAL) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Close, "Tutup Ukur")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        if (isOsm) viewModel.addOsmMeasurePoint(state.osmCrosshairGeo)
                                        else viewModel.addMeasurePoint(state.crosshairPagePoint)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isDark) Color(0xFF15803D) else ForestPrimary,
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text("+ Titik")
                                }
                                OutlinedButton(
                                    onClick = { viewModel.undoMeasurePoint() },
                                    enabled = measureCount > 0
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Undo, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Undo")
                                }
                                OutlinedButton(
                                    onClick = { viewModel.clearMeasurePoints() },
                                    enabled = measureCount > 0
                                ) {
                                    Text("Hapus")
                                }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { viewModel.setToolMode(MapToolMode.NORMAL) }) {
                                    Text("Selesai")
                                }
                            }
                        }
                    }
                }

                MapToolMode.CALIBRATE_POINT_1, MapToolMode.CALIBRATE_POINT_2 -> {
                    val ptNum = if (state.toolMode == MapToolMode.CALIBRATE_POINT_1) 1 else 2
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Kalibrasi Manual: Titik Acuan $ptNum dari 2",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Geser peta hingga crosshair tepat di titik dengan koordinat UTM / Lat-Lon diketahui.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { viewModel.setToolMode(MapToolMode.NORMAL) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Batal")
                                }
                                Button(
                                    onClick = { showCalibrationCoordDialogForPoint = ptNum },
                                    modifier = Modifier.weight(1.3f)
                                ) {
                                    Text("Tetapkan Titik $ptNum")
                                }
                            }
                        }
                    }
                }
            }
        }
        } // end adaptive overlay Box
        } // end CompositionLocalProvider(adaptiveHudDensity)
    }

    // --- Modals & Bottom Sheets ---

    state.editingPlacemarkDraft?.let { draft ->
        PlacemarkEditorDialog(
            draft = draft,
            isGeoreferenced = isOsm || transform.isGeoreferenced,
            gpsState = gpsState,
            selectedUtmZone = state.selectedUtmZone,
            recentSymbolIds = state.recentSymbolIds,
            autoWatermarkEnabled = state.autoWatermarkEnabled,
            onToggleAutoWatermark = { viewModel.setAutoWatermarkEnabled(it) },
            onTakeCameraPhoto = onTakeCameraPhotoClick,
            onPickGalleryPhoto = onPickGalleryPhotoClick,
            onRemovePhoto = { viewModel.removePhotoFromDraft() },
            onDismiss = { viewModel.dismissPlacemarkEditor() },
            onSave = { viewModel.savePlacemarkDraft(it) }
        )
    }

    state.selectedPlacemark?.let { pm ->
        PlacemarkDetailSheet(
            placemark = pm,
            isGeoreferenced = isOsm || transform.isGeoreferenced,
            selectedUtmZone = state.selectedUtmZone,
            onDismiss = { viewModel.selectPlacemark(null) },
            onEdit = { viewModel.openEditPlacemark(pm) },
            onDelete = { viewModel.deletePlacemark(pm) },
            onStakeout = {
                if (!gpsState.isTracking) onRequestGpsClick()
                viewModel.startStakeoutToPlacemark(pm)
            },
            onCopied = onShowToast
        )
    }

    if (showStakeoutDialog) {
        StakeoutInputDialog(
            initialTarget = state.stakeoutTarget,
            defaultUtmZone = state.selectedUtmZone,
            crosshairGeo = crosshairGeo,
            onConfirm = { target ->
                showStakeoutDialog = false
                if (!gpsState.isTracking) onRequestGpsClick()
                viewModel.startStakeout(target)
            },
            onDismiss = { showStakeoutDialog = false }
        )
    }

    state.selectedKmlFeature?.let { (layerName, feature) ->
        KmlFeatureDetailSheet(
            layerName = layerName,
            feature = feature,
            selectedUtmZone = state.selectedUtmZone,
            onDismiss = { viewModel.selectKmlFeature("", null) },
            onCopied = onShowToast
        )
    }

    if (showLayersSheet) {
        LayersAndPointsSheet(
            kmlLayers = state.kmlLayers,
            placemarks = state.placemarks,
            showUserPlacemarks = state.showUserPlacemarks,
            onToggleUserPlacemarks = { viewModel.toggleUserPlacemarksVisible(it) },
            showMapLabels = state.showMapLabels,
            onToggleMapLabels = { viewModel.toggleShowMapLabels() },
            isCollabActive = state.collabStatus.isActive,
            onToggleLayer = { id, vis -> viewModel.toggleLayerVisibility(id, vis) },
            onDeleteLayer = { viewModel.deleteLayer(it) },
            onImportKmlClick = onImportKmlClick,
            onSelectPlacemark = { viewModel.jumpCameraToPlacemark(it) },
            onEditPlacemark = { viewModel.openEditPlacemark(it) },
            onDeletePlacemark = { viewModel.deletePlacemark(it) },
            onDeletePlacemarksBatch = { ids -> viewModel.deletePlacemarksBatch(ids) },
            onStartMultiStakeout = { list ->
                if (!gpsState.isTracking) onRequestGpsClick()
                viewModel.startMultiPointStakeout(list)
            },
            completedStakeoutLabels = state.completedStakeoutLabels,
            onDismiss = { showLayersSheet = false }
        )
    }

    state.pendingDxfImport?.let {
        IndonesiaUtmZonePickerDialog(
            selectedZone = state.selectedUtmZone,
            onSelect = { zone ->
                if (zone.zone == null) {
                    onShowToast("Pilih zona konkret (mis. 51S / 50S) untuk file DXF UTM")
                } else {
                    viewModel.confirmPendingDxfUtmZone(zone)
                }
            },
            onDismiss = { viewModel.cancelPendingDxfImport() }
        )
    }

    if (showUtmZoneDialog) {
        IndonesiaUtmZonePickerDialog(
            selectedZone = state.selectedUtmZone,
            includeAuto = true,
            onSelect = { viewModel.setSelectedUtmZone(it) },
            onDismiss = { showUtmZoneDialog = false }
        )
    }

    if (showElevationDialog) {
        ElevationCalibrationDialog(
            gpsState = gpsState,
            onCalibrateManual = { knownAlt -> viewModel.calibrateManualElevation(knownAlt) },
            onResetAuto = { viewModel.resetElevationToAutoGps() },
            onStartGps = onRequestGpsClick,
            onDismiss = { showElevationDialog = false }
        )
    }

    if (showInfoDialog) {
        MapInfoDialog(
            map = map,
            selectedUtmZone = state.selectedUtmZone,
            onPickUtmZone = { showUtmZoneDialog = true },
            onStartCalibration = { if (!isOsm) viewModel.startManualCalibration() },
            onDismiss = { showInfoDialog = false }
        )
    }

    if (showWearDialog) {
        WearSyncDialog(
            status = state.wearStatus,
            onSyncNow = { viewModel.manualSyncToWatch() },
            onRefreshStatus = { viewModel.refreshWearStatus() },
            onDismiss = { showWearDialog = false }
        )
    }

    if (showAboutDialog) {
        AboutAppDialog(onDismiss = { showAboutDialog = false })
    }

    if (showThemeDialog) {
        ThemeModePickerDialog(
            currentMode = state.themeMode,
            onSelect = { viewModel.setThemeMode(it) },
            onDismiss = { showThemeDialog = false }
        )
    }

    if (showCompassDialog) {
        CompassAndCalibrationDialog(
            compass = compassState,
            onDismiss = { showCompassDialog = false }
        )
    }

    if (showLocationSourceDialog) {
        LocationSourcePickerDialog(
            currentMode = state.locationSourceMode,
            isReceivingExternalMock = gpsState.isMockLocation && gpsState.hasFix,
            onSelectMode = { mode ->
                viewModel.setLocationSourceMode(mode, openSettingsIfExternal = true)
                if (!gpsState.isTracking && mode != LocationSourceMode.EXTERNAL_NTRIP_BT) {
                    onRequestGpsClick()
                }
            },
            onOpenDeveloperSettings = { viewModel.requestOpenMockLocationSettings() },
            onOpenNtripSetup = { showNtripDialog = true },
            onDismiss = { showLocationSourceDialog = false }
        )
    }

    if (showNtripDialog) {
        NtripRtkClientDialog(
            initialConfig = state.ntripConfig,
            status = state.ntripStatus,
            btDiscovery = state.btDiscovery,
            rtkVoiceEnabled = state.rtkVoiceEnabled,
            requiredBtPermissions = remember { viewModel.requiredBluetoothPermissions() },
            onRefreshBtDevices = { viewModel.refreshBluetoothDevices() },
            onStartBtScan = { viewModel.startBluetoothScan() },
            onStopBtScan = { viewModel.stopBluetoothScan() },
            onPairBtDevice = { addr -> viewModel.pairBluetoothDevice(addr) },
            onFetchMountpoints = { host, port, user, pass, ver ->
                viewModel.fetchNtripMountpoints(host, port, user, pass, ver)
            },
            onToggleRtkVoice = { viewModel.setRtkVoiceEnabled(it) },
            onApplyConfig = { cfg -> viewModel.applyNtripRtkConfig(cfg) },
            onConnect = { cfg -> viewModel.connectNtripRtk(cfg) },
            onDisconnect = { viewModel.disconnectNtripRtk() },
            onDismiss = {
                viewModel.stopBluetoothScan()
                showNtripDialog = false
            }
        )
    }

    if (showGeofenceDialog) {
        val centerGeo = if (gpsState.hasFix) {
            com.geofield.maps.geopdf.GeoPoint(gpsState.latitude!!, gpsState.longitude!!, gpsState.altitude)
        } else crosshairGeo ?: com.geofield.maps.geopdf.GeoPoint(-2.55, 118.0)
        UnsafeRadiusDialog(
            zones = state.hazardZones,
            layers = state.kmlLayers,
            activeAlert = state.geofenceAlert,
            onAddCircularZone = { name, kind, r -> viewModel.addCircularHazardZone(name, kind, centerGeo, r) },
            onAddLayerZone = { layer, kind -> viewModel.addLayerHazardZone(layer, kind) },
            onToggleZone = { viewModel.toggleHazardZone(it) },
            onDeleteZone = { viewModel.deleteHazardZone(it) },
            onDismiss = { showGeofenceDialog = false }
        )
    }

    if (showArStakeoutDialog) {
        ArStakeoutFullScreenDialog(
            gpsState = gpsState,
            fallbackCenterGeo = crosshairGeo,
            stakeoutTarget = state.stakeoutTarget,
            placemarks = visiblePlacemarks,
            stakeoutQueueSize = state.stakeoutQueue.size,
            stakeoutQueueIndex = state.stakeoutQueueIndex,
            onAdvanceStakeoutQueue = { viewModel.advanceStakeoutQueue(markCurrentDone = true) },
            onRequestGps = onRequestGpsClick,
            onDismiss = { showArStakeoutDialog = false }
        )
    }

    if (showBasemapDialog) {
        AlertDialog(
            onDismissRequest = { showBasemapDialog = false },
            title = { Text("Peta Dasar", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.geofield.maps.osm.OsmBasemapStyle.entries.forEach { style ->
                        val selected = state.osmBasemapStyle == style
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.selectOsmBasemap(style)
                                    showBasemapDialog = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = style.label,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                                if (selected) {
                                    Text("Aktif", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBasemapDialog = false }) { Text("Tutup") }
            }
        )
    }

    if (showExportDialog) {
        var exportFormat by remember { mutableStateOf("KMZ") } // "KMZ", "KML", "CSV"
        fun runExport(dest: ExportDestination) {
            showExportDialog = false
            when (exportFormat) {
                "CSV" -> viewModel.exportPlacemarksCsv(dest)
                "KML" -> viewModel.exportPlacemarks(asKmz = false, destination = dest)
                else -> viewModel.exportPlacemarks(asKmz = true, destination = dest)
            }
        }
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Ekspor Data Peta", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${visiblePlacemarks.size} titik aktif siap diekspor (Kompatibel Avenza / Excel).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Format selector: KMZ vs KML vs CSV (Excel)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("KMZ" to "KMZ", "KML" to "KML", "CSV" to "CSV Excel").forEach { (key, label) ->
                            if (exportFormat == key) {
                                Button(
                                    onClick = { exportFormat = key },
                                    modifier = Modifier.weight(1f)
                                ) { Text(label, maxLines = 1) }
                            } else {
                                OutlinedButton(
                                    onClick = { exportFormat = key },
                                    modifier = Modifier.weight(1f)
                                ) { Text(label, maxLines = 1) }
                            }
                        }
                    }

                    // 4 Export Destinations
                    Button(
                        onClick = { runExport(ExportDestination.SAVE_TO_DEVICE) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Simpan ke Perangkat (File)")
                    }
                    OutlinedButton(
                        onClick = { runExport(ExportDestination.QUICK_SHARE) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Devices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bagikan via Quick Share")
                    }
                    OutlinedButton(
                        onClick = { runExport(ExportDestination.WHATSAPP) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bagikan via WhatsApp")
                    }
                    OutlinedButton(
                        onClick = { runExport(ExportDestination.OTHER_PLATFORMS) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bagikan ke Platform Lainnya")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Tutup")
                }
            }
        )
    }

    if (showCalibrationCoordDialogForPoint > 0) {
        val ptNum = showCalibrationCoordDialogForPoint
        CalibrationCoordDialog(
            pointNumber = ptNum,
            defaultUtmZone = state.selectedUtmZone,
            onDismiss = { showCalibrationCoordDialogForPoint = 0 },
            onConfirm = { geo ->
                showCalibrationCoordDialogForPoint = 0
                if (ptNum == 1) {
                    viewModel.setCalibrationPoint1(state.crosshairPagePoint, geo)
                } else {
                    viewModel.completeCalibrationPoint2(state.crosshairPagePoint, geo)
                }
            }
        )
    }

    if (showCollabDialog) {
        LiveCollabShiftDialog(
            initialConfig = state.collabConfig,
            status = state.collabStatus,
            onJoinRoom = { cfg -> viewModel.joinCollabRoom(cfg) },
            onLeaveRoom = { viewModel.leaveCollabRoom() },
            onManualSync = { viewModel.syncCollabBatchNow() },
            onCopied = onShowToast,
            onDismiss = { showCollabDialog = false }
        )
    }

    if (showWeeklyMapsDialog) {
        WeeklyMapsCatalogDialog(
            existingMaps = state.maps,
            activeMapId = state.activeMap?.id,
            serverUrl = state.collabConfig.serverUrl,
            onInstallWeeklyPdf = { file, title, copyFromId ->
                viewModel.installDownloadedWeeklyPdf(file, title, copyFromId, openAfterInstall = true)
            },
            onToast = onShowToast,
            onDismiss = { showWeeklyMapsDialog = false }
        )
    }

    if (showCheckUpdateDialog) {
        AppUpdateDialog(
            serverUrl = state.collabConfig.serverUrl,
            onToast = onShowToast,
            onDismiss = { showCheckUpdateDialog = false }
        )
    }
}

@Composable
private fun BottomMapAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Displays real cartographic ratio scale (e.g. `1 : 1.000`, `1 : 5.000`) plus a crisp
 * graphic scale bar (e.g. `50 m`, `200 m`, `1 km`) computed from physical screen DPI.
 */
@Composable
private fun CartographicScaleBarChip(metersPerPixel: Double) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pxPerMeterScreen = density.density * 160.0 / 0.0254 // physical px per 1 real meter on screen
    val rawDenom = (metersPerPixel * pxPerMeterScreen).coerceAtLeast(10.0)
    val niceScaleDenom = when {
        rawDenom < 100 -> (kotlin.math.round(rawDenom / 10.0) * 10.0).toLong()
        rawDenom < 1_000 -> (kotlin.math.round(rawDenom / 50.0) * 50.0).toLong()
        rawDenom < 10_000 -> (kotlin.math.round(rawDenom / 250.0) * 250.0).toLong()
        rawDenom < 100_000 -> (kotlin.math.round(rawDenom / 1_000.0) * 1_000.0).toLong()
        else -> (kotlin.math.round(rawDenom / 10_000.0) * 10_000.0).toLong()
    }.coerceAtLeast(10L)

    val formattedDenom = java.text.NumberFormat.getIntegerInstance(Locale("id", "ID")).format(niceScaleDenom)

    // Pick a clean round graphic bar distance targeting ~76 dp width
    val targetPx = with(density) { 76.dp.toPx() }
    val targetMeters = metersPerPixel * targetPx
    val steps = doubleArrayOf(
        0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 25.0, 50.0, 100.0, 200.0, 250.0, 500.0,
        1_000.0, 2_000.0, 5_000.0, 10_000.0, 20_000.0, 50_000.0, 100_000.0, 200_000.0, 500_000.0
    )
    val chosenMeters = steps.minByOrNull { kotlin.math.abs(it - targetMeters) } ?: 100.0
    val barWidthDp = with(density) { (chosenMeters / metersPerPixel).toFloat().coerceIn(36f, 128f).toDp() }
    val barLabel = when {
        chosenMeters < 1.0 -> "${(chosenMeters * 100).toInt()} cm"
        chosenMeters >= 1000.0 -> "${(chosenMeters / 1000.0).toInt()} km"
        else -> "${chosenMeters.toInt()} m"
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC0F172A),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "1 : $formattedDenom",
                color = Color(0xFFA7F3D0),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = barLabel,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                androidx.compose.foundation.Canvas(
                    modifier = Modifier
                        .width(barWidthDp)
                        .height(6.dp)
                ) {
                    val strokeW = 2.dp.toPx()
                    drawLine(Color.White, androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), strokeW)
                    drawLine(Color.White, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, size.height), strokeW)
                    drawLine(Color.White, androidx.compose.ui.geometry.Offset(size.width, 0f), androidx.compose.ui.geometry.Offset(size.width, size.height), strokeW)
                    drawLine(Color(0xFF34D399), androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.35f), androidx.compose.ui.geometry.Offset(size.width / 2f, size.height), strokeW * 0.8f)
                }
            }
        }
    }
}


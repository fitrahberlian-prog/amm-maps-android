package com.geofield.maps.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.geofield.maps.wear.geo.WearGeoMath
import com.geofield.maps.wear.sync.SyncedPoint
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgDark = Color(0xFF0A0F18)
private val CardDark = Color(0xFF151F2E)
private val AccentCyan = Color(0xFF22D3EE)
private val AccentOrange = Color(0xFFF97316)
private val AccentGreen = Color(0xFF10B981)
private val AccentRed = Color(0xFFEF4444)
private val TextMuted = Color(0xFF94A3B8)

/**
 * Round-screen safe content padding for Wear OS ScalingLazyColumn screens so text and chips
 * never get clipped by the circular bezel on Galaxy Watch / Pixel Watch / round smartwatches.
 */
@Composable
private fun rememberRoundListPadding(): PaddingValues {
    val cfg = LocalConfiguration.current
    val isRound = cfg.isScreenRound
    val hInset: Dp = if (isRound) (cfg.screenWidthDp * 0.095f).dp.coerceIn(16.dp, 24.dp) else 8.dp
    val topInset: Dp = if (isRound) 32.dp else 24.dp
    val bottomInset: Dp = if (isRound) 48.dp else 32.dp
    return PaddingValues(top = topInset, bottom = bottomInset, start = hInset, end = hInset)
}

/**
 * Lightweight clock readout without BroadcastReceiver (avoids Android 14/Wear OS 5 receiver flag traps).
 */
@Composable
private fun WearClockBar() {
    val isRound = LocalConfiguration.current.isScreenRound
    var clockText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            delay(15_000L)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isRound) 8.dp else 5.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Text(
            text = clockText,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun AmmWearApp(
    state: WearUiState,
    osmTileStore: com.geofield.maps.wear.geo.WearOsmTileStore,
    onExitAod: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    onRequestOneShotGps: () -> Unit,
    onToggleCoordFormat: () -> Unit,
    onOpenMapViewer: (SyncedPoint?) -> Unit,
    onToggleMapMode: () -> Unit,
    onRequestHighResTile: (String, Double, Double, Double, Double) -> Unit,
    onClearHighResTile: () -> Unit,
    onQuickMark: () -> Unit,
    onQuickMarkAtGeo: (Double, Double) -> Unit,
    onOpenQuickAdd: () -> Unit,
    onOpenGloveQuickTag: () -> Unit = {},
    onGloveTag: (String, String) -> Unit = { _, _ -> },
    onToggleTriggerPhoneCamera: () -> Unit = {},
    onToggleHapticRadar: () -> Unit = {},
    onDismissGeofenceAlert: () -> Unit = {},
    onOpenPointList: () -> Unit,
    onRefreshSync: () -> Unit,
    onCycleSymbol: () -> Unit,
    onCycleGrade: () -> Unit,
    onCycleMethod: () -> Unit,
    onAdjustAssay: (Int) -> Unit,
    onClearAssay: () -> Unit,
    onSubmitDraftPoint: () -> Unit,
    onSelectNavPoint: (SyncedPoint) -> Unit,
    onFocusPointOnPhone: (SyncedPoint) -> Unit,
    onFocusTargetOnPhone: () -> Unit,
    onShowBanner: (String) -> Unit,
    onBack: () -> Unit
) {
    val cfg = LocalConfiguration.current
    val isRound = cfg.isScreenRound

    MaterialTheme {
        if (state.isAmbientAod) {
            WearMapAodScreen(
                state = state,
                onWakeToMap = onExitAod
            )
            return@MaterialTheme
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (state.batterySaverEnabled) Color.Black else BgDark)
        ) {
            when (state.screen) {
                WearScreen.DASHBOARD -> WearDashboardScreen(
                    state = state,
                    onRequestLocationPermission = onRequestLocationPermission,
                    onToggleBatterySaver = onToggleBatterySaver,
                    onRequestOneShotGps = onRequestOneShotGps,
                    onToggleCoordFormat = onToggleCoordFormat,
                    onOpenMapViewer = { onOpenMapViewer(null) },
                    onOpenStakeoutNav = { st -> onSelectNavPoint(st) },
                    onQuickMark = onQuickMark,
                    onOpenQuickAdd = onOpenQuickAdd,
                    onOpenGloveQuickTag = onOpenGloveQuickTag,
                    onOpenPointList = onOpenPointList,
                    onRefreshSync = onRefreshSync
                )
                WearScreen.MAP_VIEWER -> WearMapScreen(
                    state = state,
                    osmTileStore = osmTileStore,
                    onToggleMode = onToggleMapMode,
                    onRequestHighResTile = onRequestHighResTile,
                    onClearHighResTile = onClearHighResTile,
                    onQuickMarkGps = onQuickMark,
                    onQuickMarkAtGeo = onQuickMarkAtGeo,
                    onOpenCompassForPoint = onSelectNavPoint,
                    onFocusPointOnPhone = onFocusPointOnPhone,
                    onRequestLocationPermission = onRequestLocationPermission,
                    onShowBanner = onShowBanner,
                    onBack = onBack
                )
                WearScreen.QUICK_ADD -> WearQuickAddScreen(
                    state = state,
                    onCycleSymbol = onCycleSymbol,
                    onCycleGrade = onCycleGrade,
                    onCycleMethod = onCycleMethod,
                    onAdjustAssay = onAdjustAssay,
                    onClearAssay = onClearAssay,
                    onSubmit = onSubmitDraftPoint,
                    onBack = onBack
                )
                WearScreen.GLOVE_QUICK_TAG -> WearGloveQuickTagScreen(
                    state = state,
                    onGloveTag = onGloveTag,
                    onToggleTriggerCamera = onToggleTriggerPhoneCamera,
                    onBack = onBack
                )
                WearScreen.POINT_LIST -> WearPointListScreen(
                    state = state,
                    onSelectPoint = onSelectNavPoint,
                    onRefreshSync = onRefreshSync,
                    onBack = onBack
                )
                WearScreen.COMPASS_NAV -> WearCompassNavScreen(
                    state = state,
                    onToggleHapticRadar = onToggleHapticRadar,
                    onOpenOnWatchMap = { state.navTarget?.let { onOpenMapViewer(it) } },
                    onFocusOnPhone = onFocusTargetOnPhone,
                    onBack = onBack
                )
            }

            // v5.0 Geofence Red Emergency Banner overlay on Watch
            state.geofenceAlert?.let { alert ->
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 22.dp, start = 18.dp, end = 18.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xF0DC2626))
                        .clickable { onDismissGeofenceAlert() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (alert.isInside) "⚠️ ZONA ${alert.zoneName.take(16)}!" else "⚠️ ${alert.distanceMeters.toInt()}m ke ${alert.zoneName.take(14)}",
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            }

            // Round-safe floating feedback toast pill
            if (!state.statusBanner.isNullOrBlank()) {
                val toastH = if (isRound) 32.dp else 14.dp
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (isRound) 24.dp else 12.dp, start = toastH, end = toastH)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xEE0F172A))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = state.statusBanner,
                        color = AccentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Pure-black burn-in-safe Always-On Display (AOD) screen shown immediately when the user covers
 * the watch map with their palm ("dibekep telapak tangan") or when Wear OS enters Ambient Mode.
 */
@Composable
private fun WearMapAodScreen(
    state: WearUiState,
    onWakeToMap: () -> Unit
) {
    val cfg = LocalConfiguration.current
    val isRound = cfg.isScreenRound
    val hSafe = if (isRound) (cfg.screenWidthDp * 0.14f).dp.coerceIn(24.dp, 34.dp) else 12.dp
    val focusRequester = remember { FocusRequester() }

    var clockStr by remember { mutableStateOf("") }
    var minuteTick by remember { mutableStateOf(0) }
    LaunchedEffect(state.aodTick) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockStr = fmt.format(Date())
            minuteTick++
            delay(30_000L)
        }
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    // Subtle 2dp pixel shift every update to protect AMOLED displays from burn-in
    val shiftIdx = (minuteTick + state.aodTick) % 4
    val shiftX = when (shiftIdx) { 1 -> 2.dp; 3 -> (-2).dp; else -> 0.dp }
    val shiftY = when (shiftIdx) { 2 -> 2.dp; 3 -> (-2).dp; else -> 0.dp }

    val activeAlt = state.elevation.elevationMeters ?: state.gpsFix?.altitude
    val stakeout = state.mapState.stakeoutTarget
    val stakeoutDist = if (stakeout != null && state.gpsFix != null) {
        WearGeoMath.formatDistance(
            WearGeoMath.distanceMeters(
                state.gpsFix.latitude,
                state.gpsFix.longitude,
                stakeout.latitude,
                stakeout.longitude
            )
        )
    } else null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onRotaryScrollEvent {
                onWakeToMap()
                true
            }
            .focusRequester(focusRequester)
            .focusable()
            .clickable { onWakeToMap() }
            .padding(horizontal = hSafe, vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.offset(x = shiftX, y = shiftY),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "AMM MAPS • AOD",
                color = Color(0xFF64748B),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.sp,
                maxLines = 1
            )
            Text(
                text = clockStr.ifBlank { "--:--" },
                color = Color(0xFFD1D5DB),
                fontSize = 34.sp,
                fontWeight = FontWeight.Light,
                maxLines = 1
            )
            if (state.mapState.hasMap) {
                Text(
                    text = state.mapState.mapName,
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
            val metaParts = buildList {
                if (activeAlt != null) add(String.format(Locale.US, "▲ %.0fm", activeAlt))
                if (stakeout != null && stakeoutDist != null) add("🎯 $stakeoutDist")
                else if (state.gpsFix != null) add("UTM ${state.mapState.utmZoneShort}")
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" • "),
                    color = Color(0xFF9CA3AF),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            state.gpsFix?.let { gps ->
                val utm = WearGeoMath.wgs84ToUtm(gps.latitude, gps.longitude)
                Text(
                    text = String.format(Locale.US, "%.0fE • %.0fN", utm.easting, utm.northing),
                    color = Color(0xFF6EE7B7).copy(alpha = 0.78f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = "Ketuk / Crown → Peta",
                color = Color(0xFF475569),
                fontSize = 8.5.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun WearDashboardScreen(
    state: WearUiState,
    onRequestLocationPermission: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    onRequestOneShotGps: () -> Unit,
    onToggleCoordFormat: () -> Unit,
    onOpenMapViewer: () -> Unit,
    onOpenStakeoutNav: (SyncedPoint) -> Unit,
    onQuickMark: () -> Unit,
    onOpenQuickAdd: () -> Unit,
    onOpenGloveQuickTag: () -> Unit = {},
    onOpenPointList: () -> Unit,
    onRefreshSync: () -> Unit
) {
    val listState = rememberScalingLazyListState()
    val listPadding = rememberRoundListPadding()
    val eco = state.batterySaverEnabled
    val cardColor = if (eco) Color(0xFF0E1117) else CardDark

    Scaffold(
        timeText = { WearClockBar() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header & Phone/ECO link status
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "AMM MAPS",
                            color = AccentOrange,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp
                        )
                        if (eco) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(AccentGreen)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text("ECO", color = Color.Black, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        eco -> AccentGreen
                                        state.phoneLink.isConnected -> AccentGreen
                                        else -> AccentRed
                                    }
                                )
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = when {
                                eco -> "Mode Hemat Baterai"
                                state.phoneLink.isConnected -> state.phoneLink.phoneName.ifBlank { "HP Terhubung" }
                                else -> "HP Offline"
                            },
                            color = if (eco || state.phoneLink.isConnected) AccentGreen else TextMuted,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Active synced map info (in normal mode, tapping opens map; in ECO mode, compact label only)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cardColor)
                        .then(if (!eco) Modifier.clickable { onOpenMapViewer() } else Modifier)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (state.mapState.hasMap) state.mapState.mapName else "Peta OSM / GeoPDF",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildString {
                        if (eco) {
                            append("UTM ${state.mapState.utmZoneShort} • Peta/Kompas OFF")
                        } else if (state.mapState.hasMap) {
                            append(if (state.mapState.isOsm) "OSM" else "GeoPDF")
                            append(" • UTM ${state.mapState.utmZoneShort}")
                            append(" • ${state.mapState.totalPointCount} titik")
                        } else {
                            append("Ketuk untuk buka peta di jam")
                        }
                    }
                    Text(
                        text = meta,
                        color = TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // v5.0 1-Tap Glove Quick Tag + Remote Camera chip
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenGloveQuickTag,
                    colors = ChipDefaults.primaryChipColors(
                        backgroundColor = Color(0xFF047857),
                        contentColor = Color.White
                    ),
                    icon = { Icon(Icons.Default.AddCircle, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Quick Tag 1-Tap", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    secondaryLabel = { Text("SAP 1/2/3/LG + Kamera HP", fontSize = 9.5.sp) }
                )
            }

            // Active synced Stakeout target (1-tap compass guidance!)
            val activeStakeout = state.mapState.stakeoutTarget
            if (activeStakeout != null && !eco) {
                item {
                    val stDist = state.gpsFix?.let { gps ->
                        WearGeoMath.formatDistance(
                            WearGeoMath.distanceMeters(gps.latitude, gps.longitude, activeStakeout.latitude, activeStakeout.longitude)
                        )
                    } ?: "Menunggu GPS"
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onOpenStakeoutNav(activeStakeout) },
                        colors = ChipDefaults.primaryChipColors(
                            backgroundColor = Color(0xFFEA580C),
                            contentColor = Color.White
                        ),
                        icon = { Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = {
                            Text(
                                text = "Stakeout: ${activeStakeout.title}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = "$stDist • Kompas",
                                fontSize = 9.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            // Open interactive map directly on watch screen (DISABLED in Battery Saver mode!)
            if (!eco) {
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenMapViewer,
                        colors = ChipDefaults.primaryChipColors(
                            backgroundColor = Color(0xFF0284C7),
                            contentColor = Color.White
                        ),
                        icon = { Icon(Icons.Default.Place, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = {
                            Text(
                                text = "Buka Peta",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = if (state.hasActiveGeoPdfBitmap) "GeoPDF" else "OSM",
                                fontSize = 9.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            // GPS Coordinate Card (Normal: live 4.5s; ECO: on-demand single fix!)
            item {
                if (!state.hasLocationPermission) {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onRequestLocationPermission,
                        colors = ChipDefaults.primaryChipColors(backgroundColor = AccentOrange),
                        icon = { Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text("Izinkan GPS Jam", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                } else {
                    val gps = state.gpsFix
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (eco) Color(0xFF0D141F) else Color(0xFF102235))
                            .clickable { onToggleCoordFormat() }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (gps == null) {
                            Text(
                                text = when {
                                    state.isAcquiringSingleFix -> "Mengunci GPS sekali..."
                                    eco -> "GPS Siaga (Ketuk Ambil GPS)"
                                    else -> "Mencari sinyal GPS..."
                                },
                                color = AccentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            val baroAlt = state.elevation.elevationMeters
                            if (baroAlt != null) {
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "▲ %.1fm (%s)",
                                        baroAlt,
                                        state.elevation.source.shortLabel
                                    ),
                                    color = AccentGreen,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else {
                            val (line1, line2) = if (state.showUtm) {
                                WearGeoMath.formatUtmLines(gps.latitude, gps.longitude, state.mapState.utmZoneId)
                            } else {
                                WearGeoMath.formatDecimalLines(gps.latitude, gps.longitude)
                            }
                            Text(
                                text = line1,
                                color = AccentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = line2,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val activeAlt = state.elevation.elevationMeters ?: gps.altitude
                            if (activeAlt != null) {
                                val srcLabel = state.elevation.source.takeIf {
                                    it != com.geofield.maps.wear.geo.WearElevationSource.NONE
                                }?.shortLabel ?: "GPS"
                                val pressureSuffix = state.elevation.pressureHpa?.let { p ->
                                    String.format(Locale.US, " • %.0fhPa", p)
                                } ?: ""
                                Text(
                                    text = String.format(Locale.US, "▲ %.1fm (%s%s)", activeAlt, srcLabel, pressureSuffix),
                                    color = AccentGreen,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val accAlt = buildString {
                                if (gps.accuracyMeters > 0f) append("±${gps.accuracyMeters.toInt()}m")
                                if (isNotEmpty()) append(" • ")
                                append(if (state.showUtm) "Tap: DD" else "Tap: UTM")
                            }
                            Text(
                                text = accAlt,
                                color = TextMuted,
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Battery Saver one-shot GPS trigger button (only shown in ECO mode when permission granted)
            if (eco && state.hasLocationPermission) {
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isAcquiringSingleFix,
                        onClick = onRequestOneShotGps,
                        colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF132A1F)),
                        icon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = AccentGreen, modifier = Modifier.size(17.dp)) },
                        label = {
                            Text(
                                text = if (state.isAcquiringSingleFix) "Mengunci GPS..." else "Ambil GPS Sekali",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        secondaryLabel = { Text("Mati otomatis setelah terkunci", fontSize = 9.sp, color = TextMuted) }
                    )
                }
            }

            // 1-Tap Quick Mark (CORE FEATURE — kept in both Normal & Battery Saver!)
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isSendingPoint,
                    onClick = onQuickMark,
                    colors = ChipDefaults.primaryChipColors(
                        backgroundColor = AccentOrange,
                        contentColor = Color.White
                    ),
                    icon = { Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = {
                        Text(
                            text = if (state.isSendingPoint) "Mengirim..." else "Tandai Cepat",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    secondaryLabel = { Text("1-tap simpan ke HP", fontSize = 10.sp) }
                )
            }

            // Detailed Mining Point (Grade / Selectivity / Assay — CORE FEATURE kept in ECO!)
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenQuickAdd,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = cardColor),
                    icon = {
                        Icon(
                            Icons.Default.AddCircle,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = { Text("Catat Grade / Assay", fontSize = 12.sp) },
                    secondaryLabel = { Text("SAP 1-3, Selective, Simbol", fontSize = 10.sp, color = TextMuted) }
                )
            }

            // Synced Point List & Compass Nav (DISABLED in Battery Saver mode!)
            if (!eco) {
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenPointList,
                        colors = ChipDefaults.secondaryChipColors(backgroundColor = cardColor),
                        icon = {
                            Icon(
                                Icons.Default.Place,
                                contentDescription = null,
                                tint = AccentGreen,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text("Navigasi Titik (${state.mapState.points.size})", fontSize = 12.sp) },
                        secondaryLabel = { Text("Kompas & jarak ke titik", fontSize = 10.sp, color = TextMuted) }
                    )
                }
            }

            // Battery Saver Mode Toggle (always easily reachable!)
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onToggleBatterySaver,
                    colors = ChipDefaults.secondaryChipColors(
                        backgroundColor = if (eco) Color(0xFF14532D) else Color(0xFF1E293B)
                    ),
                    label = {
                        Text(
                            text = if (eco) "Hemat Baterai: AKTIF" else "Hemat Baterai: OFF",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (eco) Color(0xFF86EFAC) else Color.White
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = if (eco) "Ketuk untuk Mode Penuh" else "Pangkas peta, kompas & live GPS",
                            fontSize = 9.sp,
                            color = TextMuted
                        )
                    }
                )
            }

            // Manual Sync button
            item {
                CompactChip(
                    onClick = onRefreshSync,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF1E293B)),
                    icon = { Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    label = { Text(if (state.isSyncing) "Sinkron..." else "Sinkron HP", fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
private fun WearQuickAddScreen(
    state: WearUiState,
    onCycleSymbol: () -> Unit,
    onCycleGrade: () -> Unit,
    onCycleMethod: () -> Unit,
    onAdjustAssay: (Int) -> Unit,
    onClearAssay: () -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberScalingLazyListState()
    val listPadding = rememberRoundListPadding()

    Scaffold(
        timeText = { WearClockBar() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = "Catat Titik Baru",
                    color = AccentCyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Symbol picker chip
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCycleSymbol,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = CardDark),
                    icon = {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Color(state.draftSymbol.colorLong))
                        )
                    },
                    label = { Text("Simbol", fontSize = 11.sp, color = TextMuted) },
                    secondaryLabel = {
                        Text(state.draftSymbol.label, fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                )
            }

            // Ore Grade chip (SAP 1 / SAP 2 / SAP 3 / Low grade)
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCycleGrade,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = CardDark),
                    label = { Text("Grade", fontSize = 11.sp, color = TextMuted) },
                    secondaryLabel = {
                        Text(
                            text = state.draftGrade.ifBlank { "Tidak diisi (ketuk)" },
                            fontSize = 12.sp,
                            color = if (state.draftGrade.isNotBlank()) AccentOrange else Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }

            // Selectivity chip (Selective / Non Selective)
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCycleMethod,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = CardDark),
                    label = { Text("Selektivitas", fontSize = 11.sp, color = TextMuted) },
                    secondaryLabel = {
                        Text(
                            text = state.draftMethod.ifBlank { "Tidak diisi (ketuk)" },
                            fontSize = 12.sp,
                            color = if (state.draftMethod.isNotBlank()) AccentGreen else Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }

            // Assay stepper control
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardDark)
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Nilai Assay", fontSize = 10.sp, color = TextMuted)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CompactChip(
                            onClick = { onAdjustAssay(-5) },
                            colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF263447)),
                            label = { Text("-", fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                        )
                        Text(
                            text = state.draftAssayText.ifBlank { "--" },
                            color = AccentCyan,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { onClearAssay() }
                        )
                        CompactChip(
                            onClick = { onAdjustAssay(+5) },
                            colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF263447)),
                            label = { Text("+", fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                        )
                    }
                }
            }

            // Submit to Phone
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isSendingPoint,
                    onClick = onSubmit,
                    colors = ChipDefaults.primaryChipColors(backgroundColor = AccentGreen, contentColor = Color.Black),
                    icon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        Text(
                            text = if (state.isSendingPoint) "Mengirim..." else "Kirim ke HP",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                )
            }

            item {
                CompactChip(
                    onClick = onBack,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF1E293B)),
                    icon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Kembali", fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
private fun WearPointListScreen(
    state: WearUiState,
    onSelectPoint: (SyncedPoint) -> Unit,
    onRefreshSync: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberScalingLazyListState()
    val listPadding = rememberRoundListPadding()
    val gps = state.gpsFix

    val sortedPoints = remember(state.mapState.points, gps) {
        if (gps == null) {
            state.mapState.points.map { it to null }
        } else {
            state.mapState.points.map { pt ->
                pt to WearGeoMath.distanceMeters(gps.latitude, gps.longitude, pt.latitude, pt.longitude)
            }.sortedBy { it.second ?: Double.MAX_VALUE }
        }
    }

    Scaffold(
        timeText = { WearClockBar() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = "Daftar Titik (${sortedPoints.size})",
                    color = AccentCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (sortedPoints.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Belum ada titik tersinkron",
                            color = TextMuted,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        CompactChip(
                            onClick = onRefreshSync,
                            colors = ChipDefaults.primaryChipColors(backgroundColor = AccentOrange),
                            icon = { Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp)) },
                            label = { Text("Sinkron HP", fontSize = 11.sp) }
                        )
                    }
                }
            } else {
                items(sortedPoints, key = { it.first.id }) { (point, distM) ->
                    val sub = buildString {
                        if (distM != null) append(WearGeoMath.formatDistance(distM))
                        point.altitude?.let { alt ->
                            if (isNotEmpty()) append(" • ")
                            append(String.format(Locale.US, "▲%.0fm", alt))
                        }
                        if (point.miningBadge.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(point.miningBadge)
                        }
                        if (isEmpty()) append("Ketuk untuk kompas")
                    }
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onSelectPoint(point) },
                        colors = ChipDefaults.secondaryChipColors(backgroundColor = CardDark),
                        icon = {
                            Icon(
                                Icons.Default.Place,
                                contentDescription = null,
                                tint = AccentOrange,
                                modifier = Modifier.size(17.dp)
                            )
                        },
                        label = {
                            Text(
                                text = point.title.ifBlank { "Titik" },
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = sub,
                                fontSize = 10.sp,
                                color = AccentCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            item {
                CompactChip(
                    onClick = onBack,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF1E293B)),
                    icon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Kembali", fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
private fun WearCompassNavScreen(
    state: WearUiState,
    onToggleHapticRadar: () -> Unit = {},
    onOpenOnWatchMap: () -> Unit,
    onFocusOnPhone: () -> Unit,
    onBack: () -> Unit
) {
    val target = state.navTarget
    val gps = state.gpsFix
    val listState = rememberScalingLazyListState()
    val listPadding = rememberRoundListPadding()

    val distMeters = if (gps != null && target != null) {
        WearGeoMath.distanceMeters(gps.latitude, gps.longitude, target.latitude, target.longitude)
    } else null

    val bearingDeg = if (gps != null && target != null) {
        WearGeoMath.bearingDegrees(gps.latitude, gps.longitude, target.latitude, target.longitude)
    } else null

    val arrowRotation = if (bearingDeg != null) {
        val watchHeading = state.azimuthDeg ?: 0f
        ((bearingDeg.toFloat() - watchHeading) % 360f + 360f) % 360f
    } else 0f

    Scaffold(
        timeText = { WearClockBar() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = target?.title ?: "Navigasi",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Rotating Compass Arrow Dial
            item {
                Box(
                    modifier = Modifier.size(86.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f - 4f
                        drawCircle(
                            color = Color(0xFF1E293B),
                            radius = r,
                            style = Stroke(width = 4f)
                        )
                        drawCircle(
                            color = AccentCyan.copy(alpha = 0.25f),
                            radius = r - 6f,
                            style = Stroke(width = 2f)
                        )
                        rotate(degrees = arrowRotation, pivot = center) {
                            val tipY = center.y - r + 10f
                            val baseY = center.y + r * 0.45f
                            val wingX = r * 0.36f
                            val path = Path().apply {
                                moveTo(center.x, tipY)
                                lineTo(center.x + wingX, baseY)
                                lineTo(center.x, center.y + r * 0.18f)
                                lineTo(center.x - wingX, baseY)
                                close()
                            }
                            drawPath(path = path, color = AccentOrange)
                            drawLine(
                                color = AccentCyan,
                                start = Offset(center.x, tipY - 3f),
                                end = Offset(center.x, tipY + 14f),
                                strokeWidth = 4f,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = distMeters?.let { WearGeoMath.formatDistance(it) } ?: "Menunggu GPS...",
                        color = AccentCyan,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (bearingDeg != null) {
                        val dir = WearGeoMath.cardinalDirection(bearingDeg)
                        val mode = if (state.azimuthDeg != null) "Kompas Aktif" else "Arah Utara"
                        Text(
                            text = String.format(Locale.US, "%.0f° %s • %s", bearingDeg, dir, mode),
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                    val curAlt = state.elevation.elevationMeters ?: gps?.altitude
                    val tgtAlt = target?.altitude
                    val elevLine = when {
                        curAlt != null && tgtAlt != null -> {
                            val diff = tgtAlt - curAlt
                            val sign = if (diff >= 0) "+" else ""
                            String.format(Locale.US, "▲ %.1fm (Δ %s%.1fm)", curAlt, sign, diff)
                        }
                        curAlt != null -> {
                            val src = state.elevation.source.takeIf {
                                it != com.geofield.maps.wear.geo.WearElevationSource.NONE
                            }?.shortLabel ?: "GPS"
                            String.format(Locale.US, "▲ %.1fm (%s)", curAlt, src)
                        }
                        tgtAlt != null -> String.format(Locale.US, "Target ▲ %.1fm", tgtAlt)
                        else -> null
                    }
                    if (elevLine != null) {
                        Text(
                            text = elevLine,
                            color = AccentGreen,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (target != null && (target.miningBadge.isNotBlank() || target.description.isNotBlank())) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardDark)
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (target.miningBadge.isNotBlank()) {
                            Text(
                                text = target.miningBadge,
                                color = AccentGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                        }
                        if (target.description.isNotBlank()) {
                            Text(
                                text = target.description,
                                color = TextMuted,
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            item {
                CompactChip(
                    onClick = onToggleHapticRadar,
                    colors = ChipDefaults.primaryChipColors(
                        backgroundColor = if (state.hapticRadarEnabled) Color(0xFF065F46) else Color(0xFF1E293B)
                    ),
                    label = {
                        Text(
                            if (state.hapticRadarEnabled) "Radar Getar: ON" else "Radar Getar: OFF",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }

            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenOnWatchMap,
                    colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF0284C7)),
                    icon = { Icon(Icons.Default.Place, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Lihat di Peta Jam", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                )
            }

            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onFocusOnPhone,
                    colors = ChipDefaults.primaryChipColors(backgroundColor = AccentOrange),
                    icon = { SmartphoneScreenIcon(tint = Color.White, size = 16.dp) },
                    label = { Text("Buka di HP", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                )
            }

            item {
                CompactChip(
                    onClick = onBack,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF1E293B)),
                    icon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Daftar Titik", fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
private fun WearGloveQuickTagScreen(
    state: WearUiState,
    onGloveTag: (String, String) -> Unit,
    onToggleTriggerCamera: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberScalingLazyListState()
    val listPadding = rememberRoundListPadding()
    val presets = listOf(
        Triple("SAP 1", "red_pin", Color(0xFFDC2626)),
        Triple("SAP 2", "orange_pin", Color(0xFFEA580C)),
        Triple("SAP 3", "yellow_pin", Color(0xFFCA8A04)),
        Triple("Low grade", "green_pin", Color(0xFF15803D)),
        Triple("Hazard", "Alert", Color(0xFF991B1B))
    )

    Scaffold(
        timeText = { WearClockBar() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = "1-Tap Sarung Tangan",
                    color = AccentCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            item {
                CompactChip(
                    onClick = onToggleTriggerCamera,
                    colors = ChipDefaults.primaryChipColors(
                        backgroundColor = if (state.triggerPhoneCameraOnGloveTag) Color(0xFF0284C7) else Color(0xFF1E293B)
                    ),
                    label = {
                        Text(
                            if (state.triggerPhoneCameraOnGloveTag) "Picu Kamera HP: ON" else "Picu Kamera HP: OFF",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }

            items(presets) { (label, symId, bgColor) ->
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onGloveTag(label, symId) },
                    colors = ChipDefaults.primaryChipColors(
                        backgroundColor = bgColor,
                        contentColor = Color.White
                    ),
                    label = {
                        Text(
                            text = label,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                )
            }

            item {
                CompactChip(
                    onClick = onBack,
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF1E293B)),
                    icon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Kembali", fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
internal fun SmartphoneScreenIcon(tint: Color, size: Dp = 14.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val left = w * 0.2f
        val right = w * 0.8f
        val top = h * 0.06f
        val bottom = h * 0.94f
        val sw = (w * 0.11f).coerceAtLeast(1.4f)
        drawRoundRect(
            color = tint,
            topLeft = Offset(left, top),
            size = androidx.compose.ui.geometry.Size(right - left, bottom - top),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(width = sw)
        )
        drawCircle(color = tint, radius = w * 0.08f, center = Offset(w * 0.5f, h * 0.44f))
        drawLine(
            color = tint,
            start = Offset(w * 0.40f, h * 0.81f),
            end = Offset(w * 0.60f, h * 0.81f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

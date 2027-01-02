package com.geofield.maps.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.data.PlacemarkPresets
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.kml.AvenzaAnchor
import com.geofield.maps.kml.AvenzaIconCache
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.KmlFeature
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.location.GpsLocationState
import com.geofield.maps.osm.OsmBasemapStyle
import com.geofield.maps.osm.OsmProjection
import com.geofield.maps.osm.OsmTileManager
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class OsmJumpRequest(
    val targetGeo: GeoPoint,
    val targetZoom: Double? = null,
    val nonce: Long = System.nanoTime()
)

/**
 * Interactive OpenStreetMap / Topo / Satellite slippy map canvas in pure Jetpack Compose.
 * Supports full KMZ/KML overlays, 42 Avenza PNG symbols, GPS dot, distance measurement,
 * tap/long-press editing, and offline disk tile caching.
 */
@Composable
fun InteractiveOsmMapCanvas(
    mapId: String,
    basemapStyle: OsmBasemapStyle,
    visiblePlacemarks: List<UserPlacemark>,
    kmlLayers: List<KmlLayerRecord>,
    gpsState: GpsLocationState,
    toolMode: MapToolMode,
    measureGeoPoints: List<GeoPoint>,
    selectedPlacemarkId: String?,
    stakeoutTarget: com.geofield.maps.geopdf.StakeoutTarget? = null,
    showLabels: Boolean = true,
    hazardZones: List<com.geofield.maps.field.HazardZone> = emptyList(),
    isTouchLocked: Boolean = false,
    compassHeadingDeg: Float? = null,
    isFollowingGps: Boolean = false,
    initialCenterLat: Double? = null,
    initialCenterLon: Double? = null,
    initialZoomLevel: Double? = null,
    jumpRequest: OsmJumpRequest?,
    zoomCommandNonce: Pair<Int, Float>,
    onUserManualPan: () -> Unit = {},
    onPersistCameraState: (lat: Double, lon: Double, zoom: Double) -> Unit = { _, _, _ -> },
    onCrosshairGeoChanged: (GeoPoint) -> Unit,
    onPlacemarkTapped: (UserPlacemark) -> Unit,
    onPlacemarkMoved: (UserPlacemark, GeoPoint) -> Unit = { _, _ -> },
    onKmlFeatureTapped: (String, KmlFeature) -> Unit,
    onLongPressGeoPoint: (GeoPoint) -> Unit,
    onMeasureTapGeoPoint: (GeoPoint) -> Unit,
    onMetersPerPixelChanged: (Double?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var draggingPlacemark by remember { mutableStateOf<UserPlacemark?>(null) }
    var dragScreenPos by remember { mutableStateOf<Offset?>(null) }
    val scope = rememberCoroutineScope()
    val tileManager = remember { OsmTileManager(context) }

    // Restore user's last center & zoom immediately when reopening map (or default to Indonesia)
    var centerLat by remember(mapId) { mutableDoubleStateOf(initialCenterLat ?: -2.55) }
    var centerLon by remember(mapId) { mutableDoubleStateOf(initialCenterLon ?: 118.0) }
    var zoomLevel by remember(mapId) { mutableDoubleStateOf((initialZoomLevel ?: 5.2).coerceIn(3.0, 20.0)) }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var tileTick by remember { mutableIntStateOf(0) }

    val symbolImageCache = remember { HashMap<String, ImageBitmap>() }
    fun getSymbolImage(symbolId: String): ImageBitmap? {
        val sym = AvenzaSymbolCatalog.byId(symbolId)
        symbolImageCache[sym.id]?.let { return it }
        val bmp = AvenzaIconCache.getBitmap(context, sym.id) ?: return null
        val img = bmp.asImageBitmap()
        symbolImageCache[sym.id] = img
        return img
    }

    // Only auto-center on first placemark if no saved viewport exists for this map
    LaunchedEffect(mapId) {
        if (initialCenterLat == null || initialCenterLon == null) {
            val first = visiblePlacemarks.firstOrNull()
            if (first != null) {
                centerLat = first.latitude
                centerLon = first.longitude
                zoomLevel = 15.0
            }
        }
        onCrosshairGeoChanged(GeoPoint(centerLat, centerLon))
    }

    // Auto-follow blue dot while user walks — strictly preserves user's current zoomLevel!
    LaunchedEffect(gpsState.latitude, gpsState.longitude, isFollowingGps) {
        if (isFollowingGps && gpsState.hasFix && gpsState.latitude != null && gpsState.longitude != null) {
            centerLat = gpsState.latitude
            centerLon = gpsState.longitude
            onCrosshairGeoChanged(GeoPoint(centerLat, centerLon))
        }
    }

    // Debounced persistence of last OSM viewport for instant resume
    LaunchedEffect(centerLat, centerLon, zoomLevel) {
        delay(350L)
        onPersistCameraState(centerLat, centerLon, zoomLevel)
    }

    fun geoToScreen(lat: Double, lon: Double): Offset {
        val (cxW, cyW) = OsmProjection.latLonToWorldPixel(centerLat, centerLon, zoomLevel)
        val (pxW, pyW) = OsmProjection.latLonToWorldPixel(lat, lon, zoomLevel)
        val sx = (canvasSize.width / 2.0) + (pxW - cxW)
        val sy = (canvasSize.height / 2.0) + (pyW - cyW)
        return Offset(sx.toFloat(), sy.toFloat())
    }

    fun screenToGeo(screen: Offset): GeoPoint {
        val (cxW, cyW) = OsmProjection.latLonToWorldPixel(centerLat, centerLon, zoomLevel)
        val targetX = cxW + (screen.x - canvasSize.width / 2.0)
        val targetY = cyW + (screen.y - canvasSize.height / 2.0)
        return OsmProjection.worldPixelToLatLon(targetX, targetY, zoomLevel)
    }

    LaunchedEffect(jumpRequest) {
        if (jumpRequest != null) {
            centerLat = jumpRequest.targetGeo.latitude
            centerLon = jumpRequest.targetGeo.longitude
            // Strictly keep user's current zoomLevel when targetZoom == null (e.g. My Location click)
            jumpRequest.targetZoom?.let { z ->
                zoomLevel = maxOf(zoomLevel, z).coerceIn(3.0, basemapStyle.maxZoom.toDouble())
            }
            onCrosshairGeoChanged(GeoPoint(centerLat, centerLon))
        }
    }

    LaunchedEffect(zoomCommandNonce) {
        val (nonce, factor) = zoomCommandNonce
        if (nonce > 0) {
            if (factor <= 0f) {
                // Zoom out ke seluruh alokasi area peta (fit semua titik/layer atau overview)
                val allPts = buildList {
                    visiblePlacemarks.forEach { add(GeoPoint(it.latitude, it.longitude)) }
                    kmlLayers.filter { it.isVisible }.forEach { layer ->
                        layer.document?.features?.forEach { f ->
                            f.primaryGeoPoint()?.let { add(it) }
                        }
                    }
                }
                if (allPts.size >= 2) {
                    val minLat = allPts.minOf { it.latitude }
                    val maxLat = allPts.maxOf { it.latitude }
                    val minLon = allPts.minOf { it.longitude }
                    val maxLon = allPts.maxOf { it.longitude }
                    centerLat = (minLat + maxLat) / 2.0
                    centerLon = (minLon + maxLon) / 2.0
                    val span = maxOf(maxLat - minLat, maxLon - minLon, 0.004)
                    val fitZ = kotlin.math.floor(kotlin.math.ln(360.0 / (span * 2.2)) / kotlin.math.ln(2.0))
                    zoomLevel = fitZ.coerceIn(4.5, 14.5)
                } else if (allPts.size == 1) {
                    centerLat = allPts[0].latitude
                    centerLon = allPts[0].longitude
                    zoomLevel = 13.0
                } else if (gpsState.hasFix && gpsState.latitude != null && gpsState.longitude != null) {
                    centerLat = gpsState.latitude
                    centerLon = gpsState.longitude
                    zoomLevel = 12.5
                } else {
                    centerLat = -2.55
                    centerLon = 118.0
                    zoomLevel = 5.2
                }
            } else {
                val delta = if (factor > 1f) 1.0 else -1.0
                zoomLevel = (zoomLevel + delta).coerceIn(3.0, basemapStyle.maxZoom.toDouble())
            }
            onCrosshairGeoChanged(GeoPoint(centerLat, centerLon))
        }
    }

    val currentPlacemarks by rememberUpdatedState(visiblePlacemarks)
    val currentKmlLayers by rememberUpdatedState(kmlLayers)
    val currentToolMode by rememberUpdatedState(toolMode)
    val currentBasemap by rememberUpdatedState(basemapStyle)
    val currentLocked by rememberUpdatedState(isTouchLocked)
    val currentOnManualPan by rememberUpdatedState(onUserManualPan)

    val labelTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val labelBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC0F172A.toInt()
            style = Paint.Style.FILL
        }
    }
    val measureLabelBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDD1E293B.toInt()
            style = Paint.Style.FILL
        }
    }

    LaunchedEffect(centerLat, zoomLevel) {
        onMetersPerPixelChanged(OsmProjection.metersPerPixel(centerLat, zoomLevel))
    }

    val isDark = LocalIsDarkTheme.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (isDark) MapCanvasNight else Color(0xFFCAD2D3))
            .onSizeChanged {
                canvasSize = it
                onCrosshairGeoChanged(GeoPoint(centerLat, centerLon))
            }
            .pointerInput(mapId, basemapStyle) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (currentLocked || currentToolMode != MapToolMode.NORMAL) return@awaitEachGesture
                    val startPos = down.position
                    val downId = down.id

                    var aborted = false
                    var latestPos = startPos
                    val timedOut = withTimeoutOrNull(420L) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } > 1) {
                                aborted = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == downId } ?: break
                            if (!change.pressed) {
                                aborted = true
                                break
                            }
                            latestPos = change.position
                            if (hypot((latestPos.x - startPos.x).toDouble(), (latestPos.y - startPos.y).toDouble()) > 22.0) {
                                aborted = true
                                break
                            }
                        }
                        false
                    } ?: true

                    if (!timedOut || aborted) return@awaitEachGesture

                    var closestPm: UserPlacemark? = null
                    var bestDist = 82f
                    for (pm in currentPlacemarks) {
                        val sp = geoToScreen(pm.latitude, pm.longitude)
                        val sym = AvenzaSymbolCatalog.byId(pm.symbolId)
                        val centerY = if (sym.anchor == AvenzaAnchor.BOTTOM_CENTER) sp.y - 26f else sp.y
                        val d = min(
                            hypot((latestPos.x - sp.x).toDouble(), (latestPos.y - sp.y).toDouble()),
                            hypot((latestPos.x - sp.x).toDouble(), (latestPos.y - centerY).toDouble())
                        ).toFloat()
                        if (d < bestDist) {
                            bestDist = d
                            closestPm = pm
                        }
                    }

                    if (closestPm != null) {
                        draggingPlacemark = closestPm
                        dragScreenPos = latestPos
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.forEach { it.consume() }
                                val change = event.changes.firstOrNull { it.id == downId }
                                if (change == null || !change.pressed) {
                                    val finalPos = change?.position ?: dragScreenPos ?: latestPos
                                    val pmToSave = draggingPlacemark
                                    draggingPlacemark = null
                                    dragScreenPos = null
                                    if (pmToSave != null) {
                                        onPlacemarkMoved(pmToSave, screenToGeo(finalPos))
                                    }
                                    break
                                } else {
                                    dragScreenPos = change.position
                                }
                            }
                        } finally {
                            draggingPlacemark = null
                            dragScreenPos = null
                        }
                    } else {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPressGeoPoint(screenToGeo(latestPos))
                    }
                }
            }
            .pointerInput(mapId, basemapStyle) {
                detectTransformGestures { centroid, gesturePan, gestureZoom, _ ->
                    if (currentLocked || draggingPlacemark != null) return@detectTransformGestures
                    if (!gestureZoom.isFinite() || gestureZoom <= 0.1f || !centroid.x.isFinite() || !centroid.y.isFinite()) return@detectTransformGestures
                    if (gestureZoom in 0.96f..1.04f && gesturePan.getDistance() > 5f) {
                        currentOnManualPan()
                    }
                    val maxZ = currentBasemap.maxZoom.toDouble()
                    val oldZ = zoomLevel
                    val safeZoom = gestureZoom.coerceIn(0.6f, 1.8f)
                    val zoomDelta = if (safeZoom != 1f) ln(safeZoom.toDouble()) / ln(2.0) else 0.0
                    val newZ = (oldZ + zoomDelta).coerceIn(3.0, maxZ)

                    // Keep pinch centroid geographically anchored
                    val anchorGeo = screenToGeo(centroid)
                    zoomLevel = newZ
                    val (anchorPx, anchorPy) = OsmProjection.latLonToWorldPixel(
                        anchorGeo.latitude,
                        anchorGeo.longitude,
                        newZ
                    )
                    val newCenterPx = anchorPx - (centroid.x - canvasSize.width / 2.0) - gesturePan.x
                    val newCenterPy = anchorPy - (centroid.y - canvasSize.height / 2.0) - gesturePan.y
                    val newCenter = OsmProjection.worldPixelToLatLon(newCenterPx, newCenterPy, newZ)
                    if (newCenter.latitude.isFinite() && newCenter.longitude.isFinite()) {
                        centerLat = newCenter.latitude.coerceIn(-85.0, 85.0)
                        centerLon = newCenter.longitude.coerceIn(-180.0, 180.0)
                        onCrosshairGeoChanged(GeoPoint(centerLat, centerLon))
                    }
                }
            }
            .pointerInput(mapId, basemapStyle) {
                detectTapGestures(
                    onDoubleTap = { tapPos ->
                        if (currentLocked) return@detectTapGestures
                        val anchorGeo = screenToGeo(tapPos)
                        val newZ = (zoomLevel + 1.5).coerceAtMost(currentBasemap.maxZoom.toDouble())
                        zoomLevel = newZ
                        centerLat = anchorGeo.latitude
                        centerLon = anchorGeo.longitude
                        onCrosshairGeoChanged(anchorGeo)
                    },
                    onTap = { tapPos ->
                        if (currentLocked) return@detectTapGestures
                        if (currentToolMode == MapToolMode.MEASURE_DISTANCE) {
                            onMeasureTapGeoPoint(screenToGeo(tapPos))
                            return@detectTapGestures
                        }
                        if (currentToolMode != MapToolMode.NORMAL) return@detectTapGestures

                        var closestPm: UserPlacemark? = null
                        var bestDist = 58f
                        for (pm in currentPlacemarks) {
                            val sp = geoToScreen(pm.latitude, pm.longitude)
                            val sym = AvenzaSymbolCatalog.byId(pm.symbolId)
                            val centerY = if (sym.anchor == AvenzaAnchor.BOTTOM_CENTER) sp.y - 24f else sp.y
                            val d = min(
                                hypot((tapPos.x - sp.x).toDouble(), (tapPos.y - sp.y).toDouble()),
                                hypot((tapPos.x - sp.x).toDouble(), (tapPos.y - centerY).toDouble())
                            ).toFloat()
                            if (d < bestDist) {
                                bestDist = d
                                closestPm = pm
                            }
                        }
                        if (closestPm != null) {
                            onPlacemarkTapped(closestPm)
                            return@detectTapGestures
                        }

                        val hit = hitTestOsmKmlVectors(
                            tapPos = tapPos,
                            layers = currentKmlLayers,
                            geoToScreen = ::geoToScreen,
                            tolerancePx = 46f
                        )
                        if (hit != null) {
                            onKmlFeatureTapped(hit.first, hit.second)
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Read tileTick to recompose smoothly as tiles finish loading
            val _tick = tileTick

            val cw = size.width
            val ch = size.height
            val tileZ = floor(zoomLevel).toInt().coerceIn(2, basemapStyle.maxZoom)
            val scale = 2.0.pow(zoomLevel - tileZ)
            val tileScreenSize = OsmProjection.TILE_SIZE * scale
            val maxTileIndex = (1 shl tileZ)

            val (centerWorldX, centerWorldY) = OsmProjection.latLonToWorldPixel(centerLat, centerLon, zoomLevel)
            val leftWorldX = centerWorldX - cw / 2.0
            val topWorldY = centerWorldY - ch / 2.0
            val rightWorldX = centerWorldX + cw / 2.0
            val bottomWorldY = centerWorldY + ch / 2.0

            val startTileX = floor(leftWorldX / tileScreenSize).toInt()
            val endTileX = ceil(rightWorldX / tileScreenSize).toInt()
            val startTileY = floor(topWorldY / tileScreenSize).toInt().coerceIn(0, maxTileIndex - 1)
            val endTileY = ceil(bottomWorldY / tileScreenSize).toInt().coerceIn(0, maxTileIndex - 1)

            // 1. Draw visible XYZ OSM/Topo/Satellite tiles
            for (ty in startTileY..endTileY) {
                for (txRaw in startTileX..endTileX) {
                    val tx = ((txRaw % maxTileIndex) + maxTileIndex) % maxTileIndex
                    val dstX = (txRaw * tileScreenSize - leftWorldX).roundToInt()
                    val dstY = (ty * tileScreenSize - topWorldY).roundToInt()
                    val dstSize = ceil(tileScreenSize).toInt() + 1

                    val bmp = tileManager.getMemoryTile(basemapStyle, tileZ, tx, ty)
                    if (bmp != null) {
                        drawImage(
                            image = bmp.asImageBitmap(),
                            dstOffset = IntOffset(dstX, dstY),
                            dstSize = IntSize(dstSize, dstSize)
                        )
                    } else {
                        // Draw parent tile preview if available while loading so zoom never flickers blank
                        if (tileZ > 2) {
                            val parentBmp = tileManager.getMemoryTile(basemapStyle, tileZ - 1, tx / 2, ty / 2)
                            if (parentBmp != null) {
                                val srcHalf = parentBmp.width / 2
                                val srcX = (tx % 2) * srcHalf
                                val srcY = (ty % 2) * srcHalf
                                drawImage(
                                    image = parentBmp.asImageBitmap(),
                                    srcOffset = IntOffset(srcX, srcY),
                                    srcSize = IntSize(srcHalf, srcHalf),
                                    dstOffset = IntOffset(dstX, dstY),
                                    dstSize = IntSize(dstSize, dstSize)
                                )
                            }
                        }
                        if (!tileManager.isFetching(basemapStyle, tileZ, tx, ty)) {
                            scope.launch {
                                val loaded = tileManager.loadTile(basemapStyle, tileZ, tx, ty)
                                if (loaded != null) tileTick++
                            }
                        }
                    }
                }
            }

            if (isDark) {
                drawRect(color = Color(0x38050A14))
            }

            // 2. Draw visible KML/KMZ Polygons & LineStrings
            for (layer in kmlLayers) {
                if (!layer.isVisible) continue
                val features = layer.document?.features ?: continue
                for (feature in features) {
                    for (geom in feature.geometries) {
                        if (geom is KmlGeometry.Polygon) {
                            val pts = geom.outerBoundary.map { geoToScreen(it.latitude, it.longitude) }
                            if (pts.size >= 3) {
                                val path = Path().apply {
                                    moveTo(pts[0].x, pts[0].y)
                                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                    close()
                                }
                                if (feature.style.polyFill) {
                                    drawPath(path, Color(feature.style.polyColorArgb))
                                }
                                if (feature.style.polyOutline) {
                                    drawPath(
                                        path,
                                        Color(feature.style.lineColorArgb),
                                        style = Stroke(width = (feature.style.lineWidth * 1.5f).coerceIn(2f, 10f))
                                    )
                                }
                            }
                        }
                    }
                }
                for (feature in features) {
                    for (geom in feature.geometries) {
                        if (geom is KmlGeometry.LineString) {
                            val pts = geom.coordinates.map { geoToScreen(it.latitude, it.longitude) }
                            if (pts.size >= 2) {
                                val path = Path().apply {
                                    moveTo(pts[0].x, pts[0].y)
                                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                }
                                drawPath(
                                    path,
                                    Color(0xAAFFFFFF),
                                    style = Stroke(
                                        width = (feature.style.lineWidth * 2.1f + 3f).coerceIn(4f, 14f),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                                drawPath(
                                    path,
                                    Color(feature.style.lineColorArgb),
                                    style = Stroke(
                                        width = (feature.style.lineWidth * 1.7f).coerceIn(2.5f, 11f),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // 3. Draw distance measurement ruler
            if (toolMode == MapToolMode.MEASURE_DISTANCE && measureGeoPoints.isNotEmpty()) {
                val screenPts = measureGeoPoints.map { geoToScreen(it.latitude, it.longitude) }
                if (screenPts.size >= 2) {
                    val path = Path().apply {
                        moveTo(screenPts[0].x, screenPts[0].y)
                        for (i in 1 until screenPts.size) lineTo(screenPts[i].x, screenPts[i].y)
                    }
                    drawPath(
                        path = path,
                        color = Color(0xFFFFB300),
                        style = Stroke(
                            width = 7f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                        )
                    )
                    for (i in 1 until measureGeoPoints.size) {
                        val dist = GeoMath.distanceMeters(measureGeoPoints[i - 1], measureGeoPoints[i])
                        val midX = (screenPts[i - 1].x + screenPts[i].x) / 2f
                        val midY = (screenPts[i - 1].y + screenPts[i].y) / 2f
                        drawOsmLabelBadge(
                            text = GeoMath.formatDistance(dist),
                            anchorX = midX,
                            anchorY = midY - 10f,
                            textPaint = labelTextPaint,
                            bgPaint = measureLabelBgPaint
                        )
                    }
                }
                for (sp in screenPts) {
                    drawCircle(color = Color.White, radius = 12f, center = sp)
                    drawCircle(color = Color(0xFFD97706), radius = 8f, center = sp)
                }
            }

            // 4. Draw Live GPS Blue Dot, Compass Flashlight Beam & Accuracy Halo
            if (gpsState.hasFix) {
                val gpsLat = gpsState.latitude!!
                val gpsLon = gpsState.longitude!!
                val gpsScreen = geoToScreen(gpsLat, gpsLon)
                if (gpsScreen.x in -180f..(cw + 180f) && gpsScreen.y in -180f..(ch + 180f)) {
                    val accMeters = gpsState.accuracyMeters?.toDouble()
                    if (accMeters != null) {
                        val mpp = OsmProjection.metersPerPixel(gpsLat, zoomLevel)
                        val accRadiusPx = (accMeters / mpp).toFloat().coerceIn(18f, 260f)
                        drawCircle(color = Color(0x2A2563EB), radius = accRadiusPx, center = gpsScreen)
                        drawCircle(
                            color = Color(0x772563EB),
                            radius = accRadiusPx,
                            center = gpsScreen,
                            style = Stroke(width = 2.2f)
                        )
                    }
                    val heading = compassHeadingDeg ?: gpsState.bearing
                    if (heading != null && heading.isFinite()) {
                        val beamRadius = 74f
                        val sweepDeg = 58f
                        val startDeg = heading - 90f - (sweepDeg / 2f)
                        drawArc(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xBB38BDF8),
                                    Color(0x662563EB),
                                    Color(0x002563EB)
                                ),
                                center = gpsScreen,
                                radius = beamRadius
                            ),
                            startAngle = startDeg,
                            sweepAngle = sweepDeg,
                            useCenter = true,
                            topLeft = Offset(gpsScreen.x - beamRadius, gpsScreen.y - beamRadius),
                            size = Size(beamRadius * 2f, beamRadius * 2f)
                        )
                    }
                    drawCircle(color = Color.White, radius = 16f, center = gpsScreen)
                    drawCircle(color = Color(0xFF2563EB), radius = 11f, center = gpsScreen)
                    drawCircle(color = Color(0x8893C5FD), radius = 4.5f, center = Offset(gpsScreen.x - 2f, gpsScreen.y - 2f))
                }
            }

            // 5. Draw Placemarks with official Avenza PNG symbols
            val inViewport = ArrayList<Pair<UserPlacemark, Offset>>()
            for (pm in visiblePlacemarks) {
                val sp = geoToScreen(pm.latitude, pm.longitude)
                if (sp.x in -90f..(cw + 90f) && sp.y in -90f..(ch + 90f)) {
                    inViewport.add(pm to sp)
                }
            }
            val drawAllLabels = inViewport.size <= 28 || zoomLevel >= 15.5

            for ((pm, origSp) in inViewport) {
                val isDraggingThis = draggingPlacemark?.id == pm.id && dragScreenPos != null
                val sp = if (isDraggingThis) dragScreenPos!! else origSp
                val isSelected = pm.id == selectedPlacemarkId || isDraggingThis
                val sym = AvenzaSymbolCatalog.byId(pm.symbolId)
                val iconImg = getSymbolImage(sym.id)

                val iconSizePx = if (isSelected) {
                    if (sym.anchor == AvenzaAnchor.CENTER) 62 else 74
                } else {
                    if (sym.anchor == AvenzaAnchor.CENTER) 48 else 58
                }

                if (isDraggingThis) {
                    drawCircle(color = Color(0x5510B981), radius = 36f, center = sp)
                    drawCircle(color = Color(0xFF10B981), radius = 10f, center = sp, style = Stroke(width = 3f))
                } else if (isSelected) {
                    val haloCenter = if (sym.anchor == AvenzaAnchor.BOTTOM_CENTER) {
                        Offset(sp.x, sp.y - iconSizePx * 0.48f)
                    } else sp
                    drawCircle(color = Color(0x55F59E0B), radius = iconSizePx * 0.62f, center = haloCenter)
                    drawCircle(
                        color = Color(0xFFF59E0B),
                        radius = iconSizePx * 0.62f,
                        center = haloCenter,
                        style = Stroke(width = 3.5f)
                    )
                }

                val pinDrawSp = if (isDraggingThis) Offset(sp.x, sp.y - 26f) else sp
                if (iconImg != null) {
                    val aspect = iconImg.width.toFloat() / iconImg.height.toFloat().coerceAtLeast(1f)
                    val drawH = iconSizePx
                    val drawW = (iconSizePx * aspect).roundToInt().coerceAtLeast(24)
                    val left = (pinDrawSp.x - drawW / 2f).roundToInt()
                    val top = if (sym.anchor == AvenzaAnchor.BOTTOM_CENTER) {
                        (pinDrawSp.y - drawH).roundToInt()
                    } else {
                        (pinDrawSp.y - drawH / 2f).roundToInt()
                    }
                    drawImage(
                        image = iconImg,
                        dstOffset = IntOffset(left, top),
                        dstSize = IntSize(drawW, drawH)
                    )
                } else {
                    val c = Color(PlacemarkPresets.parseColorArgb(pm.colorHex))
                    drawCircle(Color.White, 16f, pinDrawSp)
                    drawCircle(c, 12f, pinDrawSp)
                }

                if (isSelected || (showLabels && drawAllLabels)) {
                    val labelY = if (sym.anchor == AvenzaAnchor.BOTTOM_CENTER) {
                        pinDrawSp.y - iconSizePx - 6f
                    } else {
                        pinDrawSp.y - iconSizePx / 2f - 8f
                    }
                    drawOsmLabelBadge(
                        text = when {
                            isDraggingThis -> "Geser: ${pm.title}"
                            pm.collabUpdatedBy.isNotBlank() -> "${pm.title} (${pm.collabUpdatedBy})"
                            else -> pm.title
                        },
                        anchorX = pinDrawSp.x,
                        anchorY = labelY,
                        textPaint = labelTextPaint,
                        bgPaint = labelBgPaint
                    )
                }
            }

            // 5A. Draw Circular Unsafe Radius Zones (filled red + dashed perimeter + center pin + label)
            for (hz in hazardZones) {
                val c = hz.center ?: continue
                if (!hz.isEnabled) continue
                val cScr = geoToScreen(c.latitude, c.longitude)
                val eScr = geoToScreen(c.latitude + hz.radiusMeters / 111320.0, c.longitude)
                val radPx = hypot((eScr.x - cScr.x).toDouble(), (eScr.y - cScr.y).toDouble()).toFloat().coerceAtLeast(16f)
                drawCircle(color = Color(0x36DC2626), radius = radPx, center = cScr)
                drawCircle(
                    color = Color(0xFFEF4444),
                    radius = radPx,
                    center = cScr,
                    style = Stroke(width = 4.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f))
                )
                drawCircle(color = Color.White, radius = 9f, center = cScr)
                drawCircle(color = Color(0xFFDC2626), radius = 6f, center = cScr)
                val rTxt = if (hz.radiusMeters < 1.0) "${(hz.radiusMeters * 100.0).toInt()} cm" else "${hz.radiusMeters.toInt()} m"
                drawOsmLabelBadge(
                    text = "⚠ ${hz.name} ($rTxt)",
                    anchorX = cScr.x,
                    anchorY = (cScr.y - radPx - 10f).coerceAtLeast(48f),
                    textPaint = labelTextPaint,
                    bgPaint = measureLabelBgPaint
                )
            }

            // 5B. Draw active Stakeout Target Reticle & GPS guidance line
            if (stakeoutTarget != null) {
                val targetScreen = geoToScreen(
                    stakeoutTarget.geoPoint.latitude,
                    stakeoutTarget.geoPoint.longitude
                )
                if (gpsState.hasFix) {
                    val gpsScreen = geoToScreen(gpsState.latitude!!, gpsState.longitude!!)
                    drawLine(
                        color = Color(0xCC06B6D4),
                        start = gpsScreen,
                        end = targetScreen,
                        strokeWidth = 6f,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                    )
                    val dist = GeoMath.distanceMeters(
                        GeoPoint(gpsState.latitude, gpsState.longitude),
                        stakeoutTarget.geoPoint
                    )
                    val midX = (gpsScreen.x + targetScreen.x) / 2f
                    val midY = (gpsScreen.y + targetScreen.y) / 2f
                    if (midX in -60f..(cw + 60f) && midY in -60f..(ch + 60f)) {
                        drawOsmLabelBadge(
                            text = GeoMath.formatDistance(dist),
                            anchorX = midX,
                            anchorY = midY - 12f,
                            textPaint = labelTextPaint,
                            bgPaint = measureLabelBgPaint
                        )
                    }
                }
                if (targetScreen.x in -120f..(cw + 120f) && targetScreen.y in -120f..(ch + 120f)) {
                    drawCircle(color = Color(0x33F97316), radius = 42f, center = targetScreen)
                    drawCircle(
                        color = Color(0xFFF97316),
                        radius = 30f,
                        center = targetScreen,
                        style = Stroke(width = 4.5f)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 16f,
                        center = targetScreen,
                        style = Stroke(width = 3.5f)
                    )
                    drawCircle(color = Color(0xFF06B6D4), radius = 7f, center = targetScreen)
                    drawLine(
                        color = Color(0xFFF97316),
                        start = Offset(targetScreen.x - 42f, targetScreen.y),
                        end = Offset(targetScreen.x - 16f, targetScreen.y),
                        strokeWidth = 4f
                    )
                    drawLine(
                        color = Color(0xFFF97316),
                        start = Offset(targetScreen.x + 16f, targetScreen.y),
                        end = Offset(targetScreen.x + 42f, targetScreen.y),
                        strokeWidth = 4f
                    )
                    drawLine(
                        color = Color(0xFFF97316),
                        start = Offset(targetScreen.x, targetScreen.y - 42f),
                        end = Offset(targetScreen.x, targetScreen.y - 16f),
                        strokeWidth = 4f
                    )
                    drawLine(
                        color = Color(0xFFF97316),
                        start = Offset(targetScreen.x, targetScreen.y + 16f),
                        end = Offset(targetScreen.x, targetScreen.y + 42f),
                        strokeWidth = 4f
                    )
                    drawOsmLabelBadge(
                        text = "🎯 ${stakeoutTarget.label}",
                        anchorX = targetScreen.x,
                        anchorY = targetScreen.y - 48f,
                        textPaint = labelTextPaint,
                        bgPaint = measureLabelBgPaint
                    )
                }
            }

            // 6. Center Crosshair (prominent during Pin Drop and Distance Measure)
            drawOsmCrosshair(
                center = Offset(cw / 2f, ch / 2f),
                prominent = toolMode == MapToolMode.DROP_PIN_CROSSHAIR || toolMode == MapToolMode.MEASURE_DISTANCE
            )
        }

        // Subtle OSM / Basemap attribution badge in bottom-left above action bar
        Surface(
            color = Color(0x99000000),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 92.dp)
        ) {
            Text(
                text = "${basemapStyle.attribution} • Z${zoomLevel.toInt()}",
                color = Color.White,
                fontSize = 10.sp,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

private fun DrawScope.drawOsmCrosshair(center: Offset, prominent: Boolean) {
    if (prominent) {
        val arm = 36f
        val gap = 10f
        drawLine(Color.White, Offset(center.x - arm, center.y), Offset(center.x - gap, center.y), 6f)
        drawLine(Color.White, Offset(center.x + gap, center.y), Offset(center.x + arm, center.y), 6f)
        drawLine(Color.White, Offset(center.x, center.y - arm), Offset(center.x, center.y - gap), 6f)
        drawLine(Color.White, Offset(center.x, center.y + gap), Offset(center.x, center.y + arm), 6f)
        val accent = Color(0xFFDC2626)
        drawLine(accent, Offset(center.x - arm, center.y), Offset(center.x - gap, center.y), 3f)
        drawLine(accent, Offset(center.x + gap, center.y), Offset(center.x + arm, center.y), 3f)
        drawLine(accent, Offset(center.x, center.y - arm), Offset(center.x, center.y - gap), 3f)
        drawLine(accent, Offset(center.x, center.y + gap), Offset(center.x, center.y + arm), 3f)
        drawCircle(color = Color.White, radius = 14f, center = center, style = Stroke(width = 4f))
        drawCircle(color = accent, radius = 14f, center = center, style = Stroke(width = 2f))
        drawCircle(color = accent, radius = 3.5f, center = center)
    } else {
        val arm = 16f
        val subtle = Color(0x880F172A)
        drawLine(Color(0x99FFFFFF), Offset(center.x - arm, center.y), Offset(center.x + arm, center.y), 3.5f)
        drawLine(Color(0x99FFFFFF), Offset(center.x, center.y - arm), Offset(center.x, center.y + arm), 3.5f)
        drawLine(subtle, Offset(center.x - arm, center.y), Offset(center.x + arm, center.y), 1.5f)
        drawLine(subtle, Offset(center.x, center.y - arm), Offset(center.x, center.y + arm), 1.5f)
    }
}

private fun DrawScope.drawOsmLabelBadge(
    text: String,
    anchorX: Float,
    anchorY: Float,
    textPaint: Paint,
    bgPaint: Paint
) {
    val clipped = if (text.length > 26) text.take(25) + "…" else text
    val textW = textPaint.measureText(clipped)
    val padX = 11f
    val padY = 7f
    val boxH = textPaint.textSize + padY * 2f
    val left = anchorX - textW / 2f - padX
    val top = anchorY - boxH
    val right = anchorX + textW / 2f + padX
    val bottom = anchorY

    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawRoundRect(left, top, right, bottom, 10f, 10f, bgPaint)
        canvas.nativeCanvas.drawText(clipped, left + padX, bottom - padY - 3f, textPaint)
    }
}

private fun hitTestOsmKmlVectors(
    tapPos: Offset,
    layers: List<KmlLayerRecord>,
    geoToScreen: (Double, Double) -> Offset,
    tolerancePx: Float
): Pair<String, KmlFeature>? {
    var bestMatch: Pair<String, KmlFeature>? = null
    var bestDist = tolerancePx

    for (layer in layers) {
        if (!layer.isVisible) continue
        val features = layer.document?.features ?: continue
        for (f in features) {
            for (g in f.geometries) {
                if (g is KmlGeometry.LineString) {
                    val pts = g.coordinates.map { geoToScreen(it.latitude, it.longitude) }
                    for (i in 1 until pts.size) {
                        val dx = pts[i].x - pts[i - 1].x
                        val dy = pts[i].y - pts[i - 1].y
                        val lenSq = dx * dx + dy * dy
                        val d = if (lenSq < 1e-4f) {
                            hypot((tapPos.x - pts[i - 1].x).toDouble(), (tapPos.y - pts[i - 1].y).toDouble()).toFloat()
                        } else {
                            val t = (((tapPos.x - pts[i - 1].x) * dx + (tapPos.y - pts[i - 1].y) * dy) / lenSq).coerceIn(0f, 1f)
                            hypot((tapPos.x - (pts[i - 1].x + t * dx)).toDouble(), (tapPos.y - (pts[i - 1].y + t * dy)).toDouble()).toFloat()
                        }
                        if (d < bestDist) {
                            bestDist = d
                            bestMatch = layer.name to f
                        }
                    }
                }
            }
        }
    }
    if (bestMatch != null) return bestMatch

    for (layer in layers) {
        if (!layer.isVisible) continue
        val features = layer.document?.features ?: continue
        for (f in features) {
            for (g in f.geometries) {
                if (g is KmlGeometry.Polygon) {
                    val pts = g.outerBoundary.map { geoToScreen(it.latitude, it.longitude) }
                    if (pts.size >= 3 && osmPointInPolygon(tapPos, pts)) {
                        return layer.name to f
                    }
                }
            }
        }
    }
    return null
}

private fun osmPointInPolygon(p: Offset, poly: List<Offset>): Boolean {
    var inside = false
    var j = poly.lastIndex
    for (i in poly.indices) {
        val xi = poly[i].x; val yi = poly[i].y
        val xj = poly[j].x; val yj = poly[j].y
        val intersect = ((yi > p.y) != (yj > p.y)) &&
            (p.x < (xj - xi) * (p.y - yi) / ((yj - yi).takeIf { it != 0f } ?: 1e-6f) + xi)
        if (intersect) inside = !inside
        j = i
    }
    return inside
}

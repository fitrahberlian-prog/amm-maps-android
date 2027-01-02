package com.geofield.maps.ui

import android.graphics.Bitmap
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.data.PlacemarkPresets
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.NormalizedRect
import com.geofield.maps.geopdf.PagePoint
import com.geofield.maps.geopdf.RenderedPdfTile
import com.geofield.maps.kml.AvenzaAnchor
import com.geofield.maps.kml.AvenzaIconCache
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.KmlFeature
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.location.GpsLocationState
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive GeoPDF map canvas with dynamic high-resolution vector tile rendering:
 * - Pinch zoom up to 25x without blur or pixelation (re-renders visible PDF region on zoom!)
 * - Renders KML/KMZ Polygons & LineStrings
 * - Renders official Avenza PNG symbols for user points and editable KMZ points
 * - Live GPS blue dot & accuracy halo, distance measurement ruler, and crosshair
 */
@Composable
fun InteractiveGeoMapCanvas(
    bitmap: Bitmap,
    highResTile: RenderedPdfTile?,
    transform: GeoPdfTransform,
    visiblePlacemarks: List<UserPlacemark>,
    kmlLayers: List<KmlLayerRecord>,
    gpsState: GpsLocationState,
    toolMode: MapToolMode,
    measurePoints: List<PagePoint>,
    selectedPlacemarkId: String?,
    stakeoutTarget: com.geofield.maps.geopdf.StakeoutTarget? = null,
    showLabels: Boolean = true,
    hazardZones: List<com.geofield.maps.field.HazardZone> = emptyList(),
    showBingSatelliteUnderlay: Boolean = false,
    pdfOpacity: Float = 1f,
    isTouchLocked: Boolean = false,
    compassHeadingDeg: Float? = null,
    isFollowingGps: Boolean = false,
    initialZoom: Float = 1f,
    initialPanX: Float = 0f,
    initialPanY: Float = 0f,
    cameraJump: CameraJumpRequest?,
    zoomCommandNonce: Pair<Int, Float>,
    onUserManualPan: () -> Unit = {},
    onPersistCameraState: (zoom: Float, panX: Float, panY: Float) -> Unit = { _, _, _ -> },
    onCrosshairChanged: (PagePoint) -> Unit,
    onViewportChanged: (NormalizedRect, Float, Int, Int) -> Unit,
    onPlacemarkTapped: (UserPlacemark) -> Unit,
    onPlacemarkMoved: (UserPlacemark, PagePoint) -> Unit = { _, _ -> },
    onKmlFeatureTapped: (String, KmlFeature) -> Unit,
    onLongPressPagePoint: (PagePoint) -> Unit,
    onMeasureTapPagePoint: (PagePoint) -> Unit,
    onMetersPerPixelChanged: (Double?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val bingTileManager = remember { com.geofield.maps.osm.OsmTileManager(context) }
    var bingTileTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var draggingPlacemark by remember { mutableStateOf<UserPlacemark?>(null) }
    var dragScreenPos by remember { mutableStateOf<Offset?>(null) }
    val baseImageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val tileImageBitmap = remember(highResTile) { highResTile?.bitmap?.asImageBitmap() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val symbolImageCache = remember { HashMap<String, ImageBitmap>() }
    fun getSymbolImage(symbolId: String): ImageBitmap? {
        val sym = AvenzaSymbolCatalog.byId(symbolId)
        symbolImageCache[sym.id]?.let { return it }
        val bmp = AvenzaIconCache.getBitmap(context, sym.id) ?: return null
        val img = bmp.asImageBitmap()
        symbolImageCache[sym.id] = img
        return img
    }

    var zoom by remember(bitmap) { mutableFloatStateOf(initialZoom.coerceIn(0.85f, 25f)) }
    var pan by remember(bitmap) { mutableStateOf(Offset(initialPanX, initialPanY)) }

    fun computeBaseRect(): FloatArray {
        val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
        val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val fitScale = min(cw / bw, ch / bh)
        val drawW = bw * fitScale
        val drawH = bh * fitScale
        val left = (cw - drawW) / 2f
        val top = (ch - drawH) / 2f
        return floatArrayOf(left, top, drawW, drawH)
    }

    fun clampPan(rawPan: Offset, targetZoom: Float): Offset {
        if (!rawPan.x.isFinite() || !rawPan.y.isFinite() || !targetZoom.isFinite()) return Offset.Zero
        val (_, _, baseW, baseH) = computeBaseRect()
        val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
        val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
        val maxPanX = (baseW * targetZoom * 0.55f + cw * 0.15f).coerceAtLeast(cw * 0.25f)
        val maxPanY = (baseH * targetZoom * 0.55f + ch * 0.15f).coerceAtLeast(ch * 0.25f)
        return Offset(
            x = rawPan.x.coerceIn(-maxPanX, maxPanX),
            y = rawPan.y.coerceIn(-maxPanY, maxPanY)
        )
    }

    fun pageToScreen(pt: PagePoint): Offset {
        val (baseL, baseT, baseW, baseH) = computeBaseRect()
        val cx = canvasSize.width / 2f
        val cy = canvasSize.height / 2f
        val unscaledX = baseL + pt.x.toFloat() * baseW
        val unscaledY = baseT + pt.y.toFloat() * baseH
        return Offset(
            x = (unscaledX - cx) * zoom + cx + pan.x,
            y = (unscaledY - cy) * zoom + cy + pan.y
        )
    }

    fun screenToPage(screen: Offset): PagePoint {
        val (baseL, baseT, baseW, baseH) = computeBaseRect()
        val cx = canvasSize.width / 2f
        val cy = canvasSize.height / 2f
        val unscaledX = (screen.x - pan.x - cx) / zoom + cx
        val unscaledY = (screen.y - pan.y - cy) / zoom + cy
        return PagePoint(
            x = ((unscaledX - baseL) / baseW).toDouble(),
            y = ((unscaledY - baseT) / baseH).toDouble()
        )
    }

    fun notifyViewportAndCrosshair() {
        if (canvasSize.width > 0 && canvasSize.height > 0) {
            val cw = canvasSize.width.toFloat()
            val ch = canvasSize.height.toFloat()
            onCrosshairChanged(screenToPage(Offset(cw / 2f, ch / 2f)))

            // Compute visible page region with a small 10% overscan margin so micro-pans stay sharp
            val tl = screenToPage(Offset(-cw * 0.10f, -ch * 0.10f))
            val br = screenToPage(Offset(cw * 1.10f, ch * 1.10f))
            val region = NormalizedRect(
                left = tl.x.coerceIn(0.0, 1.0),
                top = tl.y.coerceIn(0.0, 1.0),
                right = br.x.coerceIn(0.0, 1.0),
                bottom = br.y.coerceIn(0.0, 1.0)
            )
            onViewportChanged(region, zoom, canvasSize.width, canvasSize.height)
            if (transform.isGeoreferenced) {
                val p1 = screenToPage(Offset(cw / 2f - 50f, ch / 2f))
                val p2 = screenToPage(Offset(cw / 2f + 50f, ch / 2f))
                val g1 = transform.pageToGeo(p1.x, p1.y)
                val g2 = transform.pageToGeo(p2.x, p2.y)
                if (g1 != null && g2 != null) {
                    onMetersPerPixelChanged(GeoMath.distanceMeters(g1, g2) / 100.0)
                } else {
                    onMetersPerPixelChanged(null)
                }
            } else {
                onMetersPerPixelChanged(null)
            }
        }
    }

    // Clamp restored initial pan once canvasSize is known and trigger crisp tile if restored zoomed-in
    LaunchedEffect(bitmap, canvasSize) {
        if (canvasSize.width > 0 && canvasSize.height > 0) {
            pan = clampPan(pan, zoom)
            notifyViewportAndCrosshair()
        }
    }

    // Auto-follow blue dot while user walks — strictly preserves user's current zoom scale!
    LaunchedEffect(gpsState.latitude, gpsState.longitude, isFollowingGps, canvasSize) {
        if (isFollowingGps && transform.isGeoreferenced && gpsState.hasFix && canvasSize.width > 0 && canvasSize.height > 0) {
            val pt = transform.geoToPage(gpsState.latitude!!, gpsState.longitude!!)
            if (pt != null && transform.viewportRect.contains(pt, 0.08)) {
                val (baseL, baseT, baseW, baseH) = computeBaseRect()
                val cx = canvasSize.width / 2f
                val cy = canvasSize.height / 2f
                val targetUnscaledX = baseL + pt.x.toFloat() * baseW
                val targetUnscaledY = baseT + pt.y.toFloat() * baseH
                pan = clampPan(
                    Offset(
                        x = -(targetUnscaledX - cx) * zoom,
                        y = -(targetUnscaledY - cy) * zoom
                    ),
                    zoom
                )
                notifyViewportAndCrosshair()
            }
        }
    }

    // Debounced persistence of user's last zoom & pan for instant resume on next app launch
    LaunchedEffect(zoom, pan) {
        delay(350L)
        onPersistCameraState(zoom, pan.x, pan.y)
    }

    LaunchedEffect(cameraJump, canvasSize) {
        if (cameraJump != null && canvasSize.width > 0 && canvasSize.height > 0) {
            val (baseL, baseT, baseW, baseH) = computeBaseRect()
            val cx = canvasSize.width / 2f
            val cy = canvasSize.height / 2f
            // Strictly preserve user's chosen zoom when targetZoom == null (e.g., My Location button)
            val newZoom = (cameraJump.targetZoom?.let { maxOf(zoom, it) } ?: zoom).coerceIn(0.85f, 25f)
            val targetUnscaledX = baseL + cameraJump.targetPagePoint.x.toFloat() * baseW
            val targetUnscaledY = baseT + cameraJump.targetPagePoint.y.toFloat() * baseH
            zoom = newZoom
            pan = clampPan(
                Offset(
                    x = -(targetUnscaledX - cx) * newZoom,
                    y = -(targetUnscaledY - cy) * newZoom
                ),
                newZoom
            )
            notifyViewportAndCrosshair()
        }
    }

    LaunchedEffect(zoomCommandNonce) {
        val (nonce, factor) = zoomCommandNonce
        if (nonce > 0) {
            if (factor <= 0f) {
                zoom = 1f
                pan = Offset.Zero
            } else {
                val oldZoom = zoom
                val newZoom = (oldZoom * factor).coerceIn(0.85f, 25f)
                val ratio = newZoom / oldZoom
                zoom = newZoom
                pan = clampPan(Offset(pan.x * ratio, pan.y * ratio), newZoom)
            }
            notifyViewportAndCrosshair()
        }
    }

    val currentPlacemarks by rememberUpdatedState(visiblePlacemarks)
    val currentKmlLayers by rememberUpdatedState(kmlLayers)
    val currentTransform by rememberUpdatedState(transform)
    val currentToolMode by rememberUpdatedState(toolMode)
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

    val isDark = LocalIsDarkTheme.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (isDark) MapCanvasNight else MapCanvasDark)
            .onSizeChanged {
                canvasSize = it
                notifyViewportAndCrosshair()
            }
            .pointerInput(bitmap) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (currentLocked || currentToolMode != MapToolMode.NORMAL) return@awaitEachGesture
                    val startPos = down.position
                    val downId = down.id

                    // Wait up to 420ms without finger moving > 20px or lifting or 2nd finger touching
                    var aborted = false
                    var latestPos = startPos
                    val timedOut = withTimeoutOrNull(420L) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val activeCount = event.changes.count { it.pressed }
                            if (activeCount > 1) {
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

                    // Long-press confirmed! Hit-test placemarks with generous 82px touch radius
                    var closestPm: UserPlacemark? = null
                    var bestDist = 82f
                    for (pm in currentPlacemarks) {
                        val pt = resolvePlacemarkPagePoint(pm, currentTransform) ?: continue
                        val sp = pageToScreen(pt)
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
                        // Consume ALL pointer events on Initial pass so map pan/zoom never steals the pin drag!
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
                                        onPlacemarkMoved(pmToSave, screenToPage(finalPos))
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
                        onLongPressPagePoint(screenToPage(latestPos))
                    }
                }
            }
            .pointerInput(bitmap) {
                detectTransformGestures { centroid, gesturePan, gestureZoom, _ ->
                    if (currentLocked || draggingPlacemark != null) return@detectTransformGestures
                    if (!gestureZoom.isFinite() || gestureZoom <= 0.1f || !centroid.x.isFinite() || !centroid.y.isFinite()) return@detectTransformGestures
                    // Only pause auto-follow on intentional manual drag (not pure pinch-zoom)
                    if (gestureZoom in 0.96f..1.04f && gesturePan.getDistance() > 5f) {
                        currentOnManualPan()
                    }
                    val oldZoom = zoom
                    val safeZoom = gestureZoom.coerceIn(0.6f, 1.8f)
                    val newZoom = (oldZoom * safeZoom).coerceIn(0.85f, 25f)
                    val ratio = newZoom / oldZoom
                    val cx = canvasSize.width / 2f
                    val cy = canvasSize.height / 2f
                    val focalFromCenter = Offset(centroid.x - cx, centroid.y - cy)
                    val newPanX = (pan.x - focalFromCenter.x) * ratio + focalFromCenter.x + gesturePan.x
                    val newPanY = (pan.y - focalFromCenter.y) * ratio + focalFromCenter.y + gesturePan.y
                    zoom = newZoom
                    pan = clampPan(Offset(newPanX, newPanY), newZoom)
                    notifyViewportAndCrosshair()
                }
            }
            .pointerInput(bitmap) {
                detectTapGestures(
                    onDoubleTap = { tapPos ->
                        if (currentLocked) return@detectTapGestures
                        val oldZoom = zoom
                        val newZoom = if (oldZoom < 6f) (oldZoom * 2.4f).coerceAtMost(20f) else 1f
                        if (newZoom == 1f) {
                            zoom = 1f
                            pan = Offset.Zero
                        } else {
                            val ratio = newZoom / oldZoom
                            val cx = canvasSize.width / 2f
                            val cy = canvasSize.height / 2f
                            val focal = Offset(tapPos.x - cx, tapPos.y - cy)
                            zoom = newZoom
                            pan = clampPan(
                                Offset(
                                    (pan.x - focal.x) * ratio + focal.x,
                                    (pan.y - focal.y) * ratio + focal.y
                                ),
                                newZoom
                            )
                        }
                        notifyViewportAndCrosshair()
                    },
                    onTap = { tapPos ->
                        if (currentLocked) return@detectTapGestures
                        if (currentToolMode == MapToolMode.MEASURE_DISTANCE) {
                            onMeasureTapPagePoint(screenToPage(tapPos))
                            return@detectTapGestures
                        }
                        if (currentToolMode != MapToolMode.NORMAL) return@detectTapGestures

                        var closestPm: UserPlacemark? = null
                        var bestDist = 58f
                        for (pm in currentPlacemarks) {
                            val pt = resolvePlacemarkPagePoint(pm, currentTransform) ?: continue
                            val sp = pageToScreen(pt)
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

                        if (currentTransform.isGeoreferenced) {
                            val hit = hitTestKmlVectors(
                                tapPos = tapPos,
                                layers = currentKmlLayers,
                                transform = currentTransform,
                                pageToScreen = ::pageToScreen,
                                tolerancePx = 46f
                            )
                            if (hit != null) {
                                onKmlFeatureTapped(hit.first, hit.second)
                            }
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val _bingTick = bingTileTick
            val (baseL, baseT, baseW, baseH) = computeBaseRect()
            val cx = size.width / 2f
            val cy = size.height / 2f

            // 0. Optional Bing Aerial Satellite Underlay (georeferenced behind GeoPDF!)
            if (showBingSatelliteUnderlay && transform.isGeoreferenced && size.width > 0f && size.height > 0f) {
                val pCenter = screenToPage(Offset(cx, cy))
                val pLeft = screenToPage(Offset(0f, cy))
                val pRight = screenToPage(Offset(size.width, cy))
                val gCenter = transform.pageToGeo(pCenter.x, pCenter.y)
                val gLeft = transform.pageToGeo(pLeft.x, pLeft.y)
                val gRight = transform.pageToGeo(pRight.x, pRight.y)
                if (gCenter != null && gLeft != null && gRight != null) {
                    val mpp = (GeoMath.distanceMeters(gLeft, gRight) / size.width.toDouble()).coerceAtLeast(0.15)
                    val cosLat = kotlin.math.cos(Math.toRadians(gCenter.latitude)).coerceAtLeast(0.1)
                    val estZ = (kotlin.math.ln(156543.03392 * cosLat / mpp) / kotlin.math.ln(2.0)).toInt().coerceIn(5, 18)
                    val maxIdx = 1 shl estZ
                    val tlGeo = transform.pageToGeo(screenToPage(Offset(0f, 0f)).x, screenToPage(Offset(0f, 0f)).y)
                    val brGeo = transform.pageToGeo(screenToPage(Offset(size.width, size.height)).x, screenToPage(Offset(size.width, size.height)).y)
                    if (tlGeo != null && brGeo != null) {
                        val (wx1, wy1) = com.geofield.maps.osm.OsmProjection.latLonToWorldPixel(maxOf(tlGeo.latitude, brGeo.latitude), minOf(tlGeo.longitude, brGeo.longitude), estZ.toDouble())
                        val (wx2, wy2) = com.geofield.maps.osm.OsmProjection.latLonToWorldPixel(minOf(tlGeo.latitude, brGeo.latitude), maxOf(tlGeo.longitude, brGeo.longitude), estZ.toDouble())
                        val txMin = kotlin.math.floor(wx1 / 256.0).toInt().coerceIn(0, maxIdx - 1)
                        val txMax = kotlin.math.ceil(wx2 / 256.0).toInt().coerceIn(txMin, (txMin + 8).coerceAtMost(maxIdx - 1))
                        val tyMin = kotlin.math.floor(wy1 / 256.0).toInt().coerceIn(0, maxIdx - 1)
                        val tyMax = kotlin.math.ceil(wy2 / 256.0).toInt().coerceIn(tyMin, (tyMin + 8).coerceAtMost(maxIdx - 1))
                        for (ty in tyMin..tyMax) {
                            for (tx in txMin..txMax) {
                                val tileNw = com.geofield.maps.osm.OsmProjection.worldPixelToLatLon(tx * 256.0, ty * 256.0, estZ.toDouble())
                                val tileSe = com.geofield.maps.osm.OsmProjection.worldPixelToLatLon((tx + 1) * 256.0, (ty + 1) * 256.0, estZ.toDouble())
                                val ptNw = transform.geoToPage(tileNw.latitude, tileNw.longitude) ?: continue
                                val ptSe = transform.geoToPage(tileSe.latitude, tileSe.longitude) ?: continue
                                val scrNw = pageToScreen(ptNw)
                                val scrSe = pageToScreen(ptSe)
                                val dl = minOf(scrNw.x, scrSe.x).roundToInt()
                                val dt = minOf(scrNw.y, scrSe.y).roundToInt()
                                val dw = kotlin.math.abs(scrSe.x - scrNw.x).roundToInt().coerceAtLeast(1)
                                val dh = kotlin.math.abs(scrSe.y - scrNw.y).roundToInt().coerceAtLeast(1)
                                val bmp = bingTileManager.getMemoryTile(com.geofield.maps.osm.OsmBasemapStyle.SATELLITE, estZ, tx, ty)
                                if (bmp != null) {
                                    drawImage(
                                        image = bmp.asImageBitmap(),
                                        dstOffset = IntOffset(dl, dt),
                                        dstSize = IntSize(dw + 1, dh + 1)
                                    )
                                } else if (!bingTileManager.isFetching(com.geofield.maps.osm.OsmBasemapStyle.SATELLITE, estZ, tx, ty)) {
                                    scope.launch {
                                        val loaded = bingTileManager.loadTile(com.geofield.maps.osm.OsmBasemapStyle.SATELLITE, estZ, tx, ty)
                                        if (loaded != null) bingTileTick++
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val dstLeft = ((baseL - cx) * zoom + cx + pan.x).roundToInt()
            val dstTop = ((baseT - cy) * zoom + cy + pan.y).roundToInt()
            val dstWidth = (baseW * zoom).roundToInt().coerceAtLeast(1)
            val dstHeight = (baseH * zoom).roundToInt().coerceAtLeast(1)
            val pdfAlpha = pdfOpacity.coerceIn(0f, 1f)

            // 1A. Draw base full-page PDF bitmap (instant, never blank during fast pan/zoom)
            if (pdfAlpha > 0.01f) {
                drawImage(
                    image = baseImageBitmap,
                    dstOffset = IntOffset(dstLeft, dstTop),
                    dstSize = IntSize(dstWidth, dstHeight),
                    alpha = pdfAlpha
                )
            }

            // 1B. Overlay dynamic high-resolution vector tile when zoomed in (zero blur up to 25x!)
            if (pdfAlpha > 0.01f && highResTile != null && tileImageBitmap != null && zoom > 1.25f) {
                val r = highResTile.region
                val tileTL = pageToScreen(PagePoint(r.left, r.top))
                val tileBR = pageToScreen(PagePoint(r.right, r.bottom))
                val tW = (tileBR.x - tileTL.x).roundToInt()
                val tH = (tileBR.y - tileTL.y).roundToInt()
                if (tW > 8 && tH > 8) {
                    drawImage(
                        image = tileImageBitmap,
                        dstOffset = IntOffset(tileTL.x.roundToInt(), tileTL.y.roundToInt()),
                        dstSize = IntSize(tW, tH),
                        alpha = pdfAlpha
                    )
                }
            }

            if (isDark) {
                drawRect(color = Color(0x33050A14))
            }

            // 2. Draw visible KML/KMZ Polygons & LineStrings
            if (transform.isGeoreferenced) {
                for (layer in kmlLayers) {
                    if (!layer.isVisible) continue
                    val features = layer.document?.features ?: continue

                    for (feature in features) {
                        for (geom in feature.geometries) {
                            if (geom is KmlGeometry.Polygon) {
                                drawKmlPolygon(geom, feature.style, transform, ::pageToScreen)
                            }
                        }
                    }
                    for (feature in features) {
                        for (geom in feature.geometries) {
                            if (geom is KmlGeometry.LineString) {
                                drawKmlLineString(geom, feature.style, transform, ::pageToScreen)
                            }
                        }
                    }
                }
            }

            // 3. Draw distance measurement ruler
            if (toolMode == MapToolMode.MEASURE_DISTANCE && measurePoints.isNotEmpty()) {
                val screenPts = measurePoints.map { pageToScreen(it) }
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
                    for (i in 1 until measurePoints.size) {
                        val g1 = transform.pageToGeo(measurePoints[i - 1].x, measurePoints[i - 1].y)
                        val g2 = transform.pageToGeo(measurePoints[i].x, measurePoints[i].y)
                        if (g1 != null && g2 != null) {
                            val dist = GeoMath.distanceMeters(g1, g2)
                            val midX = (screenPts[i - 1].x + screenPts[i].x) / 2f
                            val midY = (screenPts[i - 1].y + screenPts[i].y) / 2f
                            drawLabelBadge(
                                text = GeoMath.formatDistance(dist),
                                anchorX = midX,
                                anchorY = midY - 10f,
                                textPaint = labelTextPaint,
                                bgPaint = measureLabelBgPaint
                            )
                        }
                    }
                }
                for (sp in screenPts) {
                    drawCircle(color = Color.White, radius = 12f, center = sp)
                    drawCircle(color = Color(0xFFD97706), radius = 8f, center = sp)
                }
            }

            // 4. Draw Live GPS Blue Dot, Compass Flashlight Beam & Accuracy Halo
            if (transform.isGeoreferenced && gpsState.hasFix) {
                val gpsPage = transform.geoToPage(gpsState.latitude!!, gpsState.longitude!!)
                if (gpsPage != null) {
                    val gpsScreen = pageToScreen(gpsPage)
                    if (isPointNearViewport(gpsScreen, size.width, size.height)) {
                        val metersPerNormX = transform.metersPerNormX()
                        val accMeters = gpsState.accuracyMeters?.toDouble()
                        if (metersPerNormX != null && accMeters != null && metersPerNormX > 0.0) {
                            val accNorm = accMeters / metersPerNormX
                            val accRadiusPx = (accNorm * baseW * zoom).toFloat().coerceIn(18f, 260f)
                            drawCircle(color = Color(0x2A2563EB), radius = accRadiusPx, center = gpsScreen)
                            drawCircle(
                                color = Color(0x772563EB),
                                radius = accRadiusPx,
                                center = gpsScreen,
                                style = Stroke(width = 2.2f)
                            )
                        }
                        // Directional Compass Flashlight Beam (cahaya sorot mengikuti kompas)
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
            }

            // 5. Draw all visible Placemarks with official Avenza PNG symbols
            val inViewportPlacemarks = ArrayList<Pair<UserPlacemark, Offset>>()
            for (pm in visiblePlacemarks) {
                val pt = resolvePlacemarkPagePoint(pm, transform) ?: continue
                val sp = pageToScreen(pt)
                if (isPointNearViewport(sp, size.width, size.height, margin = 90f)) {
                    inViewportPlacemarks.add(pm to sp)
                }
            }

            val drawAllLabels = inViewportPlacemarks.size <= 28 || zoom >= 2.6f

            for ((pm, origSp) in inViewportPlacemarks) {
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
                    val pinColor = Color(PlacemarkPresets.parseColorArgb(pm.colorHex))
                    drawFallbackPin(pinDrawSp, pinColor, isSelected)
                }

                if (isSelected || (showLabels && drawAllLabels)) {
                    val labelY = if (sym.anchor == AvenzaAnchor.BOTTOM_CENTER) {
                        pinDrawSp.y - iconSizePx - 6f
                    } else {
                        pinDrawSp.y - iconSizePx / 2f - 8f
                    }
                    drawLabelBadge(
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
            if (transform.isGeoreferenced) {
                for (hz in hazardZones) {
                    val c = hz.center ?: continue
                    if (!hz.isEnabled) continue
                    val cPage = transform.geoToPage(c.latitude, c.longitude) ?: continue
                    val edgeLat = c.latitude + hz.radiusMeters / 111320.0
                    val ePage = transform.geoToPage(edgeLat, c.longitude) ?: continue
                    val cScr = pageToScreen(cPage)
                    val eScr = pageToScreen(ePage)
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
                    drawLabelBadge(
                        text = "⚠ ${hz.name} ($rTxt)",
                        anchorX = cScr.x,
                        anchorY = (cScr.y - radPx - 10f).coerceAtLeast(48f),
                        textPaint = labelTextPaint,
                        bgPaint = measureLabelBgPaint
                    )
                }
            }

            // 5B. Draw active Stakeout Target Reticle & GPS guidance line
            if (transform.isGeoreferenced && stakeoutTarget != null) {
                val targetPage = transform.geoToPage(
                    stakeoutTarget.geoPoint.latitude,
                    stakeoutTarget.geoPoint.longitude
                )
                if (targetPage != null) {
                    val targetScreen = pageToScreen(targetPage)
                    if (gpsState.hasFix) {
                        val gpsPage = transform.geoToPage(gpsState.latitude!!, gpsState.longitude!!)
                        if (gpsPage != null) {
                            val gpsScreen = pageToScreen(gpsPage)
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
                            if (isPointNearViewport(Offset(midX, midY), size.width, size.height, margin = 60f)) {
                                drawLabelBadge(
                                    text = GeoMath.formatDistance(dist),
                                    anchorX = midX,
                                    anchorY = midY - 12f,
                                    textPaint = labelTextPaint,
                                    bgPaint = measureLabelBgPaint
                                )
                            }
                        }
                    }
                    if (isPointNearViewport(targetScreen, size.width, size.height, margin = 120f)) {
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
                        drawLabelBadge(
                            text = "🎯 ${stakeoutTarget.label}",
                            anchorX = targetScreen.x,
                            anchorY = targetScreen.y - 48f,
                            textPaint = labelTextPaint,
                            bgPaint = measureLabelBgPaint
                        )
                    }
                }
            }

            // 6. Draw Center Crosshair (prominent during Pin Drop, Distance Measure, and Calibration)
            val showProminentCrosshair = toolMode == MapToolMode.DROP_PIN_CROSSHAIR ||
                toolMode == MapToolMode.MEASURE_DISTANCE ||
                toolMode == MapToolMode.CALIBRATE_POINT_1 ||
                toolMode == MapToolMode.CALIBRATE_POINT_2

            drawCrosshair(center = Offset(cx, cy), prominent = showProminentCrosshair)
        }
    }
}

private fun resolvePlacemarkPagePoint(
    pm: UserPlacemark,
    transform: GeoPdfTransform
): PagePoint? {
    return if (transform.isGeoreferenced) {
        transform.geoToPage(pm.latitude, pm.longitude)
    } else if (pm.pageX != null && pm.pageY != null) {
        PagePoint(pm.pageX, pm.pageY)
    } else null
}

private fun isPointNearViewport(pt: Offset, width: Float, height: Float, margin: Float = 160f): Boolean {
    return pt.x in -margin..(width + margin) && pt.y in -margin..(height + margin)
}

private fun DrawScope.drawKmlPolygon(
    poly: KmlGeometry.Polygon,
    style: com.geofield.maps.kml.KmlStyle,
    transform: GeoPdfTransform,
    pageToScreen: (PagePoint) -> Offset
) {
    val outerScreen = poly.outerBoundary.mapNotNull { gp ->
        transform.geoToPage(gp.latitude, gp.longitude)?.let(pageToScreen)
    }
    if (outerScreen.size < 3) return

    val path = Path().apply {
        moveTo(outerScreen[0].x, outerScreen[0].y)
        for (i in 1 until outerScreen.size) lineTo(outerScreen[i].x, outerScreen[i].y)
        close()
    }
    if (style.polyFill) {
        drawPath(path = path, color = Color(style.polyColorArgb))
    }
    if (style.polyOutline) {
        drawPath(
            path = path,
            color = Color(style.lineColorArgb),
            style = Stroke(width = (style.lineWidth * 1.5f).coerceIn(2f, 10f), join = StrokeJoin.Round)
        )
    }
}

private fun DrawScope.drawKmlLineString(
    line: KmlGeometry.LineString,
    style: com.geofield.maps.kml.KmlStyle,
    transform: GeoPdfTransform,
    pageToScreen: (PagePoint) -> Offset
) {
    val pts = line.coordinates.mapNotNull { gp ->
        transform.geoToPage(gp.latitude, gp.longitude)?.let(pageToScreen)
    }
    if (pts.size < 2) return
    val path = Path().apply {
        moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
    }
    drawPath(
        path = path,
        color = Color(0xAAFFFFFF),
        style = Stroke(
            width = (style.lineWidth * 2.1f + 3f).coerceIn(4f, 14f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
    drawPath(
        path = path,
        color = Color(style.lineColorArgb),
        style = Stroke(
            width = (style.lineWidth * 1.7f).coerceIn(2.5f, 11f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

private fun DrawScope.drawFallbackPin(tip: Offset, color: Color, selected: Boolean) {
    val scale = if (selected) 1.25f else 1.0f
    val headRadius = 17f * scale
    val headCenterY = tip.y - 34f * scale
    drawCircle(color = Color(0x44000000), radius = 8f * scale, center = Offset(tip.x, tip.y + 2f))
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x - headRadius * 0.85f, headCenterY + headRadius * 0.55f)
        lineTo(tip.x + headRadius * 0.85f, headCenterY + headRadius * 0.55f)
        close()
    }
    drawPath(path, color = color)
    drawCircle(color = Color.White, radius = headRadius + 3f, center = Offset(tip.x, headCenterY))
    drawCircle(color = color, radius = headRadius, center = Offset(tip.x, headCenterY))
    drawCircle(color = Color.White, radius = headRadius * 0.38f, center = Offset(tip.x, headCenterY))
}

private fun DrawScope.drawCrosshair(center: Offset, prominent: Boolean) {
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

private fun DrawScope.drawLabelBadge(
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

private fun hitTestKmlVectors(
    tapPos: Offset,
    layers: List<KmlLayerRecord>,
    transform: GeoPdfTransform,
    pageToScreen: (PagePoint) -> Offset,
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
                    val pts = g.coordinates.mapNotNull {
                        transform.geoToPage(it.latitude, it.longitude)?.let(pageToScreen)
                    }
                    for (i in 1 until pts.size) {
                        val d = pointToSegmentDist(tapPos, pts[i - 1], pts[i])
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
                    val pts = g.outerBoundary.mapNotNull {
                        transform.geoToPage(it.latitude, it.longitude)?.let(pageToScreen)
                    }
                    if (pts.size >= 3 && isPointInPolygon(tapPos, pts)) {
                        return layer.name to f
                    }
                }
            }
        }
    }
    return null
}

private fun pointToSegmentDist(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lenSq = dx * dx + dy * dy
    if (lenSq < 1e-4f) return hypot((p.x - a.x).toDouble(), (p.y - a.y).toDouble()).toFloat()
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * dx
    val projY = a.y + t * dy
    return hypot((p.x - projX).toDouble(), (p.y - projY).toDouble()).toFloat()
}

private fun isPointInPolygon(p: Offset, poly: List<Offset>): Boolean {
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

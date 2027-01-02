package com.geofield.maps.wear.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import com.geofield.maps.wear.geo.WearGeoMath
import com.geofield.maps.wear.geo.WearMercator
import com.geofield.maps.wear.geo.WearOsmTileStore
import com.geofield.maps.wear.sync.SyncedDetailTile
import com.geofield.maps.wear.sync.SyncedPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private val MapBgDark = Color(0xFF000000)
private val PillBg = Color(0xCC0F172A)
private val BtnBg = Color(0xDD1E293B)
private val OrangeAccent = Color(0xFFF97316)
private val CyanAccent = Color(0xFF22D3EE)
private val GreenAccent = Color(0xFF10B981)
private val GpsBlue = Color(0xFF3B82F6)

private const val PDF_MIN_ZOOM = 0.9f
private const val PDF_MAX_ZOOM = 14.0f
private const val OSM_MIN_ZOOM = 3.5
private const val OSM_MAX_ZOOM = 18.5

/**
 * Interactive round-screen map viewer directly on the Wear OS watch.
 * - Crash-proof source-cropped rendering (never exceeds GPU texture/viewport bounds at max zoom!)
 * - On-demand crisp native-vector GeoPDF detail tile streaming from paired phone on zoom >= 1.8x
 * - Physical Watch Crown / Rotating Bezel support for smooth Zoom In & Zoom Out
 */
@Composable
fun WearMapScreen(
    state: WearUiState,
    osmTileStore: WearOsmTileStore,
    onToggleMode: () -> Unit,
    onRequestHighResTile: (mapId: String, left: Double, top: Double, right: Double, bottom: Double) -> Unit,
    onClearHighResTile: () -> Unit,
    onQuickMarkGps: () -> Unit,
    onQuickMarkAtGeo: (Double, Double) -> Unit,
    onOpenCompassForPoint: (SyncedPoint) -> Unit,
    onFocusPointOnPhone: (SyncedPoint) -> Unit,
    onRequestLocationPermission: () -> Unit,
    onShowBanner: (String) -> Unit,
    onBack: () -> Unit
) {
    val hasGeoPdf = state.hasActiveGeoPdfBitmap
    val useGeoPdf = hasGeoPdf && !state.preferOsmOnWatch
    val geoBitmap: Bitmap? = if (useGeoPdf) state.mapImage?.bitmap else null
    val detailTile: SyncedDetailTile? = if (useGeoPdf && state.detailTile?.mapId == state.mapState.mapId) {
        state.detailTile
    } else null

    var selectedPoint by remember(state.focusedMapPoint) { mutableStateOf(state.focusedMapPoint) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    val crownFocusRequester = remember { FocusRequester() }

    val context = LocalContext.current
    val camPrefs = remember { context.getSharedPreferences("wear_map_cam", Context.MODE_PRIVATE) }
    val mapKey = state.mapState.mapId.ifBlank { "default" }
    var isFollowingGps by remember(mapKey) { mutableStateOf(false) }

    // --- GeoPDF viewport state (restores last zoom & pan immediately!) ---
    var pdfZoom by remember(mapKey) {
        mutableFloatStateOf(camPrefs.getFloat("pdf_z_$mapKey", 1.25f).coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM))
    }
    var pdfPanX by remember(mapKey) { mutableFloatStateOf(camPrefs.getFloat("pdf_px_$mapKey", 0f)) }
    var pdfPanY by remember(mapKey) { mutableFloatStateOf(camPrefs.getFloat("pdf_py_$mapKey", 0f)) }

    // --- OSM viewport state (restores last center & zoom immediately!) ---
    val savedOsmLat = remember(mapKey) { camPrefs.getString("osm_lat_$mapKey", null)?.toDoubleOrNull() }
    val savedOsmLon = remember(mapKey) { camPrefs.getString("osm_lon_$mapKey", null)?.toDoubleOrNull() }
    val savedOsmZoom = remember(mapKey) { camPrefs.getString("osm_z_$mapKey", null)?.toDoubleOrNull() }

    val initialCenter = remember(state.focusedMapPoint, mapKey) {
        val fp = state.focusedMapPoint
        when {
            fp != null -> fp.latitude to fp.longitude
            savedOsmLat != null && savedOsmLon != null -> savedOsmLat to savedOsmLon
            state.gpsFix != null -> state.gpsFix.latitude to state.gpsFix.longitude
            state.mapState.centerLat != null && state.mapState.centerLon != null ->
                state.mapState.centerLat to state.mapState.centerLon
            state.mapState.points.isNotEmpty() ->
                state.mapState.points.first().latitude to state.mapState.points.first().longitude
            else -> -2.5489 to 118.0149
        }
    }
    var osmCenterLat by remember(mapKey, state.focusedMapPoint?.id) {
        mutableDoubleStateOf(initialCenter.first)
    }
    var osmCenterLon by remember(mapKey, state.focusedMapPoint?.id) {
        mutableDoubleStateOf(initialCenter.second)
    }
    var osmZoom by remember(mapKey, state.focusedMapPoint?.id) {
        mutableDoubleStateOf(
            when {
                state.focusedMapPoint != null -> 15.5
                savedOsmZoom != null -> savedOsmZoom.coerceIn(OSM_MIN_ZOOM, OSM_MAX_ZOOM)
                state.gpsFix != null || state.mapState.points.isNotEmpty() -> 15.5
                else -> 5.0
            }
        )
    }
    var tileTick by remember { mutableIntStateOf(0) }
    val tileScope = rememberCoroutineScope()

    val imageBitmap: ImageBitmap? = remember(geoBitmap) {
        try {
            if (geoBitmap != null && !geoBitmap.isRecycled) geoBitmap.asImageBitmap() else null
        } catch (_: Throwable) {
            null
        }
    }

    val detailImageBitmap: ImageBitmap? = remember(detailTile) {
        try {
            val bmp = detailTile?.bitmap
            if (bmp != null && !bmp.isRecycled) bmp.asImageBitmap() else null
        } catch (_: Throwable) {
            null
        }
    }

    fun clampPdfPan(zoom: Float, rawX: Float, rawY: Float): Pair<Float, Float> {
        val bmp = geoBitmap ?: return 0f to 0f
        if (canvasSize.width <= 1 || canvasSize.height <= 1) return 0f to 0f
        val baseScale = min(
            canvasSize.width.toFloat() / bmp.width.toFloat().coerceAtLeast(1f),
            canvasSize.height.toFloat() / bmp.height.toFloat().coerceAtLeast(1f)
        )
        val drawnW = bmp.width * baseScale * zoom
        val drawnH = bmp.height * baseScale * zoom
        val maxPanX = max(drawnW * 0.55f, canvasSize.width * 0.4f)
        val maxPanY = max(drawnH * 0.55f, canvasSize.height * 0.4f)
        val safeX = if (rawX.isFinite()) rawX.coerceIn(-maxPanX, maxPanX) else 0f
        val safeY = if (rawY.isFinite()) rawY.coerceIn(-maxPanY, maxPanY) else 0f
        return safeX to safeY
    }

    fun applyZoomFactor(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        if (useGeoPdf) {
            val next = (pdfZoom * factor).coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
            val actualFactor = if (pdfZoom > 0f) next / pdfZoom else 1f
            pdfZoom = next
            val (cx, cy) = clampPdfPan(next, pdfPanX * actualFactor, pdfPanY * actualFactor)
            pdfPanX = cx
            pdfPanY = cy
        } else {
            val deltaZ = kotlin.math.ln(factor.toDouble()) / kotlin.math.ln(2.0)
            if (deltaZ.isFinite()) {
                osmZoom = (osmZoom + deltaZ).coerceIn(OSM_MIN_ZOOM, OSM_MAX_ZOOM)
            }
        }
    }

    // Grab focus so physical watch Crown / Rotating Bezel controls zoom immediately
    LaunchedEffect(Unit) {
        runCatching { crownFocusRequester.requestFocus() }
    }

    // Auto-follow blue dot while user walks on Wear OS — strictly preserves user's zoom!
    LaunchedEffect(state.gpsFix?.latitude, state.gpsFix?.longitude, isFollowingGps, useGeoPdf, canvasSize) {
        val gps = state.gpsFix ?: return@LaunchedEffect
        if (!isFollowingGps) return@LaunchedEffect
        if (useGeoPdf && geoBitmap != null && canvasSize.width > 10 && canvasSize.height > 10) {
            val pt = state.mapState.geoPdfAffine?.geoToPage(gps.latitude, gps.longitude)
            if (pt != null && pt.first in -0.2..1.2 && pt.second in -0.2..1.2) {
                val keepZoom = pdfZoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
                val baseScale = min(
                    canvasSize.width.toFloat() / geoBitmap.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat() / geoBitmap.height.toFloat().coerceAtLeast(1f)
                )
                val drawnW = geoBitmap.width * baseScale * keepZoom
                val drawnH = geoBitmap.height * baseScale * keepZoom
                val (cx, cy) = clampPdfPan(
                    keepZoom,
                    (0.5f - pt.first.toFloat()) * drawnW,
                    (0.5f - pt.second.toFloat()) * drawnH
                )
                pdfPanX = cx
                pdfPanY = cy
            }
        } else if (!useGeoPdf) {
            osmCenterLat = gps.latitude
            osmCenterLon = gps.longitude
        }
    }

    // Debounced persist of Wear OS last zoom & position
    LaunchedEffect(pdfZoom, pdfPanX, pdfPanY, osmCenterLat, osmCenterLon, osmZoom, mapKey) {
        delay(350L)
        camPrefs.edit()
            .putFloat("pdf_z_$mapKey", pdfZoom)
            .putFloat("pdf_px_$mapKey", pdfPanX)
            .putFloat("pdf_py_$mapKey", pdfPanY)
            .putString("osm_lat_$mapKey", osmCenterLat.toString())
            .putString("osm_lon_$mapKey", osmCenterLon.toString())
            .putString("osm_z_$mapKey", osmZoom.toString())
            .apply()
    }

    // Center GeoPDF view on focused point when opened from PointList / CompassNav
    LaunchedEffect(state.focusedMapPoint?.id, useGeoPdf, canvasSize, geoBitmap) {
        val fp = state.focusedMapPoint ?: return@LaunchedEffect
        if (useGeoPdf && geoBitmap != null && canvasSize.width > 10 && canvasSize.height > 10) {
            val pt = resolvePointOnPdf(fp, state) ?: return@LaunchedEffect
            val targetZ = 2.8f
            val baseScale = min(
                canvasSize.width.toFloat() / geoBitmap.width.toFloat().coerceAtLeast(1f),
                canvasSize.height.toFloat() / geoBitmap.height.toFloat().coerceAtLeast(1f)
            )
            val drawnW = geoBitmap.width * baseScale * targetZ
            val drawnH = geoBitmap.height * baseScale * targetZ
            pdfZoom = targetZ
            val (cx, cy) = clampPdfPan(
                targetZ,
                (0.5f - pt.first.toFloat()) * drawnW,
                (0.5f - pt.second.toFloat()) * drawnH
            )
            pdfPanX = cx
            pdfPanY = cy
        }
    }

    // Debounced on-demand crisp vector tile request from phone when zoomed in on GeoPDF!
    LaunchedEffect(useGeoPdf, pdfZoom, pdfPanX, pdfPanY, canvasSize, state.mapState.mapId, state.phoneLink.isConnected) {
        if (!useGeoPdf || geoBitmap == null || state.mapState.mapId.isBlank()) return@LaunchedEffect
        if (pdfZoom < 1.8f) {
            onClearHighResTile()
            return@LaunchedEffect
        }
        if (!state.phoneLink.isConnected || canvasSize.width <= 10 || canvasSize.height <= 10) return@LaunchedEffect

        delay(360L)
        val imgW = geoBitmap.width.toFloat().coerceAtLeast(1f)
        val imgH = geoBitmap.height.toFloat().coerceAtLeast(1f)
        val baseScale = min(canvasSize.width.toFloat() / imgW, canvasSize.height.toFloat() / imgH)
        val drawnW = imgW * baseScale * pdfZoom
        val drawnH = imgH * baseScale * pdfZoom
        if (drawnW <= 1f || drawnH <= 1f) return@LaunchedEffect

        val leftPx = (canvasSize.width - drawnW) / 2f + pdfPanX
        val topPx = (canvasSize.height - drawnH) / 2f + pdfPanY

        val visLeft = ((0f - leftPx) / drawnW).toDouble().coerceIn(0.0, 0.98)
        val visTop = ((0f - topPx) / drawnH).toDouble().coerceIn(0.0, 0.98)
        val visRight = ((canvasSize.width - leftPx) / drawnW).toDouble().coerceIn(visLeft + 0.02, 1.0)
        val visBottom = ((canvasSize.height - topPx) / drawnH).toDouble().coerceIn(visTop + 0.02, 1.0)

        // Add small 8% margin so tiny pans stay razor-sharp
        val padW = (visRight - visLeft) * 0.08
        val padH = (visBottom - visTop) * 0.08
        val reqLeft = (visLeft - padW).coerceIn(0.0, 0.98)
        val reqTop = (visTop - padH).coerceIn(0.0, 0.98)
        val reqRight = (visRight + padW).coerceIn(reqLeft + 0.02, 1.0)
        val reqBottom = (visBottom + padH).coerceIn(reqTop + 0.02, 1.0)

        onRequestHighResTile(state.mapState.mapId, reqLeft, reqTop, reqRight, reqBottom)
    }

    var lastMarkerHits by remember { mutableStateOf<List<Pair<SyncedPoint, Offset>>>(emptyList()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MapBgDark)
            .onSizeChanged { canvasSize = it }
            .onRotaryScrollEvent { event ->
                // Physical Watch Crown / Bezel Zoom In & Zoom Out!
                val scroll = event.verticalScrollPixels
                if (scroll.isFinite() && scroll != 0f) {
                    // Normalize crown step: rotating forward zooms in, backward zooms out
                    val step = (-scroll / 120f).coerceIn(-0.45f, 0.45f)
                    val zoomFactor = 2.0f.pow(step)
                    applyZoomFactor(zoomFactor)
                }
                true
            }
            .focusRequester(crownFocusRequester)
            .focusable()
    ) {
        // --- INTERACTIVE MAP CANVAS ---
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(useGeoPdf, geoBitmap) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        if (zoomChange in 0.96f..1.04f && pan.getDistance() > 5f) {
                            isFollowingGps = false
                        }
                        if (useGeoPdf) {
                            val safeZoomChange = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
                            val newZoom = (pdfZoom * safeZoomChange).coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
                            val actualFactor = if (pdfZoom > 0f) newZoom / pdfZoom else 1f
                            pdfZoom = newZoom
                            val (cx, cy) = clampPdfPan(
                                newZoom,
                                pdfPanX * actualFactor + pan.x,
                                pdfPanY * actualFactor + pan.y
                            )
                            pdfPanX = cx
                            pdfPanY = cy
                        } else {
                            val safeZoomChange = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
                            val deltaZ = kotlin.math.ln(safeZoomChange.toDouble()) / kotlin.math.ln(2.0)
                            val newZ = (osmZoom + (if (deltaZ.isFinite()) deltaZ else 0.0))
                                .coerceIn(OSM_MIN_ZOOM, OSM_MAX_ZOOM)
                            val (cx, cy) = WearMercator.latLonToWorldPx(osmCenterLat, osmCenterLon, newZ)
                            val (nLat, nLon) = WearMercator.worldPxToLatLon(cx - pan.x, cy - pan.y, newZ)
                            osmZoom = newZ
                            osmCenterLat = nLat
                            osmCenterLon = nLon
                        }
                    }
                }
                .pointerInput(state.mapState.points, useGeoPdf) {
                    detectTapGestures { tapOffset ->
                        runCatching { crownFocusRequester.requestFocus() }
                        var best: SyncedPoint? = null
                        var bestDist = 36f
                        for ((pt, pos) in lastMarkerHits) {
                            val d = hypot((tapOffset.x - pos.x).toDouble(), (tapOffset.y - pos.y).toDouble()).toFloat()
                            if (d < bestDist) {
                                bestDist = d
                                best = pt
                            }
                        }
                        selectedPoint = best
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas
            val hits = mutableListOf<Pair<SyncedPoint, Offset>>()

            if (useGeoPdf && imageBitmap != null) {
                val imgW = imageBitmap.width.toFloat().coerceAtLeast(1f)
                val imgH = imageBitmap.height.toFloat().coerceAtLeast(1f)
                val baseScale = min(w / imgW, h / imgH)
                val drawnW = imgW * baseScale * pdfZoom
                val drawnH = imgH * baseScale * pdfZoom
                val left = (w - drawnW) / 2f + pdfPanX
                val top = (h - drawnH) / 2f + pdfPanY

                // 1. Safe source-cropped draw of base 1600px GeoPDF (NEVER overflows GPU at max zoom!)
                drawCroppedImageSafe(
                    image = imageBitmap,
                    dstRectLeft = left,
                    dstRectTop = top,
                    dstRectW = drawnW,
                    dstRectH = drawnH
                )

                // 2. Overlay razor-sharp native vector detail tile when zoomed in!
                if (detailTile != null && detailImageBitmap != null && pdfZoom >= 1.7f) {
                    val tileLeft = left + (detailTile.left.toFloat() * drawnW)
                    val tileTop = top + (detailTile.top.toFloat() * drawnH)
                    val tileW = ((detailTile.right - detailTile.left).toFloat() * drawnW)
                    val tileH = ((detailTile.bottom - detailTile.top).toFloat() * drawnH)
                    drawCroppedImageSafe(
                        image = detailImageBitmap,
                        dstRectLeft = tileLeft,
                        dstRectTop = tileTop,
                        dstRectW = tileW,
                        dstRectH = tileH
                    )
                }

                // 3. Plot synced placemarks on GeoPDF
                for (pm in state.mapState.points) {
                    val norm = resolvePointOnPdf(pm, state) ?: continue
                    val sx = left + (norm.first.toFloat() * drawnW)
                    val sy = top + (norm.second.toFloat() * drawnH)
                    if (sx in -30f..(w + 30f) && sy in -30f..(h + 30f)) {
                        val isSel = selectedPoint?.id == pm.id
                        drawWatchPin(Offset(sx, sy), parseHexColor(pm.colorHex), isSel)
                        hits.add(pm to Offset(sx, sy))
                    }
                }

                // 3B. Plot synced Stakeout target & guide line on GeoPDF
                state.mapState.stakeoutTarget?.let { st ->
                    val norm = resolvePointOnPdf(st, state)
                    if (norm != null) {
                        val sx = left + (norm.first.toFloat() * drawnW)
                        val sy = top + (norm.second.toFloat() * drawnH)
                        val gpsNow = state.gpsFix
                        val aff = state.mapState.geoPdfAffine
                        if (gpsNow != null && aff != null) {
                            val gp = aff.geoToPage(gpsNow.latitude, gpsNow.longitude)
                            if (gp != null) {
                                val gx = left + (gp.first.toFloat() * drawnW)
                                val gy = top + (gp.second.toFloat() * drawnH)
                                drawLine(
                                    color = CyanAccent.copy(alpha = 0.85f),
                                    start = Offset(gx, gy),
                                    end = Offset(sx, sy),
                                    strokeWidth = 3f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f)
                                )
                            }
                        }
                        if (sx in -30f..(w + 30f) && sy in -30f..(h + 30f)) {
                            drawCircle(color = OrangeAccent.copy(alpha = 0.28f), radius = 16f, center = Offset(sx, sy))
                            drawCircle(color = OrangeAccent, radius = 11f, center = Offset(sx, sy), style = Stroke(width = 2.5f))
                            drawCircle(color = CyanAccent, radius = 4f, center = Offset(sx, sy))
                            hits.add(st to Offset(sx, sy))
                        }
                    }
                }

                // 4. Plot live Watch GPS blue dot on GeoPDF
                val gps = state.gpsFix
                val affine = state.mapState.geoPdfAffine
                if (gps != null && affine != null) {
                    val gpsPage = affine.geoToPage(gps.latitude, gps.longitude)
                    if (gpsPage != null) {
                        val gx = left + (gpsPage.first.toFloat() * drawnW)
                        val gy = top + (gpsPage.second.toFloat() * drawnH)
                        if (gx in -40f..(w + 40f) && gy in -40f..(h + 40f)) {
                            drawGpsBlueDot(Offset(gx, gy), state.azimuthDeg)
                        }
                    }
                }
            } else {
                // --- RENDER OPENSTREETMAP SLIPPY TILES ---
                @Suppress("UNUSED_EXPRESSION")
                tileTick

                val tileZ = floor(osmZoom).toInt().coerceIn(3, 18)
                val scaleFactor = 2.0.pow(osmZoom - tileZ)
                val tileScreenPx = (WearMercator.TILE_SIZE * scaleFactor).toFloat().coerceIn(64f, 600f)

                val (centerWx, centerWy) = WearMercator.latLonToWorldPx(osmCenterLat, osmCenterLon, tileZ.toDouble())
                val minTx = floor((centerWx - (w / 2.0) / scaleFactor) / WearMercator.TILE_SIZE).toInt()
                val maxTx = ceil((centerWx + (w / 2.0) / scaleFactor) / WearMercator.TILE_SIZE).toInt()
                val minTy = floor((centerWy - (h / 2.0) / scaleFactor) / WearMercator.TILE_SIZE).toInt()
                val maxTy = ceil((centerWy + (h / 2.0) / scaleFactor) / WearMercator.TILE_SIZE).toInt()
                val maxTileIdx = 1 shl tileZ

                for (tx in minTx..maxTx) {
                    val wrappedX = ((tx % maxTileIdx) + maxTileIdx) % maxTileIdx
                    for (ty in minTy..maxTy) {
                        if (ty < 0 || ty >= maxTileIdx) continue
                        val sx = (w / 2.0 + (tx * WearMercator.TILE_SIZE - centerWx) * scaleFactor).toFloat()
                        val sy = (h / 2.0 + (ty * WearMercator.TILE_SIZE - centerWy) * scaleFactor).toFloat()

                        val bmp = osmTileStore.getMemoryCached(tileZ, wrappedX, ty)
                        if (bmp != null && !bmp.isRecycled) {
                            drawCroppedImageSafe(
                                image = bmp.asImageBitmap(),
                                dstRectLeft = sx,
                                dstRectTop = sy,
                                dstRectW = tileScreenPx + 1f,
                                dstRectH = tileScreenPx + 1f
                            )
                        } else {
                            drawRect(
                                color = Color(0xFF131D2E),
                                topLeft = Offset(sx, sy),
                                size = androidx.compose.ui.geometry.Size(tileScreenPx, tileScreenPx)
                            )
                            drawLine(
                                color = Color(0xFF1E2D45),
                                start = Offset(sx, sy),
                                end = Offset(sx + tileScreenPx, sy),
                                strokeWidth = 1f
                            )
                            drawLine(
                                color = Color(0xFF1E2D45),
                                start = Offset(sx, sy),
                                end = Offset(sx, sy + tileScreenPx),
                                strokeWidth = 1f
                            )
                            tileScope.launch {
                                val loaded = osmTileStore.loadTile(tileZ, wrappedX, ty)
                                if (loaded != null) {
                                    tileTick++
                                }
                            }
                        }
                    }
                }

                // Plot synced placemarks on OSM
                for (pm in state.mapState.points) {
                    val (px, py) = WearMercator.latLonToWorldPx(pm.latitude, pm.longitude, osmZoom)
                    val (cwx, cwy) = WearMercator.latLonToWorldPx(osmCenterLat, osmCenterLon, osmZoom)
                    val sx = (w / 2.0 + (px - cwx)).toFloat()
                    val sy = (h / 2.0 + (py - cwy)).toFloat()
                    if (sx in -30f..(w + 30f) && sy in -30f..(h + 30f)) {
                        val isSel = selectedPoint?.id == pm.id
                        drawWatchPin(Offset(sx, sy), parseHexColor(pm.colorHex), isSel)
                        hits.add(pm to Offset(sx, sy))
                    }
                }

                // Plot synced Stakeout target on OSM
                state.mapState.stakeoutTarget?.let { st ->
                    val (px, py) = WearMercator.latLonToWorldPx(st.latitude, st.longitude, osmZoom)
                    val (cwx, cwy) = WearMercator.latLonToWorldPx(osmCenterLat, osmCenterLon, osmZoom)
                    val sx = (w / 2.0 + (px - cwx)).toFloat()
                    val sy = (h / 2.0 + (py - cwy)).toFloat()
                    state.gpsFix?.let { gps ->
                        val (gx, gy) = WearMercator.latLonToWorldPx(gps.latitude, gps.longitude, osmZoom)
                        val gsx = (w / 2.0 + (gx - cwx)).toFloat()
                        val gsy = (h / 2.0 + (gy - cwy)).toFloat()
                        drawLine(
                            color = CyanAccent.copy(alpha = 0.85f),
                            start = Offset(gsx, gsy),
                            end = Offset(sx, sy),
                            strokeWidth = 3f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f)
                        )
                    }
                    if (sx in -30f..(w + 30f) && sy in -30f..(h + 30f)) {
                        drawCircle(color = OrangeAccent.copy(alpha = 0.28f), radius = 16f, center = Offset(sx, sy))
                        drawCircle(color = OrangeAccent, radius = 11f, center = Offset(sx, sy), style = Stroke(width = 2.5f))
                        drawCircle(color = CyanAccent, radius = 4f, center = Offset(sx, sy))
                        hits.add(st to Offset(sx, sy))
                    }
                }

                // Plot live Watch GPS blue dot on OSM
                state.gpsFix?.let { gps ->
                    val (gx, gy) = WearMercator.latLonToWorldPx(gps.latitude, gps.longitude, osmZoom)
                    val (cwx, cwy) = WearMercator.latLonToWorldPx(osmCenterLat, osmCenterLon, osmZoom)
                    val sx = (w / 2.0 + (gx - cwx)).toFloat()
                    val sy = (h / 2.0 + (gy - cwy)).toFloat()
                    if (sx in -40f..(w + 40f) && sy in -40f..(h + 40f)) {
                        drawGpsBlueDot(Offset(sx, sy), state.azimuthDeg)
                    }
                }
            }

            // Subtle center crosshair
            val cx = w / 2f
            val cy = h / 2f
            drawLine(Color.White.copy(alpha = 0.35f), Offset(cx - 7f, cy), Offset(cx + 7f, cy), strokeWidth = 1.5f)
            drawLine(Color.White.copy(alpha = 0.35f), Offset(cx, cy - 7f), Offset(cx, cy + 7f), strokeWidth = 1.5f)

            lastMarkerHits = hits
        }

        // Round-screen safe insets so text/buttons are NEVER clipped by circular watch bezel
        val config = LocalConfiguration.current
        val isRound = config.isScreenRound
        val edgeSafeH = if (isRound) (config.screenWidthDp * 0.17f).dp.coerceIn(30.dp, 44.dp) else 10.dp
        val topSafe = if (isRound) 16.dp else 8.dp
        val bottomSafe = if (isRound) 18.dp else 8.dp

        // --- TOP OVERLAY BAR (Round-safe compact Back + Map Name + PDF/OSM + Zoom/Elevation) ---
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topSafe, start = edgeSafeH, end = edgeSafeH),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(PillBg)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Kembali",
                    tint = Color.White,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable { onBack() }
                )
                Text(
                    text = if (state.mapState.hasMap) state.mapState.mapName else "Peta OSM",
                    color = Color.White,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (useGeoPdf) OrangeAccent else Color(0xFF0284C7))
                        .clickable {
                            if (hasGeoPdf) {
                                onToggleMode()
                            } else {
                                onShowBanner("Buka peta GeoPDF di HP lalu ketuk Sinkron")
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = if (useGeoPdf) "PDF" else "OSM",
                        color = Color.White,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Compact secondary telemetry pill: Zoom + Elevation
            val zoomLabel = if (useGeoPdf) String.format(Locale.US, "%.1fx", pdfZoom) else "Z${osmZoom.roundToInt()}"
            val watchAlt = state.elevation.elevationMeters ?: state.gpsFix?.altitude
            val telemetryText = if (watchAlt != null) {
                String.format(Locale.US, "%s • ▲%.0fm", zoomLabel, watchAlt)
            } else {
                zoomLabel
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(PillBg)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = telemetryText,
                    color = if (watchAlt != null) GreenAccent else CyanAccent,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        // --- LEFT EDGE DEDICATED ZOOM-OUT / FIT FULL MAP BUTTON ---
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = if (isRound) 8.dp else 6.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(BtnBg)
                .clickable {
                    if (useGeoPdf) {
                        pdfZoom = 1.0f
                        pdfPanX = 0f
                        pdfPanY = 0f
                        onClearHighResTile()
                    } else {
                        val pts = state.mapState.points
                        when {
                            pts.size >= 2 -> {
                                val minLat = pts.minOf { it.latitude }
                                val maxLat = pts.maxOf { it.latitude }
                                val minLon = pts.minOf { it.longitude }
                                val maxLon = pts.maxOf { it.longitude }
                                osmCenterLat = (minLat + maxLat) / 2.0
                                osmCenterLon = (minLon + maxLon) / 2.0
                                val span = max(max(maxLat - minLat, maxLon - minLon), 0.005)
                                osmZoom = floor(kotlin.math.ln(360.0 / (span * 2.5)) / kotlin.math.ln(2.0))
                                    .coerceIn(4.5, 14.0)
                            }
                            pts.size == 1 -> {
                                osmCenterLat = pts.first().latitude
                                osmCenterLon = pts.first().longitude
                                osmZoom = 12.5
                            }
                            state.gpsFix != null -> {
                                osmCenterLat = state.gpsFix.latitude
                                osmCenterLon = state.gpsFix.longitude
                                osmZoom = 12.0
                            }
                            else -> {
                                osmCenterLat = -2.5489
                                osmCenterLon = 118.0149
                                osmZoom = 5.0
                            }
                        }
                    }
                    onShowBanner("Tampilan seluruh peta")
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(13.dp)) {
                val s = size.width
                val arm = s * 0.34f
                val sw = 2.dp.toPx()
                // Top-left bracket
                drawLine(GreenAccent, Offset(0f, 0f), Offset(arm, 0f), strokeWidth = sw)
                drawLine(GreenAccent, Offset(0f, 0f), Offset(0f, arm), strokeWidth = sw)
                // Top-right bracket
                drawLine(GreenAccent, Offset(s, 0f), Offset(s - arm, 0f), strokeWidth = sw)
                drawLine(GreenAccent, Offset(s, 0f), Offset(s, arm), strokeWidth = sw)
                // Bottom-left bracket
                drawLine(GreenAccent, Offset(0f, s), Offset(arm, s), strokeWidth = sw)
                drawLine(GreenAccent, Offset(0f, s), Offset(0f, s - arm), strokeWidth = sw)
                // Bottom-right bracket
                drawLine(GreenAccent, Offset(s, s), Offset(s - arm, s), strokeWidth = sw)
                drawLine(GreenAccent, Offset(s, s), Offset(s, s - arm), strokeWidth = sw)
            }
        }

        // --- RIGHT EDGE ZOOM CONTROLS (+/-) at widest equator of round display ---
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = if (isRound) 8.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(BtnBg)
                    .clickable { applyZoomFactor(1.4f) },
                contentAlignment = Alignment.Center
            ) {
                Text("+", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(BtnBg)
                    .clickable { applyZoomFactor(1f / 1.4f) },
                contentAlignment = Alignment.Center
            ) {
                Text("−", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        // --- BOTTOM OVERLAY: ROUND-SAFE SELECTED MARKER CARD OR MAP ACTION BUTTONS ---
        val activeSel = selectedPoint
        if (activeSel != null) {
            val distStr = state.gpsFix?.let { gps ->
                WearGeoMath.formatDistance(
                    WearGeoMath.distanceMeters(gps.latitude, gps.longitude, activeSel.latitude, activeSel.longitude)
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomSafe, start = edgeSafeH, end = edgeSafeH)
                    .clip(RoundedCornerShape(13.dp))
                    .background(PillBg)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = activeSel.title.ifBlank { "Titik" },
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val info = listOfNotNull(
                    distStr,
                    activeSel.altitude?.let { String.format(Locale.US, "▲%.0fm", it) },
                    activeSel.miningBadge.takeIf { it.isNotBlank() }
                ).joinToString(" • ")
                if (info.isNotBlank()) {
                    Text(
                        text = info,
                        color = CyanAccent,
                        fontSize = 8.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(GreenAccent)
                            .clickable { onOpenCompassForPoint(activeSel) }
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Place, null, tint = Color.Black, modifier = Modifier.size(11.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("Kompas", color = Color.Black, fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(OrangeAccent)
                            .clickable { onFocusPointOnPhone(activeSel) }
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SmartphoneScreenIcon(tint = Color.White, size = 11.dp)
                        Spacer(Modifier.width(2.dp))
                        Text("Buka HP", color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomSafe, start = edgeSafeH, end = edgeSafeH),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Center on Watch GPS (pertahankan skala zoom saat ini + aktifkan mode Ikuti saat berjalan)
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (isFollowingGps) Color(0xFF0284C7) else BtnBg)
                        .clickable {
                            if (!state.hasLocationPermission) {
                                onRequestLocationPermission()
                                return@clickable
                            }
                            val gps = state.gpsFix
                            if (gps == null) {
                                isFollowingGps = true
                                onShowBanner("Mencari sinyal GPS jam...")
                                return@clickable
                            }
                            isFollowingGps = true
                            if (useGeoPdf && geoBitmap != null) {
                                val affine = state.mapState.geoPdfAffine
                                val pagePt = affine?.geoToPage(gps.latitude, gps.longitude)
                                if (pagePt != null && pagePt.first in -0.2..1.2 && pagePt.second in -0.2..1.2) {
                                    val keepZoom = pdfZoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
                                    val baseScale = min(
                                        canvasSize.width.toFloat() / geoBitmap.width.toFloat().coerceAtLeast(1f),
                                        canvasSize.height.toFloat() / geoBitmap.height.toFloat().coerceAtLeast(1f)
                                    )
                                    val drawnW = geoBitmap.width * baseScale * keepZoom
                                    val drawnH = geoBitmap.height * baseScale * keepZoom
                                    val (cx, cy) = clampPdfPan(
                                        keepZoom,
                                        (0.5f - pagePt.first.toFloat()) * drawnW,
                                        (0.5f - pagePt.second.toFloat()) * drawnH
                                    )
                                    pdfPanX = cx
                                    pdfPanY = cy
                                } else {
                                    onShowBanner("GPS di luar area GeoPDF ini")
                                }
                            } else {
                                osmCenterLat = gps.latitude
                                osmCenterLon = gps.longitude
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = "Pusatkan GPS",
                        tint = if (isFollowingGps) Color.White else CyanAccent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Mark point directly from map
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(OrangeAccent)
                        .clickable {
                            val gps = state.gpsFix
                            if (gps != null) {
                                onQuickMarkGps()
                            } else if (!useGeoPdf) {
                                onQuickMarkAtGeo(osmCenterLat, osmCenterLon)
                            } else {
                                val affine = state.mapState.geoPdfAffine
                                if (affine != null && geoBitmap != null) {
                                    val baseScale = min(
                                        canvasSize.width.toFloat() / geoBitmap.width.toFloat().coerceAtLeast(1f),
                                        canvasSize.height.toFloat() / geoBitmap.height.toFloat().coerceAtLeast(1f)
                                    )
                                    val drawnW = geoBitmap.width * baseScale * pdfZoom
                                    val drawnH = geoBitmap.height * baseScale * pdfZoom
                                    val left = (canvasSize.width - drawnW) / 2f + pdfPanX
                                    val top = (canvasSize.height - drawnH) / 2f + pdfPanY
                                    val centerPx = ((canvasSize.width / 2f) - left) / drawnW
                                    val centerPy = ((canvasSize.height / 2f) - top) / drawnH
                                    val geo = affine.pageToGeo(centerPx.toDouble(), centerPy.toDouble())
                                    if (geo != null) {
                                        onQuickMarkAtGeo(geo.first, geo.second)
                                    } else {
                                        onShowBanner("Tunggu GPS jam terkunci")
                                    }
                                } else {
                                    onShowBanner("Tunggu GPS jam terkunci")
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Tandai", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Crash-proof cropped bitmap renderer for Wear OS GPUs.
 * Clamps source & destination rectangles strictly to the visible viewport so even 14x zoom
 * NEVER allocates or draws an oversized texture/surface outside the screen bounds.
 */
private fun DrawScope.drawCroppedImageSafe(
    image: ImageBitmap,
    dstRectLeft: Float,
    dstRectTop: Float,
    dstRectW: Float,
    dstRectH: Float
) {
    if (dstRectW <= 1f || dstRectH <= 1f) return
    val imgW = image.width
    val imgH = image.height
    if (imgW <= 0 || imgH <= 0) return

    val visLeft = max(0f, dstRectLeft)
    val visTop = max(0f, dstRectTop)
    val visRight = min(size.width, dstRectLeft + dstRectW)
    val visBottom = min(size.height, dstRectTop + dstRectH)
    if (visRight <= visLeft + 0.5f || visBottom <= visTop + 0.5f) return

    val u0 = ((visLeft - dstRectLeft) / dstRectW).coerceIn(0f, 1f)
    val v0 = ((visTop - dstRectTop) / dstRectH).coerceIn(0f, 1f)
    val u1 = ((visRight - dstRectLeft) / dstRectW).coerceIn(u0, 1f)
    val v1 = ((visBottom - dstRectTop) / dstRectH).coerceIn(v0, 1f)

    val srcLeft = floor(u0 * imgW).toInt().coerceIn(0, imgW - 1)
    val srcTop = floor(v0 * imgH).toInt().coerceIn(0, imgH - 1)
    val srcRight = ceil(u1 * imgW).toInt().coerceIn(srcLeft + 1, imgW)
    val srcBottom = ceil(v1 * imgH).toInt().coerceIn(srcTop + 1, imgH)
    val srcW = (srcRight - srcLeft).coerceAtLeast(1)
    val srcH = (srcBottom - srcTop).coerceAtLeast(1)

    // Recompute exact aligned dst rect for integer src bounds to prevent sub-pixel jitter
    val alignedDstLeft = dstRectLeft + (srcLeft.toFloat() / imgW) * dstRectW
    val alignedDstTop = dstRectTop + (srcTop.toFloat() / imgH) * dstRectH
    val alignedDstW = (srcW.toFloat() / imgW) * dstRectW
    val alignedDstH = (srcH.toFloat() / imgH) * dstRectH

    val dstWInt = alignedDstW.roundToInt().coerceIn(1, (size.width * 2f).toInt().coerceAtLeast(512))
    val dstHInt = alignedDstH.roundToInt().coerceIn(1, (size.height * 2f).toInt().coerceAtLeast(512))

    runCatching {
        drawImage(
            image = image,
            srcOffset = IntOffset(srcLeft, srcTop),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset(alignedDstLeft.roundToInt(), alignedDstTop.roundToInt()),
            dstSize = IntSize(dstWInt, dstHInt),
            filterQuality = FilterQuality.High
        )
    }
}

private fun resolvePointOnPdf(pm: SyncedPoint, state: WearUiState): Pair<Double, Double>? {
    if (pm.pageX != null && pm.pageY != null) return pm.pageX to pm.pageY
    return state.mapState.geoPdfAffine?.geoToPage(pm.latitude, pm.longitude)
}

private fun parseHexColor(hex: String): Color {
    return try {
        Color(AndroidColor.parseColor(hex))
    } catch (_: Throwable) {
        Color(0xFFE53935)
    }
}

private fun DrawScope.drawWatchPin(pos: Offset, fillColor: Color, selected: Boolean) {
    val radius = if (selected) 9.5f else 6.8f
    if (selected) {
        drawCircle(
            color = Color.White.copy(alpha = 0.35f),
            radius = radius + 6f,
            center = pos
        )
    }
    drawCircle(color = Color.White, radius = radius + 2f, center = pos)
    drawCircle(color = fillColor, radius = radius, center = pos)
}

private fun DrawScope.drawGpsBlueDot(pos: Offset, headingDeg: Float?) {
    if (headingDeg != null && headingDeg.isFinite()) {
        val beamR = 40f
        val sweep = 60f
        drawArc(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xCC38BDF8), Color(0x662563EB), Color(0x002563EB)),
                center = pos,
                radius = beamR
            ),
            startAngle = headingDeg - 90f - (sweep / 2f),
            sweepAngle = sweep,
            useCenter = true,
            topLeft = Offset(pos.x - beamR, pos.y - beamR),
            size = Size(beamR * 2f, beamR * 2f)
        )
    }
    drawCircle(color = GpsBlue.copy(alpha = 0.24f), radius = 15f, center = pos)
    drawCircle(color = Color.White, radius = 7.5f, center = pos)
    drawCircle(color = GpsBlue, radius = 5.2f, center = pos)
    drawCircle(color = Color.White, radius = 7.5f, center = pos, style = Stroke(width = 1.5f))
}

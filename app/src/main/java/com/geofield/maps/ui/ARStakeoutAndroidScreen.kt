package com.geofield.maps.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.StakeoutTarget
import com.geofield.maps.location.GpsLocationState
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private data class ArWorldMarker(
    val id: String,
    val title: String,
    val subtitle: String,
    val geoPoint: GeoPoint,
    val colorInt: Int,
    val isStakeout: Boolean,
    val distanceMeters: Double,
    val bearingDeg: Double,
    val deltaElevationM: Double?
)

private data class OffscreenTurnInfo(
    val label: String,
    val isLeft: Boolean,
    val turnDegrees: Double,
    val distanceMeters: Double
)

private data class ArSensorSnapshot(
    /** 3x3 row-major rotation matrix mapping Device -> World ENU (remapped for Display rotation). */
    val rotationMatrix: FloatArray,
    val azimuthDeg: Double,
    val pitchDeg: Double,
    val isReady: Boolean
)

/**
 * Full-screen Ground-Anchored Augmented Reality Stakeout & Field Pin Camera for Android.
 *
 * Uses native Camera2 live feed + hardware 3D Rotation Vector sensor fusion + true 3D pinhole
 * perspective projection onto the real ground plane (`z = -eyeHeight + deltaAlt`) so stakeout
 * target rings & 3D vertical poles physically sit flush on the ground surface in the camera view.
 * Works 100% offline on all Android devices without requiring ARCore / Google Play Services for AR.
 */
@Composable
fun ArStakeoutFullScreenDialog(
    gpsState: GpsLocationState,
    fallbackCenterGeo: GeoPoint?,
    stakeoutTarget: StakeoutTarget?,
    placemarks: List<UserPlacemark>,
    stakeoutQueueSize: Int,
    stakeoutQueueIndex: Int,
    onAdvanceStakeoutQueue: () -> Unit,
    onRequestGps: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
        if (!gpsState.isTracking) {
            onRequestGps()
        }
    }

    // Adjustable eye height above ground (meters) so ground rings sit flush whether standing, kneeling, or in LV
    var eyeHeightMeters by remember { mutableDoubleStateOf(1.55) }
    var showHeightControls by remember { mutableStateOf(false) }

    // Real camera FOV populated once back camera characteristics are read
    var hFovDeg by remember { mutableFloatStateOf(62f) }
    var vFovDeg by remember { mutableFloatStateOf(48f) }

    // Live 3D fused sensor state
    var sensorSnapshot by remember {
        mutableStateOf(
            ArSensorSnapshot(
                rotationMatrix = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f),
                azimuthDeg = 0.0,
                pitchDeg = 0.0,
                isReady = false
            )
        )
    }

    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val rotSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelSensor = if (rotSensor == null) sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val magSensor = if (rotSensor == null) sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) else null

        val rawR = FloatArray(9)
        val remappedR = FloatArray(9)
        val smoothR = FloatArray(9)
        var hasSmooth = false
        val orientation = FloatArray(3)
        val lastAccel = FloatArray(3)
        val lastMag = FloatArray(3)
        var hasAccel = false
        var hasMag = false

        fun currentDisplayRotation(): Int {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    context.display?.rotation ?: Surface.ROTATION_0
                } else {
                    @Suppress("DEPRECATION")
                    windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0
                }
            } catch (_: Throwable) {
                Surface.ROTATION_0
            }
        }

        fun publishRotationMatrix(r: FloatArray) {
            val rot = currentDisplayRotation()
            val mappedOk = when (rot) {
                Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(
                    r, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remappedR
                )
                Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(
                    r, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, remappedR
                )
                Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(
                    r, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, remappedR
                )
                else -> {
                    System.arraycopy(r, 0, remappedR, 0, 9)
                    true
                }
            }
            if (!mappedOk) return

            // Smooth matrix entries slightly & re-orthonormalize columns to eliminate hand jitter
            if (!hasSmooth) {
                System.arraycopy(remappedR, 0, smoothR, 0, 9)
                hasSmooth = true
            } else {
                val alpha = 0.24f
                for (i in 0 until 9) {
                    smoothR[i] = smoothR[i] + alpha * (remappedR[i] - smoothR[i])
                }
                orthonormalize3x3(smoothR)
            }

            // Compute camera forward look vector in world ENU (-col2 of smoothR = (-R[2], -R[5], -R[8]))
            val lookEast = -smoothR[2].toDouble()
            val lookNorth = -smoothR[5].toDouble()
            val lookUp = -smoothR[8].toDouble()
            val az = ((Math.toDegrees(atan2(lookEast, lookNorth)) % 360.0) + 360.0) % 360.0
            val horiz = sqrt(lookEast * lookEast + lookNorth * lookNorth).coerceAtLeast(1e-6)
            val pitch = Math.toDegrees(atan2(lookUp, horiz))

            sensorSnapshot = ArSensorSnapshot(
                rotationMatrix = smoothR.copyOf(),
                azimuthDeg = az,
                pitchDeg = pitch,
                isReady = true
            )
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rawR, event.values)
                        publishRotationMatrix(rawR)
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        System.arraycopy(event.values, 0, lastAccel, 0, 3)
                        hasAccel = true
                        if (hasMag && SensorManager.getRotationMatrix(rawR, null, lastAccel, lastMag)) {
                            publishRotationMatrix(rawR)
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        System.arraycopy(event.values, 0, lastMag, 0, 3)
                        hasMag = true
                        if (hasAccel && SensorManager.getRotationMatrix(rawR, null, lastAccel, lastMag)) {
                            publishRotationMatrix(rawR)
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        if (rotSensor != null) {
            sensorManager.registerListener(listener, rotSensor, SensorManager.SENSOR_DELAY_GAME)
        } else {
            if (accelSensor != null) sensorManager?.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_GAME)
            if (magSensor != null) sensorManager?.registerListener(listener, magSensor, SensorManager.SENSOR_DELAY_GAME)
        }

        onDispose {
            sensorManager?.unregisterListener(listener)
        }
    }

    val userGeo: GeoPoint? = remember(gpsState.latitude, gpsState.longitude, gpsState.altitude, fallbackCenterGeo) {
        if (gpsState.hasFix) {
            GeoPoint(gpsState.latitude!!, gpsState.longitude!!, gpsState.altitude)
        } else {
            fallbackCenterGeo
        }
    }

    // Build visible AR world markers: active stakeout target + closest 20 placemarks within 500m
    val markers = remember(userGeo, stakeoutTarget, placemarks) {
        if (userGeo == null) emptyList()
        else buildList {
            if (stakeoutTarget != null) {
                val dist = GeoMath.distanceMeters(userGeo, stakeoutTarget.geoPoint)
                val brg = GeoMath.bearingDegrees(userGeo, stakeoutTarget.geoPoint)
                val dElev = if (stakeoutTarget.geoPoint.altitude != null && userGeo.altitude != null) {
                    stakeoutTarget.geoPoint.altitude - userGeo.altitude
                } else null
                add(
                    ArWorldMarker(
                        id = "__stakeout__",
                        title = stakeoutTarget.label.ifBlank { "Target Stakeout" },
                        subtitle = formatArSubtitle(dist, brg, dElev),
                        geoPoint = stakeoutTarget.geoPoint,
                        colorInt = if (dist <= 0.5) 0xFF22C55E.toInt() else 0xFFF97316.toInt(),
                        isStakeout = true,
                        distanceMeters = dist,
                        bearingDeg = brg,
                        deltaElevationM = dElev
                    )
                )
            }

            placemarks.asSequence()
                .map { pm ->
                    val gp = GeoPoint(pm.latitude, pm.longitude, pm.altitude)
                    val dist = GeoMath.distanceMeters(userGeo, gp)
                    Triple(pm, gp, dist)
                }
                .filter { it.third <= 500.0 }
                .sortedBy { it.third }
                .take(20)
                .forEach { (pm, gp, dist) ->
                    val brg = GeoMath.bearingDegrees(userGeo, gp)
                    val dElev = if (pm.altitude != null && userGeo.altitude != null) pm.altitude - userGeo.altitude else null
                    val parsedColor = parseHexColorInt(pm.colorHex, 0xFF0EA5E9.toInt())
                    val gradeTag = pm.oreGrade.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                    add(
                        ArWorldMarker(
                            id = pm.id,
                            title = pm.title.ifBlank { "Titik" },
                            subtitle = "${GeoMath.formatDistance(dist)}$gradeTag",
                            geoPoint = gp,
                            colorInt = parsedColor,
                            isStakeout = false,
                            distanceMeters = dist,
                            bearingDeg = brg,
                            deltaElevationM = dElev
                        )
                    )
                }
        }
    }

    // Off-screen turn hint for active stakeout target
    val offscreenTurn: OffscreenTurnInfo? = remember(markers, sensorSnapshot.azimuthDeg, hFovDeg) {
        val st = markers.firstOrNull { it.isStakeout } ?: return@remember null
        val diff = ((st.bearingDeg - sensorSnapshot.azimuthDeg + 540.0) % 360.0) - 180.0
        if (abs(diff) > (hFovDeg * 0.45)) {
            OffscreenTurnInfo(
                label = st.title,
                isLeft = diff < 0,
                turnDegrees = abs(diff),
                distanceMeters = st.distanceMeters
            )
        } else null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            if (!hasCameraPermission) {
                // Camera permission prompt screen
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Izin Kamera Diperlukan",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "AR Stakeout menggunakan kamera belakang untuk menempelkan patok 3D langsung ke permukaan tanah.",
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669))
                        ) {
                            Text("Izinkan Kamera")
                        }
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                        ) {
                            Text("Tutup")
                        }
                    }
                }
            } else {
                // 1. Live Full-Screen Camera2 Feed
                ArCamera2Preview(
                    modifier = Modifier.fillMaxSize(),
                    onFovMeasured = { h, v ->
                        hFovDeg = h
                        vFovDeg = v
                    }
                )

                // 2. Real-Time Ground-Anchored 3D Perspective AR Overlay Canvas
                if (userGeo != null) {
                    ArGroundAnchoredOverlayCanvas(
                        modifier = Modifier.fillMaxSize(),
                        userGeo = userGeo,
                        markers = markers,
                        sensor = sensorSnapshot,
                        hFovDeg = hFovDeg,
                        vFovDeg = vFovDeg,
                        eyeHeightMeters = eyeHeightMeters
                    )
                }

                // 3. Off-Screen Directional Turn Pill (if Stakeout Target is Left/Right/Behind)
                if (offscreenTurn != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        contentAlignment = if (offscreenTurn.isLeft) Alignment.CenterStart else Alignment.CenterEnd
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xE6EA580C),
                            shadowElevation = 6.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalAlignment = if (offscreenTurn.isLeft) Alignment.Start else Alignment.End
                            ) {
                                Text(
                                    text = if (offscreenTurn.isLeft) {
                                        "← Putar Kiri ${offscreenTurn.turnDegrees.toInt()}°"
                                    } else {
                                        "Putar Kanan ${offscreenTurn.turnDegrees.toInt()}° →"
                                    },
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    text = "${offscreenTurn.label} • ${GeoMath.formatDistance(offscreenTurn.distanceMeters)}",
                                    color = Color(0xFFFFEDD5),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // 4. Top Telemetry HUD Bar
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xCC060B13),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "AR STAKEOUT",
                                        color = Color(0xFF4ADE80),
                                        fontWeight = FontWeight.ExtraBold,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (sensorSnapshot.isReady && gpsState.hasFix) Color(0xFF15803D) else Color(0xFFD97706)
                                    ) {
                                        Text(
                                            text = if (sensorSnapshot.isReady && gpsState.hasFix) {
                                                String.format(Locale.US, "Tanah %.2fm", eyeHeightMeters)
                                            } else {
                                                "Kalibrasi Sensor..."
                                            },
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                val accText = gpsState.accuracyMeters?.let {
                                    if (it < 1f) String.format(Locale.US, "±%.0f cm", it * 100f)
                                    else String.format(Locale.US, "±%.1f m", it)
                                } ?: "GPS Standby"
                                val rtkTag = gpsState.rtkFixQuality?.let { " • RTK ${it.shortBadge}" }.orEmpty()
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Az %.0f° (%s) • %s%s",
                                        sensorSnapshot.azimuthDeg,
                                        GeoMath.cardinalDirection(sensorSnapshot.azimuthDeg),
                                        accText,
                                        rtkTag
                                    ),
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            IconButton(
                                onClick = { showHeightControls = !showHeightControls },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (showHeightControls) Color(0xFF0284C7) else Color(0x33FFFFFF))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Height,
                                    contentDescription = "Atur Tinggi Kamera",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x33FFFFFF))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Tutup AR",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Expandable Eye-Height Calibration Strip (for ground-anchored elevation tuning)
                    if (showHeightControls) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xD90F172A),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = "Tinggi Kamera dari Tanah",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    Text(
                                        text = "Sesuaikan agar cincin patok menempel rata di tanah",
                                        color = Color(0xFF94A3B8),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    IconButton(
                                        onClick = { eyeHeightMeters = (eyeHeightMeters - 0.15).coerceAtLeast(0.4) },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF1E293B))
                                    ) {
                                        Icon(Icons.Default.Remove, "Kurangi", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                    Text(
                                        text = String.format(Locale.US, "%.2f m", eyeHeightMeters),
                                        color = Color(0xFF38BDF8),
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.ExtraBold,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    IconButton(
                                        onClick = { eyeHeightMeters = (eyeHeightMeters + 0.15).coerceAtMost(3.5) },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF1E293B))
                                    ) {
                                        Icon(Icons.Default.Add, "Tambah", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Bottom Active Stakeout / Multi-Point Queue + Status Bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (stakeoutQueueSize > 1 && stakeoutTarget != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xE60F172A),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Patok ${stakeoutQueueIndex + 1}/$stakeoutQueueSize • ${stakeoutTarget.label}",
                                    color = Color(0xFFFDE68A),
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xFF059669),
                                    modifier = Modifier.clickable { onAdvanceStakeoutQueue() }
                                ) {
                                    Text(
                                        text = if (stakeoutQueueIndex + 1 < stakeoutQueueSize) "Patok Berikutnya ✓" else "Selesai ✓",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    val stMarker = markers.firstOrNull { it.isStakeout }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xCC060B13),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (stMarker != null) Icons.Default.TrackChanges else Icons.Default.GpsFixed,
                                contentDescription = null,
                                tint = if (stMarker != null && stMarker.distanceMeters <= 0.5) Color(0xFF4ADE80) else Color(0xFF38BDF8),
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = when {
                                    stMarker != null -> {
                                        val arrived = if (stMarker.distanceMeters <= 0.5) " • TEPAT DI PATOK!" else ""
                                        "${stMarker.title}: ${stMarker.subtitle}$arrived"
                                    }
                                    markers.isNotEmpty() -> {
                                        "Menampilkan ${markers.size} titik terdekat (≤ 500 m) menempel di permukaan tanah."
                                    }
                                    else -> {
                                        "Belum ada target Stakeout / titik dalam radius 500 m. Aktifkan GPS untuk AR."
                                    }
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Projects 3D ground-anchored stakeout bullseye rings, vertical 3D poles, and floating pin cards
 * through a true pinhole camera model (`v_cam = R^T * v_world`) onto the live Camera2 view.
 */
@Composable
private fun ArGroundAnchoredOverlayCanvas(
    modifier: Modifier,
    userGeo: GeoPoint,
    markers: List<ArWorldMarker>,
    sensor: ArSensorSnapshot,
    hFovDeg: Float,
    vFovDeg: Float,
    eyeHeightMeters: Double
) {
    val labelPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 34f
            isFakeBoldText = true
        }
    }
    val subPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#E2E8F0")
            textSize = 27f
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w < 10f || h < 10f) return@Canvas

        val isLandscape = w > h
        val effectiveHFov = if (isLandscape) max(hFovDeg, vFovDeg) else min(hFovDeg, vFovDeg)
        val effectiveVFov = if (isLandscape) min(hFovDeg, vFovDeg) else max(hFovDeg, vFovDeg)
        val tanHalfH = tan(Math.toRadians(effectiveHFov.toDouble() * 0.5)).coerceAtLeast(0.2)
        val tanHalfV = tan(Math.toRadians(effectiveVFov.toDouble() * 0.5)).coerceAtLeast(0.2)

        val R = sensor.rotationMatrix

        fun projectWorldEnuToScreen(east: Double, north: Double, up: Double): Pair<Offset, Double>? {
            // Device coords = R^T * World ENU
            val dx = R[0] * east + R[3] * north + R[6] * up
            val dy = R[1] * east + R[4] * north + R[7] * up
            val dz = R[2] * east + R[5] * north + R[8] * up
            // Back camera looks along -Z_device
            val forward = -dz
            if (forward <= 0.25) return null
            val ndcX = (dx / forward) / tanHalfH
            val ndcY = (dy / forward) / tanHalfV
            if (abs(ndcX) > 2.2 || abs(ndcY) > 2.2) return null
            val sx = (w * (0.5 + 0.5 * ndcX)).toFloat()
            val sy = (h * (0.5 - 0.5 * ndcY)).toFloat()
            return Pair(Offset(sx, sy), forward)
        }

        // Draw subtle horizon & cardinal compass ticks along top
        drawHorizonGuide(w, h, R, tanHalfH, tanHalfV)

        // Draw farthest markers first so closest / Stakeout target renders cleanly on top
        val ordered = markers.sortedWith(compareBy<ArWorldMarker> { it.isStakeout }.thenByDescending { it.distanceMeters })

        val metersPerLat = 111_320.0
        val metersPerLon = 111_320.0 * max(0.1, cos(Math.toRadians(userGeo.latitude)))

        for (m in ordered) {
            val rawEast = (m.geoPoint.longitude - userGeo.longitude) * metersPerLon
            val rawNorth = (m.geoPoint.latitude - userGeo.latitude) * metersPerLat
            val rawDist = sqrt(rawEast * rawEast + rawNorth * rawNorth)

            // Compress very distant markers beyond 35m logarithmically so they stay readable & planted on visible ground
            val displayDist = if (rawDist <= 35.0) {
                rawDist.coerceAtLeast(0.35)
            } else {
                35.0 + kotlin.math.ln(1.0 + (rawDist - 35.0) / 10.0) * 14.0
            }
            val scaleFactor = if (rawDist > 1e-3) displayDist / rawDist else 1.0
            val east = rawEast * scaleFactor
            val north = rawNorth * scaleFactor

            // Ground plane height relative to camera eye: -eyeHeight + clamped elevation delta
            val elevOffset = (m.deltaElevationM ?: 0.0).coerceIn(-6.0, 6.0) * scaleFactor
            val groundUp = -eyeHeightMeters + elevOffset

            // Pole height scales gently with distance so nearby poles look realistic (~1.2m) and far poles stay visible
            val poleHeight = if (m.isStakeout) {
                (1.25 + displayDist * 0.045).coerceIn(1.1, 3.6)
            } else {
                (0.95 + displayDist * 0.035).coerceIn(0.85, 2.8)
            }

            val baseProj = projectWorldEnuToScreen(east, north, groundUp) ?: continue
            val topProj = projectWorldEnuToScreen(east, north, groundUp + poleHeight) ?: continue

            val basePt = baseProj.first
            val topPt = topProj.first
            val accentColor = Color(m.colorInt)

            // 1. Project true 3D Ground Target Ring flat on the terrain plane (z = groundUp)
            val outerRingRadius = if (m.isStakeout) {
                (0.55 + displayDist * 0.025).coerceIn(0.45, 2.2)
            } else {
                (0.35 + displayDist * 0.015).coerceIn(0.30, 1.3)
            }
            drawProjectedGroundRing(
                centerEast = east,
                centerNorth = north,
                groundUp = groundUp,
                radiusMeters = outerRingRadius,
                color = accentColor,
                strokeWidth = if (m.isStakeout) 6f else 4f,
                fillAlpha = if (m.isStakeout) 0.24f else 0.16f,
                projector = ::projectWorldEnuToScreen
            )

            if (m.isStakeout) {
                // Inner bullseye ring + ground crosshair ticks
                drawProjectedGroundRing(
                    centerEast = east,
                    centerNorth = north,
                    groundUp = groundUp,
                    radiusMeters = outerRingRadius * 0.45,
                    color = Color.White,
                    strokeWidth = 3.5f,
                    fillAlpha = 0.20f,
                    projector = ::projectWorldEnuToScreen
                )
                // Ground N-S / E-W cross ticks
                val tick = outerRingRadius * 1.25
                val pW = projectWorldEnuToScreen(east - tick, north, groundUp)?.first
                val pE = projectWorldEnuToScreen(east + tick, north, groundUp)?.first
                val pS = projectWorldEnuToScreen(east, north - tick, groundUp)?.first
                val pN = projectWorldEnuToScreen(east, north + tick, groundUp)?.first
                if (pW != null && pE != null) {
                    drawLine(accentColor.copy(alpha = 0.75f), pW, pE, strokeWidth = 3f)
                }
                if (pS != null && pN != null) {
                    drawLine(accentColor.copy(alpha = 0.75f), pS, pN, strokeWidth = 3f)
                }
            }

            // 2. Ground Anchor Dot & Vertical 3D Stake Pole planted at basePt
            drawCircle(color = Color.White, radius = if (m.isStakeout) 9f else 6f, center = basePt)
            drawCircle(color = accentColor, radius = if (m.isStakeout) 5.5f else 3.8f, center = basePt)

            // Shadow/glow behind pole
            drawLine(
                color = Color.Black.copy(alpha = 0.55f),
                start = basePt,
                end = topPt,
                strokeWidth = if (m.isStakeout) 11f else 7f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = if (m.isStakeout) Color.White else accentColor,
                start = basePt,
                end = topPt,
                strokeWidth = if (m.isStakeout) 6f else 4f,
                cap = StrokeCap.Round
            )
            // Top Glowing Beacon Sphere
            drawCircle(color = accentColor, radius = if (m.isStakeout) 13f else 9f, center = topPt)
            drawCircle(color = Color.White, radius = if (m.isStakeout) 5.5f else 4f, center = topPt)

            // 3. Floating Billboard Label Card above pole tip
            val titleW = labelPaint.measureText(m.title)
            val subW = subPaint.measureText(m.subtitle)
            val cardW = max(titleW, subW) + 34f
            val cardH = 86f
            val cardLeft = (topPt.x - cardW * 0.5f).coerceIn(10f, w - cardW - 10f)
            val cardTop = (topPt.y - cardH - 18f).coerceIn(120f, h - cardH - 120f)

            drawRoundRect(
                color = Color(0xDD060B13),
                topLeft = Offset(cardLeft, cardTop),
                size = androidx.compose.ui.geometry.Size(cardW, cardH),
                cornerRadius = CornerRadius(18f, 18f)
            )
            drawRoundRect(
                color = accentColor,
                topLeft = Offset(cardLeft, cardTop),
                size = androidx.compose.ui.geometry.Size(cardW, cardH),
                cornerRadius = CornerRadius(18f, 18f),
                style = Stroke(width = if (m.isStakeout) 4f else 2.5f)
            )
            drawContext.canvas.nativeCanvas.apply {
                drawText(m.title, cardLeft + 17f, cardTop + 36f, labelPaint)
                drawText(m.subtitle, cardLeft + 17f, cardTop + 69f, subPaint)
            }
        }
    }
}

private fun DrawScope.drawProjectedGroundRing(
    centerEast: Double,
    centerNorth: Double,
    groundUp: Double,
    radiusMeters: Double,
    color: Color,
    strokeWidth: Float,
    fillAlpha: Float,
    projector: (Double, Double, Double) -> Pair<Offset, Double>?
) {
    val segments = 24
    val pts = ArrayList<Offset>(segments)
    for (i in 0 until segments) {
        val ang = (2.0 * PI * i) / segments
        val e = centerEast + radiusMeters * cos(ang)
        val n = centerNorth + radiusMeters * sin(ang)
        val p = projector(e, n, groundUp)?.first ?: return
        pts.add(p)
    }
    if (pts.size < 3) return
    val path = Path().apply {
        moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        close()
    }
    drawPath(path = path, color = color.copy(alpha = fillAlpha))
    drawPath(path = path, color = color, style = Stroke(width = strokeWidth))
}

private fun DrawScope.drawHorizonGuide(
    w: Float,
    h: Float,
    R: FloatArray,
    tanHalfH: Double,
    tanHalfV: Double
) {
    // Subtle center reticle so surveyor knows exact center aiming line
    val cx = w * 0.5f
    val cy = h * 0.5f
    val reticle = Color.White.copy(alpha = 0.35f)
    drawLine(reticle, Offset(cx - 18f, cy), Offset(cx - 6f, cy), strokeWidth = 2f)
    drawLine(reticle, Offset(cx + 6f, cy), Offset(cx + 18f, cy), strokeWidth = 2f)
    drawLine(reticle, Offset(cx, cy - 18f), Offset(cx, cy - 6f), strokeWidth = 2f)
    drawLine(reticle, Offset(cx, cy + 6f), Offset(cx, cy + 18f), strokeWidth = 2f)

    // Project 8 compass cardinal rays along the horizon (up = 0)
    val dirs = arrayOf("U" to 0.0, "TL" to 45.0, "T" to 90.0, "TG" to 135.0, "S" to 180.0, "BD" to 225.0, "B" to 270.0, "BL" to 315.0)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(175, 148, 163, 184)
        textSize = 26f
        isFakeBoldText = true
        textAlign = android.graphics.Paint.Align.CENTER
    }
    for ((tag, deg) in dirs) {
        val rad = Math.toRadians(deg)
        val e = sin(rad) * 100.0
        val n = cos(rad) * 100.0
        val dx = R[0] * e + R[3] * n
        val dy = R[1] * e + R[4] * n
        val dz = R[2] * e + R[5] * n
        val forward = -dz
        if (forward <= 1.0) continue
        val ndcX = (dx / forward) / tanHalfH
        val ndcY = (dy / forward) / tanHalfV
        if (abs(ndcX) <= 0.95 && abs(ndcY) <= 0.95) {
            val sx = (w * (0.5 + 0.5 * ndcX)).toFloat()
            val sy = (h * (0.5 - 0.5 * ndcY)).toFloat()
            drawLine(Color.White.copy(alpha = 0.25f), Offset(sx, sy - 8f), Offset(sx, sy + 8f), strokeWidth = 2f)
            drawContext.canvas.nativeCanvas.drawText(tag, sx, sy - 12f, paint)
        }
    }
}

/**
 * Full-screen native Camera2 live back-camera preview wrapped cleanly for Jetpack Compose.
 * Automatically computes real horizontal/vertical FOV and handles aspect-ratio & display rotation.
 */
@SuppressLint("MissingPermission")
@Composable
private fun ArCamera2Preview(
    modifier: Modifier,
    onFovMeasured: (Float, Float) -> Unit
) {
    val context = LocalContext.current
    val cameraHolder = remember { ArCamera2Holder(context.applicationContext, onFovMeasured) }

    DisposableEffect(Unit) {
        onDispose {
            cameraHolder.release()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        cameraHolder.openCamera(this@apply, surface, width, height)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                        cameraHolder.configureTransform(this@apply, width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        cameraHolder.release()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        }
    )
}

private class ArCamera2Holder(
    private val appContext: Context,
    private val onFovMeasured: (Float, Float) -> Unit
) {
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSize: Size = Size(1280, 720)
    private var sensorOrientation: Int = 90

    @SuppressLint("MissingPermission")
    fun openCamera(textureView: TextureView, surfaceTexture: SurfaceTexture, viewW: Int, viewH: Int) {
        release()
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val backCameraId = try {
            manager.cameraIdList.firstOrNull { id ->
                val chars = manager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull()
        } catch (_: Throwable) {
            null
        } ?: return

        try {
            val chars = manager.getCameraCharacteristics(backCameraId)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

            // Compute actual hardware FOV from focal length & physical sensor dimensions
            val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            if (focals != null && focals.isNotEmpty() && sensorSize != null && focals[0] > 0.1f) {
                val f = focals[0].toDouble()
                val hFov = Math.toDegrees(2.0 * atan(sensorSize.width.toDouble() / (2.0 * f))).toFloat().coerceIn(40f, 95f)
                val vFov = Math.toDegrees(2.0 * atan(sensorSize.height.toDouble() / (2.0 * f))).toFloat().coerceIn(30f, 80f)
                onFovMeasured(hFov, vFov)
            }

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val choices = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            previewSize = choices
                .filter { it.width <= 1920 && it.height <= 1080 }
                .maxByOrNull { it.width * it.height }
                ?: choices.firstOrNull()
                ?: Size(1280, 720)

            configureTransform(textureView, viewW, viewH)

            val thread = HandlerThread("AMMArCameraThread").also { it.start() }
            bgThread = thread
            val handler = Handler(thread.looper)
            bgHandler = handler

            manager.openCamera(
                backCameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        startPreviewSession(camera, surfaceTexture)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                    }
                },
                handler
            )
        } catch (_: Throwable) {
            release()
        }
    }

    private fun startPreviewSession(camera: CameraDevice, surfaceTexture: SurfaceTexture) {
        try {
            surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
            val surface = Surface(surfaceTexture)
            val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraDevice == null) return
                        captureSession = session
                        try {
                            session.setRepeatingRequest(reqBuilder.build(), null, bgHandler)
                        } catch (_: Throwable) {
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) = Unit
                },
                bgHandler
            )
        } catch (_: Throwable) {
        }
    }

    fun configureTransform(textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        if (viewWidth == 0 || viewHeight == 0) return
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val rotation = try {
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        val bufferRect = RectF(0f, 0f, previewSize.height.toFloat(), previewSize.width.toFloat())
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()

        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = max(
                viewHeight.toFloat() / previewSize.height.toFloat(),
                viewWidth.toFloat() / previewSize.width.toFloat()
            )
            matrix.postScale(scale, scale, centerX, centerY)
            matrix.postRotate((90 * (rotation - 2)).toFloat(), centerX, centerY)
        } else {
            val previewAspect = previewSize.height.toFloat() / previewSize.width.toFloat()
            val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
            val scaleX: Float
            val scaleY: Float
            if (viewAspect > previewAspect) {
                scaleX = 1f
                scaleY = viewAspect / previewAspect
            } else {
                scaleX = previewAspect / viewAspect
                scaleY = 1f
            }
            matrix.setScale(scaleX, scaleY, centerX, centerY)
            if (rotation == Surface.ROTATION_180) {
                matrix.postRotate(180f, centerX, centerY)
            }
        }
        textureView.post { textureView.setTransform(matrix) }
    }

    fun release() {
        try {
            captureSession?.close()
        } catch (_: Throwable) {
        }
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Throwable) {
        }
        cameraDevice = null
        try {
            bgThread?.quitSafely()
        } catch (_: Throwable) {
        }
        bgThread = null
        bgHandler = null
    }
}

private fun formatArSubtitle(distM: Double, brgDeg: Double, dElevM: Double?): String {
    val distStr = if (distM < 1.0) {
        String.format(Locale.US, "%.0f cm", distM * 100.0)
    } else {
        GeoMath.formatDistance(distM)
    }
    val elevPart = dElevM?.let { String.format(Locale.US, " • ΔRL %+.1fm", it) }.orEmpty()
    return String.format(Locale.US, "%s • Az %.0f°%s", distStr, brgDeg, elevPart)
}

private fun parseHexColorInt(hex: String, fallback: Int): Int {
    return try {
        android.graphics.Color.parseColor(hex)
    } catch (_: Throwable) {
        fallback
    }
}

/** Gram-Schmidt orthonormalization on a 3x3 row-major matrix so smoothed rotation stays rigid. */
private fun orthonormalize3x3(m: FloatArray) {
    // Column 0
    var x0 = m[0]; var y0 = m[3]; var z0 = m[6]
    val n0 = sqrt((x0 * x0 + y0 * y0 + z0 * z0).toDouble()).toFloat().coerceAtLeast(1e-6f)
    x0 /= n0; y0 /= n0; z0 /= n0

    // Column 1 orthogonalized against col 0
    var x1 = m[1]; var y1 = m[4]; var z1 = m[7]
    val dot01 = x0 * x1 + y0 * y1 + z0 * z1
    x1 -= dot01 * x0; y1 -= dot01 * y0; z1 -= dot01 * z0
    val n1 = sqrt((x1 * x1 + y1 * y1 + z1 * z1).toDouble()).toFloat().coerceAtLeast(1e-6f)
    x1 /= n1; y1 /= n1; z1 /= n1

    // Column 2 = col0 x col1
    val x2 = y0 * z1 - z0 * y1
    val y2 = z0 * x1 - x0 * z1
    val z2 = x0 * y1 - y0 * x1

    m[0] = x0; m[3] = y0; m[6] = z0
    m[1] = x1; m[4] = y1; m[7] = z1
    m[2] = x2; m[5] = y2; m[8] = z2
}

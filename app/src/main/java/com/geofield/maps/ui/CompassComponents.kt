package com.geofield.maps.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import com.geofield.maps.location.CompassState
import com.geofield.maps.location.RtkTiltData
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Theme selector dialog allowing manual Light/Dark OR Automatic System follow.
 */
@Composable
fun ThemeModePickerDialog(
    currentMode: AppThemeMode,
    onSelect: (AppThemeMode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tema Tampilan", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val options = listOf(
                    Triple(
                        AppThemeMode.SYSTEM,
                        "Otomatis (Ikuti Sistem)",
                        "Mengikuti pengaturan mode terang/gelap HP"
                    ),
                    Triple(
                        AppThemeMode.LIGHT,
                        "Mode Terang (Manual)",
                        "Tampilan cerah untuk siang hari"
                    ),
                    Triple(
                        AppThemeMode.DARK,
                        "Mode Gelap (Manual)",
                        "Tampilan gelap anti-silau untuk malam hari"
                    )
                )
                options.forEach { (mode, title, subtitle) ->
                    val selected = mode == currentMode
                    val icon = when (mode) {
                        AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                        AppThemeMode.LIGHT -> Icons.Default.LightMode
                        AppThemeMode.DARK -> Icons.Default.DarkMode
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelect(mode)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selected, onClick = {
                                onSelect(mode)
                                onDismiss()
                            })
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

/**
 * Floating interactive live compass pill on the Map Viewer screen.
 */
@Composable
fun CompassBadgeOverlay(
    compass: CompassState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val az = compass.azimuthDeg ?: 0f
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xE60F172A),
        shadowElevation = 5.dp,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(start = 7.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(24.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val r = size.minDimension * 0.44f
                    drawCircle(
                        color = if (compass.needsCalibration) Color(0xFFF59E0B) else Color(0xFF475569),
                        radius = r,
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                    // Rotate needle to point to Magnetic North relative to phone top
                    rotate(-az, pivot = Offset(cx, cy)) {
                        val northPath = Path().apply {
                            moveTo(cx, cy - r * 0.85f)
                            lineTo(cx - 3.5f, cy)
                            lineTo(cx + 3.5f, cy)
                            close()
                        }
                        val southPath = Path().apply {
                            moveTo(cx, cy + r * 0.85f)
                            lineTo(cx - 3.5f, cy)
                            lineTo(cx + 3.5f, cy)
                            close()
                        }
                        drawPath(northPath, color = Color(0xFFEF4444))
                        drawPath(southPath, color = Color(0xFFE2E8F0))
                    }
                    drawCircle(color = Color.White, radius = 2.dp.toPx(), center = Offset(cx, cy))
                }
            }
            Column {
                Text(
                    text = compass.azimuthDeg?.let {
                        String.format(Locale.US, "%03d° %s", it.toInt() % 360, compass.cardinal)
                    } ?: "---°",
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
                if (compass.needsCalibration) {
                    Text(
                        text = "Kalibrasi!",
                        color = Color(0xFFFBBF24),
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp
                    )
                }
            }
        }
    }
}

/**
 * Proactive calibration notification banner when compass accuracy drops.
 */
@Composable
fun CompassCalibrationBanner(
    onCalibrateClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xF078350F),
        shadowElevation = 4.dp,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onCalibrateClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = Color(0xFFFDE047),
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Kompas HP perlu dikalibrasi",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Ketuk untuk panduan kalibrasi putar angka 8",
                    color = Color(0xFFFEF3C7),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Tutup", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Full Live Compass + Animated Figure-8 (∞) Phone Calibration Dialog.
 */
@Composable
fun CompassAndCalibrationDialog(
    compass: CompassState,
    onDismiss: () -> Unit
) {
    val az = compass.azimuthDeg ?: 0f

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Kompas & Kalibrasi", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Live rotating compass dial
                Box(
                    modifier = Modifier.size(156.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(156.dp)) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val r = size.minDimension * 0.45f

                        drawCircle(color = Color(0xFF0F172A), radius = r)
                        drawCircle(
                            color = if (compass.needsCalibration) Color(0xFFF59E0B) else Color(0xFF10B981),
                            radius = r,
                            style = Stroke(width = 3.dp.toPx())
                        )

                        // Rotating dial ticks
                        rotate(-az, pivot = Offset(cx, cy)) {
                            for (deg in 0 until 360 step 15) {
                                val rad = Math.toRadians(deg.toDouble() - 90.0)
                                val isMajor = deg % 90 == 0
                                val inner = r * if (isMajor) 0.78f else 0.87f
                                val outer = r * 0.95f
                                drawLine(
                                    color = if (deg == 0) Color(0xFFEF4444) else Color(0xFF94A3B8),
                                    start = Offset(cx + cos(rad).toFloat() * inner, cy + sin(rad).toFloat() * inner),
                                    end = Offset(cx + cos(rad).toFloat() * outer, cy + sin(rad).toFloat() * outer),
                                    strokeWidth = if (isMajor) 2.5.dp.toPx() else 1.2.dp.toPx()
                                )
                            }
                            // North pointer needle
                            val nPath = Path().apply {
                                moveTo(cx, cy - r * 0.68f)
                                lineTo(cx - 10f, cy)
                                lineTo(cx + 10f, cy)
                                close()
                            }
                            val sPath = Path().apply {
                                moveTo(cx, cy + r * 0.68f)
                                lineTo(cx - 10f, cy)
                                lineTo(cx + 10f, cy)
                                close()
                            }
                            drawPath(nPath, Color(0xFFEF4444))
                            drawPath(sPath, Color(0xFFCBD5E1))
                        }
                        drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(cx, cy))
                    }
                    // Fixed top heading lubber tick
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 2.dp)
                            .size(width = 4.dp, height = 12.dp)
                            .background(Color(0xFF38BDF8), RoundedCornerShape(2.dp))
                    )
                }

                // Big digital heading + status
                Text(
                    text = compass.azimuthDeg?.let {
                        String.format(Locale.US, "%03d° %s", it.toInt() % 360, compass.cardinal)
                    } ?: "Menunggu Sensor...",
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (compass.needsCalibration) Color(0x33F59E0B) else Color(0x2A10B981)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (compass.needsCalibration) Icons.Default.Warning else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (compass.needsCalibration) Color(0xFFF59E0B) else Color(0xFF10B981),
                            modifier = Modifier.size(16.dp)
                        )
                        val meta = buildString {
                            append("Akurasi: ${compass.accuracyLabel}")
                            compass.fieldStrengthUt?.let { append(String.format(Locale.US, " • %.0f µT", it)) }
                        }
                        Text(meta, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Animated Figure-8 Phone Calibration Guide
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF0B1320),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Kalibrasi Putar Angka 8 (∞)",
                            color = Color(0xFF7DD3FC),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        FigureEightCalibrationAnimation(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(112.dp)
                        )
                        Text(
                            text = "Gerakkan HP membentuk pola angka 8 (∞) secara perlahan sambil memutar pergelangan tangan hingga akurasi menjadi Tinggi.",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Selesai") }
        }
    )
}

/**
 * Smooth glowing Lissajous figure-8 (∞) track with a 3D-tilting smartphone icon tracing the loop.
 */
@Composable
fun FigureEightCalibrationAnimation(modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "figure8")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val ampX = size.width * 0.36f
        val ampY = size.height * 0.34f

        // Full base ∞ infinity path
        val fullPath = Path()
        val steps = 96
        for (i in 0..steps) {
            val t = (i.toFloat() / steps) * (2.0 * PI).toFloat()
            val x = cx + ampX * sin(t)
            val y = cy + ampY * sin(2f * t)
            if (i == 0) fullPath.moveTo(x, y) else fullPath.lineTo(x, y)
        }
        drawPath(
            path = fullPath,
            color = Color(0xFF334155),
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
        )

        // Glowing trailing comet behind the phone
        val trailCount = 26
        for (i in 0 until trailCount) {
            val frac = i.toFloat() / trailCount
            val t = phase - frac * 1.35f
            val x = cx + ampX * sin(t)
            val y = cy + ampY * sin(2f * t)
            val alpha = (1f - frac) * 0.85f
            drawCircle(
                color = Color(0xFF34D399).copy(alpha = alpha),
                radius = (5.5f - frac * 3.5f).dp.toPx(),
                center = Offset(x, y)
            )
        }

        // Current phone position & tangent tilt along figure-8
        val px = cx + ampX * sin(phase)
        val py = cy + ampY * sin(2f * phase)
        val dx = ampX * cos(phase)
        val dy = 2f * ampY * cos(2f * phase)
        val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() * 0.45f

        // 3D tilt illusion (width foreshortening as wrist twists)
        val tiltFactor = 0.62f + 0.38f * kotlin.math.abs(cos(phase))
        val phoneW = 24.dp.toPx() * tiltFactor
        val phoneH = 40.dp.toPx()

        rotate(degrees = angleDeg, pivot = Offset(px, py)) {
            // Soft emerald glow under phone
            drawCircle(
                color = Color(0xFF10B981).copy(alpha = 0.25f),
                radius = 24.dp.toPx(),
                center = Offset(px, py)
            )
            // Phone body
            drawRoundRect(
                color = Color(0xFF1E293B),
                topLeft = Offset(px - phoneW / 2f, py - phoneH / 2f),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            )
            drawRoundRect(
                color = Color(0xFF38BDF8),
                topLeft = Offset(px - phoneW / 2f, py - phoneH / 2f),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                style = Stroke(width = 2.dp.toPx())
            )
            // Inner screen
            drawRoundRect(
                color = Color(0xFF0F5132),
                topLeft = Offset(px - phoneW * 0.36f, py - phoneH * 0.34f),
                size = Size(phoneW * 0.72f, phoneH * 0.64f),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
            // Tiny compass dot inside phone screen
            drawCircle(
                color = Color(0xFFFDE047),
                radius = 2.5.dp.toPx(),
                center = Offset(px, py - phoneH * 0.04f)
            )
        }
    }
}

/**
 * Location source selector allowing user to pick between:
 * 1. Smartphone internal GPS + Barometer
 * 2. External RTK GNSS via Android Mock Location (uses RTK coordinates & RTK elevation directly)
 */
@Composable
fun LocationSourcePickerDialog(
    currentMode: com.geofield.maps.location.LocationSourceMode,
    isReceivingExternalMock: Boolean,
    onSelectMode: (com.geofield.maps.location.LocationSourceMode) -> Unit,
    onOpenDeveloperSettings: () -> Unit,
    onOpenNtripSetup: () -> Unit = {},
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sumber Lokasi", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val options = listOf(
                    Triple(
                        com.geofield.maps.location.LocationSourceMode.PHONE_GPS,
                        "GPS HP",
                        "GPS & barometer perangkat"
                    ),
                    Triple(
                        com.geofield.maps.location.LocationSourceMode.EXTERNAL_RTK_MOCK,
                        "RTK Eksternal (Mock)",
                        "Via Mock Location"
                    ),
                    Triple(
                        com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT,
                        "Klien RTK Stonex",
                        "Bluetooth / TCP + NTRIP"
                    )
                )

                options.forEach { (mode, title, subtitle) ->
                    val selected = mode == currentMode
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectMode(mode)
                                onDismiss()
                                if (mode == com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT) {
                                    onOpenNtripSetup()
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selected, onClick = {
                                onSelectMode(mode)
                                onDismiss()
                                if (mode == com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT) {
                                    onOpenNtripSetup()
                                }
                            })
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                if (currentMode == com.geofield.maps.location.LocationSourceMode.EXTERNAL_NTRIP_BT) {
                    Button(
                        onClick = {
                            onDismiss()
                            onOpenNtripSetup()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Konfigurasi NTRIP & Rover Bluetooth/TCP")
                    }
                }

                if (currentMode == com.geofield.maps.location.LocationSourceMode.EXTERNAL_RTK_MOCK) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isReceivingExternalMock) Color(0x2810B981) else Color(0x28F59E0B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (isReceivingExternalMock) {
                                    "✓ Sinyal Mock Location RTK GNSS aktif"
                                } else {
                                    "Menunggu data Mock Location dari aplikasi RTK GNSS"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isReceivingExternalMock) Color(0xFF10B981) else Color(0xFFD97706)
                            )
                            Text(
                                text = "Pastikan Mode Pengembang aktif dan pilih aplikasi RTK Anda di menu \"Pilih aplikasi lokasi tiruan (Mock Location)\".",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    onDismiss()
                                    onOpenDeveloperSettings()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Buka Pengaturan Mock Location")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

/**
 * Electronic Bullseye Level / Nivo Bulat (Blue-Eye) for RTK GNSS pole leveling.
 * Displays live tilt angle from RTK GNSS IMU ($KSXT/$PASHR/$PSTMTILT/$STXTILT) when available,
 * and seamlessly falls back to smartphone gravity/accelerometer sensor with tap-to-zero calibration.
 */
@Composable
fun RtkNivoBulatWidget(
    rtkTilt: RtkTiltData?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var phoneRoll by remember { mutableFloatStateOf(0f) }
    var phonePitch by remember { mutableFloatStateOf(0f) }
    var zeroRollOffset by remember { mutableFloatStateOf(0f) }
    var zeroPitchOffset by remember { mutableFloatStateOf(0f) }
    var compact by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val sm = runCatching { context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }.getOrNull()
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3) return
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                val roll = (atan2(gx.toDouble(), gz.toDouble()) * 180.0 / PI).toFloat().coerceIn(-45f, 45f)
                val pitch = (atan2(gy.toDouble(), hypot(gx.toDouble(), gz.toDouble())) * 180.0 / PI).toFloat().coerceIn(-45f, 45f)
                phoneRoll = phoneRoll * 0.72f + roll * 0.28f
                phonePitch = phonePitch * 0.72f + pitch * 0.28f
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) {
            runCatching { sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }
        }
        onDispose {
            runCatching { sm?.unregisterListener(listener) }
        }
    }

    val useRtkImu = rtkTilt != null && rtkTilt.isFromRtkImu && (System.currentTimeMillis() - rtkTilt.timestampMs < 6000L)
    val rollDeg = if (useRtkImu) rtkTilt!!.rollDeg else (phoneRoll - zeroRollOffset)
    val pitchDeg = if (useRtkImu) rtkTilt!!.pitchDeg else (phonePitch - zeroPitchOffset)
    val totalTilt = if (useRtkImu) rtkTilt!!.tiltDeg else hypot(rollDeg.toDouble(), pitchDeg.toDouble()).toFloat()

    val levelColor = when {
        totalTilt <= 1.5f -> Color(0xFF22C55E) // Green = Level!
        totalTilt <= 5.0f -> Color(0xFFF59E0B) // Amber = Slight tilt
        else -> Color(0xFFEF4444)              // Red = Tilted!
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xE60B1220),
        shadowElevation = 6.dp,
        modifier = modifier.clickable { compact = !compact }
    ) {
        if (compact) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(levelColor)
                )
                Text(
                    text = String.format(Locale.US, "Nivo %.1f°", totalTilt),
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            }
        } else {
            Column(
                modifier = Modifier.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (useRtkImu) "NIVO RTK IMU" else "NIVO RTK",
                    color = if (useRtkImu) Color(0xFF34D399) else Color(0xFF38BDF8),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 9.sp
                )

                Canvas(modifier = Modifier.size(66.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val maxR = size.minDimension / 2f - 2f

                    // Fluid chamber background
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF1E3A5F), Color(0xFF0A192F)),
                            center = Offset(cx, cy),
                            radius = maxR
                        ),
                        radius = maxR,
                        center = Offset(cx, cy)
                    )
                    // Outer bezel
                    drawCircle(color = Color(0xFF64748B), radius = maxR, center = Offset(cx, cy), style = Stroke(width = 2.2f))
                    // 5° ring
                    drawCircle(color = Color(0x55FFFFFF), radius = maxR * 0.62f, center = Offset(cx, cy), style = Stroke(width = 1.1f))
                    // 1.5° level bullseye target ring
                    drawCircle(color = levelColor.copy(alpha = 0.85f), radius = maxR * 0.28f, center = Offset(cx, cy), style = Stroke(width = 1.6f))

                    // Crosshair lines
                    drawLine(Color(0x44FFFFFF), Offset(cx - maxR, cy), Offset(cx + maxR, cy), strokeWidth = 1f)
                    drawLine(Color(0x44FFFFFF), Offset(cx, cy - maxR), Offset(cx, cy + maxR), strokeWidth = 1f)

                    // Bubble position (clamped to 12° full-scale radius)
                    val maxDeg = 12f
                    val dxNorm = (rollDeg / maxDeg).coerceIn(-1f, 1f)
                    val dyNorm = (-pitchDeg / maxDeg).coerceIn(-1f, 1f)
                    val mag = hypot(dxNorm.toDouble(), dyNorm.toDouble()).toFloat()
                    val clampedScale = if (mag > 1f) 1f / mag else 1f
                    val bubbleTravel = maxR * 0.72f
                    val bx = cx + dxNorm * clampedScale * bubbleTravel
                    val by = cy + dyNorm * clampedScale * bubbleTravel
                    val bubbleR = maxR * 0.22f

                    // Glowing blue-eye bubble
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White, levelColor, levelColor.copy(alpha = 0.75f)),
                            center = Offset(bx - bubbleR * 0.25f, by - bubbleR * 0.25f),
                            radius = bubbleR * 1.25f
                        ),
                        radius = bubbleR,
                        center = Offset(bx, by)
                    )
                    drawCircle(color = Color.White.copy(alpha = 0.85f), radius = bubbleR, center = Offset(bx, by), style = Stroke(width = 1.2f))
                }

                Text(
                    text = String.format(Locale.US, "%.1f° %s", totalTilt, if (totalTilt <= 1.5f) "✓" else ""),
                    color = levelColor,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp
                )
                if (!useRtkImu) {
                    Text(
                        text = "Set Nol",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x22FFFFFF))
                            .clickable {
                                zeroRollOffset = phoneRoll
                                zeroPitchOffset = phonePitch
                            }
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}


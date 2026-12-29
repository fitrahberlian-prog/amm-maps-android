package com.geofield.maps.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.geopdf.StakeoutTarget
import com.geofield.maps.location.GpsLocationState
import com.geofield.maps.location.RtkFixQuality
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unified Indonesian TTS + Vibration coach for:
 * 1) Stakeout voice guidance
 * 2) Repeating Unsafe Radius warning ("Anda berada di zona tidak aman") + long vibration
 * 3) RTK Fix/Float/Single status voice announcer
 */
class StakeoutVoiceCoach(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var lastSpokenMs = 0L
    private var lastSpokenDist = Double.MAX_VALUE
    private var lastVibratedMs = 0L

    init {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = tts?.setLanguage(Locale("id", "ID"))
                    isReady = (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED)
                    if (!isReady) {
                        tts?.setLanguage(Locale.US)
                        isReady = true
                    }
                    tts?.setSpeechRate(1.03f)
                }
            }
        }
    }

    fun speakUnsafeRadiusAlert() {
        triggerPanicVibrationBurst()
        if (!isReady) return
        runCatching {
            tts?.speak(
                "Anda berada di zona tidak aman",
                TextToSpeech.QUEUE_FLUSH,
                null,
                "amm_unsafe_radius"
            )
        }
    }

    /** Rapid-fire urgent panic vibration burst for Unsafe Radius warnings. */
    fun triggerPanicVibrationBurst() {
        runCatching {
            val vib = getVibrator() ?: return
            val timings = longArrayOf(0L, 260L, 65L, 260L, 65L, 380L)
            val amps = intArrayOf(0, 255, 0, 255, 0, 255)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(timings, -1)
            }
        }
    }

    fun speakRtkStatus(quality: RtkFixQuality) {
        if (!isReady) return
        runCatching {
            tts?.speak(
                quality.spokenIndonesian,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "amm_rtk_status"
            )
        }
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
        runCatching { getVibrator()?.cancel() }
    }

    fun stopAllAlerts() {
        stopSpeaking()
    }

    fun updateGuidance(
        enabled: Boolean,
        target: StakeoutTarget?,
        gps: GpsLocationState,
        headingDeg: Float?
    ) {
        if (!enabled || target == null || !gps.hasFix) return
        val lat = gps.latitude ?: return
        val lon = gps.longitude ?: return
        val userGeo = GeoPoint(lat, lon, gps.altitude)
        val dist = GeoMath.distanceMeters(userGeo, target.geoPoint)
        val bearing = GeoMath.bearingDegrees(userGeo, target.geoPoint)

        val now = System.currentTimeMillis()
        if (dist < 3.0) {
            val interval = when {
                dist < 0.25 -> 600L
                dist < 1.0 -> 1100L
                else -> 2200L
            }
            if (now - lastVibratedMs >= interval) {
                lastVibratedMs = now
                pulseVibrate(if (dist < 0.25) 220L else 85L)
            }
        }

        if (!isReady) return
        val distDelta = abs(lastSpokenDist - dist)
        val minWait = if (dist < 2.0) 4500L else 7000L
        if (now - lastSpokenMs < minWait && distDelta < 3.0) return

        lastSpokenMs = now
        lastSpokenDist = dist

        val speech = if (dist < 0.20) {
            "Tiba di target ${target.label}"
        } else if (headingDeg != null) {
            val rel = (bearing - headingDeg + 540.0) % 360.0 - 180.0
            val rad = Math.toRadians(rel)
            val fwd = dist * cos(rad)
            val right = dist * sin(rad)
            val fwdStr = formatSpokenDist(abs(fwd))
            val sideStr = formatSpokenDist(abs(right))
            val fwdDir = if (fwd >= 0) "Maju" else "Mundur"
            val sideDir = if (right >= 0) "kanan" else "kiri"
            when {
                abs(right) < 0.15 -> "$fwdDir $fwdStr"
                abs(fwd) < 0.15 -> "Geser $sideDir $sideStr"
                else -> "$fwdDir $fwdStr, geser $sideDir $sideStr"
            }
        } else {
            val cardinal = cardinalIndonesian(bearing)
            "Jarak ${formatSpokenDist(dist)} ke arah $cardinal"
        }

        runCatching {
            tts?.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "amm_stakeout")
        }
    }

    private fun formatSpokenDist(m: Double): String {
        return if (m < 1.0) {
            "${(m * 100.0).toInt()} sentimeter"
        } else {
            String.format(Locale("id", "ID"), "%.1f meter", m)
        }
    }

    private fun cardinalIndonesian(deg: Double): String {
        val norm = ((deg % 360.0) + 360.0) % 360.0
        return when {
            norm < 22.5 || norm >= 337.5 -> "Utara"
            norm < 67.5 -> "Timur Laut"
            norm < 112.5 -> "Timur"
            norm < 157.5 -> "Tenggara"
            norm < 202.5 -> "Selatan"
            norm < 247.5 -> "Barat Daya"
            norm < 292.5 -> "Barat"
            else -> "Barat Laut"
        }
    }

    fun longAlertVibrate() {
        runCatching {
            val vibrator = getVibrator() ?: return
            val pattern = longArrayOf(0, 850, 220, 850)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        }
    }

    private fun pulseVibrate(ms: Long) {
        runCatching {
            val vibrator = getVibrator() ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(ms)
            }
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
    }
}

/**
 * Realtime Sensor-Fused Bullseye Radar HUD for Stakeout.
 * Rotates smoothly at 50Hz using Gyroscope + Magnetometer + Accelerometer (Rotation Vector)
 * so top of radar always aligns with phone heading ("DEPAN"), giving live Forward/Side & N/E/Z guidance.
 */
@Composable
fun StakeoutBullseyeCard(
    target: StakeoutTarget,
    gps: GpsLocationState,
    headingDeg: Float?,
    voiceEnabled: Boolean,
    onToggleVoice: () -> Unit,
    onCloseBullseye: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lat = gps.latitude
    val lon = gps.longitude
    val userUtm = if (lat != null && lon != null) {
        ProjectionMath.wgs84ToUtm(lat, lon, target.utmZone.zone, target.utmZone.isSouthern)
    } else null
    val tgtUtm = ProjectionMath.wgs84ToUtm(
        target.geoPoint.latitude,
        target.geoPoint.longitude,
        target.utmZone.zone,
        target.utmZone.isSouthern
    )
    val dE = if (userUtm != null) tgtUtm.easting - userUtm.easting else 0.0
    val dN = if (userUtm != null) tgtUtm.northing - userUtm.northing else 0.0
    val distM = sqrt(dE * dE + dN * dN)
    val dZ = if (gps.altitude != null && target.geoPoint.altitude != null) {
        target.geoPoint.altitude - gps.altitude
    } else null

    // Live device heading from Gyroscope + Magnetometer Rotation Vector (fallback to GPS bearing)
    val liveHeading = headingDeg?.toDouble() ?: gps.bearing?.toDouble() ?: 0.0
    val hasSensorHeading = headingDeg != null

    // Compute target position in phone-heading-up coordinates (Right = +X, Forward = +Y)
    val bearingToTargetRad = atan2(dE, dN)
    val relRad = bearingToTargetRad - Math.toRadians(liveHeading)
    val forwardM = distM * cos(relRad)
    val rightM = distM * sin(relRad)

    val onTarget = distM <= 0.15
    val scaleMaxMeters = when {
        distM <= 0.5 -> 0.5
        distM <= 2.0 -> 2.0
        distM <= 5.0 -> 5.0
        distM <= 15.0 -> 15.0
        else -> 50.0
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xF209111E),
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "BULLSEYE • ${target.label}",
                        color = if (onTarget) Color(0xFF4ADE80) else Color(0xFFFB923C),
                        fontWeight = FontWeight.ExtraBold,
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = if (onTarget) {
                            "TEPAT DI TARGET (< 15 cm)"
                        } else {
                            "Hadap ${liveHeading.toInt()}° • Skala ±${String.format(Locale.US, "%.1f m", scaleMaxMeters)}"
                        },
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Row {
                    IconButton(onClick = onToggleVoice) {
                        Icon(
                            imageVector = if (voiceEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                            contentDescription = "Suara",
                            tint = if (voiceEnabled) Color(0xFF4ADE80) else Color(0xFF64748B)
                        )
                    }
                    IconButton(onClick = onCloseBullseye) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup", tint = Color.White)
                    }
                }
            }

            // Realtime Rotating Bullseye Radar Canvas (Heading-Up with Sensor Fusion!)
            Canvas(modifier = Modifier.size(174.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val rMax = size.minDimension / 2f - 14f

                // Forward sight cone (fixed at top = where phone is pointing)
                val cone = Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(c.x - rMax * 0.34f, c.y - rMax)
                    lineTo(c.x + rMax * 0.34f, c.y - rMax)
                    close()
                }
                drawPath(cone, color = Color(0x2238BDF8))

                // Concentric rings
                listOf(1.0f, 0.66f, 0.33f, 0.12f).forEachIndexed { idx, frac ->
                    drawCircle(
                        color = if (idx == 3 && onTarget) Color(0xFF22C55E) else Color(0xFF334155),
                        radius = rMax * frac,
                        center = c,
                        style = Stroke(width = if (idx == 3) 3f else 1.5f)
                    )
                }

                // Rotating North-East-South-West compass ring synced to Gyro + Magnetometer
                rotate(degrees = -liveHeading.toFloat(), pivot = c) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    drawLine(Color(0xFF475569), Offset(c.x, c.y - rMax), Offset(c.x, c.y + rMax), strokeWidth = 1.4f, pathEffect = dash)
                    drawLine(Color(0xFF475569), Offset(c.x - rMax, c.y), Offset(c.x + rMax, c.y), strokeWidth = 1.4f, pathEffect = dash)

                    // Red North pointer triangle on outer ring
                    val nTri = Path().apply {
                        moveTo(c.x, c.y - rMax - 9f)
                        lineTo(c.x - 6f, c.y - rMax + 2f)
                        lineTo(c.x + 6f, c.y - rMax + 2f)
                        close()
                    }
                    drawPath(nTri, color = Color(0xFFEF4444))
                }

                // Cardinal label "U" at rotating north position
                val northRad = Math.toRadians(-liveHeading)
                val nxLbl = c.x + (rMax + 8f) * sin(northRad).toFloat()
                val nyLbl = c.y - (rMax + 8f) * cos(northRad).toFloat()
                drawContext.canvas.nativeCanvas.drawText(
                    "U",
                    nxLbl - 8f,
                    nyLbl + 7f,
                    android.graphics.Paint().apply {
                        color = android.graphics.Color.rgb(248, 113, 113)
                        textSize = 24f
                        isFakeBoldText = true
                        isAntiAlias = true
                    }
                )

                // User device at center with live forward arrow
                drawCircle(color = Color(0xFF38BDF8), radius = 8f, center = c)
                drawCircle(color = Color.White, radius = 3.5f, center = c)

                // Target dot positioned dynamically relative to live phone heading!
                if (userUtm != null) {
                    val tx = (rightM / scaleMaxMeters).coerceIn(-1.0, 1.0).toFloat()
                    val ty = (-forwardM / scaleMaxMeters).coerceIn(-1.0, 1.0).toFloat()
                    val tPos = Offset(c.x + tx * rMax, c.y + ty * rMax)
                    drawLine(
                        color = if (onTarget) Color(0xFF4ADE80) else Color(0xFFF97316),
                        start = c,
                        end = tPos,
                        strokeWidth = 3.2f
                    )
                    drawCircle(
                        color = if (onTarget) Color(0xFF4ADE80) else Color(0xFFF97316),
                        radius = 10f,
                        center = tPos
                    )
                    drawCircle(color = Color.White, radius = 4f, center = tPos)
                }
            }

            // Live Sensor-Oriented Readout (Maju/Mundur + Kanan/Kiri + Cut/Fill)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                DeltaMetricChip(
                    label = if (hasSensorHeading) {
                        if (forwardM >= 0) "MAJU" else "MUNDUR"
                    } else {
                        if (dN >= 0) "UTARA" else "SELATAN"
                    },
                    value = formatCmOrM(abs(if (hasSensorHeading) forwardM else dN)),
                    color = Color(0xFF38BDF8)
                )
                DeltaMetricChip(
                    label = if (hasSensorHeading) {
                        if (rightM >= 0) "KANAN" else "KIRI"
                    } else {
                        if (dE >= 0) "TIMUR" else "BARAT"
                    },
                    value = formatCmOrM(abs(if (hasSensorHeading) rightM else dE)),
                    color = Color(0xFFFBBF24)
                )
                DeltaMetricChip(
                    label = when {
                        dZ == null -> "CUT / FILL"
                        dZ >= 0 -> "FILL (+Z)"
                        else -> "CUT (-Z)"
                    },
                    value = dZ?.let { formatCmOrM(abs(it)) } ?: "—",
                    color = when {
                        dZ == null -> Color(0xFF94A3B8)
                        dZ >= 0 -> Color(0xFF4ADE80)
                        else -> Color(0xFFF87171)
                    }
                )
            }
        }
    }
}

@Composable
private fun DeltaMetricChip(label: String, value: String, color: Color) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .background(Color(0xFF1E293B), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall)
        Text(value, color = color, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleSmall)
    }
}

private fun formatCmOrM(meters: Double): String {
    return if (meters < 1.0) {
        String.format(Locale.US, "%.0f cm", meters * 100.0)
    } else {
        String.format(Locale.US, "%.2f m", meters)
    }
}

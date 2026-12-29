package com.geofield.maps.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.geopdf.StakeoutTarget
import com.geofield.maps.location.GpsLocationState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Indonesian Text-To-Speech voice guidance + tactile vibration coach for RTK/GPS Stakeout.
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
                    tts?.setSpeechRate(1.05f)
                }
            }
        }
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
        // Haptic pulse when approaching within 3m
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
            "Tiba di titik target ${target.label}, akurasi kurang dari dua puluh sentimeter."
        } else if (headingDeg != null) {
            var rel = (bearing - headingDeg + 540.0) % 360.0 - 180.0
            val rad = Math.toRadians(rel)
            val fwd = dist * cos(rad)
            val right = dist * sin(rad)
            val fwdStr = formatSpokenDist(abs(fwd))
            val sideStr = formatSpokenDist(abs(right))
            val fwdDir = if (fwd >= 0) "Maju" else "Mundur"
            val sideDir = if (right >= 0) "kanan" else "kiri"
            if (abs(right) < 0.15) {
                "$fwdDir $fwdStr"
            } else if (abs(fwd) < 0.15) {
                "Geser $sideDir $sideStr"
            } else {
                "$fwdDir $fwdStr, geser $sideDir $sideStr"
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

    private fun pulseVibrate(ms: Long) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(ms)
            }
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
 * Centimeter-Precision Bullseye Radar HUD for RTK / GPS Stakeout (auto-focused within 5m or manual toggle).
 */
@Composable
fun StakeoutBullseyeCard(
    target: StakeoutTarget,
    gps: GpsLocationState,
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

    val onTarget = distM <= 0.15
    val scaleMaxMeters = when {
        distM <= 0.5 -> 0.5
        distM <= 2.0 -> 2.0
        distM <= 5.0 -> 5.0
        else -> 15.0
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
                        text = "BULLSEYE STAKEOUT • ${target.label}",
                        color = if (onTarget) Color(0xFF4ADE80) else Color(0xFFFB923C),
                        fontWeight = FontWeight.ExtraBold,
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = if (onTarget) "TEPAT DI TITIK TARGET (< 15 cm)" else "Radius skala: ±${String.format(Locale.US, "%.1f m", scaleMaxMeters)}",
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Row {
                    IconButton(onClick = onToggleVoice) {
                        Icon(
                            imageVector = if (voiceEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                            contentDescription = "Panduan Suara",
                            tint = if (voiceEnabled) Color(0xFF4ADE80) else Color(0xFF64748B)
                        )
                    }
                    IconButton(onClick = onCloseBullseye) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup Bullseye", tint = Color.White)
                    }
                }
            }

            // Concentric Bullseye Radar Canvas
            Canvas(modifier = Modifier.size(164.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val rMax = size.minDimension / 2f - 8f

                // Rings
                listOf(1.0f, 0.66f, 0.33f, 0.12f).forEachIndexed { idx, frac ->
                    drawCircle(
                        color = if (idx == 3 && onTarget) Color(0xFF22C55E) else Color(0xFF334155),
                        radius = rMax * frac,
                        center = c,
                        style = Stroke(width = if (idx == 3) 3f else 1.5f)
                    )
                }
                // N-S / E-W crosshairs
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                drawLine(Color(0xFF475569), Offset(c.x, c.y - rMax), Offset(c.x, c.y + rMax), strokeWidth = 1.5f, pathEffect = dash)
                drawLine(Color(0xFF475569), Offset(c.x - rMax, c.y), Offset(c.x + rMax, c.y), strokeWidth = 1.5f, pathEffect = dash)

                // Target dot at center
                drawCircle(color = Color(0xFFF97316), radius = 6f, center = c)

                // User offset relative to target (so walking toward center hits target!)
                if (userUtm != null) {
                    val nx = (-dE / scaleMaxMeters).coerceIn(-1.0, 1.0).toFloat()
                    val ny = (dN / scaleMaxMeters).coerceIn(-1.0, 1.0).toFloat()
                    val uPos = Offset(c.x + nx * rMax, c.y + ny * rMax)
                    drawLine(Color(0xFF38BDF8), uPos, c, strokeWidth = 3f)
                    drawCircle(color = Color(0xFF38BDF8), radius = 11f, center = uPos)
                    drawCircle(color = Color.White, radius = 5f, center = uPos)
                }
            }

            // ΔN / ΔE / ΔZ Centimeter Readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                DeltaMetricChip(
                    label = if (dN >= 0) "UTARA (N)" else "SELATAN (S)",
                    value = formatCmOrM(abs(dN)),
                    color = Color(0xFF38BDF8)
                )
                DeltaMetricChip(
                    label = if (dE >= 0) "TIMUR (E)" else "BARAT (W)",
                    value = formatCmOrM(abs(dE)),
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

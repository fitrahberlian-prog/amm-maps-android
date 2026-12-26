package com.geofield.maps.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.geofield.maps.geopdf.CoordFormat
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.geopdf.StakeoutCoordinateParser
import com.geofield.maps.geopdf.StakeoutTarget
import com.geofield.maps.location.GpsLocationState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Stakeout coordinate entry dialog supporting:
 * 1. WGS 1984 UTM Indonesia (X / Easting & Y / Northing)
 * 2. Decimal Degrees (DD: Latitude & Longitude)
 * 3. Degrees-Minutes-Seconds (DMS: D / M / S + N/S & E/W)
 */
@Composable
fun StakeoutInputDialog(
    initialTarget: StakeoutTarget?,
    defaultUtmZone: IndonesiaUtmZone,
    crosshairGeo: GeoPoint?,
    onConfirm: (StakeoutTarget) -> Unit,
    onDismiss: () -> Unit
) {
    var format by remember { mutableStateOf(CoordFormat.UTM) }
    var targetLabel by remember { mutableStateOf(initialTarget?.label ?: "Stakeout") }
    var elevText by remember {
        mutableStateOf(initialTarget?.geoPoint?.altitude?.let { String.format(Locale.US, "%.1f", it) } ?: "")
    }

    val resolvedInitialZone = remember(defaultUtmZone, initialTarget, crosshairGeo) {
        when {
            initialTarget?.utmZone?.zone != null -> initialTarget.utmZone
            defaultUtmZone.zone != null -> defaultUtmZone
            crosshairGeo != null -> {
                val auto = ProjectionMath.wgs84ToUtm(crosshairGeo.latitude, crosshairGeo.longitude)
                IndonesiaUtmCatalog.fromZoneAndHemisphere(auto.zone, auto.isSouthern)
                    .takeIf { it.zone != null } ?: IndonesiaUtmCatalog.byId("51S")
            }
            else -> IndonesiaUtmCatalog.byId("51S")
        }
    }
    var utmZone by remember { mutableStateOf(resolvedInitialZone) }
    var showZonePicker by remember { mutableStateOf(false) }

    val seedGeo = initialTarget?.geoPoint
    val seedUtm = remember(seedGeo, utmZone) {
        seedGeo?.let { ProjectionMath.wgs84ToUtm(it.latitude, it.longitude, utmZone.zone, utmZone.isSouthern) }
    }

    // UTM fields (X = Easting, Y = Northing)
    var eastingText by remember { mutableStateOf(seedUtm?.let { String.format(Locale.US, "%.2f", it.easting) } ?: "") }
    var northingText by remember { mutableStateOf(seedUtm?.let { String.format(Locale.US, "%.2f", it.northing) } ?: "") }

    // DD fields
    var latText by remember { mutableStateOf(seedGeo?.let { String.format(Locale.US, "%.6f", it.latitude) } ?: "") }
    var lonText by remember { mutableStateOf(seedGeo?.let { String.format(Locale.US, "%.6f", it.longitude) } ?: "") }

    // DMS fields
    fun splitDms(value: Double): Triple<String, String, String> {
        val a = abs(value)
        val d = floor(a).toInt()
        val mFull = (a - d) * 60.0
        val m = floor(mFull).toInt()
        val s = (mFull - m) * 60.0
        return Triple(d.toString(), m.toString(), String.format(Locale.US, "%.2f", s))
    }

    val initLatDms = seedGeo?.let { splitDms(it.latitude) }
    val initLonDms = seedGeo?.let { splitDms(it.longitude) }

    var latDeg by remember { mutableStateOf(initLatDms?.first ?: "") }
    var latMin by remember { mutableStateOf(initLatDms?.second ?: "") }
    var latSec by remember { mutableStateOf(initLatDms?.third ?: "") }
    var latSouth by remember { mutableStateOf(seedGeo?.let { it.latitude < 0.0 } ?: true) }

    var lonDeg by remember { mutableStateOf(initLonDms?.first ?: "") }
    var lonMin by remember { mutableStateOf(initLonDms?.second ?: "") }
    var lonSec by remember { mutableStateOf(initLonDms?.third ?: "") }
    var lonWest by remember { mutableStateOf(seedGeo?.let { it.longitude < 0.0 } ?: false) }

    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun populateAllFieldsFromGeo(geo: GeoPoint) {
        val u = ProjectionMath.wgs84ToUtm(geo.latitude, geo.longitude, utmZone.zone, utmZone.isSouthern)
        eastingText = String.format(Locale.US, "%.2f", u.easting)
        northingText = String.format(Locale.US, "%.2f", u.northing)
        latText = String.format(Locale.US, "%.6f", geo.latitude)
        lonText = String.format(Locale.US, "%.6f", geo.longitude)
        val ld = splitDms(geo.latitude)
        latDeg = ld.first; latMin = ld.second; latSec = ld.third; latSouth = geo.latitude < 0.0
        val od = splitDms(geo.longitude)
        lonDeg = od.first; lonMin = od.second; lonSec = od.third; lonWest = geo.longitude < 0.0
        errorMsg = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.TrackChanges, null, tint = Color(0xFFF97316))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Stakeout / Cari Koordinat", fontWeight = FontWeight.Bold)
                    Text(
                        text = "Input koordinat X/Y (UTM, DD, atau DMS)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // Format Selector: UTM | DD | DMS
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = format == CoordFormat.UTM,
                        onClick = { format = CoordFormat.UTM; errorMsg = null },
                        label = { Text("UTM (X/Y)", style = MaterialTheme.typography.labelMedium) }
                    )
                    FilterChip(
                        selected = format == CoordFormat.DECIMAL,
                        onClick = { format = CoordFormat.DECIMAL; errorMsg = null },
                        label = { Text("DD", style = MaterialTheme.typography.labelMedium) }
                    )
                    FilterChip(
                        selected = format == CoordFormat.DMS,
                        onClick = { format = CoordFormat.DMS; errorMsg = null },
                        label = { Text("DMS", style = MaterialTheme.typography.labelMedium) }
                    )
                }

                when (format) {
                    CoordFormat.UTM -> {
                        OutlinedButton(
                            onClick = { showZonePicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Public, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(utmZone.label, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedTextField(
                            value = eastingText,
                            onValueChange = { eastingText = it; errorMsg = null },
                            label = { Text("X / Easting (mE)") },
                            placeholder = { Text("Contoh: 365120.50") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = northingText,
                            onValueChange = { northingText = it; errorMsg = null },
                            label = { Text("Y / Northing (mN)") },
                            placeholder = { Text("Contoh: 9707240.00") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    CoordFormat.DECIMAL -> {
                        OutlinedTextField(
                            value = latText,
                            onValueChange = { latText = it; errorMsg = null },
                            label = { Text("Latitude / Y (Desimal)") },
                            placeholder = { Text("Contoh: -2.647823") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = lonText,
                            onValueChange = { lonText = it; errorMsg = null },
                            label = { Text("Longitude / X (Desimal)") },
                            placeholder = { Text("Contoh: 121.786126") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    CoordFormat.DMS -> {
                        // Latitude DMS
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Lintang (Latitude)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilterChip(
                                    selected = latSouth,
                                    onClick = { latSouth = true },
                                    label = { Text("S (LS)", style = MaterialTheme.typography.labelSmall) }
                                )
                                FilterChip(
                                    selected = !latSouth,
                                    onClick = { latSouth = false },
                                    label = { Text("N (LU)", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = latDeg,
                                onValueChange = { latDeg = it; errorMsg = null },
                                label = { Text("Deg °") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = latMin,
                                onValueChange = { latMin = it; errorMsg = null },
                                label = { Text("Min '") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = latSec,
                                onValueChange = { latSec = it; errorMsg = null },
                                label = { Text("Sec \"") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1.25f)
                            )
                        }

                        // Longitude DMS
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Bujur (Longitude)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilterChip(
                                    selected = !lonWest,
                                    onClick = { lonWest = false },
                                    label = { Text("E (BT)", style = MaterialTheme.typography.labelSmall) }
                                )
                                FilterChip(
                                    selected = lonWest,
                                    onClick = { lonWest = true },
                                    label = { Text("W (BB)", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = lonDeg,
                                onValueChange = { lonDeg = it; errorMsg = null },
                                label = { Text("Deg °") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = lonMin,
                                onValueChange = { lonMin = it; errorMsg = null },
                                label = { Text("Min '") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = lonSec,
                                onValueChange = { lonSec = it; errorMsg = null },
                                label = { Text("Sec \"") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1.25f)
                            )
                        }
                    }
                }

                // Optional Target Name & Elevation
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = targetLabel,
                        onValueChange = { targetLabel = it },
                        label = { Text("Nama Target") },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = elevText,
                        onValueChange = { elevText = it },
                        label = { Text("Elev (m)") },
                        placeholder = { Text("Opsional") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(0.9f)
                    )
                }

                if (crosshairGeo != null) {
                    TextButton(
                        onClick = { populateAllFieldsFromGeo(crosshairGeo) }
                    ) {
                        Icon(Icons.Default.CenterFocusStrong, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Isi dari posisi crosshair peta", style = MaterialTheme.typography.labelSmall)
                    }
                }

                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed: GeoPoint? = when (format) {
                        CoordFormat.UTM -> StakeoutCoordinateParser.parseUtm(eastingText, northingText, utmZone, elevText)
                        CoordFormat.DECIMAL -> StakeoutCoordinateParser.parseDecimalDegrees(latText, lonText, elevText)
                        CoordFormat.DMS -> StakeoutCoordinateParser.parseDmsComponents(
                            latDeg, latMin, latSec, latSouth,
                            lonDeg, lonMin, lonSec, lonWest,
                            elevText
                        )
                    }
                    if (parsed == null) {
                        errorMsg = when (format) {
                            CoordFormat.UTM -> "Koordinat UTM tidak valid. Pastikan X (100000–900000) & Y (0–10000000)."
                            CoordFormat.DECIMAL -> "Koordinat DD tidak valid (Lat -90..90, Lon -180..180)."
                            CoordFormat.DMS -> "Koordinat DMS tidak valid (Menit & Detik harus < 60)."
                        }
                        return@Button
                    }
                    val summary = GeoMath.formatCoordinate(parsed, format, utmZone)
                    onConfirm(
                        StakeoutTarget(
                            label = targetLabel.trim().ifBlank { "Stakeout" },
                            geoPoint = parsed,
                            inputSummary = summary,
                            utmZone = if (format == CoordFormat.UTM) utmZone else defaultUtmZone
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEA580C), contentColor = Color.White)
            ) {
                Icon(Icons.Default.Navigation, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Mulai Stakeout")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )

    if (showZonePicker) {
        IndonesiaUtmZonePickerDialog(
            selectedZone = utmZone,
            includeAuto = false,
            onSelect = { utmZone = it },
            onDismiss = { showZonePicker = false }
        )
    }
}

/**
 * Live Stakeout Navigation HUD showing distance, azimuth, ΔEasting (ΔX), ΔNorthing (ΔY), and ΔZ.
 */
@Composable
fun StakeoutHudCard(
    target: StakeoutTarget,
    gpsState: GpsLocationState,
    selectedUtmZone: IndonesiaUtmZone,
    onRequestGps: () -> Unit,
    onFocusTarget: () -> Unit,
    onEditTarget: () -> Unit,
    onSaveAsPlacemark: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeZone = if (target.utmZone.zone != null) target.utmZone else selectedUtmZone
    val gpsGeo = if (gpsState.hasFix) GeoPoint(gpsState.latitude!!, gpsState.longitude!!, gpsState.altitude) else null
    val distMeters = gpsGeo?.let { GeoMath.distanceMeters(it, target.geoPoint) }
    val bearingDeg = gpsGeo?.let { GeoMath.bearingDegrees(it, target.geoPoint) }
    val utmDelta = gpsGeo?.let { StakeoutCoordinateParser.computeUtmDeltaMeters(it, target.geoPoint, activeZone) }
    val arrived = distMeters != null && distMeters <= 3.0

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.TrackChanges,
                        contentDescription = null,
                        tint = if (arrived) Color(0xFF16A34A) else Color(0xFFF97316),
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Stakeout: ${target.label}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = target.inputSummary.ifBlank {
                                GeoMath.formatCoordinate(target.geoPoint, CoordFormat.UTM, activeZone)
                            },
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onEditTarget, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Edit, "Ubah Koordinat", modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, "Tutup Stakeout", modifier = Modifier.size(18.dp))
                }
            }

            if (gpsGeo == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (gpsState.isTracking) "Menunggu sinyal GPS untuk jarak & arah..." else "Aktifkan GPS untuk navigasi stakeout",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!gpsState.isTracking) {
                        TextButton(onClick = onRequestGps) {
                            Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("GPS")
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (arrived) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (arrived) {
                                    "✓ TIBA (${GeoMath.formatDistance(distMeters!!)})"
                                } else {
                                    "Jarak: ${GeoMath.formatDistance(distMeters!!)}"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (arrived) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFF97316)
                            )
                            if (bearingDeg != null) {
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Az %.0f° %s",
                                        bearingDeg,
                                        GeoMath.cardinalDirection(bearingDeg)
                                    ),
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }

                        if (utmDelta != null) {
                            val (dE, dN) = utmDelta
                            val eDir = if (dE >= 0) "T" else "B"
                            val nDir = if (dN >= 0) "U" else "S"
                            val dzPart = if (target.geoPoint.altitude != null && gpsState.altitude != null) {
                                val dz = target.geoPoint.altitude - gpsState.altitude
                                val sign = if (dz >= 0) "+" else ""
                                String.format(Locale.US, "  •  ΔZ: %s%.1fm", sign, dz)
                            } else ""
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "ΔX: %+.1fm (%s)  •  ΔY: %+.1fm (%s)%s",
                                    dE, eDir, dN, nDir, dzPart
                                ),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onFocusTarget,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CenterFocusStrong, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Fokus Target", style = MaterialTheme.typography.labelMedium)
                }
                Button(
                    onClick = onSaveAsPlacemark,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ForestPrimary, contentColor = Color.White)
                ) {
                    Icon(Icons.Default.AddLocationAlt, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Simpan Titik", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

package com.geofield.maps.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.field.GeofenceAlertState
import com.geofield.maps.field.HazardZone
import com.geofield.maps.field.HazardZoneKind
import com.geofield.maps.field.LaserMeasurement
import com.geofield.maps.field.LaserOffsetMath
import com.geofield.maps.field.LaserOffsetResult
import com.geofield.maps.field.TrackSession
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.location.NtripClientStatus
import com.geofield.maps.location.NtripConfig
import com.geofield.maps.osm.OfflineCacheProgress
import com.geofield.maps.osm.OsmBasemapStyle
import java.util.Locale

// MARK: - 1. Built-in NTRIP / Bluetooth & TCP RTK GNSS Dialog

@Composable
fun NtripRtkSetupDialog(
    initialConfig: NtripConfig,
    status: NtripClientStatus,
    pairedDevices: List<Pair<String, String>>,
    onConnect: (NtripConfig) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    var transport by remember { mutableStateOf(initialConfig.roverTransport) }
    var tcpHost by remember { mutableStateOf(initialConfig.roverTcpHost) }
    var tcpPort by remember { mutableStateOf(initialConfig.roverTcpPort.toString()) }
    var btAddr by remember { mutableStateOf(initialConfig.bluetoothDeviceAddress) }
    var btName by remember { mutableStateOf(initialConfig.bluetoothDeviceName) }
    var ntripHost by remember { mutableStateOf(initialConfig.host) }
    var ntripPort by remember { mutableStateOf(initialConfig.port.toString()) }
    var mountpoint by remember { mutableStateOf(initialConfig.mountpoint) }
    var username by remember { mutableStateOf(initialConfig.username) }
    var password by remember { mutableStateOf(initialConfig.password) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Sensors, null, tint = Color(0xFF059669))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Klien NTRIP & RTK GNSS Bawaan", fontWeight = FontWeight.Bold)
                    Text(
                        "Baca NMEA GGA/GST & kirim koreksi RTCM3 langsung",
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
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Live status card
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (status.isConnected) Color(0xFF064E3B) else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = status.statusText,
                            fontWeight = FontWeight.Bold,
                            color = if (status.isConnected) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodySmall
                        )
                        status.latestFix?.let { fx ->
                            val accText = fx.hrmsMeters?.let { String.format(Locale.US, "HRMS ±%.1f cm", it * 100f) } ?: "—"
                            Text(
                                text = "Fix: ${fx.fixQuality.label} • Sat: ${fx.satellites} • $accText",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF6EE7B7)
                            )
                        }
                        if (status.isNtripStreaming) {
                            Text(
                                text = "RTCM3 Stream aktif: ${status.rtcmBytesReceived / 1024} KB diterima",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFDE68A)
                            )
                        }
                    }
                }

                Text("Koneksi Rover GNSS:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = transport == "BLUETOOTH",
                        onClick = { transport = "BLUETOOTH" },
                        label = { Text("Bluetooth SPP") }
                    )
                    FilterChip(
                        selected = transport == "TCP",
                        onClick = { transport = "TCP" },
                        label = { Text("Wi-Fi / TCP Rover") }
                    )
                }

                if (transport == "BLUETOOTH") {
                    if (pairedDevices.isEmpty()) {
                        Text(
                            "Tidak ada perangkat Bluetooth terpasang (atau izin Bluetooth belum diberikan). Pasangkan rover (Emlid/CHCNAV/ComNav/South) di Pengaturan Bluetooth HP.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        pairedDevices.take(6).forEach { (name, addr) ->
                            val sel = btAddr == addr
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) ForestPrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { btName = name; btAddr = addr }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                        Text(addr, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (sel) Text("DIPILIH", color = ForestPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = tcpHost,
                            onValueChange = { tcpHost = it },
                            label = { Text("Host / IP Rover") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedTextField(
                            value = tcpPort,
                            onValueChange = { tcpPort = it },
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.7f)
                        )
                    }
                }

                HorizontalDivider()
                Text("NTRIP Caster (Koreksi RTCM3 Opsional):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ntripHost,
                        onValueChange = { ntripHost = it },
                        label = { Text("Host Caster") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = ntripPort,
                        onValueChange = { ntripPort = it },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.7f)
                    )
                }
                OutlinedTextField(
                    value = mountpoint,
                    onValueChange = { mountpoint = it },
                    label = { Text("Mountpoint (mis. NEAR-RTCM3)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            if (status.isConnected) {
                Button(
                    onClick = onDisconnect,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) { Text("Putuskan Rover") }
            } else {
                Button(
                    onClick = {
                        onConnect(
                            NtripConfig(
                                host = ntripHost.trim(),
                                port = ntripPort.toIntOrNull() ?: 2101,
                                mountpoint = mountpoint.trim(),
                                username = username.trim(),
                                password = password,
                                roverTransport = transport,
                                roverTcpHost = tcpHost.trim(),
                                roverTcpPort = tcpPort.toIntOrNull() ?: 9000,
                                bluetoothDeviceAddress = btAddr,
                                bluetoothDeviceName = btName
                            )
                        )
                    }
                ) { Text("Hubungkan RTK") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

// MARK: - 2. Bluetooth Laser Rangefinder Offset Dialog

@Composable
fun LaserRangefinderOffsetDialog(
    originGeo: GeoPoint?,
    utmZone: IndonesiaUtmZone,
    compassAzimuth: Float?,
    pairedDevices: List<Pair<String, String>>,
    onReadBluetoothShot: (String, (LaserMeasurement) -> Unit) -> Unit,
    onCreateOffsetPlacemark: (LaserOffsetResult, LaserMeasurement) -> Unit,
    onDismiss: () -> Unit
) {
    var slopeDistText by remember { mutableStateOf("25.0") }
    var azimuthText by remember {
        mutableStateOf(compassAzimuth?.let { String.format(Locale.US, "%.1f", it) } ?: "0.0")
    }
    var inclText by remember { mutableStateOf("-12.0") }
    var instHText by remember { mutableStateOf("1.50") }
    var btStatus by remember { mutableStateOf<String?>(null) }

    val measurement = remember(slopeDistText, azimuthText, inclText, instHText) {
        val sd = slopeDistText.replace(',', '.').toDoubleOrNull()
        val az = azimuthText.replace(',', '.').toDoubleOrNull()
        val inc = inclText.replace(',', '.').toDoubleOrNull() ?: 0.0
        val ih = instHText.replace(',', '.').toDoubleOrNull() ?: 1.5
        if (sd != null && sd > 0 && az != null) {
            LaserMeasurement(sd, az, inc, ih)
        } else null
    }
    val preview = remember(originGeo, utmZone, measurement) {
        if (originGeo != null && measurement != null) {
            LaserOffsetMath.computeOffset(originGeo, utmZone, measurement)
        } else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Straighten, null, tint = Color(0xFF0284C7))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Laser Rangefinder Offset 3D", fontWeight = FontWeight.Bold)
                    Text(
                        "Tembak titik tebing/crest berbahaya tanpa mendekat",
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
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (originGeo == null) {
                    Text(
                        "Aktifkan GPS terlebih dahulu atau arahkan crosshair pada peta agar koordinat titik berdiri (origin) tersedia.",
                        color = Color(0xFFDC2626),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (pairedDevices.isNotEmpty()) {
                    Text("Baca Langsung dari Laser Bluetooth (TruPulse/Leica):", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pairedDevices.take(2).forEach { (name, addr) ->
                            OutlinedButton(onClick = {
                                btStatus = "Menunggu tembakan laser dari $name..."
                                onReadBluetoothShot(addr) { shot ->
                                    slopeDistText = String.format(Locale.US, "%.2f", shot.slopeDistanceM)
                                    azimuthText = String.format(Locale.US, "%.1f", shot.azimuthDeg)
                                    inclText = String.format(Locale.US, "%.1f", shot.inclinationDeg)
                                    btStatus = "Data laser diterima dari $name!"
                                }
                            }) {
                                Text("Tembak: ${name.take(12)}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    btStatus?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFF0284C7))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = slopeDistText,
                        onValueChange = { slopeDistText = it },
                        label = { Text("Jarak Miring (m)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = azimuthText,
                        onValueChange = { azimuthText = it },
                        label = { Text("Azimuth (°)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = inclText,
                        onValueChange = { inclText = it },
                        label = { Text("Inklinasi / Slope (°)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = instHText,
                        onValueChange = { instHText = it },
                        label = { Text("Tinggi Alat (m)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (preview != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF0F172A)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Hasil Koordinat Offset Target:", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = preview.targetUtmText,
                                color = Color.White,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "HD: %.2f m • ΔE %+.2f m • ΔN %+.2f m • ΔZ %+.2f m",
                                    preview.horizontalDistanceM, preview.deltaEastingM, preview.deltaNorthingM, preview.deltaElevationM
                                ),
                                color = Color(0xFFCBD5E1),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = preview != null && measurement != null,
                onClick = {
                    if (preview != null && measurement != null) {
                        onCreateOffsetPlacemark(preview, measurement)
                    }
                }
            ) { Text("Buat Titik Offset") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

// MARK: - 3. Track Recording + Elevation Profile Graph Dialog

@Composable
fun TrackRecorderDialog(
    session: TrackSession,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onStopAndReset: () -> Unit,
    onToggleAutoPause: (Boolean) -> Unit,
    onExportGpx: () -> Unit,
    onExportKml: () -> Unit,
    onDismiss: () -> Unit
) {
    val elevs = remember(session.points) { session.points.mapNotNull { it.altitude } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.DirectionsWalk, null, tint = ForestPrimary)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Rekam Jejak & Profil Elevasi", fontWeight = FontWeight.Bold)
                    Text(
                        if (session.isRecording && !session.isPaused) "Merekam GPS aktif (${session.points.size} titik)"
                        else if (session.isPaused) "Dijeda (${session.points.size} titik)"
                        else "Siap merekam jalur inspeksi lapangan",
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Summary metrics
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val distStr = if (session.totalDistanceMeters >= 1000.0) {
                        String.format(Locale.US, "%.2f km", session.totalDistanceMeters / 1000.0)
                    } else {
                        String.format(Locale.US, "%.0f m", session.totalDistanceMeters)
                    }
                    TrackStatPill("Jarak", distStr, Color(0xFF0284C7))
                    TrackStatPill("Naik (+RL)", "+${session.elevationGainMeters.toInt()}m", Color(0xFF16A34A))
                    TrackStatPill("Turun (-RL)", "-${session.elevationLossMeters.toInt()}m", Color(0xFFEA580C))
                }

                // Elevation Profile Chart
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0F172A),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        val minE = session.minElevation
                        val maxE = session.maxElevation
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Profil Elevasi (RL)", color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall)
                            if (minE != null && maxE != null) {
                                Text(
                                    String.format(Locale.US, "%.1f – %.1f m", minE, maxE),
                                    color = Color(0xFF38BDF8),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        if (elevs.size >= 2) {
                            Canvas(modifier = Modifier.fillMaxWidth().height(92.dp)) {
                                val lo = elevs.min()
                                val hi = elevs.max()
                                val span = (hi - lo).coerceAtLeast(1.0)
                                val path = Path()
                                val fillPath = Path()
                                elevs.forEachIndexed { idx, z ->
                                    val x = size.width * idx.toFloat() / (elevs.size - 1).toFloat()
                                    val y = size.height - ((z - lo) / span).toFloat() * (size.height - 10f) - 5f
                                    if (idx == 0) {
                                        path.moveTo(x, y)
                                        fillPath.moveTo(x, size.height)
                                        fillPath.lineTo(x, y)
                                    } else {
                                        path.lineTo(x, y)
                                        fillPath.lineTo(x, y)
                                    }
                                }
                                fillPath.lineTo(size.width, size.height)
                                fillPath.close()
                                drawPath(fillPath, color = Color(0x3338BDF8))
                                drawPath(path, color = Color(0xFF38BDF8), style = Stroke(width = 3f))
                            }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(72.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Grafik profil elevasi tampil otomatis setelah >= 2 titik terekam",
                                    color = Color(0xFF64748B),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                // Auto-pause switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Pause Saat Diam", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        Text("Hemat baterai saat berhenti < 0.4 m/s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = session.autoPauseEnabled, onCheckedChange = onToggleAutoPause)
                }

                // Controls
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!session.isRecording || session.isPaused) {
                        Button(onClick = onStartOrResume, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (session.isPaused) "Lanjut" else "Mulai Rekam")
                        }
                    } else {
                        OutlinedButton(onClick = onPause, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Pause, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Jeda")
                        }
                    }
                    if (session.points.isNotEmpty() || session.isRecording) {
                        OutlinedButton(
                            onClick = onStopAndReset,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFDC2626))
                        ) {
                            Icon(Icons.Default.Stop, null, modifier = Modifier.size(18.dp))
                            Text("Reset")
                        }
                    }
                }

                if (session.points.size >= 2) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onExportGpx, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Save, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Ekspor GPX")
                        }
                        OutlinedButton(onClick = onExportKml, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Save, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Ekspor KML")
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

@Composable
private fun TrackStatPill(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.ExtraBold, color = color, style = MaterialTheme.typography.titleSmall)
    }
}

// MARK: - 4. Geofencing & Blasting / Hazard Zone Dialog

@Composable
fun GeofenceHazardDialog(
    zones: List<HazardZone>,
    activeAlert: GeofenceAlertState?,
    kmlLayers: List<KmlLayerRecord>,
    currentCenterGeo: GeoPoint?,
    onAddCircleZone: (String, HazardZoneKind, GeoPoint, Double) -> Unit,
    onAddLayerZone: (KmlLayerRecord, HazardZoneKind) -> Unit,
    onToggleZone: (String) -> Unit,
    onDeleteZone: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var zoneName by remember { mutableStateOf("Zona Blasting Pit") }
    var radiusM by remember { mutableDoubleStateOf(300.0) }
    var kind by remember { mutableStateOf(HazardZoneKind.BLASTING) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, null, tint = Color(0xFFDC2626))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Geofencing & Zona Bahaya", fontWeight = FontWeight.Bold)
                    Text("Alarm otomatis + getar Wear OS saat masuk radius", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                activeAlert?.let { alert ->
                    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF7F1D1D)) {
                        Text(
                            text = if (alert.isInside) "⚠️ ANDA BERADA DI DALAM ${alert.zoneName.uppercase()}!"
                            else "⚠️ Mendekati ${alert.zoneName} (${alert.distanceToEdgeMeters.toInt()}m dari batas)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Quick add circular blasting zone at current crosshair/GPS
                Text("Tambah Radius Cepat (di posisi peta/GPS):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = zoneName,
                    onValueChange = { zoneName = it },
                    label = { Text("Nama Zona") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100.0, 300.0, 500.0).forEach { r ->
                        FilterChip(
                            selected = radiusM == r,
                            onClick = { radiusM = r },
                            label = { Text("${r.toInt()}m") }
                        )
                    }
                }
                Button(
                    enabled = currentCenterGeo != null,
                    onClick = {
                        currentCenterGeo?.let { onAddCircleZone(zoneName.ifBlank { "Zona Blasting" }, kind, it, radiusM) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Tambah Radius ${radiusM.toInt()}m di Lokasi Ini")
                }

                if (kmlLayers.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Jadikan Layer KML/DXF sebagai Zona Bahaya:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    kmlLayers.take(4).forEach { layer ->
                        val already = zones.any { it.sourceLayerId == layer.id }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(layer.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(
                                enabled = !already,
                                onClick = { onAddLayerZone(layer, HazardZoneKind.IUP_BOUNDARY) }
                            ) { Text(if (already) "Aktif" else "+ Tandai") }
                        }
                    }
                }

                if (zones.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Zona Terdaftar (${zones.size}):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    zones.forEach { z ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(z.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    if (z.center != null) "${z.kind.label} • Radius ${z.radiusMeters.toInt()}m"
                                    else "${z.kind.label} • Poligon Layer",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = z.isEnabled, onCheckedChange = { onToggleZone(z.id) })
                            IconButton(onClick = { onDeleteZone(z.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Hapus Zona", tint = Color(0xFFDC2626))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Selesai") }
        }
    )
}

// MARK: - 5. Offline Basemap Tile Caching Dialog

@Composable
fun OfflineTileCacheDialog(
    currentStyle: OsmBasemapStyle,
    progress: OfflineCacheProgress?,
    cacheSizeMb: Double,
    onStartDownload: (OsmBasemapStyle, Int, Int) -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedStyle by remember { mutableStateOf(currentStyle) }
    var maxZoom by remember { mutableIntStateOf(16) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CloudDownload, null, tint = Color(0xFF0284C7))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Simpan Peta Offline (Tile Cache)", fontWeight = FontWeight.Bold)
                    Text("Unduh area sekitar agar tetap tajam tanpa sinyal di pit", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Gaya Peta Basemap:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OsmBasemapStyle.entries.forEach { st ->
                        FilterChip(
                            selected = selectedStyle == st,
                            onClick = { selectedStyle = st },
                            label = { Text(st.label) }
                        )
                    }
                }
                Text("Detail Maksimum (Zoom):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(15 to "Sedang (z15)", 16 to "Tajam (z16)", 17 to "Ultra (z17)").forEach { (z, lbl) ->
                        FilterChip(
                            selected = maxZoom == z,
                            onClick = { maxZoom = z },
                            label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                if (progress != null && progress.isRunning) {
                    val frac = if (progress.total > 0) progress.done.toFloat() / progress.total.toFloat() else 0f
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "Mengunduh tile offline: ${progress.done} / ${progress.total} (${(frac * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    String.format(Locale.US, "Ukuran cache offline saat ini: %.1f MB", cacheSizeMb),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                enabled = progress?.isRunning != true,
                onClick = { onStartDownload(selectedStyle, 12, maxZoom) }
            ) { Text("Unduh Area Ini") }
        },
        dismissButton = {
            Row {
                if (cacheSizeMb > 0.1) {
                    TextButton(onClick = onClearCache) { Text("Hapus Cache", color = Color(0xFFDC2626)) }
                }
                TextButton(onClick = onDismiss) { Text("Tutup") }
            }
        }
    )
}

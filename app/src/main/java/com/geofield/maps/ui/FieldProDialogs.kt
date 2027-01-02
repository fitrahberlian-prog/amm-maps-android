package com.geofield.maps.ui

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.field.GeofenceAlertState
import com.geofield.maps.field.HazardZone
import com.geofield.maps.field.HazardZoneKind
import com.geofield.maps.location.BtDiscoveryState
import com.geofield.maps.location.NtripClientStatus
import com.geofield.maps.location.NtripConfig
import com.geofield.maps.location.RtkCorrectionMode
import kotlinx.coroutines.launch
import java.util.Locale

// MARK: - 1. Klien NTRIP / Radio Base & Bluetooth RTK GNSS Dialog (Android-Exclusive)

@Composable
fun NtripRtkClientDialog(
    initialConfig: NtripConfig,
    status: NtripClientStatus,
    btDiscovery: BtDiscoveryState,
    rtkVoiceEnabled: Boolean,
    requiredBtPermissions: Array<String>,
    onRefreshBtDevices: () -> Unit,
    onStartBtScan: () -> Unit,
    onStopBtScan: () -> Unit,
    onPairBtDevice: (String) -> Unit,
    onFetchMountpoints: suspend (String, Int, String, String, String) -> Result<List<String>>,
    onToggleRtkVoice: (Boolean) -> Unit,
    onConnect: (NtripConfig) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var correctionMode by remember { mutableStateOf(initialConfig.correctionMode) }
    var transport by remember { mutableStateOf(initialConfig.roverTransport) }
    var profileName by remember { mutableStateOf(initialConfig.profileName) }
    var host by remember { mutableStateOf(initialConfig.host) }
    var port by remember { mutableStateOf(initialConfig.port.toString()) }
    var ntripVersion by remember { mutableStateOf(initialConfig.ntripVersion) }
    var mountpoint by remember { mutableStateOf(initialConfig.mountpoint) }
    var username by remember { mutableStateOf(initialConfig.username) }
    var password by remember { mutableStateOf(initialConfig.password) }
    var ggaDelay by remember { mutableStateOf(initialConfig.ggaIntervalSec.toString()) }
    var poleHeight by remember { mutableStateOf(String.format(Locale.US, "%.2f", initialConfig.poleHeightMeters)) }
    var tcpHost by remember { mutableStateOf(initialConfig.roverTcpHost) }
    var tcpPort by remember { mutableStateOf(initialConfig.roverTcpPort.toString()) }
    var selectedBtName by remember { mutableStateOf(initialConfig.bluetoothDeviceName) }
    var selectedBtAddr by remember { mutableStateOf(initialConfig.bluetoothDeviceAddress) }

    var mountpoints by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingMounts by remember { mutableStateOf(false) }
    var mountMsg by remember { mutableStateOf<String?>(null) }
    var permissionRequestedOnce by remember { mutableStateOf(false) }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val anyGranted = results.values.any { it }
        onRefreshBtDevices()
        if (anyGranted) {
            onStartBtScan()
        }
    }

    val btEnableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshBtDevices()
        onStartBtScan()
    }

    // Automatically check/request Bluetooth permissions & load paired devices when dialog opens
    LaunchedEffect(Unit) {
        onRefreshBtDevices()
    }

    LaunchedEffect(transport, btDiscovery.hasPermissions) {
        if (transport == "BLUETOOTH" && !btDiscovery.hasPermissions && !permissionRequestedOnce) {
            permissionRequestedOnce = true
            btPermissionLauncher.launch(requiredBtPermissions)
        }
    }

    // Stop active Bluetooth discovery cleanly when dialog closes
    DisposableEffect(Unit) {
        onDispose {
            onStopBtScan()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.SatelliteAlt, null, tint = Color(0xFF059669))
                Text("RTK GNSS (Bluetooth / NTRIP)", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // Live Fix Status Banner
                val fix = status.latestFix
                val badgeColor = if (fix != null) Color(fix.fixQuality.colorHex) else Color(0xFF475569)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = fix?.fixQuality?.shortBadge ?: if (status.isConnected) "TERHUBUNG" else "OFFLINE",
                                color = badgeColor,
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (status.isNtripStreaming) "RTCM ${status.rtcmBytesReceived / 1024} KB" else status.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (fix != null) {
                            val hrmsTxt = fix.hrmsMeters?.let {
                                if (it < 1.0f) String.format(Locale.US, "%.1f cm", it * 100f)
                                else String.format(Locale.US, "%.2f m", it)
                            } ?: "-"
                            val ageTxt = fix.diffAgeSeconds?.let { String.format(Locale.US, " • Age %.1fs", it) } ?: ""
                            Text(
                                text = "Sat: ${fix.satellites} • HDOP: ${fix.hdop ?: "-"} • HRMS: $hrmsTxt$ageTxt",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }

                // Correction Source Mode: NTRIP Internet vs Radio Base UHF Offline
                Text("Sumber Koreksi RTK", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    FilterChip(
                        selected = correctionMode == RtkCorrectionMode.RADIO_BASE_UHF,
                        onClick = { correctionMode = RtkCorrectionMode.RADIO_BASE_UHF },
                        label = { Text("Radio Base (UHF)") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = correctionMode == RtkCorrectionMode.NTRIP_INTERNET,
                        onClick = { correctionMode = RtkCorrectionMode.NTRIP_INTERNET },
                        label = { Text("NTRIP (Internet)") },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (correctionMode == RtkCorrectionMode.RADIO_BASE_UHF) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF059669).copy(alpha = 0.10f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Mode Offline (Tanpa Internet): Rover menerima sinyal Radio UHF langsung dari Base terpasang, lalu mengirim koordinat & elevasi FIX/FLOAT/SINGLE ke HP via Bluetooth.",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }

                // TTS RTK Fix / Float / Single Toggle
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.VolumeUp, null, modifier = Modifier.size(18.dp), tint = Color(0xFF059669))
                            Text("Suara Status RTK", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                        Switch(checked = rtkVoiceEnabled, onCheckedChange = onToggleRtkVoice)
                    }
                }

                // Rover Connection Mode (Bluetooth SPP+BLE / TCP)
                Text("Koneksi Rover Stonex / GNSS", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = transport == "BLUETOOTH",
                        onClick = {
                            transport = "BLUETOOTH"
                            onRefreshBtDevices()
                        },
                        label = { Text("Bluetooth RTK") },
                        leadingIcon = { Icon(Icons.Default.Bluetooth, null, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = transport == "TCP",
                        onClick = {
                            transport = "TCP"
                            onStopBtScan()
                        },
                        label = { Text("TCP / Wi-Fi") }
                    )
                }

                if (transport == "BLUETOOTH") {
                    // Permission / Bluetooth Power Action Banner
                    if (!btDiscovery.hasPermissions) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "Izin Bluetooth (Perangkat Terdekat & Lokasi) diperlukan untuk mencari dan menghubungkan rover RTK GNSS.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Button(
                                    onClick = { btPermissionLauncher.launch(requiredBtPermissions) },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                                ) {
                                    Icon(Icons.Default.Bluetooth, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Izinkan Akses Bluetooth")
                                }
                            }
                        }
                    } else if (!btDiscovery.isBluetoothEnabled) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFD97706).copy(alpha = 0.16f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "Bluetooth HP sedang mati. Nyalakan Bluetooth untuk mencari perangkat RTK GNSS.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Button(
                                    onClick = {
                                        runCatching {
                                            btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                                ) {
                                    Icon(Icons.Default.Bluetooth, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Nyalakan Bluetooth")
                                }
                            }
                        }
                    } else {
                        // Scan / Stop & Bluetooth System Settings Action Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (btDiscovery.isScanning) onStopBtScan() else onStartBtScan()
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (btDiscovery.isScanning) Color(0xFFD97706) else Color(0xFF0284C7)
                                )
                            ) {
                                if (btDiscovery.isScanning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Stop Cari", maxLines = 1)
                                } else {
                                    Icon(Icons.Default.BluetoothSearching, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Cari Perangkat RTK", maxLines = 1)
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Settings, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Setelan")
                            }
                        }

                        Text(
                            text = btDiscovery.statusMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Selected device confirmation banner
                        if (selectedBtAddr.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF059669).copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, Color(0xFF059669)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF059669), modifier = Modifier.size(16.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "Dipilih: ${selectedBtName.ifBlank { "Perangkat RTK" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = selectedBtAddr,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        // Full scrollable list of Paired + Discovered Classic & BLE devices (NO .take(6) cutoff!)
                        if (btDiscovery.devices.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Belum ada perangkat Bluetooth terdeteksi. Nyalakan rover RTK GNSS Anda lalu ketuk 'Cari Perangkat RTK' di atas.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                btDiscovery.devices.forEach { dev ->
                                    val picked = selectedBtAddr.equals(dev.address, ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = if (picked) Color(0xFF059669).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                        border = if (picked) BorderStroke(1.2.dp, Color(0xFF059669)) else null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedBtName = dev.name
                                                selectedBtAddr = dev.address
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Text(
                                                        text = dev.name,
                                                        fontWeight = if (picked || dev.isLikelyGnss) FontWeight.Bold else FontWeight.Medium,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                    if (dev.isLikelyGnss) {
                                                        Surface(
                                                            shape = RoundedCornerShape(4.dp),
                                                            color = Color(0xFF059669)
                                                        ) {
                                                            Text(
                                                                "RTK",
                                                                color = Color.White,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = dev.address,
                                                        fontFamily = FontFamily.Monospace,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    val tag = when {
                                                        dev.bondState == BluetoothDevice.BOND_BONDING -> "Memasangkan..."
                                                        dev.isPaired -> "Terpasang"
                                                        dev.isBleOnly -> "BLE"
                                                        else -> "Baru"
                                                    }
                                                    Text(
                                                        text = "• $tag" + (dev.rssi?.let { " (${it} dBm)" } ?: ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (dev.isPaired) Color(0xFF0284C7) else Color(0xFFD97706)
                                                    )
                                                }
                                            }

                                            if (!dev.isPaired && !dev.isBleOnly && dev.bondState != BluetoothDevice.BOND_BONDING) {
                                                TextButton(
                                                    onClick = {
                                                        selectedBtName = dev.name
                                                        selectedBtAddr = dev.address
                                                        onPairBtDevice(dev.address)
                                                    }
                                                ) {
                                                    Text("Pasangkan", style = MaterialTheme.typography.labelSmall)
                                                }
                                            } else if (picked) {
                                                Icon(
                                                    Icons.Default.CheckCircle,
                                                    contentDescription = "Dipilih",
                                                    tint = Color(0xFF059669),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = tcpHost,
                            onValueChange = { tcpHost = it },
                            label = { Text("IP Rover") },
                            singleLine = true,
                            modifier = Modifier.weight(1.5f)
                        )
                        OutlinedTextField(
                            value = tcpPort,
                            onValueChange = { tcpPort = it.filter(Char::isDigit) },
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.9f)
                        )
                    }
                }

                // Pole Height & GGA Delay
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = poleHeight,
                        onValueChange = { poleHeight = it },
                        label = { Text("Tinggi Pole (m)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    if (correctionMode == RtkCorrectionMode.NTRIP_INTERNET) {
                        OutlinedTextField(
                            value = ggaDelay,
                            onValueChange = { ggaDelay = it.filter(Char::isDigit) },
                            label = { Text("Kirim GGA (dtk)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (correctionMode == RtkCorrectionMode.NTRIP_INTERNET) {
                    // CORS NTRIP Server Settings (Auto-filled IDN: PTVI MIND ID)
                    Text("Server NTRIP (CORS)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = profileName,
                        onValueChange = { profileName = it },
                        label = { Text("Nama Server") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("IP / Host") },
                            singleLine = true,
                            modifier = Modifier.weight(1.5f)
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter(Char::isDigit) },
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.8f)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Versi NTRIP:", style = MaterialTheme.typography.labelSmall)
                        listOf("2.0", "1.0").forEach { v ->
                            FilterChip(
                                selected = ntripVersion == v,
                                onClick = { ntripVersion = v },
                                label = { Text("v$v") }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("User") },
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

                    OutlinedTextField(
                        value = mountpoint,
                        onValueChange = { mountpoint = it },
                        label = { Text("Mountpoint") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedButton(
                        onClick = {
                            loadingMounts = true
                            mountMsg = null
                            scope.launch {
                                val res = onFetchMountpoints(
                                    host.trim(),
                                    port.toIntOrNull() ?: 2001,
                                    username.trim(),
                                    password,
                                    ntripVersion
                                )
                                loadingMounts = false
                                res.onSuccess { list ->
                                    mountpoints = list
                                    mountMsg = if (list.isEmpty()) "Tidak ada mountpoint" else "${list.size} mountpoint tersedia"
                                }.onFailure { err ->
                                    mountMsg = "Gagal: ${err.message ?: "cek koneksi"}"
                                }
                            }
                        },
                        enabled = !loadingMounts && host.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (loadingMounts) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Ambil Daftar Mountpoint")
                    }

                    if (mountMsg != null) {
                        Text(mountMsg!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (mountpoints.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            mountpoints.take(12).forEach { mp ->
                                FilterChip(
                                    selected = mountpoint.equals(mp, ignoreCase = true),
                                    onClick = { mountpoint = mp },
                                    label = { Text(mp) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (status.isConnected) {
                Button(
                    onClick = onDisconnect,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) { Text("Putuskan") }
            } else {
                val canConnect = if (transport == "BLUETOOTH") {
                    btDiscovery.hasPermissions && btDiscovery.isBluetoothEnabled && selectedBtAddr.isNotBlank()
                } else {
                    tcpHost.isNotBlank()
                }
                Button(
                    enabled = canConnect,
                    onClick = {
                        onStopBtScan()
                        onConnect(
                            NtripConfig(
                                correctionMode = correctionMode,
                                profileName = profileName.trim().ifBlank { "IDN: PTVI (MIND ID)" },
                                host = host.trim(),
                                port = port.toIntOrNull() ?: 2001,
                                ntripVersion = ntripVersion,
                                mountpoint = mountpoint.trim(),
                                username = username.trim(),
                                password = password,
                                ggaIntervalSec = ggaDelay.toIntOrNull()?.coerceIn(1, 30) ?: 5,
                                poleHeightMeters = poleHeight.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 10.0) ?: 2.0,
                                roverTransport = transport,
                                roverTcpHost = tcpHost.trim(),
                                roverTcpPort = tcpPort.toIntOrNull() ?: 9000,
                                bluetoothDeviceAddress = selectedBtAddr,
                                bluetoothDeviceName = selectedBtName
                            )
                        )
                    }
                ) {
                    Text(
                        when {
                            transport == "BLUETOOTH" && selectedBtAddr.isBlank() -> "Pilih Perangkat BT"
                            correctionMode == RtkCorrectionMode.RADIO_BASE_UHF -> "Hubungkan Radio"
                            else -> "Hubungkan"
                        }
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup") } }
    )
}

// MARK: - 2. Tambah Radius Tidak Aman Dialog

@Composable
fun UnsafeRadiusDialog(
    zones: List<HazardZone>,
    layers: List<KmlLayerRecord>,
    activeAlert: GeofenceAlertState?,
    onAddCircularZone: (name: String, kind: HazardZoneKind, radiusM: Double) -> Unit,
    onAddLayerZone: (layer: KmlLayerRecord, kind: HazardZoneKind) -> Unit,
    onToggleZone: (String) -> Unit,
    onDeleteZone: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // Empty initial value so transparent placeholder ("Lereng Retak / Zona Blasting") vanishes immediately on input!
    var name by remember { mutableStateOf("") }
    var radiusInput by remember { mutableStateOf("300") }
    var unitIsCm by remember { mutableStateOf(false) } // false = meter (m), true = centimeter (cm)
    var kind by remember { mutableStateOf(HazardZoneKind.CRACKED_SLOPE) }

    val parsedValue = radiusInput.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.01) ?: 0.0
    val radiusMeters = if (unitIsCm) parsedValue / 100.0 else parsedValue

    fun formatRadiusLabel(meters: Double): String {
        return if (meters < 1.0) {
            String.format(Locale.US, "%.0f cm", meters * 100.0)
        } else if (meters % 1.0 == 0.0) {
            "${meters.toInt()} m"
        } else {
            String.format(Locale.US, "%.2f m", meters)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, null, tint = Color(0xFFDC2626))
                Text("Tambah Radius Tidak Aman", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 490.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (activeAlert != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFDC2626),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (activeAlert.isInside)
                                "ANDA BERADA DI ZONA TIDAK AMAN: ${activeAlert.zoneName}"
                            else
                                "Mendekati ${activeAlert.zoneName} (${formatRadiusLabel(activeAlert.distanceToEdgeMeters)})",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nama Zona") },
                    placeholder = {
                        Text(
                            "Lereng Retak / Zona Blasting",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HazardZoneKind.entries.forEach { k ->
                        FilterChip(
                            selected = kind == k,
                            onClick = { kind = k },
                            label = { Text(k.label) }
                        )
                    }
                }

                // Manual numeric radius input + unit toggle (m / cm)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = radiusInput,
                        onValueChange = { raw ->
                            radiusInput = raw.filter { it.isDigit() || it == '.' || it == ',' }
                        },
                        label = { Text("Radius (${if (unitIsCm) "cm" else "m"})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = !unitIsCm,
                            onClick = {
                                if (unitIsCm) {
                                    unitIsCm = false
                                    if (parsedValue > 0) {
                                        val m = parsedValue / 100.0
                                        radiusInput = if (m % 1.0 == 0.0) m.toInt().toString() else String.format(Locale.US, "%.2f", m)
                                    }
                                }
                            },
                            label = { Text("m") }
                        )
                        FilterChip(
                            selected = unitIsCm,
                            onClick = {
                                if (!unitIsCm) {
                                    unitIsCm = true
                                    if (parsedValue > 0) {
                                        val cm = parsedValue * 100.0
                                        radiusInput = cm.toInt().toString()
                                    }
                                }
                            },
                            label = { Text("cm") }
                        )
                    }
                }

                // Quick preset chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "50 cm" to (50.0 to true),
                        "10 m" to (10.0 to false),
                        "100 m" to (100.0 to false),
                        "300 m" to (300.0 to false),
                        "500 m" to (500.0 to false)
                    ).forEach { (label, pair) ->
                        val (valNum, isCm) = pair
                        val presetM = if (isCm) valNum / 100.0 else valNum
                        FilterChip(
                            selected = kotlin.math.abs(radiusMeters - presetM) < 0.005,
                            onClick = {
                                unitIsCm = isCm
                                radiusInput = valNum.toInt().toString()
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Button(
                    onClick = {
                        if (radiusMeters <= 0.0) return@Button
                        val finalName = name.trim().ifBlank { kind.label }
                        onAddCircularZone(finalName, kind, radiusMeters)
                        name = ""
                    },
                    enabled = radiusMeters > 0.0,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (radiusMeters > 0.0) "Tambah Radius ${formatRadiusLabel(radiusMeters)}"
                        else "Masukkan nilai radius"
                    )
                }

                if (layers.isNotEmpty()) {
                    Text("Dari Layer Poligon", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    layers.take(5).forEach { layer ->
                        val exists = zones.any { it.sourceLayerId == layer.id }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                layer.name,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onAddLayerZone(layer, kind) },
                                enabled = !exists
                            ) {
                                Text(if (exists) "Aktif" else "+ Tandai")
                            }
                        }
                    }
                }

                if (zones.isNotEmpty()) {
                    Text("Zona Aktif (${zones.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    zones.forEach { z ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(z.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        if (z.center != null) "${z.kind.label} • ${formatRadiusLabel(z.radiusMeters)}" else z.kind.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(checked = z.isEnabled, onCheckedChange = { onToggleZone(z.id) })
                                IconButton(onClick = { onDeleteZone(z.id) }) {
                                    Icon(Icons.Default.Delete, "Hapus", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Selesai") } }
    )
}

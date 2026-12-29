package com.geofield.maps.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.geofield.maps.R
import com.geofield.maps.data.PdfMapRecord
import com.geofield.maps.wearsync.WearConnectionStatus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapLibraryScreen(
    maps: List<PdfMapRecord>,
    isLoading: Boolean,
    wearStatus: WearConnectionStatus,
    isDarkTheme: Boolean,
    themeMode: AppThemeMode,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onRefreshWearStatus: () -> Unit,
    onManualSyncWear: () -> Unit,
    onImportPdfClick: () -> Unit,
    onCreateOsmMap: (String) -> Unit,
    onOpenMap: (PdfMapRecord) -> Unit,
    onDeleteMap: (PdfMapRecord) -> Unit
) {
    var pendingDelete by remember { mutableStateOf<PdfMapRecord?>(null) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showCreateOsmDialog by remember { mutableStateOf(false) }
    var showWearDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.amm_maps_logo),
                            contentDescription = "AMM Maps Logo",
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(9.dp))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "AMM Maps v3.0",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "PT Antareja Mahada Makmur • Fitra Berlian",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isDarkTheme) ForestNightHeader else ForestDark,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                actions = {
                    TextButton(onClick = { showCreateOsmDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = "Tambah Peta OSM",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("+OSM", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onClick = { showThemeDialog = true }) {
                        Icon(
                            imageVector = when (themeMode) {
                                AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                                AppThemeMode.LIGHT -> Icons.Default.LightMode
                                AppThemeMode.DARK -> Icons.Default.DarkMode
                            },
                            contentDescription = "Tema Tampilan (${themeMode.label})",
                            tint = if (isDarkTheme) Color(0xFFFDE047) else Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            onRefreshWearStatus()
                            showWearDialog = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Watch,
                            contentDescription = "Sinkronisasi Wear OS",
                            tint = if (wearStatus.isConnected) Color(0xFF4ADE80) else Color.White
                        )
                    }
                    IconButton(onClick = { showAboutDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Tentang Aplikasi",
                            tint = Color.White
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onImportPdfClick,
                containerColor = if (isDarkTheme) Color(0xFF15803D) else ForestPrimary,
                contentColor = Color.White,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Impor GeoPDF") }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                maps.isEmpty() -> {
                    EmptyLibraryState(
                        onImportPdfClick = onImportPdfClick,
                        onCreateOsmClick = { showCreateOsmDialog = true },
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 12.dp,
                            bottom = 96.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Text(
                                text = "Daftar Peta Tersimpan (${maps.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        items(maps, key = { it.id }) { mapRecord ->
                            PdfMapCard(
                                record = mapRecord,
                                onClick = { onOpenMap(mapRecord) },
                                onDelete = { pendingDelete = mapRecord }
                            )
                        }
                        item {
                            Text(
                                text = "AMM Maps v3.0.0 • PT Antareja Mahada Makmur • Fitra Berlian",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showThemeDialog) {
        ThemeModePickerDialog(
            currentMode = themeMode,
            onSelect = onSelectThemeMode,
            onDismiss = { showThemeDialog = false }
        )
    }

    pendingDelete?.let { record ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Hapus Peta?") },
            text = {
                Text(
                    "Peta \"${record.name}\" beserta ${record.placemarkCount} titik dan " +
                        "${record.layerCount} layer KML/KMZ/DXF di dalamnya akan dihapus permanen."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteMap(record)
                        pendingDelete = null
                    }
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Batal")
                }
            }
        )
    }

    if (showCreateOsmDialog) {
        CreateOsmMapDialog(
            onDismiss = { showCreateOsmDialog = false },
            onConfirm = { name ->
                showCreateOsmDialog = false
                onCreateOsmMap(name)
            }
        )
    }

    if (showWearDialog) {
        WearSyncDialog(
            status = wearStatus,
            onSyncNow = onManualSyncWear,
            onRefreshStatus = onRefreshWearStatus,
            onDismiss = { showWearDialog = false }
        )
    }

    if (showAboutDialog) {
        AboutAppDialog(onDismiss = { showAboutDialog = false })
    }
}

@Composable
private fun CreateOsmMapDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("Peta OSM Lapangan") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Public, null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(8.dp))
                Text("Tambah Peta OSM", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Gunakan OpenStreetMap (OSM / Topo / Satelit) tanpa perlu file PDF. Mendukung impor KMZ/KML/DXF, titik survei, dan GPS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nama Peta / Blok") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name) }) {
                Text("Buat & Buka")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
fun WearSyncDialog(
    status: WearConnectionStatus,
    onSyncNow: () -> Unit,
    onRefreshStatus: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Watch,
                    contentDescription = null,
                    tint = if (status.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(8.dp))
                Text("Integrasi Wear OS", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = when {
                        status.isConnected && isDark -> Color(0xFF0B3B24)
                        status.isConnected -> Color(0xFFDCFCE7)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (status.isConnected) Icons.Default.CheckCircle else Icons.Default.Watch,
                            contentDescription = null,
                            tint = when {
                                status.isConnected && isDark -> Color(0xFF4ADE80)
                                status.isConnected -> Color(0xFF15803D)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = status.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                status.isConnected && isDark -> Color(0xFFA7F3D0)
                                status.isConnected -> Color(0xFF166534)
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
                Text(
                    text = "Pasang AMM Maps Wear OS pada smartwatch yang terhubung via Bluetooth. Titik GPS, Elevasi, Grade/Assay, dan navigasi kompas tersinkron otomatis dua arah.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSyncNow()
                    onDismiss()
                }
            ) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sinkronkan")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRefreshStatus) { Text("Cek Koneksi") }
                TextButton(onClick = onDismiss) { Text("Tutup") }
            }
        }
    )
}

@Composable
fun AboutAppDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val appVersion = "5.0.0"

    fun sendFeedbackEmail() {
        val subject = "Masukan AMM Maps Android v$appVersion"
        val body = buildString {
            appendLine("Halo Fitra Berlian (Pengembang AMM Maps),")
            appendLine()
            appendLine("Versi Aplikasi: AMM Maps v$appVersion (Android)")
            appendLine("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
            appendLine()
            appendLine("Masukan / Perbaikan / Fitur yang Diharapkan:")
            appendLine("- ")
            appendLine()
            append("(Lampirkan screenshot kendala aplikasi jika ada)")
        }
        val mailtoUri = Uri.parse(
            "mailto:fitraberlian2@gmail.com?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}"
        )
        val intent = Intent(Intent.ACTION_SENDTO, mailtoUri).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf("fitraberlian2@gmail.com"))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Kirim Masukan via Email"))
        } catch (_: Exception) {
            Toast.makeText(
                context,
                "Aplikasi email tidak ditemukan. Hubungi: fitraberlian2@gmail.com",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = null,
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.amm_maps_logo),
                    contentDescription = "AMM Maps Logo",
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(20.dp))
                )
                Text(
                    text = "AMM Maps",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Versi $appVersion (Android + Wear OS)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Perusahaan",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "PT Antareja Mahada Makmur (AMM)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Pengembang / Developer",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Fitra Berlian",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    text = "Aplikasi peta lapangan untuk GeoPDF, OSM, KMZ/KML, dan DXF.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { sendFeedbackEmail() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Kirim Masukan ke Pengembang")
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

@Composable
private fun EmptyLibraryState(
    onImportPdfClick: () -> Unit,
    onCreateOsmClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(id = R.drawable.amm_maps_logo),
            contentDescription = "AMM Maps",
            modifier = Modifier
                .size(104.dp)
                .clip(RoundedCornerShape(22.dp))
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "AMM Maps v3.0",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "PT Antareja Mahada Makmur • Fitra Berlian",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Impor GeoPDF atau buat peta OSM untuk memulai.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onImportPdfClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Impor File GeoPDF")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onCreateOsmClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Public, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Tambah Peta OSM (Tanpa PDF)")
        }
    }
}

@Composable
private fun PdfMapCard(
    record: PdfMapRecord,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val thumbBitmap = remember(record.thumbnailPath) {
        record.thumbnailPath?.let { path ->
            val f = File(path)
            if (f.exists()) BitmapFactory.decodeFile(path) else null
        }
    }
    val dateStr = remember(record.lastOpenedAt) {
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(record.lastOpenedAt))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDark) 1.dp else 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 76.dp, height = 96.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        when {
                            record.isOsmMap && isDark -> Color(0xFF1E3A5F)
                            record.isOsmMap -> Color(0xFFDBEAFE)
                            isDark -> Color(0xFF1E293B)
                            else -> Color(0xFFE2E8F0)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    record.isOsmMap -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = "OSM",
                                tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8),
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = "OSM",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color(0xFFBFDBFE) else Color(0xFF1E3A8A)
                            )
                        }
                    }
                    thumbBitmap != null -> {
                        Image(
                            bitmap = thumbBitmap.asImageBitmap(),
                            contentDescription = record.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Default.Map,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))

                val isGeo = record.transform.isGeoreferenced
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = when {
                        record.isOsmMap && isDark -> Color(0xFF1E3A5F)
                        record.isOsmMap -> Color(0xFFDBEAFE)
                        isGeo && isDark -> Color(0xFF0B3B24)
                        isGeo -> Color(0xFFDCFCE7)
                        isDark -> Color(0xFF451A03)
                        else -> Color(0xFFFEF3C7)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when {
                                record.isOsmMap -> Icons.Default.Public
                                isGeo -> Icons.Default.CheckCircle
                                else -> Icons.Default.Warning
                            },
                            contentDescription = null,
                            tint = when {
                                record.isOsmMap && isDark -> Color(0xFF60A5FA)
                                record.isOsmMap -> Color(0xFF1D4ED8)
                                isGeo && isDark -> Color(0xFF4ADE80)
                                isGeo -> Color(0xFF15803D)
                                isDark -> Color(0xFFFBBF24)
                                else -> Color(0xFFB45309)
                            },
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = when {
                                record.isOsmMap -> "OpenStreetMap (OSM / Topo / Satelit)"
                                isGeo -> record.transform.crsName
                                else -> "Non-Georef (bisa kalibrasi)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                record.isOsmMap && isDark -> Color(0xFFBFDBFE)
                                record.isOsmMap -> Color(0xFF1E3A8A)
                                isGeo && isDark -> Color(0xFFA7F3D0)
                                isGeo -> Color(0xFF166534)
                                isDark -> Color(0xFFFDE68A)
                                else -> Color(0xFF92400E)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Place,
                            contentDescription = null,
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "${record.placemarkCount} Titik",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "${record.layerCount} KML/DXF",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Terakhir dibuka: $dateStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Hapus Peta",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

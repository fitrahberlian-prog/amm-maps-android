package com.geofield.maps.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.geofield.maps.data.PdfMapRecord
import com.geofield.maps.field.AppReleaseInfo
import com.geofield.maps.field.AppUpdateAndWeeklyManager
import com.geofield.maps.field.DEFAULT_COLLAB_SERVER_URL
import com.geofield.maps.field.WeeklyMapItem
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
    else String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}

// MARK: - 1. Cek Pembaruan Aplikasi + Admin Rilis (PIN)

@Composable
fun AppUpdateDialog(
    serverUrl: String = DEFAULT_COLLAB_SERVER_URL,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val (installedVer, installedCode) = remember(ctx) { AppUpdateAndWeeklyManager.installedVersionInfo(ctx) }

    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var release by remember { mutableStateOf<AppReleaseInfo?>(null) }

    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadLabel by remember { mutableStateOf("") }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }

    // Admin PIN state
    var showPinPrompt by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var verifiedPin by remember { mutableStateOf<String?>(null) }

    // Admin form fields
    var editAndroidVer by remember { mutableStateOf(installedVer) }
    var editAndroidCode by remember { mutableStateOf(installedCode.toString()) }
    var editAndroidUrl by remember { mutableStateOf("") }
    var editWearUrl by remember { mutableStateOf("") }
    var editAndroidNotes by remember { mutableStateOf("") }
    var editIosVer by remember { mutableStateOf(installedVer) }
    var editIosInstallUrl by remember { mutableStateOf("") }
    var editIosFallbackUrl by remember { mutableStateOf("") }
    var editIosNotes by remember { mutableStateOf("") }
    var isPublishing by remember { mutableStateOf(false) }

    fun loadLatest() {
        isLoading = true
        errorMsg = null
        scope.launch {
            val res = AppUpdateAndWeeklyManager.fetchLatestRelease(serverUrl)
            isLoading = false
            res.onSuccess { info ->
                release = info
                editAndroidVer = info.androidVersion
                editAndroidCode = info.androidVersionCode.toString()
                editAndroidUrl = info.androidDownloadUrl
                editWearUrl = info.wearDownloadUrl
                editAndroidNotes = info.androidNotes
                editIosVer = info.iosVersion
                editIosInstallUrl = info.iosInstallUrl
                editIosFallbackUrl = info.iosFallbackIpaUrl
                editIosNotes = info.iosNotes
            }.onFailure { err ->
                errorMsg = err.message ?: "Gagal memeriksa pembaruan"
            }
        }
    }

    LaunchedEffect(Unit) { loadLatest() }

    val hasUpdate = release?.let {
        AppUpdateAndWeeklyManager.compareSemver(it.androidVersion, installedVer) > 0 ||
            it.androidVersionCode > installedCode
    } == true

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text("Cek Pembaruan", fontWeight = FontWeight.Bold)
                    Text(
                        "Terpasang: v$installedVer ($installedCode)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { loadLatest() }, enabled = !isLoading && !isDownloading) {
                    Icon(Icons.Default.Refresh, "Muat ulang")
                }
                IconButton(
                    onClick = {
                        if (verifiedPin != null) verifiedPin = null
                        else {
                            pinError = null
                            showPinPrompt = true
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.AdminPanelSettings,
                        contentDescription = "Admin Rilis",
                        tint = if (verifiedPin != null) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Memeriksa versi terbaru...", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (errorMsg != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMsg ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else if (release != null) {
                    val rel = release!!
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (hasUpdate) Color(0xFF065F46) else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    imageVector = if (hasUpdate) Icons.Default.CloudDownload else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (hasUpdate) Color(0xFF6EE7B7) else Color(0xFF16A34A),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (hasUpdate) "Versi Baru Tersedia: v${rel.androidVersion}" else "Aplikasi Sudah Terbaru (v$installedVer)",
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasUpdate) Color.White else MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            Text(
                                text = "Sumber: ${rel.sourceLabel} • Versi Server: v${rel.androidVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasUpdate) Color(0xFFD1FAE5) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (rel.androidNotes.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = rel.androidNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hasUpdate) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (isDownloading) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(downloadLabel, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            if (downloadProgress > 0f) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }

                    if (rel.androidDownloadUrl.isNotBlank()) {
                        Button(
                            onClick = {
                                if (downloadedApkFile?.exists() == true) {
                                    AppUpdateAndWeeklyManager.launchApkInstaller(ctx, downloadedApkFile!!)
                                    return@Button
                                }
                                isDownloading = true
                                downloadProgress = 0f
                                downloadLabel = "Mengunduh AMM Maps v${rel.androidVersion}.apk..."
                                scope.launch {
                                    val target = File(ctx.cacheDir, "updates/AMM-Maps-v${rel.androidVersion}.apk")
                                    val res = AppUpdateAndWeeklyManager.downloadFileWithDriveBypass(
                                        rawUrl = rel.androidDownloadUrl,
                                        destFile = target,
                                        expectPdf = false
                                    ) { done, total ->
                                        if (total > 0) {
                                            downloadProgress = done.toFloat() / total.toFloat()
                                            downloadLabel = "Mengunduh: ${(downloadProgress * 100).toInt()}% (${formatBytes(done)} / ${formatBytes(total)})"
                                        } else {
                                            downloadLabel = "Mengunduh: ${formatBytes(done)}"
                                        }
                                    }
                                    isDownloading = false
                                    res.onSuccess { file ->
                                        downloadedApkFile = file
                                        onToast("APK selesai diunduh — membuka installer...")
                                        AppUpdateAndWeeklyManager.launchApkInstaller(ctx, file)
                                    }.onFailure { err ->
                                        errorMsg = err.message ?: "Gagal mengunduh APK"
                                    }
                                }
                            },
                            enabled = !isDownloading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (downloadedApkFile?.exists() == true) "Pasang APK v${rel.androidVersion}"
                                else if (hasUpdate) "Unduh & Pasang v${rel.androidVersion}"
                                else "Unduh Ulang APK v${rel.androidVersion}"
                            )
                        }
                    } else if (hasUpdate) {
                        Text(
                            "Link APK belum diisi oleh admin. Buka GitHub Releases atau isi di Panel Admin.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (rel.wearDownloadUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.wearDownloadUrl)))
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Unduh APK Wear OS v${rel.androidVersion}")
                        }
                    }
                }

                // Admin Panel (unlocked after PIN verification)
                if (verifiedPin != null) {
                    HorizontalDivider()
                    Text(
                        "Panel Admin Rilis (Android & iOS)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F766E)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = editAndroidVer,
                            onValueChange = { editAndroidVer = it },
                            label = { Text("Versi Android") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = editAndroidCode,
                            onValueChange = { editAndroidCode = it.filter(Char::isDigit) },
                            label = { Text("Code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(88.dp)
                        )
                    }
                    OutlinedTextField(
                        value = editAndroidUrl,
                        onValueChange = { editAndroidUrl = it },
                        label = { Text("Link APK Android (GitHub / Drive)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editWearUrl,
                        onValueChange = { editWearUrl = it },
                        label = { Text("Link APK Wear OS (opsional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editAndroidNotes,
                        onValueChange = { editAndroidNotes = it },
                        label = { Text("Catatan Rilis Android") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = editIosVer,
                        onValueChange = { editIosVer = it },
                        label = { Text("Versi iOS / iPad") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editIosInstallUrl,
                        onValueChange = { editIosInstallUrl = it },
                        label = { Text("Link Install Safari (NexSideloading / itms-services)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editIosFallbackUrl,
                        onValueChange = { editIosFallbackUrl = it },
                        label = { Text("Link .ipa Cadangan (opsional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editIosNotes,
                        onValueChange = { editIosNotes = it },
                        label = { Text("Catatan Rilis iOS") },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            isPublishing = true
                            scope.launch {
                                val nextCode = editAndroidCode.toIntOrNull() ?: installedCode
                                val payload = AppReleaseInfo(
                                    androidVersion = editAndroidVer.trim().ifBlank { installedVer },
                                    androidVersionCode = nextCode,
                                    androidDownloadUrl = editAndroidUrl.trim(),
                                    wearDownloadUrl = editWearUrl.trim(),
                                    androidNotes = editAndroidNotes.trim(),
                                    iosVersion = editIosVer.trim().ifBlank { editAndroidVer.trim().ifBlank { installedVer } },
                                    iosVersionCode = nextCode,
                                    iosInstallUrl = editIosInstallUrl.trim(),
                                    iosFallbackIpaUrl = editIosFallbackUrl.trim(),
                                    iosNotes = editIosNotes.trim().ifBlank { editAndroidNotes.trim() }
                                )
                                val res = AppUpdateAndWeeklyManager.publishRelease(verifiedPin!!, payload, serverUrl)
                                isPublishing = false
                                res.onSuccess { updated ->
                                    release = updated
                                    onToast("Info rilis v${updated.androidVersion} berhasil dipublikasikan!")
                                }.onFailure { err ->
                                    onToast(err.message ?: "Gagal publikasi rilis")
                                }
                            }
                        },
                        enabled = !isPublishing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isPublishing) "Menyimpan..." else "Publikasikan Rilis ke Semua User")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isDownloading) { Text("Tutup") }
        }
    )

    if (showPinPrompt) {
        AdminPinPromptDialog(
            pinInput = pinInput,
            onPinChange = { pinInput = it },
            error = pinError,
            onConfirm = {
                scope.launch {
                    val res = AppUpdateAndWeeklyManager.verifyAdminPin(pinInput, serverUrl)
                    res.onSuccess {
                        verifiedPin = pinInput.trim()
                        showPinPrompt = false
                        pinError = null
                        onToast("Mode Admin aktif")
                    }.onFailure { err ->
                        pinError = err.message ?: "PIN salah"
                    }
                }
            },
            onDismiss = { showPinPrompt = false }
        )
    }
}

// MARK: - 2. Update Peta Weekly (GeoPDF Server Catalog + Copy Grade Control Points + Admin PIN)

@Composable
fun WeeklyMapsCatalogDialog(
    existingMaps: List<PdfMapRecord>,
    activeMapId: String?,
    serverUrl: String = DEFAULT_COLLAB_SERVER_URL,
    onInstallWeeklyPdf: (pdfFile: File, displayTitle: String, copyFromMapId: String?) -> Unit,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var weeklyMaps by remember { mutableStateOf<List<WeeklyMapItem>>(emptyList()) }

    var downloadingId by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadLabel by remember { mutableStateOf("") }

    // Option 6.b: Copy Grade Control points from previous map
    val defaultSourceMap = remember(existingMaps, activeMapId) {
        existingMaps.firstOrNull { it.id == activeMapId } ?: existingMaps.firstOrNull()
    }
    var copyPointsEnabled by remember { mutableStateOf(defaultSourceMap != null) }
    var selectedSourceMap by remember(existingMaps, activeMapId) { mutableStateOf(defaultSourceMap) }
    var showSourceMapDropdown by remember { mutableStateOf(false) }

    // Admin PIN state
    var showPinPrompt by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var verifiedPin by remember { mutableStateOf<String?>(null) }

    // Admin publish form
    var newWeekLabel by remember { mutableStateOf("") }
    var newTitle by remember { mutableStateOf("") }
    var newPdfUrl by remember { mutableStateOf("") }
    var newSizeLabel by remember { mutableStateOf("") }
    var newDesc by remember { mutableStateOf("") }
    var isPublishing by remember { mutableStateOf(false) }

    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

    fun loadCatalog() {
        isLoading = true
        errorMsg = null
        scope.launch {
            val res = AppUpdateAndWeeklyManager.fetchWeeklyMaps(serverUrl)
            isLoading = false
            res.onSuccess { list -> weeklyMaps = list }
                .onFailure { err -> errorMsg = err.message ?: "Gagal memuat daftar Peta Weekly" }
        }
    }

    LaunchedEffect(Unit) { loadCatalog() }

    AlertDialog(
        onDismissRequest = { if (downloadingId == null) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.CloudDownload, null, tint = Color(0xFF0F766E))
                Column(Modifier.weight(1f)) {
                    Text("Update Peta Weekly", fontWeight = FontWeight.Bold)
                    Text(
                        "GeoPDF Mingguan dari Server AMM",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { loadCatalog() }, enabled = !isLoading && downloadingId == null) {
                    Icon(Icons.Default.Refresh, "Muat ulang")
                }
                IconButton(
                    onClick = {
                        if (verifiedPin != null) verifiedPin = null
                        else {
                            pinError = null
                            showPinPrompt = true
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.AdminPanelSettings,
                        contentDescription = "Admin Peta Weekly",
                        tint = if (verifiedPin != null) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Copy Grade Control Points option (Option 6.b)
                if (existingMaps.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { copyPointsEnabled = !copyPointsEnabled }
                            ) {
                                Checkbox(checked = copyPointsEnabled, onCheckedChange = { copyPointsEnabled = it })
                                Text(
                                    "Salin titik Grade Control dari peta sebelumnya",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (copyPointsEnabled) {
                                Box {
                                    OutlinedButton(
                                        onClick = { showSourceMapDropdown = true },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Sumber: ${selectedSourceMap?.name ?: "-"}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showSourceMapDropdown,
                                        onDismissRequest = { showSourceMapDropdown = false }
                                    ) {
                                        existingMaps.forEach { m ->
                                            DropdownMenuItem(
                                                text = { Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                onClick = {
                                                    selectedSourceMap = m
                                                    showSourceMapDropdown = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (downloadingId != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF064E3B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(downloadLabel, color = Color.White, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            if (downloadProgress > 0f) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }

                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Memuat katalog Peta Weekly...", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (errorMsg != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            errorMsg ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else if (weeklyMaps.isEmpty()) {
                    Text(
                        "Belum ada Peta Weekly di server. Admin dapat menambahkan link PDF Google Drive lewat ikon Admin di pojok kanan atas.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    weeklyMaps.forEach { item ->
                        val fullTitle = if (item.weekLabel.isNotBlank()) "${item.weekLabel} - ${item.title}" else item.title
                        val alreadyInstalled = existingMaps.any {
                            it.name.equals(fullTitle, ignoreCase = true) || it.name.equals(item.title, ignoreCase = true)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (item.weekLabel.isNotBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color(0xFF0F766E)
                                                ) {
                                                    Text(
                                                        item.weekLabel,
                                                        color = Color.White,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            if (alreadyInstalled) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color(0xFFDCFCE7)
                                                ) {
                                                    Text(
                                                        "Terpasang",
                                                        color = Color(0xFF166534),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Text(item.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                        val meta = buildString {
                                            if (item.createdAt > 0) append(dateFmt.format(Date(item.createdAt)))
                                            if (item.fileSizeLabel.isNotBlank()) {
                                                if (isNotEmpty()) append(" • ")
                                                append(item.fileSizeLabel)
                                            }
                                        }
                                        if (meta.isNotBlank()) {
                                            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    if (verifiedPin != null) {
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    AppUpdateAndWeeklyManager.deleteWeeklyMap(verifiedPin!!, item.id, serverUrl)
                                                        .onSuccess {
                                                            weeklyMaps = weeklyMaps.filterNot { it.id == item.id }
                                                            onToast("Peta weekly dihapus dari server")
                                                        }
                                                        .onFailure { err -> onToast(err.message ?: "Gagal hapus") }
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.Delete, "Hapus dari server", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }

                                if (item.description.isNotBlank()) {
                                    Text(item.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }

                                Button(
                                    onClick = {
                                        downloadingId = item.id
                                        downloadProgress = 0f
                                        downloadLabel = "Mengunduh $fullTitle..."
                                        errorMsg = null
                                        scope.launch {
                                            val tmpFile = File(ctx.cacheDir, "weekly/${item.id}.pdf")
                                            val res = AppUpdateAndWeeklyManager.downloadFileWithDriveBypass(
                                                rawUrl = item.downloadUrl,
                                                destFile = tmpFile,
                                                expectPdf = true
                                            ) { done, total ->
                                                if (total > 0) {
                                                    downloadProgress = done.toFloat() / total.toFloat()
                                                    downloadLabel = "Mengunduh: ${(downloadProgress * 100).toInt()}% (${formatBytes(done)} / ${formatBytes(total)})"
                                                } else {
                                                    downloadLabel = "Mengunduh: ${formatBytes(done)}"
                                                }
                                            }
                                            downloadingId = null
                                            res.onSuccess { pdfFile ->
                                                val srcId = if (copyPointsEnabled) selectedSourceMap?.id else null
                                                onInstallWeeklyPdf(pdfFile, fullTitle, srcId)
                                                onDismiss()
                                            }.onFailure { err ->
                                                errorMsg = err.message ?: "Gagal mengunduh PDF"
                                            }
                                        }
                                    },
                                    enabled = downloadingId == null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (alreadyInstalled) "Unduh & Pasang Ulang" else "Unduh & Pasang Peta")
                                }
                            }
                        }
                    }
                }

                // Admin Upload / Publish Panel (PIN Protected)
                if (verifiedPin != null) {
                    HorizontalDivider()
                    Text(
                        "Admin: Publikasikan Peta Weekly Baru",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F766E)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = newWeekLabel,
                            onValueChange = { newWeekLabel = it },
                            label = { Text("Minggu") },
                            placeholder = { Text("W02-2027") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newSizeLabel,
                            onValueChange = { newSizeLabel = it },
                            label = { Text("Ukuran") },
                            placeholder = { Text("25 MB") },
                            singleLine = true,
                            modifier = Modifier.width(105.dp)
                        )
                    }
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text("Nama Peta Weekly") },
                        placeholder = { Text("Pit Utara & Selatan") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPdfUrl,
                        onValueChange = { newPdfUrl = it },
                        label = { Text("Link Google Drive / URL PDF") },
                        placeholder = { Text("https://drive.google.com/file/d/.../view") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newDesc,
                        onValueChange = { newDesc = it },
                        label = { Text("Catatan (opsional)") },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            if (newTitle.isBlank() || newPdfUrl.isBlank()) {
                                onToast("Isi Nama Peta dan Link Google Drive / PDF")
                                return@Button
                            }
                            isPublishing = true
                            scope.launch {
                                val res = AppUpdateAndWeeklyManager.publishWeeklyMap(
                                    pin = verifiedPin!!,
                                    title = newTitle,
                                    weekLabel = newWeekLabel,
                                    rawUrl = newPdfUrl,
                                    fileSizeLabel = newSizeLabel,
                                    description = newDesc,
                                    serverBaseUrl = serverUrl
                                )
                                isPublishing = false
                                res.onSuccess { added ->
                                    weeklyMaps = listOf(added) + weeklyMaps.filterNot { it.id == added.id }
                                    newWeekLabel = ""
                                    newTitle = ""
                                    newPdfUrl = ""
                                    newSizeLabel = ""
                                    newDesc = ""
                                    onToast("Peta Weekly \"${added.title}\" berhasil dipublikasikan!")
                                }.onFailure { err ->
                                    onToast(err.message ?: "Gagal publikasi peta weekly")
                                }
                            }
                        },
                        enabled = !isPublishing && newTitle.isNotBlank() && newPdfUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isPublishing) "Mempublikasikan..." else "Publikasikan Peta Weekly")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = downloadingId == null) { Text("Tutup") }
        }
    )

    if (showPinPrompt) {
        AdminPinPromptDialog(
            pinInput = pinInput,
            onPinChange = { pinInput = it },
            error = pinError,
            onConfirm = {
                scope.launch {
                    val res = AppUpdateAndWeeklyManager.verifyAdminPin(pinInput, serverUrl)
                    res.onSuccess {
                        verifiedPin = pinInput.trim()
                        showPinPrompt = false
                        pinError = null
                        onToast("Mode Admin aktif")
                    }.onFailure { err ->
                        pinError = err.message ?: "PIN salah"
                    }
                }
            },
            onDismiss = { showPinPrompt = false }
        )
    }
}

@Composable
private fun AdminPinPromptDialog(
    pinInput: String,
    onPinChange: (String) -> Unit,
    error: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PIN Admin AMM Maps", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Masukkan PIN Admin untuk mengelola rilis aplikasi atau Peta Weekly.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { onPinChange(it.filter(Char::isDigit).take(12)) },
                    label = { Text("PIN Admin") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!error.isNullOrBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = pinInput.isNotBlank()) { Text("Masuk Admin") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

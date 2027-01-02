package com.geofield.maps

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import com.geofield.maps.ui.ExportDestination
import com.geofield.maps.ui.GeoFieldTheme
import com.geofield.maps.ui.LocalIsDarkTheme
import com.geofield.maps.ui.MapLibraryScreen
import com.geofield.maps.ui.MapViewerScreen
import com.geofield.maps.ui.MapViewModel
import com.geofield.maps.ui.UiEvent
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MapViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        handleIncomingIntent(intent)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5201)
            }
        }

        setContent {
            val state by viewModel.uiState.collectAsState()
            val gpsState by viewModel.gpsState.collectAsState()
            val compassState by viewModel.compassState.collectAsState()

            GeoFieldTheme(themeMode = state.themeMode) {
                val isDark = LocalIsDarkTheme.current
                SideEffect {
                    runCatching {
                        window.statusBarColor = if (isDark) 0xFF071E14.toInt() else 0xFF0A3622.toInt()
                        window.navigationBarColor = if (isDark) 0xFF0B111A.toInt() else 0xFFF4F7F5.toInt()
                        val controller = WindowCompat.getInsetsController(window, window.decorView)
                        controller.isAppearanceLightStatusBars = false
                        controller.isAppearanceLightNavigationBars = !isDark
                    }
                }

                var pendingCameraPhotoFile by remember { mutableStateOf<File?>(null) }
                var pendingSaveFile by remember { mutableStateOf<File?>(null) }

                val saveDocumentLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("*/*")
                ) { destUri: Uri? ->
                    val srcFile = pendingSaveFile
                    pendingSaveFile = null
                    if (destUri != null && srcFile != null && srcFile.exists()) {
                        try {
                            contentResolver.openOutputStream(destUri)?.use { out ->
                                srcFile.inputStream().use { input -> input.copyTo(out) }
                            }
                            Toast.makeText(
                                this@MainActivity,
                                "File ${srcFile.name} berhasil disimpan ke perangkat",
                                Toast.LENGTH_LONG
                            ).show()
                        } catch (e: Exception) {
                            Toast.makeText(
                                this@MainActivity,
                                "Gagal menyimpan file: ${e.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }

                val pdfPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri?.let { viewModel.importPdf(it, openAfterImport = true) }
                }

                val kmlPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri?.let { viewModel.importKmlOrKmz(it) }
                }

                val galleryPhotoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetContent()
                ) { uri: Uri? ->
                    uri?.let { viewModel.attachPhotoToDraft(it) }
                }

                val takePictureLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.TakePicture()
                ) { success: Boolean ->
                    val file = pendingCameraPhotoFile
                    pendingCameraPhotoFile = null
                    if (success && file != null && file.exists() && file.length() > 0) {
                        viewModel.attachCameraPhotoPath(file.absolutePath)
                    } else if (file != null && file.exists()) {
                        runCatching { file.delete() }
                    }
                }

                fun launchCameraCapture() {
                    try {
                        val photoFile = viewModel.createCameraPhotoFile()
                        pendingCameraPhotoFile = photoFile
                        val photoUri = FileProvider.getUriForFile(
                            this@MainActivity,
                            "${applicationContext.packageName}.fileprovider",
                            photoFile
                        )
                        takePictureLauncher.launch(photoUri)
                    } catch (e: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "Gagal membuka kamera: ${e.message ?: "kamera tidak tersedia"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                val cameraPermLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted: Boolean ->
                    if (granted) {
                        launchCameraCapture()
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "Izin kamera diperlukan untuk mengambil foto langsung dari HP",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                fun requestAndTakeCameraPhoto() {
                    val hasCamera = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasCamera) {
                        launchCameraCapture()
                    } else {
                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                    }
                }

                val locationPermLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                        grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                    if (granted) {
                        viewModel.startGpsTracking()
                        viewModel.centerOnGps()
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "Izin lokasi diperlukan untuk melacak posisi GPS pada peta",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                LaunchedEffect(Unit) {
                    viewModel.events.collect { event ->
                        when (event) {
                            is UiEvent.Toast -> {
                                Toast.makeText(this@MainActivity, event.message, Toast.LENGTH_SHORT).show()
                            }
                            is UiEvent.ShareFile -> {
                                when (event.destination) {
                                    ExportDestination.SAVE_TO_DEVICE -> {
                                        pendingSaveFile = event.file
                                        saveDocumentLauncher.launch(event.file.name)
                                    }
                                    ExportDestination.QUICK_SHARE -> {
                                        shareViaQuickShare(event.file, event.mimeType)
                                    }
                                    ExportDestination.WHATSAPP -> {
                                        shareViaWhatsApp(event.file, event.mimeType)
                                    }
                                    ExportDestination.OTHER_PLATFORMS -> {
                                        shareExportedFile(event.file, event.mimeType)
                                    }
                                }
                            }
                            UiEvent.OpenMockLocationSettings -> {
                                openMockLocationSettings()
                            }
                        }
                    }
                }

                fun requestOrCenterGps() {
                    val hasFine = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                    val hasCoarse = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasFine || hasCoarse) {
                        viewModel.startGpsTracking()
                        viewModel.centerOnGps()
                    } else {
                        locationPermLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                }

                BackHandler(enabled = state.activeMap != null) {
                    viewModel.closeActiveMap()
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    val activeMap = state.activeMap
                    if (activeMap != null && (activeMap.isOsmMap || state.activeBitmap != null)) {
                        MapViewerScreen(
                            state = state,
                            gpsState = gpsState,
                            compassState = compassState,
                            onBack = { viewModel.closeActiveMap() },
                            onImportKmlClick = {
                                kmlPicker.launch(
                                    arrayOf(
                                        "application/vnd.google-earth.kml+xml",
                                        "application/vnd.google-earth.kmz",
                                        "application/dxf",
                                        "image/vnd.dxf",
                                        "application/zip",
                                        "application/xml",
                                        "text/xml",
                                        "*/*"
                                    )
                                )
                            },
                            onRequestGpsClick = { requestOrCenterGps() },
                            onTakeCameraPhotoClick = { requestAndTakeCameraPhoto() },
                            onPickGalleryPhotoClick = { galleryPhotoPicker.launch("image/*") },
                            onShowToast = { msg ->
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            },
                            viewModel = viewModel
                        )
                    } else {
                        var showWeeklyDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                        var showUpdateDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

                        MapLibraryScreen(
                            maps = state.maps,
                            isLoading = state.isLoadingLibrary,
                            wearStatus = state.wearStatus,
                            isDarkTheme = isDark,
                            themeMode = state.themeMode,
                            onSelectThemeMode = { viewModel.setThemeMode(it) },
                            onRefreshWearStatus = { viewModel.refreshWearStatus() },
                            onManualSyncWear = { viewModel.manualSyncToWatch() },
                            onImportPdfClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                            onCreateOsmMap = { name -> viewModel.createAndOpenOsmMap(name) },
                            onOpenMap = { viewModel.openMap(it) },
                            onDeleteMap = { viewModel.deleteMap(it) },
                            onOpenWeeklyMaps = { showWeeklyDialog = true },
                            onOpenCheckUpdate = { showUpdateDialog = true }
                        )

                        if (showWeeklyDialog) {
                            com.geofield.maps.ui.WeeklyMapsCatalogDialog(
                                existingMaps = state.maps,
                                activeMapId = state.activeMap?.id,
                                serverUrl = state.collabConfig.serverUrl,
                                onInstallWeeklyPdf = { file, title, copyFromId ->
                                    viewModel.installDownloadedWeeklyPdf(file, title, copyFromId, openAfterInstall = true)
                                },
                                onToast = { msg ->
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                },
                                onDismiss = { showWeeklyDialog = false }
                            )
                        }

                        if (showUpdateDialog) {
                            com.geofield.maps.ui.AppUpdateDialog(
                                serverUrl = state.collabConfig.serverUrl,
                                onToast = { msg ->
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                },
                                onDismiss = { showUpdateDialog = false }
                            )
                        }
                    }

                    if (state.isBusy) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x88000000)),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 8.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(14.dp))
                                    Text(
                                        text = state.busyMessage ?: "Memproses...",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val mime = intent.type?.lowercase().orEmpty()
        val path = uri.toString().lowercase()
        when {
            mime == "application/pdf" || path.endsWith(".pdf") -> {
                viewModel.importPdf(uri, openAfterImport = true)
            }
            mime.contains("kml") || mime.contains("kmz") || mime.contains("dxf") ||
                path.endsWith(".kml") || path.endsWith(".kmz") || path.endsWith(".dxf") -> {
                if (viewModel.uiState.value.activeMap != null) {
                    viewModel.importKmlOrKmz(uri)
                } else {
                    Toast.makeText(
                        this,
                        "Buka peta PDF/OSM terlebih dahulu, lalu impor file KML/KMZ/DXF ini.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun buildShareIntent(file: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(
            this,
            "${applicationContext.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun shareViaQuickShare(file: File, mimeType: String) {
        val baseIntent = buildShareIntent(file, mimeType)
        val candidates = listOf(
            "com.google.android.gms" to "com.google.android.gms.nearby.sharing.ShareSheetActivity",
            "com.google.android.gms" to "com.google.android.gms.nearby.sharing.DirectShareService",
            "com.samsung.android.app.sharelive" to null
        )
        for ((pkg, cls) in candidates) {
            val intent = Intent(baseIntent).apply {
                if (cls != null) setClassName(pkg, cls) else setPackage(pkg)
            }
            if (intent.resolveActivity(packageManager) != null) {
                try {
                    startActivity(intent)
                    return
                } catch (_: Exception) {
                    // Fallback to next candidate
                }
            }
        }
        // Fallback: open system share sheet (which includes Quick Share at top on Android 12+)
        startActivity(Intent.createChooser(baseIntent, "Bagikan via Quick Share (${file.name})"))
    }

    private fun shareViaWhatsApp(file: File, mimeType: String) {
        val baseIntent = buildShareIntent(file, mimeType)
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val waIntent = Intent(baseIntent).setPackage(pkg)
            if (waIntent.resolveActivity(packageManager) != null) {
                try {
                    startActivity(waIntent)
                    return
                } catch (_: Exception) {
                    // Try next package
                }
            }
        }
        Toast.makeText(this, "WhatsApp tidak ditemukan, membuka menu berbagi...", Toast.LENGTH_SHORT).show()
        startActivity(Intent.createChooser(baseIntent, "Bagikan ${file.name}"))
    }

    private fun shareExportedFile(file: File, mimeType: String) {
        val shareIntent = buildShareIntent(file, mimeType)
        startActivity(Intent.createChooser(shareIntent, "Bagikan ${file.name}"))
    }

    private fun openMockLocationSettings() {
        val devEnabled = try {
            Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        } catch (_: Exception) {
            false
        }

        if (devEnabled) {
            val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            try {
                Toast.makeText(
                    this,
                    "Aktifkan Mock Location & pilih aplikasi RTK GNSS Anda di menu 'Pilih aplikasi lokasi tiruan'",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(devIntent)
                return
            } catch (_: Exception) {
                // Fall through to general settings
            }
        }

        // Developer Options not yet enabled: guide user directly to About Phone / Settings
        Toast.makeText(
            this,
            "Aktifkan Mode Pengembang (ketuk Nomor Versi / Build Number 7x), lalu nyalakan Mock Location untuk RTK GNSS",
            Toast.LENGTH_LONG
        ).show()
        val deviceInfoIntent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
        try {
            startActivity(deviceInfoIntent)
        } catch (_: Exception) {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }
}

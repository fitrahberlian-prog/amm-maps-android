package com.geofield.maps.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.data.PdfMapRecord
import com.geofield.maps.data.PlacemarkPresets
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.CoordFormat
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.kml.AvenzaIconCache
import com.geofield.maps.kml.AvenzaSymbol
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.AvenzaSymbolGroup
import com.geofield.maps.kml.KmlFeature
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.location.ElevationSource
import com.geofield.maps.location.GpsLocationState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AvenzaSymbolIcon(
    symbolId: String,
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sym = remember(symbolId) { AvenzaSymbolCatalog.byId(symbolId) }
    val bmp = remember(sym.id) { AvenzaIconCache.getBitmap(context, sym.id) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = sym.displayName,
            contentScale = ContentScale.Fit,
            modifier = modifier.size(size)
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(Color(PlacemarkPresets.parseColorArgb(sym.fallbackColorHex)))
        )
    }
}

/**
 * Picker dialog for selecting WGS 1984 UTM Zone across Indonesia (Auto + Zones 46N to 54S).
 */
@Composable
fun IndonesiaUtmZonePickerDialog(
    selectedZone: IndonesiaUtmZone,
    includeAuto: Boolean = true,
    onSelect: (IndonesiaUtmZone) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val sourceList = remember(includeAuto) {
        if (includeAuto) IndonesiaUtmCatalog.allZones else IndonesiaUtmCatalog.concreteZones
    }
    val filtered = remember(sourceList, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) sourceList
        else sourceList.filter {
            it.id.lowercase().contains(q) ||
                it.label.lowercase().contains(q) ||
                it.regionHint.lowercase().contains(q) ||
                (it.epsg?.toString()?.contains(q) == true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Public, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Zona WGS 1984 UTM Indonesia", fontWeight = FontWeight.Bold)
                    Text(
                        text = "Pilih zona UTM 46N – 54S (EPSG:32646–32754)",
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
                    .heightIn(min = 320.dp, max = 480.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Cari zona / wilayah (51S, Morowali, Kaltim...)") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(filtered, key = { it.id }) { z ->
                        val isSel = z.id == selectedZone.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(z)
                                    onDismiss()
                                }
                                .background(
                                    if (isSel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    else Color.Transparent
                                )
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = z.shortCode,
                                    color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = z.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                                )
                                Text(
                                    text = z.regionHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSel) {
                                Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
fun AvenzaSymbolPickerDialog(
    selectedSymbolId: String,
    recentSymbolIds: List<String>,
    onSelect: (AvenzaSymbol) -> Unit,
    onDismiss: () -> Unit
) {
    var search by remember { mutableStateOf("") }

    val filtered = remember(search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) AvenzaSymbolCatalog.allSymbols
        else AvenzaSymbolCatalog.allSymbols.filter {
            it.displayName.lowercase().contains(q) ||
                it.id.lowercase().contains(q) ||
                it.group.title.lowercase().contains(q)
        }
    }

    val recentSymbols = remember(recentSymbolIds, search) {
        if (search.isNotBlank()) emptyList()
        else recentSymbolIds.map { AvenzaSymbolCatalog.byId(it) }.distinctBy { it.id }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Pilih Simbol Avenza", fontWeight = FontWeight.Bold)
                Text(
                    text = "Kompatibel Avenza Maps",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 340.dp, max = 490.dp)
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Cari simbol (Alert, Parking, Blue Pin...)") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.weight(1f)) {
                    if (recentSymbols.isNotEmpty()) {
                        item(key = "hdr_recent") {
                            SymbolSectionHeader("RECENT")
                        }
                        items(recentSymbols, key = { "rec_${it.id}" }) { sym ->
                            SymbolPickerRow(
                                symbol = sym,
                                isSelected = sym.id.equals(selectedSymbolId, ignoreCase = true),
                                onClick = {
                                    onSelect(sym)
                                    onDismiss()
                                }
                            )
                        }
                    }

                    for (group in AvenzaSymbolGroup.entries) {
                        val itemsInGroup = filtered.filter { it.group == group }
                        if (itemsInGroup.isNotEmpty()) {
                            item(key = "hdr_${group.name}") {
                                SymbolSectionHeader(group.title.uppercase())
                            }
                            items(itemsInGroup, key = { "${group.name}_${it.id}" }) { sym ->
                                SymbolPickerRow(
                                    symbol = sym,
                                    isSelected = sym.id.equals(selectedSymbolId, ignoreCase = true),
                                    onClick = {
                                        onSelect(sym)
                                        onDismiss()
                                    }
                                )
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

@Composable
private fun SymbolSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
private fun SymbolPickerRow(
    symbol: AvenzaSymbol,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else Color.Transparent
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            AvenzaSymbolIcon(symbolId = symbol.id, size = 26.dp)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = symbol.displayName,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        if (isSelected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFEA580C)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Terpilih",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun PlacemarkEditorDialog(
    draft: PlacemarkDraft,
    isGeoreferenced: Boolean,
    gpsState: GpsLocationState,
    selectedUtmZone: IndonesiaUtmZone,
    recentSymbolIds: List<String>,
    autoWatermarkEnabled: Boolean = true,
    onToggleAutoWatermark: (Boolean) -> Unit = {},
    onTakeCameraPhoto: () -> Unit,
    onPickGalleryPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (PlacemarkDraft) -> Unit
) {
    var title by remember(draft.existingId) { mutableStateOf(draft.title) }
    var description by remember(draft.existingId) { mutableStateOf(draft.description) }
    var oreGrade by remember(draft.existingId) { mutableStateOf(draft.oreGrade) }
    var miningMethod by remember(draft.existingId) { mutableStateOf(draft.miningMethod) }
    var assayValue by remember(draft.existingId) { mutableStateOf(draft.assayValue) }
    var category by remember(draft.existingId) { mutableStateOf(draft.category) }
    var folderPath by remember(draft.existingId) { mutableStateOf(draft.folderPath) }
    var symbolId by remember(draft.existingId) { mutableStateOf(draft.symbolId) }
    var showSymbolPicker by remember { mutableStateOf(false) }

    // v5.0 Departmental Field Form Template state
    var template by remember(draft.existingId) {
        mutableStateOf(com.geofield.maps.field.FieldFormTemplate.fromId(draft.attributes["_template"]))
    }
    var dipDeg by remember(draft.existingId) { mutableStateOf(draft.attributes["Dip"] ?: "") }
    var dipDirDeg by remember(draft.existingId) { mutableStateOf(draft.attributes["Dip_Dir"] ?: "") }
    var rockType by remember(draft.existingId) { mutableStateOf(draft.attributes["Litologi"] ?: "") }
    var waterCond by remember(draft.existingId) { mutableStateOf(draft.attributes["Kondisi_Air"] ?: "") }
    var riskLevel by remember(draft.existingId) { mutableStateOf(draft.attributes["Risiko"] ?: "Sedang") }
    var hazardCat by remember(draft.existingId) { mutableStateOf(draft.attributes["Kategori_Bahaya"] ?: "") }
    var picName by remember(draft.existingId) { mutableStateOf(draft.attributes["PIC"] ?: "") }
    var surveyType by remember(draft.existingId) { mutableStateOf(draft.attributes["Tipe_Survey"] ?: "") }
    var benchCode by remember(draft.existingId) { mutableStateOf(draft.attributes["Bench_RL"] ?: "") }

    // Coordinate input mode: Lat/Lon or WGS 1984 UTM Indonesia
    var useUtmInput by remember { mutableStateOf(false) }
    var inputUtmZone by remember(selectedUtmZone, draft.latitude, draft.longitude) {
        val resolved = if (selectedUtmZone.zone != null) {
            selectedUtmZone
        } else {
            val auto = ProjectionMath.wgs84ToUtm(draft.latitude, draft.longitude)
            IndonesiaUtmCatalog.fromZoneAndHemisphere(auto.zone, auto.isSouthern)
        }
        mutableStateOf(if (resolved.zone != null) resolved else IndonesiaUtmCatalog.byId("51S"))
    }
    var showUtmPicker by remember { mutableStateOf(false) }

    var latText by remember(draft.existingId, draft.latitude) {
        mutableStateOf(String.format(Locale.US, "%.6f", draft.latitude))
    }
    var lonText by remember(draft.existingId, draft.longitude) {
        mutableStateOf(String.format(Locale.US, "%.6f", draft.longitude))
    }
    var elevationText by remember(draft.existingId, draft.altitude) {
        mutableStateOf(draft.altitude?.let { String.format(Locale.US, "%.1f", it) } ?: "")
    }

    val initialUtm = remember(draft.latitude, draft.longitude, inputUtmZone) {
        ProjectionMath.wgs84ToUtm(draft.latitude, draft.longitude, inputUtmZone.zone, inputUtmZone.isSouthern)
    }
    var eastingText by remember(draft.existingId, initialUtm.easting) {
        mutableStateOf(String.format(Locale.US, "%.2f", initialUtm.easting))
    }
    var northingText by remember(draft.existingId, initialUtm.northing) {
        mutableStateOf(String.format(Locale.US, "%.2f", initialUtm.northing))
    }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val selectedSymbol = remember(symbolId) { AvenzaSymbolCatalog.byId(symbolId) }

    val quickSymbols = remember(recentSymbolIds) {
        val defaults = listOf(
            "red_pin", "blue_pin", "green_pin", "yellow_pin",
            "orange_pin", "Alert", "Parking", "FirstAid", "blue_pin_classic"
        )
        (recentSymbolIds + defaults).distinct().take(10).map { AvenzaSymbolCatalog.byId(it) }
    }

    val photoBitmap = remember(draft.photoPath) {
        draft.photoPath?.let { p -> if (File(p).exists()) BitmapFactory.decodeFile(p) else null }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = if (draft.existingId == null) "Tambah Titik & Data Lapangan" else "Edit Titik & Data Lapangan",
                    fontWeight = FontWeight.Bold
                )
                if (draft.sourceLayerId != null) {
                    Text(
                        text = "Titik dari Impor KMZ/KML — perubahan akan ikut diekspor",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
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
                // --- Template Form Departemen (Grade Control / Geoteknik / Safety HSE / Pit Survey) ---
                Text(
                    text = "Template Form Departemen",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.geofield.maps.field.FieldFormTemplate.entries.forEach { tpl ->
                        val isSel = template == tpl
                        FilterChip(
                            selected = isSel,
                            onClick = {
                                template = tpl
                                if (draft.existingId == null) symbolId = tpl.defaultSymbolId
                            },
                            label = { Text(tpl.shortLabel, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Nama Titik") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                when (template) {
                    com.geofield.maps.field.FieldFormTemplate.GRADE_CONTROL -> {
                        Text("Klasifikasi Grade Material", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PlacemarkPresets.oreGrades.forEach { grade ->
                                val isSel = oreGrade.equals(grade, ignoreCase = true)
                                FilterChip(
                                    selected = isSel,
                                    onClick = { oreGrade = if (isSel) "" else grade },
                                    label = { Text(grade, style = MaterialTheme.typography.labelMedium) }
                                )
                            }
                        }
                        Text("Metode / Selektivitas", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PlacemarkPresets.miningMethods.forEach { method ->
                                val isSel = miningMethod.equals(method, ignoreCase = true)
                                FilterChip(
                                    selected = isSel,
                                    onClick = { miningMethod = if (isSel) "" else method },
                                    label = { Text(method, style = MaterialTheme.typography.labelMedium) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = assayValue,
                            onValueChange = { assayValue = it },
                            label = { Text("Nilai Assay") },
                            placeholder = { Text("Contoh: 1.85 (% Ni / kadar)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    com.geofield.maps.field.FieldFormTemplate.GEOTEKNIK -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = dipDeg,
                                onValueChange = { dipDeg = it },
                                label = { Text("Dip (°)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = dipDirDeg,
                                onValueChange = { dipDirDeg = it },
                                label = { Text("Dip Direction (°)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text("Litologi / Material", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.geofield.maps.field.FieldTemplateCatalog.rockTypes.forEach { r ->
                                FilterChip(selected = rockType == r, onClick = { rockType = r }, label = { Text(r, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                        Text("Kondisi Air Lereng", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.geofield.maps.field.FieldTemplateCatalog.waterConditions.forEach { w ->
                                FilterChip(selected = waterCond == w, onClick = { waterCond = w }, label = { Text(w, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                    }
                    com.geofield.maps.field.FieldFormTemplate.SAFETY_HSE -> {
                        Text("Tingkat Risiko Bahaya", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.geofield.maps.field.FieldTemplateCatalog.riskLevels.forEach { lv ->
                                FilterChip(selected = riskLevel == lv, onClick = { riskLevel = lv }, label = { Text(lv, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                        Text("Kategori Bahaya", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.geofield.maps.field.FieldTemplateCatalog.hazardCategories.forEach { hc ->
                                FilterChip(selected = hazardCat == hc, onClick = { hazardCat = hc }, label = { Text(hc, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                        OutlinedTextField(
                            value = picName,
                            onValueChange = { picName = it },
                            label = { Text("PIC / Penanggung Jawab") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    com.geofield.maps.field.FieldFormTemplate.PIT_SURVEY -> {
                        Text("Jenis Titik Survey", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.geofield.maps.field.FieldTemplateCatalog.surveyPointTypes.forEach { st ->
                                FilterChip(selected = surveyType == st, onClick = { surveyType = st }, label = { Text(st, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                        OutlinedTextField(
                            value = benchCode,
                            onValueChange = { benchCode = it },
                            label = { Text("Kode Patok / Target Bench RL") },
                            placeholder = { Text("Contoh: BM-12 / RL 145") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Auto-Watermark Survey Photo Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Watermark Foto Survey AMM", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text("Stempel UTM, RL, Kompas, Grade & Tanggal otomatis", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = autoWatermarkEnabled, onCheckedChange = onToggleAutoWatermark)
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Keterangan / Deskripsi Lapangan") },
                    placeholder = { Text("Contoh: Dome ready, testpit ulang, kondisi front...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                // Avenza Symbol selector card
                Text(
                    text = "Simbol Avenza",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showSymbolPicker = true }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.Center
                        ) {
                            AvenzaSymbolIcon(symbolId = selectedSymbol.id, size = 30.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = selectedSymbol.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${selectedSymbol.group.title} • Ketuk untuk 42 simbol",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // Quick-pick favorite Avenza symbols row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickSymbols.forEach { sym ->
                        val isSel = sym.id.equals(symbolId, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSel) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .border(
                                    width = if (isSel) 2.dp else 1.dp,
                                    color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { symbolId = sym.id },
                            contentAlignment = Alignment.Center
                        ) {
                            AvenzaSymbolIcon(symbolId = sym.id, size = 28.dp)
                        }
                    }
                }

                // Photo attachment: Direct Camera + Gallery
                Text(
                    text = "Dokumentasi Foto Lapangan",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onTakeCameraPhoto,
                        colors = ButtonDefaults.buttonColors(containerColor = ForestPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Kamera")
                    }
                    OutlinedButton(
                        onClick = onPickGalleryPhoto,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Image, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Galeri")
                    }
                }
                if (photoBitmap != null && draft.photoPath != null) {
                    var showZoomPhoto by remember { mutableStateOf(false) }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            bitmap = photoBitmap.asImageBitmap(),
                            contentDescription = "Lampiran Foto",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showZoomPhoto = true }
                        )
                        IconButton(
                            onClick = onRemovePhoto,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .background(Color(0xAA000000), CircleShape)
                                .size(28.dp)
                        ) {
                            Icon(Icons.Default.Close, "Hapus Foto", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (showZoomPhoto) {
                        FullscreenPhotoZoomDialog(
                            photoPath = draft.photoPath,
                            title = title.ifBlank { "Foto Lapangan" },
                            onDismiss = { showZoomPhoto = false }
                        )
                    }
                }

                // Folder / Grup KMZ
                OutlinedTextField(
                    value = folderPath,
                    onValueChange = { folderPath = it },
                    label = { Text("Folder / Grup KMZ (opsional)") },
                    placeholder = { Text("Contoh: Peta IJK MYA W42") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Category chips
                Text("Kategori", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlacemarkPresets.categories.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                // Coordinates (WGS84 Lat/Lon or WGS84 UTM Indonesia) & Elevation
                if (isGeoreferenced) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = !useUtmInput,
                                onClick = {
                                    if (useUtmInput) {
                                        val e = eastingText.trim().replace(",", ".").toDoubleOrNull()
                                        val n = northingText.trim().replace(",", ".").toDoubleOrNull()
                                        if (e != null && n != null && inputUtmZone.zone != null && inputUtmZone.isSouthern != null) {
                                            val g = ProjectionMath.utmToWgs84(e, n, inputUtmZone.zone!!, inputUtmZone.isSouthern!!)
                                            latText = String.format(Locale.US, "%.6f", g.latitude)
                                            lonText = String.format(Locale.US, "%.6f", g.longitude)
                                        }
                                        useUtmInput = false
                                    }
                                },
                                label = { Text("Lat/Lon", style = MaterialTheme.typography.labelSmall) }
                            )
                            FilterChip(
                                selected = useUtmInput,
                                onClick = {
                                    if (!useUtmInput) {
                                        val la = latText.trim().replace(",", ".").toDoubleOrNull()
                                        val lo = lonText.trim().replace(",", ".").toDoubleOrNull()
                                        if (la != null && lo != null) {
                                            val u = ProjectionMath.wgs84ToUtm(la, lo, inputUtmZone.zone, inputUtmZone.isSouthern)
                                            eastingText = String.format(Locale.US, "%.2f", u.easting)
                                            northingText = String.format(Locale.US, "%.2f", u.northing)
                                        }
                                        useUtmInput = true
                                    }
                                },
                                label = { Text("UTM ${inputUtmZone.shortCode}", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        if (gpsState.hasFix) {
                            TextButton(
                                onClick = {
                                    val la = gpsState.latitude!!
                                    val lo = gpsState.longitude!!
                                    latText = String.format(Locale.US, "%.6f", la)
                                    lonText = String.format(Locale.US, "%.6f", lo)
                                    gpsState.altitude?.let { alt ->
                                        elevationText = String.format(Locale.US, "%.1f", alt)
                                    }
                                    val u = ProjectionMath.wgs84ToUtm(la, lo, inputUtmZone.zone, inputUtmZone.isSouthern)
                                    eastingText = String.format(Locale.US, "%.2f", u.easting)
                                    northingText = String.format(Locale.US, "%.2f", u.northing)
                                }
                            ) {
                                Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("GPS", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    if (!useUtmInput) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = latText,
                                onValueChange = { latText = it; errorMsg = null },
                                label = { Text("Latitude") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = lonText,
                                onValueChange = { lonText = it; errorMsg = null },
                                label = { Text("Longitude") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showUtmPicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Public, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(inputUtmZone.label, style = MaterialTheme.typography.labelMedium)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = eastingText,
                                onValueChange = { eastingText = it; errorMsg = null },
                                label = { Text("Easting (mE)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = northingText,
                                onValueChange = { northingText = it; errorMsg = null },
                                label = { Text("Northing (mN)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Elevation (m / MDPL) input with 1-tap fill from calibrated GPS + Barometer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = elevationText,
                        onValueChange = { elevationText = it },
                        label = { Text("Elevasi (m MDPL)") },
                        placeholder = {
                            Text(
                                gpsState.altitude?.let { String.format(Locale.US, "%.1f (%s)", it, gpsState.elevationSource.shortLabel) }
                                    ?: "Contoh: 145.5"
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    if (gpsState.altitude != null) {
                        OutlinedButton(
                            onClick = {
                                elevationText = String.format(Locale.US, "%.1f", gpsState.altitude)
                            }
                        ) {
                            Icon(Icons.Default.Terrain, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(gpsState.elevationSource.shortLabel, style = MaterialTheme.typography.labelSmall)
                        }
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
                    val resolvedGeo: GeoPoint? = if (!isGeoreferenced) {
                        GeoPoint(draft.latitude, draft.longitude)
                    } else if (!useUtmInput) {
                        val lat = latText.trim().replace(",", ".").toDoubleOrNull()
                        val lon = lonText.trim().replace(",", ".").toDoubleOrNull()
                        if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                            GeoPoint(lat, lon)
                        } else null
                    } else {
                        val e = eastingText.trim().replace(",", ".").toDoubleOrNull()
                        val n = northingText.trim().replace(",", ".").toDoubleOrNull()
                        val z = inputUtmZone.zone
                        val s = inputUtmZone.isSouthern
                        if (e != null && n != null && z != null && s != null) {
                            val g = ProjectionMath.utmToWgs84(e, n, z, s)
                            if (g.latitude in -90.0..90.0 && g.longitude in -180.0..180.0) g else null
                        } else null
                    }

                    if (isGeoreferenced && resolvedGeo == null) {
                        errorMsg = "Koordinat tidak valid. Periksa kembali angka yang dimasukkan."
                        return@Button
                    }

                    val parsedAlt = elevationText.trim().replace(",", ".").toDoubleOrNull()
                    val sym = AvenzaSymbolCatalog.byId(symbolId)
                    val mergedAttrs = draft.attributes.toMutableMap()
                    mergedAttrs["_template"] = template.id
                    when (template) {
                        com.geofield.maps.field.FieldFormTemplate.GEOTEKNIK -> {
                            if (dipDeg.isNotBlank()) mergedAttrs["Dip"] = dipDeg.trim()
                            if (dipDirDeg.isNotBlank()) mergedAttrs["Dip_Dir"] = dipDirDeg.trim()
                            if (rockType.isNotBlank()) mergedAttrs["Litologi"] = rockType
                            if (waterCond.isNotBlank()) mergedAttrs["Kondisi_Air"] = waterCond
                        }
                        com.geofield.maps.field.FieldFormTemplate.SAFETY_HSE -> {
                            if (riskLevel.isNotBlank()) mergedAttrs["Risiko"] = riskLevel
                            if (hazardCat.isNotBlank()) mergedAttrs["Kategori_Bahaya"] = hazardCat
                            if (picName.isNotBlank()) mergedAttrs["PIC"] = picName.trim()
                        }
                        com.geofield.maps.field.FieldFormTemplate.PIT_SURVEY -> {
                            if (surveyType.isNotBlank()) mergedAttrs["Tipe_Survey"] = surveyType
                            if (benchCode.isNotBlank()) mergedAttrs["Bench_RL"] = benchCode.trim()
                        }
                        else -> Unit
                    }
                    onSave(
                        draft.copy(
                            title = title.trim().ifBlank { "Titik Tanpa Nama" },
                            description = description.trim(),
                            oreGrade = oreGrade.trim(),
                            miningMethod = miningMethod.trim(),
                            assayValue = assayValue.trim(),
                            category = category,
                            folderPath = folderPath.trim(),
                            symbolId = sym.id,
                            colorHex = sym.fallbackColorHex,
                            attributes = mergedAttrs,
                            latitude = resolvedGeo?.latitude ?: 0.0,
                            longitude = resolvedGeo?.longitude ?: 0.0,
                            altitude = parsedAlt
                        )
                    )
                }
            ) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )

    if (showSymbolPicker) {
        AvenzaSymbolPickerDialog(
            selectedSymbolId = symbolId,
            recentSymbolIds = recentSymbolIds,
            onSelect = { sym -> symbolId = sym.id },
            onDismiss = { showSymbolPicker = false }
        )
    }

    if (showUtmPicker) {
        IndonesiaUtmZonePickerDialog(
            selectedZone = inputUtmZone,
            includeAuto = false,
            onSelect = { z ->
                inputUtmZone = z
                val la = latText.trim().replace(",", ".").toDoubleOrNull()
                val lo = lonText.trim().replace(",", ".").toDoubleOrNull()
                if (la != null && lo != null) {
                    val u = ProjectionMath.wgs84ToUtm(la, lo, z.zone, z.isSouthern)
                    eastingText = String.format(Locale.US, "%.2f", u.easting)
                    northingText = String.format(Locale.US, "%.2f", u.northing)
                }
            },
            onDismiss = { showUtmPicker = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlacemarkDetailSheet(
    placemark: UserPlacemark,
    isGeoreferenced: Boolean,
    selectedUtmZone: IndonesiaUtmZone,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onStakeout: (() -> Unit)? = null,
    onCopied: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val dateStr = remember(placemark.createdAt) {
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(placemark.createdAt))
    }
    val photoBitmap = remember(placemark.photoPath) {
        placemark.photoPath?.let { p -> if (File(p).exists()) BitmapFactory.decodeFile(p) else null }
    }
    val geoPt = GeoPoint(placemark.latitude, placemark.longitude, placemark.altitude)
    val sym = remember(placemark.symbolId) { AvenzaSymbolCatalog.byId(placemark.symbolId) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    AvenzaSymbolIcon(symbolId = sym.id, size = 34.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = placemark.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = buildString {
                            append(sym.displayName)
                            if (placemark.folderPath.isNotBlank()) append(" • ${placemark.folderPath}")
                            else append(" • ${placemark.category}")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 3.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (placemark.isImportedFromKmz) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = if (placemark.isImportedFromKmz) "Impor KMZ/KML" else "Titik Lapangan",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (placemark.isImportedFromKmz) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = dateStr,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Live Collaboration User Attribution card
            val authorSummary = placemark.collabAuthorSummary()
            if (authorSummary.isNotBlank()) {
                val updatedTimeStr = remember(placemark.updatedAt) {
                    SimpleDateFormat("HH:mm, dd MMM", Locale.getDefault()).format(Date(placemark.updatedAt))
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Diperbarui oleh: $authorSummary • $updatedTimeStr",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        if (placemark.collabCreatedBy.isNotBlank() && placemark.collabCreatedBy != placemark.collabUpdatedBy) {
                            Text(
                                text = "Dibuat pertama oleh: ${placemark.collabCreatedBy}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            // Mining attributes highlight card (SAP 1/2/3/Low grade, Selective/Non Selective, Assay)
            if (placemark.oreGrade.isNotBlank() || placemark.miningMethod.isNotBlank() || placemark.assayValue.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (placemark.oreGrade.isNotBlank()) {
                            Column(Modifier.weight(1f)) {
                                Text("Grade", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                                Text(placemark.oreGrade, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        if (placemark.miningMethod.isNotBlank()) {
                            Column(Modifier.weight(1f)) {
                                Text("Selektivitas", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                                Text(placemark.miningMethod, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        if (placemark.assayValue.isNotBlank()) {
                            Column(Modifier.weight(1f)) {
                                Text("Assay", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                                Text(placemark.assayValue, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        text = "Keterangan / Deskripsi",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = placemark.description.ifBlank { "(Belum ada keterangan — tekan Edit untuk menambahkan)" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (placemark.description.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (photoBitmap != null && placemark.photoPath != null) {
                var showZoomPhoto by remember { mutableStateOf(false) }
                val ctx = LocalContext.current
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            bitmap = photoBitmap.asImageBitmap(),
                            contentDescription = placemark.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showZoomPhoto = true }
                        )
                        Surface(
                            color = Color(0xAA000000),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = "Ketuk perbesar",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val ok = savePhotoToGallery(ctx, placemark.photoPath, placemark.title)
                            android.widget.Toast.makeText(
                                ctx,
                                if (ok) "Foto tersimpan ke Galeri" else "Gagal menyimpan foto",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Simpan Foto ke Galeri")
                    }
                }
                if (showZoomPhoto) {
                    FullscreenPhotoZoomDialog(
                        photoPath = placemark.photoPath,
                        title = placemark.title,
                        onDismiss = { showZoomPhoto = false }
                    )
                }
            }

            if (isGeoreferenced) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val utm = GeoMath.formatCoordinate(geoPt, CoordFormat.UTM, selectedUtmZone)
                        val dd = GeoMath.formatCoordinate(geoPt, CoordFormat.DECIMAL)
                        val dms = GeoMath.formatCoordinate(geoPt, CoordFormat.DMS)
                        val elevCopy = placemark.altitude?.let { String.format(Locale.US, " | Elev: %.1f m", it) } ?: ""
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Koordinat & Elevasi (WGS 1984)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString("$utm | $dd$elevCopy"))
                                    onCopied("Koordinat disalin")
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Salin", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text("UTM: $utm", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("DD:  $dd", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Text("DMS: $dms", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        placemark.altitude?.let { alt ->
                            Text(
                                text = String.format(Locale.US, "Elevasi: %.1f m (MDPL)", alt),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        placemark.gpsAccuracyMeters?.let {
                            Text(
                                text = "Akurasi GPS saat dicatat: ±${it.toInt()} meter",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (placemark.attributes.isNotEmpty()) {
                val skip = setOf("description", "kategori", "grade", "selektivitas", "assay", "elevasi")
                val filteredAttrs = placemark.attributes.filterKeys { it.lowercase() !in skip }
                if (filteredAttrs.isNotEmpty()) {
                    Text(
                        text = "Atribut Tambahan (KMZ/KML)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            filteredAttrs.entries.forEachIndexed { idx, (k, v) ->
                                if (idx > 0) HorizontalDivider()
                                Row(Modifier.fillMaxWidth()) {
                                    Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
                                    Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(0.55f))
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onEdit, modifier = Modifier.weight(1.15f)) {
                    Icon(Icons.Default.Edit, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Edit")
                }
                if (isGeoreferenced && onStakeout != null) {
                    Button(
                        onClick = onStakeout,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEA580C), contentColor = Color.White),
                        modifier = Modifier.weight(1.2f)
                    ) {
                        Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Stakeout")
                    }
                }
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(0.85f)
                ) {
                    Icon(Icons.Default.Delete, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Hapus")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KmlFeatureDetailSheet(
    layerName: String,
    feature: KmlFeature,
    selectedUtmZone: IndonesiaUtmZone,
    onDismiss: () -> Unit,
    onCopied: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val geomLabel = remember(feature) {
        val types = feature.geometries.map {
            when (it) {
                is KmlGeometry.Point -> "Titik (Point)"
                is KmlGeometry.LineString -> "Garis (${it.coordinates.size} vertex)"
                is KmlGeometry.Polygon -> "Poligon (${it.outerBoundary.size} vertex)"
            }
        }.distinct()
        types.joinToString(", ")
    }
    val primaryGeo = remember(feature) { feature.primaryGeoPoint() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = feature.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = buildString {
                    append("Layer: $layerName")
                    if (feature.folderPath.isNotBlank()) append(" • ${feature.folderPath}")
                    append(" • $geomLabel")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (feature.description.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Deskripsi KML/KMZ", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(feature.description, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (primaryGeo != null) {
                val utm = GeoMath.formatCoordinate(primaryGeo, CoordFormat.UTM, selectedUtmZone)
                val dd = GeoMath.formatCoordinate(primaryGeo, CoordFormat.DECIMAL)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Koordinat", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            Text("UTM: $utm", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            Text("DD:  $dd", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            primaryGeo.altitude?.let { alt ->
                                Text(
                                    text = String.format(Locale.US, "Elevasi: %.1f m", alt),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(utm))
                            onCopied("Koordinat fitur disalin")
                        }) {
                            Icon(Icons.Default.ContentCopy, "Salin koordinat")
                        }
                    }
                }
            }

            if (feature.attributes.isNotEmpty()) {
                Text(
                    text = "Atribut Data (ExtendedData)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        feature.attributes.entries.forEachIndexed { idx, (k, v) ->
                            if (idx > 0) HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
                                Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(0.55f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayersAndPointsSheet(
    kmlLayers: List<KmlLayerRecord>,
    placemarks: List<UserPlacemark>,
    showUserPlacemarks: Boolean,
    onToggleUserPlacemarks: (Boolean) -> Unit,
    showMapLabels: Boolean = true,
    onToggleMapLabels: () -> Unit = {},
    isCollabActive: Boolean = false,
    onToggleLayer: (String, Boolean) -> Unit,
    onDeleteLayer: (KmlLayerRecord) -> Unit,
    onImportKmlClick: () -> Unit,
    onSelectPlacemark: (UserPlacemark) -> Unit,
    onEditPlacemark: (UserPlacemark) -> Unit,
    onDeletePlacemark: (UserPlacemark) -> Unit,
    onDeletePlacemarksBatch: (Set<String>) -> Unit = {},
    onStartMultiStakeout: (List<UserPlacemark>) -> Unit = {},
    completedStakeoutLabels: Set<String> = emptySet(),
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedGradeFilter by remember { mutableStateOf<String?>(null) }
    var selectedMethodFilter by remember { mutableStateOf<String?>(null) }
    var todayOnly by remember { mutableStateOf(false) }

    // v7.3.0 Multi-Select Delete & Confirmation state
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedPointIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDeleteIds by remember { mutableStateOf<Set<String>?>(null) }
    var confirmDeleteLayer by remember { mutableStateOf<KmlLayerRecord?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 380.dp, max = 640.dp)
                .padding(bottom = 16.dp)
        ) {
            // Global Map Labels toggle (moved from 3-dot menu for cleaner toolbar)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Tampilkan Label Peta", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Switch(checked = showMapLabels, onCheckedChange = { onToggleMapLabels() })
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Semua Titik (${placemarks.size})") },
                    icon = { Icon(Icons.Default.Place, null, modifier = Modifier.size(18.dp)) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        isSelectionMode = false
                        selectedPointIds = emptySet()
                    },
                    text = { Text("Layer KML/DXF (${kmlLayers.size})") },
                    icon = { Icon(Icons.Default.Layers, null, modifier = Modifier.size(18.dp)) }
                )
            }

            if (selectedTab == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Tampilkan titik buatan sendiri", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = showUserPlacemarks, onCheckedChange = onToggleUserPlacemarks)
                }

                // Grade summary count bar
                val sap1Count = remember(placemarks) { placemarks.count { it.oreGrade.equals("SAP 1", true) } }
                val sap2Count = remember(placemarks) { placemarks.count { it.oreGrade.equals("SAP 2", true) } }
                val sap3Count = remember(placemarks) { placemarks.count { it.oreGrade.equals("SAP 3", true) } }
                val lgCount = remember(placemarks) { placemarks.count { it.oreGrade.contains("Low", true) } }
                if (sap1Count + sap2Count + sap3Count + lgCount > 0) {
                    Text(
                        text = "Ringkasan Grade: SAP 1 ($sap1Count) • SAP 2 ($sap2Count) • SAP 3 ($sap3Count) • Low Grade ($lgCount)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }

                // Smart Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedGradeFilter == null && selectedMethodFilter == null && !todayOnly,
                        onClick = {
                            selectedGradeFilter = null
                            selectedMethodFilter = null
                            todayOnly = false
                        },
                        label = { Text("Semua") }
                    )
                    listOf("SAP 1", "SAP 2", "SAP 3", "Low Grade").forEach { g ->
                        FilterChip(
                            selected = selectedGradeFilter == g,
                            onClick = { selectedGradeFilter = if (selectedGradeFilter == g) null else g },
                            label = { Text(g) }
                        )
                    }
                    listOf("Selective", "Non Selective").forEach { m ->
                        FilterChip(
                            selected = selectedMethodFilter == m,
                            onClick = { selectedMethodFilter = if (selectedMethodFilter == m) null else m },
                            label = { Text(m) }
                        )
                    }
                    FilterChip(
                        selected = todayOnly,
                        onClick = { todayOnly = !todayOnly },
                        label = { Text("Hari Ini") }
                    )
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Cari nama, SAP 1/2/3, Assay, keterangan, simbol...") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )

                val filtered = remember(placemarks, searchQuery, selectedGradeFilter, selectedMethodFilter, todayOnly) {
                    val q = searchQuery.trim().lowercase()
                    val startOfToday = java.util.Calendar.getInstance().apply {
                        set(java.util.Calendar.HOUR_OF_DAY, 0)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    placemarks.filter { pm ->
                        val matchesQuery = q.isEmpty() ||
                            pm.title.lowercase().contains(q) ||
                            pm.description.lowercase().contains(q) ||
                            pm.oreGrade.lowercase().contains(q) ||
                            pm.miningMethod.lowercase().contains(q) ||
                            pm.assayValue.lowercase().contains(q) ||
                            pm.category.lowercase().contains(q) ||
                            pm.folderPath.lowercase().contains(q) ||
                            pm.collabUpdatedBy.lowercase().contains(q) ||
                            AvenzaSymbolCatalog.byId(pm.symbolId).displayName.lowercase().contains(q)
                        val matchesGrade = selectedGradeFilter == null || pm.oreGrade.equals(selectedGradeFilter, ignoreCase = true)
                        val matchesMethod = selectedMethodFilter == null || pm.miningMethod.equals(selectedMethodFilter, ignoreCase = true)
                        val matchesToday = !todayOnly || pm.createdAt >= startOfToday
                        matchesQuery && matchesGrade && matchesMethod && matchesToday
                    }
                }

                // Batch Delete & Multi-Select Toolbar
                if (filtered.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isSelectionMode) {
                            OutlinedButton(
                                onClick = {
                                    isSelectionMode = true
                                    selectedPointIds = emptySet()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Checklist, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pilih Hapus", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { confirmBatchDeleteIds = filtered.map { it.id }.toSet() },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.DeleteSweep, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Hapus Semua (${filtered.size})", maxLines = 1)
                            }
                        } else {
                            val allFilteredIds = filtered.map { it.id }.toSet()
                            val allSelected = selectedPointIds.containsAll(allFilteredIds) && allFilteredIds.isNotEmpty()
                            TextButton(
                                onClick = {
                                    selectedPointIds = if (allSelected) emptySet() else allFilteredIds
                                }
                            ) {
                                Text(if (allSelected) "Batal Semua" else "Pilih Semua")
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    isSelectionMode = false
                                    selectedPointIds = emptySet()
                                }
                            ) {
                                Text("Batal")
                            }
                            Button(
                                onClick = {
                                    if (selectedPointIds.isNotEmpty()) {
                                        confirmBatchDeleteIds = selectedPointIds
                                    }
                                },
                                enabled = selectedPointIds.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Hapus (${selectedPointIds.size})")
                            }
                        }
                    }
                }

                if (!isSelectionMode && filtered.size >= 2) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onStartMultiStakeout(filtered)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mulai Multi-Stakeout Berurutan (${filtered.size} patok)")
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                }

                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (placemarks.isEmpty()) "Belum ada titik. Tekan \"Tambah Titik\" atau impor KMZ/CSV." else "Titik tidak ditemukan.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(filtered, key = { it.id }) { pm ->
                            val miningInfo = pm.miningSummary()
                            val isStakedDone = pm.title in completedStakeoutLabels
                            val isChecked = pm.id in selectedPointIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isSelectionMode) {
                                            selectedPointIds = if (isChecked) selectedPointIds - pm.id else selectedPointIds + pm.id
                                        } else {
                                            onSelectPlacemark(pm)
                                            onDismiss()
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isSelectionMode) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedPointIds = if (checked) selectedPointIds + pm.id else selectedPointIds - pm.id
                                        }
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                AvenzaSymbolIcon(symbolId = pm.symbolId, size = 28.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(pm.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (isStakedDone) {
                                            Text("✓", color = Color(0xFF16A34A), fontWeight = FontWeight.ExtraBold)
                                        }
                                    }
                                    if (miningInfo.isNotBlank()) {
                                        Text(
                                            text = miningInfo,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    val authorInfo = pm.collabAuthorSummary()
                                    if (authorInfo.isNotBlank()) {
                                        Text(
                                            text = "Oleh: $authorInfo",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (pm.description.isNotBlank()) {
                                        Text(
                                            pm.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = buildString {
                                            append(if (pm.isImportedFromKmz) "KMZ • " else "")
                                            append(AvenzaSymbolCatalog.byId(pm.symbolId).displayName)
                                            pm.altitude?.let { alt ->
                                                append(String.format(Locale.US, " • ▲%.1fm", alt))
                                            }
                                            append(" • ")
                                            append(String.format(Locale.US, "%.5f, %.5f", pm.latitude, pm.longitude))
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!isSelectionMode) {
                                    IconButton(onClick = {
                                        onDismiss()
                                        onEditPlacemark(pm)
                                    }) {
                                        Icon(Icons.Default.Edit, "Edit titik", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { onDeletePlacemark(pm) }) {
                                        Icon(Icons.Default.Delete, "Hapus titik", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Button(
                        onClick = {
                            onDismiss()
                            onImportKmlClick()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Impor File KML / KMZ / DXF / CSV")
                    }
                }

                if (kmlLayers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Belum ada layer KML/KMZ/DXF yang dimuat pada peta ini.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(kmlLayers, key = { it.id }) { layer ->
                            val importedCount = remember(placemarks, layer.id) {
                                placemarks.count { it.sourceLayerId == layer.id }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = layer.isVisible,
                                    onCheckedChange = { onToggleLayer(layer.id, it) }
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(layer.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = "$importedCount titik (ikut terhapus saat hapus layer) • ${layer.featureCount} total fitur",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { confirmDeleteLayer = layer }) {
                                    Icon(Icons.Default.Delete, "Hapus layer KML/KMZ", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }
    }

    confirmBatchDeleteIds?.let { idsToDelete ->
        AlertDialog(
            onDismissRequest = { confirmBatchDeleteIds = null },
            title = { Text("Hapus ${idsToDelete.size} Titik?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    buildString {
                        append("Anda akan menghapus ${idsToDelete.size} titik secara permanen dari peta ini.")
                        if (isCollabActive) {
                            append("\n\nRoom Kolaborasi Live sedang aktif: penghapusan ini juga akan otomatis disinkronkan ke perangkat tim lain.")
                        }
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeletePlacemarksBatch(idsToDelete)
                        confirmBatchDeleteIds = null
                        selectedPointIds = emptySet()
                        isSelectionMode = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Hapus (${idsToDelete.size})")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDeleteIds = null }) { Text("Batal") }
            }
        )
    }

    confirmDeleteLayer?.let { layer ->
        val count = placemarks.count { it.sourceLayerId == layer.id }
        AlertDialog(
            onDismissRequest = { confirmDeleteLayer = null },
            title = { Text("Hapus Layer KML/KMZ?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    buildString {
                        append("Hapus layer \"${layer.name}\"")
                        if (count > 0) append(" beserta $count titik/pin yang berasal dari file ini")
                        append("?")
                        if (isCollabActive && count > 0) {
                            append("\n\nPenghapusan titik akan ikut tersinkron ke Room Kolaborasi Live.")
                        }
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteLayer(layer)
                        confirmDeleteLayer = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Hapus Layer")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteLayer = null }) { Text("Batal") }
            }
        )
    }
}

/**
 * Live GPS + Barometer Elevation status & optional Benchmark (BM) calibration dialog.
 */
@Composable
fun ElevationCalibrationDialog(
    gpsState: GpsLocationState,
    onCalibrateManual: (Double) -> Unit,
    onResetAuto: () -> Unit,
    onStartGps: () -> Unit,
    onDismiss: () -> Unit
) {
    var manualBmText by remember {
        mutableStateOf(gpsState.altitude?.let { String.format(Locale.US, "%.1f", it) } ?: "")
    }
    var errMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Terrain, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("Elevasi & Barometer", fontWeight = FontWeight.Bold)
                    Text(
                        text = gpsState.elevationSource.detailLabel,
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
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "ELEVASI SAAT INI",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                        Text(
                            text = gpsState.altitude?.let { String.format(Locale.US, "%.1f m", it) } ?: "--.- m",
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Sumber: ${gpsState.elevationSource.shortLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        InfoRow(
                            "Sensor Barometer",
                            if (gpsState.hasBarometer) "Tersedia" else "Tidak tersedia"
                        )
                        gpsState.rawGpsAltitude?.let { raw ->
                            InfoRow("Elevasi GPS Mentah", String.format(Locale.US, "%.1f m", raw))
                        }
                        gpsState.pressureHpa?.let { p ->
                            InfoRow(
                                "Tekanan Udara / QNH",
                                String.format(Locale.US, "%.2f hPa (Ref: %.2f hPa)", p, gpsState.seaLevelPressureHpa)
                            )
                        }
                    }
                }

                if (!gpsState.isTracking) {
                    Button(
                        onClick = onStartGps,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Aktifkan GPS & Barometer")
                    }
                }

                if (gpsState.hasBarometer) {
                    Text(
                        text = "Kalibrasi Manual Benchmark (Opsional)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = manualBmText,
                        onValueChange = { manualBmText = it; errMsg = null },
                        label = { Text("Elevasi BM Diketahui (meter)") },
                        placeholder = { Text("Contoh: 145.0") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (errMsg != null) {
                        Text(errMsg!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val v = manualBmText.trim().replace(",", ".").toDoubleOrNull()
                                if (v == null || v !in -500.0..10000.0) {
                                    errMsg = "Masukkan angka elevasi yang valid (-500 s/d 10000 m)"
                                } else {
                                    onCalibrateManual(v)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Set BM")
                        }
                        if (gpsState.elevationSource == ElevationSource.MANUAL_BARO_CALIBRATED) {
                            OutlinedButton(
                                onClick = onResetAuto,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Auto GPS")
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

@Composable
fun MapInfoDialog(
    map: PdfMapRecord,
    selectedUtmZone: IndonesiaUtmZone,
    onPickUtmZone: () -> Unit,
    onStartCalibration: () -> Unit,
    onDismiss: () -> Unit
) {
    val t = map.transform
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (map.isOsmMap) "Informasi Peta OSM" else "Informasi Peta GeoPDF", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoRow("Nama Peta", map.name)
                InfoRow("Status Georef", if (map.isOsmMap || t.isGeoreferenced) "Tergeoreferensi ✓" else "Belum Tergeoreferensi")
                InfoRow("Standar", t.standard)
                InfoRow("CRS Peta", t.crsName)
                InfoRow("Zona UTM Tampilan", "${selectedUtmZone.label} (${selectedUtmZone.regionHint})")
                if (!map.isOsmMap) {
                    InfoRow("Ukuran Halaman", "${t.pageWidthPt.toInt()} × ${t.pageHeightPt.toInt()} pt (${map.pageCount} hal)")
                    if (t.isGeoreferenced) {
                        InfoRow("Batas Lintang", String.format(Locale.US, "%.5f .. %.5f", t.minLat, t.maxLat))
                        InfoRow("Batas Bujur", String.format(Locale.US, "%.5f .. %.5f", t.minLon, t.maxLon))
                    }
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onPickUtmZone()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Public, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pilih Zona WGS 1984 UTM Indonesia")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        },
        dismissButton = if (!map.isOsmMap) {
            {
                TextButton(onClick = {
                    onDismiss()
                    onStartCalibration()
                }) {
                    Text("Kalibrasi 2-Titik")
                }
            }
        } else null
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun CalibrationCoordDialog(
    pointNumber: Int,
    defaultUtmZone: IndonesiaUtmZone,
    onDismiss: () -> Unit,
    onConfirm: (GeoPoint) -> Unit
) {
    var useUtm by remember { mutableStateOf(true) }
    var calZone by remember(defaultUtmZone) {
        mutableStateOf(if (defaultUtmZone.zone != null) defaultUtmZone else IndonesiaUtmCatalog.byId("51S"))
    }
    var showZonePicker by remember { mutableStateOf(false) }

    var latText by remember { mutableStateOf("") }
    var lonText by remember { mutableStateOf("") }
    var eastingText by remember { mutableStateOf("") }
    var northingText by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Koordinat Titik Kalibrasi $pointNumber") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Masukkan koordinat pada posisi crosshair saat ini (format UTM Indonesia atau Lat/Lon).",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = useUtm,
                        onClick = { useUtm = true; err = null },
                        label = { Text("WGS 84 UTM (${calZone.shortCode})") }
                    )
                    FilterChip(
                        selected = !useUtm,
                        onClick = { useUtm = false; err = null },
                        label = { Text("Lat / Lon") }
                    )
                }

                if (useUtm) {
                    OutlinedButton(
                        onClick = { showZonePicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Public, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(calZone.label, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedTextField(
                        value = eastingText,
                        onValueChange = { eastingText = it; err = null },
                        label = { Text("Easting (mE) — contoh: 365120") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = northingText,
                        onValueChange = { northingText = it; err = null },
                        label = { Text("Northing (mN) — contoh: 9707240") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = latText,
                        onValueChange = { latText = it; err = null },
                        label = { Text("Latitude (contoh: -2.647823)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = lonText,
                        onValueChange = { lonText = it; err = null },
                        label = { Text("Longitude (contoh: 121.786126)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (err != null) {
                    Text(err!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val geo: GeoPoint? = if (useUtm) {
                    val e = eastingText.trim().replace(",", ".").toDoubleOrNull()
                    val n = northingText.trim().replace(",", ".").toDoubleOrNull()
                    val z = calZone.zone
                    val s = calZone.isSouthern
                    if (e != null && n != null && z != null && s != null) {
                        val g = ProjectionMath.utmToWgs84(e, n, z, s)
                        if (g.latitude in -90.0..90.0 && g.longitude in -180.0..180.0) g else null
                    } else null
                } else {
                    val lat = latText.trim().replace(",", ".").toDoubleOrNull()
                    val lon = lonText.trim().replace(",", ".").toDoubleOrNull()
                    if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                        GeoPoint(lat, lon)
                    } else null
                }

                if (geo == null) {
                    err = "Masukkan angka koordinat yang valid."
                } else {
                    onConfirm(geo)
                }
            }) {
                Text(if (pointNumber == 1) "Lanjut ke Titik 2" else "Terapkan Kalibrasi")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )

    if (showZonePicker) {
        IndonesiaUtmZonePickerDialog(
            selectedZone = calZone,
            includeAuto = false,
            onSelect = { calZone = it },
            onDismiss = { showZonePicker = false }
        )
    }
}

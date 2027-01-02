package com.geofield.maps.data

import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.KmlDocument

data class PdfMapRecord(
    val id: String,
    val name: String,
    val filePath: String,
    val thumbnailPath: String?,
    val transform: GeoPdfTransform,
    val pageCount: Int,
    val createdAt: Long,
    val lastOpenedAt: Long,
    val placemarkCount: Int = 0,
    val layerCount: Int = 0
) {
    val isOsmMap: Boolean get() = filePath.startsWith("osm://")
}

data class UserPlacemark(
    val id: String,
    val mapId: String,
    val title: String,
    val description: String,
    val category: String,
    val colorHex: String,
    val symbolId: String = AvenzaSymbolCatalog.defaultSymbol.id,
    val sourceLayerId: String? = null,
    val folderPath: String = "",
    val oreGrade: String = "",        // "", "SAP 1", "SAP 2", "SAP 3", "Low grade"
    val miningMethod: String = "",    // "", "Selective", "Non Selective"
    val assayValue: String = "",      // e.g. "1.85" or "1.85% Ni"
    val attributes: Map<String, String> = emptyMap(),
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val pageX: Double? = null,
    val pageY: Double? = null,
    val gpsAccuracyMeters: Float? = null,
    val photoPath: String? = null,
    val createdAt: Long,
    val updatedAt: Long
) {
    val isImportedFromKmz: Boolean get() = sourceLayerId != null
    val collabCreatedBy: String get() = attributes["collab_created_by"].orEmpty()
    val collabUpdatedBy: String get() = attributes["collab_updated_by"].orEmpty()
    val collabUpdatedByArea: String get() = attributes["collab_updated_by_area"].orEmpty()
    val collabRoomCode: String get() = attributes["collab_room_code"].orEmpty()

    fun collabAuthorSummary(): String {
        val u = collabUpdatedBy.ifBlank { collabCreatedBy }
        if (u.isBlank()) return ""
        return if (collabUpdatedByArea.isNotBlank()) "$u ($collabUpdatedByArea)" else u
    }

    fun withCollabAuthor(userName: String, areaName: String, roomCode: String, isNew: Boolean): UserPlacemark {
        val cleanUser = userName.trim()
        if (cleanUser.isBlank()) return this
        val nextAttrs = attributes.toMutableMap()
        if (isNew || nextAttrs["collab_created_by"].isNullOrBlank()) {
            nextAttrs["collab_created_by"] = cleanUser
        }
        nextAttrs["collab_updated_by"] = cleanUser
        if (areaName.trim().isNotBlank()) {
            nextAttrs["collab_updated_by_area"] = areaName.trim()
        } else {
            nextAttrs.remove("collab_updated_by_area")
        }
        if (roomCode.trim().isNotBlank()) {
            nextAttrs["collab_room_code"] = roomCode.trim().uppercase()
        }
        return copy(attributes = nextAttrs)
    }

    fun miningSummary(): String {
        val parts = mutableListOf<String>()
        if (oreGrade.isNotBlank()) parts.add("Grade: $oreGrade")
        if (miningMethod.isNotBlank()) parts.add("Metode: $miningMethod")
        if (assayValue.isNotBlank()) parts.add("Assay: $assayValue")
        return parts.joinToString(" | ")
    }
}

data class KmlLayerRecord(
    val id: String,
    val mapId: String,
    val name: String,
    val filePath: String,
    val isVisible: Boolean,
    val featureCount: Int,
    val createdAt: Long,
    val document: KmlDocument? = null
)

object PlacemarkPresets {
    val oreGrades = listOf(
        "SAP 1",
        "SAP 2",
        "SAP 3",
        "Low grade"
    )

    val miningMethods = listOf(
        "Selective",
        "Non Selective"
    )

    val categories = listOf(
        "Titik Survei",
        "Test Pit / Dome",
        "Patok / Batas",
        "Temuan Lapangan",
        "Bahaya / Alert",
        "Parkir / Akses",
        "Infrastruktur",
        "Umum"
    )

    data class PinColorOption(val label: String, val hex: String, val argb: Long)

    val colors = listOf(
        PinColorOption("Merah", "#E53935", 0xFFE53935),
        PinColorOption("Biru", "#2196F3", 0xFF2196F3),
        PinColorOption("Hijau", "#2E7D32", 0xFF2E7D32),
        PinColorOption("Oranye", "#FB8C00", 0xFFFB8C00),
        PinColorOption("Kuning", "#FBC02D", 0xFFFBC02D),
        PinColorOption("Ungu", "#8E24AA", 0xFF8E24AA),
        PinColorOption("Teal", "#00897B", 0xFF00897B)
    )

    fun parseColorArgb(hex: String): Long {
        return try {
            val clean = hex.removePrefix("#")
            when (clean.length) {
                6 -> 0xFF000000L or clean.toLong(16)
                8 -> clean.toLong(16)
                else -> 0xFFE53935L
            }
        } catch (_: Exception) {
            0xFFE53935L
        }
    }
}

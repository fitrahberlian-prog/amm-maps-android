package com.geofield.maps.kml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class AvenzaSymbolGroup(val title: String) {
    AVENZA_PINS("Avenza Symbols"),
    CLASSIC_PINS("Classic Symbols"),
    MAP_ICONS("Map & Field Symbols")
}

enum class AvenzaAnchor {
    BOTTOM_CENTER, // Teardrop pins & classic pushpins point down to coordinate
    CENTER         // Square pictograms (Alert, Parking, First Aid, etc.) centered on coordinate
}

data class AvenzaSymbol(
    val id: String,               // e.g. "red_pin", "blue_pin_classic", "Alert"
    val displayName: String,      // e.g. "Red Pin", "Blue Pin (Classic)", "Alert"
    val fileName: String,         // e.g. "red_pin.png", "blue_pin_classic.png", "Alert.png"
    val group: AvenzaSymbolGroup,
    val fallbackColorHex: String,
    val anchor: AvenzaAnchor,
    val bundleInKmzIconsDir: Boolean = false
) {
    /** Official Avenza Maps remote href recognized natively by Avenza iOS & Android */
    val avenzaRemoteHref: String
        get() = "http://download.avenza.com/images/pdfmaps_icons/$fileName"

    /** Relative path inside KMZ archive for Classic symbols (matches Avenza iOS export) */
    val kmzBundledHref: String
        get() = "icons/$fileName"

    val assetPath: String
        get() = "avenza_icons/$fileName"
}

/**
 * Complete catalog of 42 official Avenza Maps symbols verified against
 * http://download.avenza.com/images/pdfmaps_icons/ and real iOS Avenza KMZ exports.
 */
object AvenzaSymbolCatalog {

    val allSymbols: List<AvenzaSymbol> = listOf(
        // --- AVENZA SYMBOLS (10 Teardrop Pins) ---
        AvenzaSymbol("red_pin", "Red Pin", "red_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#E53935", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("blue_pin", "Blue Pin", "blue_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#2196F3", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("green_pin", "Green Pin", "green_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#2E7D32", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("yellow_pin", "Yellow Pin", "yellow_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#FBC02D", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("orange_pin", "Orange Pin", "orange_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#FB8C00", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("gray_pin", "Gray Pin", "gray_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#607D8B", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("indigo_pin", "Indigo Pin", "indigo_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#5C6BC0", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("pink_pin", "Pink Pin", "pink_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#EC407A", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("purple_pin", "Purple Pin", "purple_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#8E24AA", AvenzaAnchor.BOTTOM_CENTER),
        AvenzaSymbol("teal_pin", "Teal Pin", "teal_pin.png", AvenzaSymbolGroup.AVENZA_PINS, "#00897B", AvenzaAnchor.BOTTOM_CENTER),

        // --- CLASSIC SYMBOLS (10 Pushpins) ---
        AvenzaSymbol("red_pin_classic", "Red Pin (Classic)", "red_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#E53935", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("blue_pin_classic", "Blue Pin (Classic)", "blue_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#2196F3", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("green_pin_classic", "Green Pin (Classic)", "green_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#2E7D32", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("yellow_pin_classic", "Yellow Pin (Classic)", "yellow_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#FBC02D", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("orange_pin_classic", "Orange Pin (Classic)", "orange_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#FB8C00", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("gray_pin_classic", "Gray Pin (Classic)", "gray_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#607D8B", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("indigo_pin_classic", "Indigo Pin (Classic)", "indigo_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#5C6BC0", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("pink_pin_classic", "Pink Pin (Classic)", "pink_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#EC407A", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("purple_pin_classic", "Purple Pin (Classic)", "purple_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#8E24AA", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),
        AvenzaSymbol("teal_pin_classic", "Teal Pin (Classic)", "teal_pin_classic.png", AvenzaSymbolGroup.CLASSIC_PINS, "#00897B", AvenzaAnchor.BOTTOM_CENTER, bundleInKmzIconsDir = true),

        // --- MAP & FIELD SYMBOLS (22 Avenza Pictograms) ---
        AvenzaSymbol("Alert", "Alert", "Alert.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Parking", "Parking", "Parking.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("FirstAid", "First Aid", "FirstAid.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Information", "Information", "Information.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Water", "Water", "Water.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Food", "Food", "Food.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Telephone", "Telephone", "Telephone.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Hiking", "Hiking", "Hiking.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Climbing", "Climbing", "Climbing.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Biking", "Biking", "Biking.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Beach", "Beach", "Beach.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Boating", "Boating", "Boating.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("BoatLaunch", "Boat Launch", "BoatLaunch.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Canoeing", "Canoeing", "Canoeing.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Fishing", "Fishing", "Fishing.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Archery", "Archery", "Archery.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("CrossCountrySkiing", "Cross Country Skiing", "CrossCountrySkiing.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Golfing", "Golfing", "Golfing.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Hunting", "Hunting", "Hunting.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Swimming", "Swimming", "Swimming.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("Skiing", "Skiing", "Skiing.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER),
        AvenzaSymbol("HorsebackRiding", "Horseback Riding", "HorsebackRiding.png", AvenzaSymbolGroup.MAP_ICONS, "#1E293B", AvenzaAnchor.CENTER)
    )

    private val byIdLower: Map<String, AvenzaSymbol> =
        allSymbols.associateBy { it.id.lowercase(Locale.US) }

    val defaultSymbol: AvenzaSymbol = allSymbols.first()

    fun byId(id: String?): AvenzaSymbol {
        if (id.isNullOrBlank()) return defaultSymbol
        return byIdLower[id.trim().lowercase(Locale.US)] ?: defaultSymbol
    }

    /**
     * Resolves an Avenza/Google Earth KML <Icon><href> value back into our AvenzaSymbol.
     * Handles:
     *  - "http://download.avenza.com/images/pdfmaps_icons/Alert.png" -> Alert
     *  - "http://download.avenza.com/images/pdfmaps_icons/green_pin.png" -> green_pin
     *  - "icons/blue_pin_classic 1 1 1.png" -> blue_pin_classic (Avenza duplicate-suffix cleanup!)
     *  - Google Earth pushpins like "ylw-pushpin.png", "blu-pushpin.png", etc.
     */
    fun resolveFromIconHref(href: String?, fallbackColorArgb: Int? = null): AvenzaSymbol {
        if (!href.isNullOrBlank()) {
            val fileSegment = href.trim()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .substringBefore('?')

            val stemRaw = fileSegment.substringBeforeLast('.')
            // Strip Avenza duplicate counters like "blue_pin_classic 1 1 1" -> "blue_pin_classic"
            val cleanedStem = stemRaw.replace(Regex("""(\s+\d+)+$"""), "").trim()

            // Direct case-insensitive match
            byIdLower[cleanedStem.lowercase(Locale.US)]?.let { return it }

            // Normalized match removing spaces/underscores/hyphens (e.g. "first_aid" -> "FirstAid")
            val compact = cleanedStem.replace(Regex("""[\s_-]+"""), "").lowercase(Locale.US)
            allSymbols.firstOrNull {
                it.id.replace("_", "").lowercase(Locale.US) == compact ||
                    it.displayName.replace(Regex("""[\s()]+"""), "").lowercase(Locale.US) == compact
            }?.let { return it }

            // Google Earth standard pushpin fallback mapping
            val lower = cleanedStem.lowercase(Locale.US)
            when {
                lower.contains("ylw") || lower.contains("yellow") -> return byId("yellow_pin")
                lower.contains("blu") || lower.contains("blue") -> return byId("blue_pin")
                lower.contains("grn") || lower.contains("green") -> return byId("green_pin")
                lower.contains("org") || lower.contains("orange") -> return byId("orange_pin")
                lower.contains("pink") -> return byId("pink_pin")
                lower.contains("purple") -> return byId("purple_pin")
                lower.contains("teal") || lower.contains("ltblu") -> return byId("teal_pin")
                lower.contains("gry") || lower.contains("gray") || lower.contains("wht") -> return byId("gray_pin")
                lower.contains("red") -> return byId("red_pin")
            }
        }
        return if (fallbackColorArgb != null) nearestPinForArgb(fallbackColorArgb) else defaultSymbol
    }

    private fun nearestPinForArgb(argb: Int): AvenzaSymbol {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        var best = defaultSymbol
        var bestDist = Int.MAX_VALUE
        for (sym in allSymbols.filter { it.group == AvenzaSymbolGroup.AVENZA_PINS }) {
            val hex = sym.fallbackColorHex.removePrefix("#").toInt(16)
            val sr = (hex shr 16) and 0xFF
            val sg = (hex shr 8) and 0xFF
            val sb = hex and 0xFF
            val d = (r - sr) * (r - sr) + (g - sg) * (g - sg) + (b - sb) * (b - sb)
            if (d < bestDist) {
                bestDist = d
                best = sym
            }
        }
        return best
    }
}

/**
 * In-memory cache for decoding official Avenza PNG symbols from APK assets.
 */
object AvenzaIconCache {
    private val cache = ConcurrentHashMap<String, Bitmap>()

    fun getBitmap(context: Context, symbolId: String): Bitmap? {
        val sym = AvenzaSymbolCatalog.byId(symbolId)
        cache[sym.id]?.let { if (!it.isRecycled) return it }
        return try {
            context.assets.open(sym.assetPath).use { stream ->
                BitmapFactory.decodeStream(stream)?.also { bmp ->
                    cache[sym.id] = bmp
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun readAssetBytes(context: Context, symbolId: String): ByteArray? {
        val sym = AvenzaSymbolCatalog.byId(symbolId)
        return try {
            context.assets.open(sym.assetPath).use(InputStream::readBytes)
        } catch (_: Exception) {
            null
        }
    }
}

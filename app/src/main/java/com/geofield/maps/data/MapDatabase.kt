package com.geofield.maps.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.kml.AvenzaSymbolCatalog
import org.json.JSONObject

class MapDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE pdf_maps (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                file_path TEXT NOT NULL,
                thumbnail_path TEXT,
                transform_json TEXT NOT NULL,
                page_count INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                last_opened_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE placemarks (
                id TEXT PRIMARY KEY,
                map_id TEXT NOT NULL,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                category TEXT NOT NULL,
                color_hex TEXT NOT NULL,
                symbol_id TEXT NOT NULL DEFAULT 'red_pin',
                source_layer_id TEXT,
                folder_path TEXT NOT NULL DEFAULT '',
                ore_grade TEXT NOT NULL DEFAULT '',
                mining_method TEXT NOT NULL DEFAULT '',
                assay_value TEXT NOT NULL DEFAULT '',
                attributes_json TEXT NOT NULL DEFAULT '{}',
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                altitude REAL,
                page_x REAL,
                page_y REAL,
                gps_accuracy REAL,
                photo_path TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                FOREIGN KEY(map_id) REFERENCES pdf_maps(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE kml_layers (
                id TEXT PRIMARY KEY,
                map_id TEXT NOT NULL,
                name TEXT NOT NULL,
                file_path TEXT NOT NULL,
                is_visible INTEGER NOT NULL DEFAULT 1,
                feature_count INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(map_id) REFERENCES pdf_maps(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_placemarks_map ON placemarks(map_id)")
        db.execSQL("CREATE INDEX idx_placemarks_layer ON placemarks(source_layer_id)")
        db.execSQL("CREATE INDEX idx_kml_layers_map ON kml_layers(map_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN symbol_id TEXT NOT NULL DEFAULT 'red_pin'") }
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN source_layer_id TEXT") }
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN folder_path TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN attributes_json TEXT NOT NULL DEFAULT '{}'") }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_placemarks_layer ON placemarks(source_layer_id)") }
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN ore_grade TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN mining_method TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE placemarks ADD COLUMN assay_value TEXT NOT NULL DEFAULT ''") }
        }
    }

    // --- Maps CRUD ---

    fun getAllMaps(): List<PdfMapRecord> {
        val db = readableDatabase
        val list = mutableListOf<PdfMapRecord>()
        val sql = """
            SELECT m.*,
                (SELECT COUNT(*) FROM placemarks p WHERE p.map_id = m.id) AS pm_count,
                (SELECT COUNT(*) FROM kml_layers k WHERE k.map_id = m.id) AS kml_count
            FROM pdf_maps m
            ORDER BY m.last_opened_at DESC, m.created_at DESC
        """.trimIndent()
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    PdfMapRecord(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        filePath = c.getString(c.getColumnIndexOrThrow("file_path")),
                        thumbnailPath = c.getString(c.getColumnIndexOrThrow("thumbnail_path")),
                        transform = GeoPdfTransform.fromJson(
                            c.getString(c.getColumnIndexOrThrow("transform_json"))
                        ),
                        pageCount = c.getInt(c.getColumnIndexOrThrow("page_count")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                        lastOpenedAt = c.getLong(c.getColumnIndexOrThrow("last_opened_at")),
                        placemarkCount = c.getInt(c.getColumnIndexOrThrow("pm_count")),
                        layerCount = c.getInt(c.getColumnIndexOrThrow("kml_count"))
                    )
                )
            }
        }
        return list
    }

    fun getMapById(mapId: String): PdfMapRecord? {
        return getAllMaps().firstOrNull { it.id == mapId }
    }

    fun insertMap(record: PdfMapRecord) {
        val cv = ContentValues().apply {
            put("id", record.id)
            put("name", record.name)
            put("file_path", record.filePath)
            put("thumbnail_path", record.thumbnailPath)
            put("transform_json", record.transform.toJson())
            put("page_count", record.pageCount)
            put("created_at", record.createdAt)
            put("last_opened_at", record.lastOpenedAt)
        }
        writableDatabase.insertWithOnConflict("pdf_maps", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateMapTransform(mapId: String, transform: GeoPdfTransform) {
        val cv = ContentValues().apply {
            put("transform_json", transform.toJson())
        }
        writableDatabase.update("pdf_maps", cv, "id = ?", arrayOf(mapId))
    }

    fun touchMapOpened(mapId: String, now: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply { put("last_opened_at", now) }
        writableDatabase.update("pdf_maps", cv, "id = ?", arrayOf(mapId))
    }

    fun deleteMap(mapId: String) {
        writableDatabase.delete("pdf_maps", "id = ?", arrayOf(mapId))
    }

    // --- Placemarks CRUD ---

    fun getPlacemarksForMap(mapId: String): List<UserPlacemark> {
        val db = readableDatabase
        val list = mutableListOf<UserPlacemark>()
        db.query(
            "placemarks",
            null,
            "map_id = ?",
            arrayOf(mapId),
            null,
            null,
            "created_at DESC"
        ).use { c ->
            val altIdx = c.getColumnIndexOrThrow("altitude")
            val pxIdx = c.getColumnIndexOrThrow("page_x")
            val pyIdx = c.getColumnIndexOrThrow("page_y")
            val accIdx = c.getColumnIndexOrThrow("gps_accuracy")
            val symIdx = c.getColumnIndex("symbol_id")
            val srcIdx = c.getColumnIndex("source_layer_id")
            val fldIdx = c.getColumnIndex("folder_path")
            val gradeIdx = c.getColumnIndex("ore_grade")
            val methodIdx = c.getColumnIndex("mining_method")
            val assayIdx = c.getColumnIndex("assay_value")
            val attrIdx = c.getColumnIndex("attributes_json")

            while (c.moveToNext()) {
                val colorHex = c.getString(c.getColumnIndexOrThrow("color_hex"))
                val symId = if (symIdx >= 0 && !c.isNull(symIdx)) {
                    c.getString(symIdx)
                } else {
                    AvenzaSymbolCatalog.defaultSymbol.id
                }
                val attrsJson = if (attrIdx >= 0 && !c.isNull(attrIdx)) c.getString(attrIdx) else "{}"
                list.add(
                    UserPlacemark(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        mapId = c.getString(c.getColumnIndexOrThrow("map_id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        description = c.getString(c.getColumnIndexOrThrow("description")),
                        category = c.getString(c.getColumnIndexOrThrow("category")),
                        colorHex = colorHex,
                        symbolId = symId,
                        sourceLayerId = if (srcIdx >= 0 && !c.isNull(srcIdx)) c.getString(srcIdx) else null,
                        folderPath = if (fldIdx >= 0 && !c.isNull(fldIdx)) c.getString(fldIdx) else "",
                        oreGrade = if (gradeIdx >= 0 && !c.isNull(gradeIdx)) c.getString(gradeIdx) else "",
                        miningMethod = if (methodIdx >= 0 && !c.isNull(methodIdx)) c.getString(methodIdx) else "",
                        assayValue = if (assayIdx >= 0 && !c.isNull(assayIdx)) c.getString(assayIdx) else "",
                        attributes = parseAttributesJson(attrsJson),
                        latitude = c.getDouble(c.getColumnIndexOrThrow("latitude")),
                        longitude = c.getDouble(c.getColumnIndexOrThrow("longitude")),
                        altitude = if (c.isNull(altIdx)) null else c.getDouble(altIdx),
                        pageX = if (c.isNull(pxIdx)) null else c.getDouble(pxIdx),
                        pageY = if (c.isNull(pyIdx)) null else c.getDouble(pyIdx),
                        gpsAccuracyMeters = if (c.isNull(accIdx)) null else c.getFloat(accIdx),
                        photoPath = c.getString(c.getColumnIndexOrThrow("photo_path")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
                    )
                )
            }
        }
        return list
    }

    fun upsertPlacemark(pm: UserPlacemark) {
        writableDatabase.insertWithOnConflict(
            "placemarks",
            null,
            toContentValues(pm),
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun insertPlacemarksBatch(items: List<UserPlacemark>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (pm in items) {
                db.insertWithOnConflict("placemarks", null, toContentValues(pm), SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deletePlacemark(id: String) {
        writableDatabase.delete("placemarks", "id = ?", arrayOf(id))
    }

    fun deletePlacemarksBySourceLayer(layerId: String) {
        writableDatabase.delete("placemarks", "source_layer_id = ?", arrayOf(layerId))
    }

    private fun toContentValues(pm: UserPlacemark): ContentValues = ContentValues().apply {
        put("id", pm.id)
        put("map_id", pm.mapId)
        put("title", pm.title)
        put("description", pm.description)
        put("category", pm.category)
        put("color_hex", pm.colorHex)
        put("symbol_id", pm.symbolId)
        if (pm.sourceLayerId != null) put("source_layer_id", pm.sourceLayerId) else putNull("source_layer_id")
        put("folder_path", pm.folderPath)
        put("ore_grade", pm.oreGrade)
        put("mining_method", pm.miningMethod)
        put("assay_value", pm.assayValue)
        put("attributes_json", serializeAttributesJson(pm.attributes))
        put("latitude", pm.latitude)
        put("longitude", pm.longitude)
        if (pm.altitude != null) put("altitude", pm.altitude) else putNull("altitude")
        if (pm.pageX != null) put("page_x", pm.pageX) else putNull("page_x")
        if (pm.pageY != null) put("page_y", pm.pageY) else putNull("page_y")
        if (pm.gpsAccuracyMeters != null) put("gps_accuracy", pm.gpsAccuracyMeters) else putNull("gps_accuracy")
        put("photo_path", pm.photoPath)
        put("created_at", pm.createdAt)
        put("updated_at", pm.updatedAt)
    }

    private fun serializeAttributesJson(attrs: Map<String, String>): String {
        if (attrs.isEmpty()) return "{}"
        val obj = JSONObject()
        for ((k, v) in attrs) obj.put(k, v)
        return obj.toString()
    }

    private fun parseAttributesJson(json: String?): Map<String, String> {
        if (json.isNullOrBlank() || json == "{}") return emptyMap()
        return try {
            val obj = JSONObject(json)
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optString(k, "")
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    // --- KML Layers CRUD ---

    fun getLayersForMap(mapId: String): List<KmlLayerRecord> {
        val db = readableDatabase
        val list = mutableListOf<KmlLayerRecord>()
        db.query(
            "kml_layers",
            null,
            "map_id = ?",
            arrayOf(mapId),
            null,
            null,
            "created_at ASC"
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    KmlLayerRecord(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        mapId = c.getString(c.getColumnIndexOrThrow("map_id")),
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        filePath = c.getString(c.getColumnIndexOrThrow("file_path")),
                        isVisible = c.getInt(c.getColumnIndexOrThrow("is_visible")) != 0,
                        featureCount = c.getInt(c.getColumnIndexOrThrow("feature_count")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"))
                    )
                )
            }
        }
        return list
    }

    fun insertLayer(layer: KmlLayerRecord) {
        val cv = ContentValues().apply {
            put("id", layer.id)
            put("map_id", layer.mapId)
            put("name", layer.name)
            put("file_path", layer.filePath)
            put("is_visible", if (layer.isVisible) 1 else 0)
            put("feature_count", layer.featureCount)
            put("created_at", layer.createdAt)
        }
        writableDatabase.insertWithOnConflict("kml_layers", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateLayerVisibility(layerId: String, visible: Boolean) {
        val cv = ContentValues().apply { put("is_visible", if (visible) 1 else 0) }
        writableDatabase.update("kml_layers", cv, "id = ?", arrayOf(layerId))
    }

    fun deleteLayer(layerId: String) {
        writableDatabase.delete("kml_layers", "id = ?", arrayOf(layerId))
    }

    companion object {
        private const val DB_NAME = "geofield_maps.db"
        private const val DB_VERSION = 3
    }
}

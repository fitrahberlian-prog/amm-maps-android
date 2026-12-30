package com.geofield.maps.field

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PhotoWatermarkInfo(
    val title: String,
    val templateLabel: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val utmZone: IndonesiaUtmZone,
    val azimuthDeg: Float?,
    val oreGrade: String,
    val miningMethod: String,
    val assayValue: String,
    val extraSummary: String = "",
    val rtkBadge: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Stamps a crisp PT Antareja Mahada Makmur (AMM) Survey Geotag Watermark directly onto
 * field photos (UTM E/N/Zone, Lat/Lon, Elevation RL, Compass Bearing, Grade/Assay, Timestamp).
 */
object PhotoWatermarkEngine {

    fun applySurveyWatermark(photoFile: File, info: PhotoWatermarkInfo, logoBitmap: Bitmap? = null): Boolean {
        return try {
            if (!photoFile.exists() || photoFile.length() == 0L) return false

            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(photoFile.absolutePath, opts)
            var sample = 1
            val maxDim = maxOf(opts.outWidth, opts.outHeight)
            while (maxDim / sample > 2200) sample *= 2

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inMutable = true
            }
            var bmp = BitmapFactory.decodeFile(photoFile.absolutePath, decodeOpts) ?: return false

            // Respect EXIF orientation before stamping text upright
            val rotation = readExifRotation(photoFile)
            if (rotation != 0f) {
                val m = Matrix().apply { postRotate(rotation) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rotated !== bmp) {
                    bmp.recycle()
                    bmp = rotated
                }
            }
            if (!bmp.isMutable) {
                val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
                bmp.recycle()
                bmp = copy
            }

            val canvas = Canvas(bmp)
            val w = bmp.width.toFloat()
            val h = bmp.height.toFloat()
            val unit = (minOf(w, h) / 42f).coerceIn(14f, 46f)
            val pad = unit * 0.7f

            // Top-right PT AMM corporate badge with PT AMM Logo
            val badgeText = "PT ANTAREJA MAHADA MAKMUR • AMM MAPS"
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = unit * 0.85f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val logoSize = if (logoBitmap != null) unit * 1.95f else 0f
            val logoGap = if (logoBitmap != null) unit * 0.55f else 0f
            val badgeW = logoSize + logoGap + badgePaint.measureText(badgeText) + pad * 2.0f
            val badgeH = maxOf(unit * 2.15f, logoSize + unit * 0.5f)
            val badgeRect = RectF(w - badgeW - pad, pad, w - pad, pad + badgeH)
            val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(220, 10, 54, 34) // AMM Forest Dark
            }
            val badgeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (unit * 0.08f).coerceAtLeast(1.5f)
                color = Color.argb(235, 52, 211, 153)
            }
            canvas.drawRoundRect(badgeRect, unit * 0.5f, unit * 0.5f, badgeBg)
            canvas.drawRoundRect(badgeRect, unit * 0.5f, unit * 0.5f, badgeBorder)

            var textStartX = badgeRect.left + pad
            if (logoBitmap != null && !logoBitmap.isRecycled) {
                val logoLeft = badgeRect.left + pad * 0.75f
                val logoTop = badgeRect.centerY() - logoSize / 2f
                val logoRect = RectF(logoLeft, logoTop, logoLeft + logoSize, logoTop + logoSize)
                val whiteBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawRoundRect(logoRect, unit * 0.35f, unit * 0.35f, whiteBg)
                val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val inset = unit * 0.10f
                val drawDst = RectF(
                    logoRect.left + inset,
                    logoRect.top + inset,
                    logoRect.right - inset,
                    logoRect.bottom - inset
                )
                canvas.drawBitmap(logoBitmap, null, drawDst, imgPaint)
                textStartX = logoRect.right + logoGap
            }

            canvas.drawText(
                badgeText,
                textStartX,
                badgeRect.centerY() + badgePaint.textSize * 0.35f,
                badgePaint
            )

            // Build bottom survey info lines
            val utm = ProjectionMath.wgs84ToUtm(
                info.latitude,
                info.longitude,
                forcedZone = info.utmZone.zone,
                forcedSouthern = info.utmZone.isSouthern
            )
            val hemi = if (utm.isSouthern) "S" else "N"
            val dateStr = SimpleDateFormat("dd MMM yyyy  HH:mm:ss", Locale("id", "ID")).format(Date(info.timestampMs))
            val elevPart = info.altitudeMeters?.let { String.format(Locale.US, "RL %.2f m", it) } ?: "RL —"
            val azPart = info.azimuthDeg?.let { String.format(Locale.US, "Az %.0f°", it) } ?: ""
            val rtkPart = info.rtkBadge?.let { " [$it]" } ?: ""

            val lines = mutableListOf<String>()
            val headerTitle = buildString {
                append(info.title.ifBlank { "Titik Lapangan" })
                if (info.templateLabel.isNotBlank()) append("  •  ${info.templateLabel}")
            }
            lines.add(headerTitle)
            lines.add(
                String.format(
                    Locale.US,
                    "UTM %d%s: E %.2f  N %.2f  |  %s%s",
                    utm.zone, hemi, utm.easting, utm.northing, elevPart, rtkPart
                )
            )
            lines.add(
                String.format(
                    Locale.US,
                    "WGS84: %.6f, %.6f%s  |  %s",
                    info.latitude, info.longitude,
                    if (azPart.isNotEmpty()) "  •  $azPart" else "",
                    dateStr
                )
            )
            val miningParts = mutableListOf<String>()
            if (info.oreGrade.isNotBlank()) miningParts.add("Grade: ${info.oreGrade}")
            if (info.miningMethod.isNotBlank()) miningParts.add("Metode: ${info.miningMethod}")
            if (info.assayValue.isNotBlank()) miningParts.add("Assay: ${info.assayValue}")
            if (info.extraSummary.isNotBlank()) miningParts.add(info.extraSummary)
            if (miningParts.isNotEmpty()) {
                lines.add(miningParts.joinToString("  •  "))
            }

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(167, 243, 208)
                textSize = unit * 1.05f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = unit * 0.90f
                typeface = Typeface.MONOSPACE
            }
            val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(253, 224, 71)
                textSize = unit * 0.92f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }

            val lineHeight = unit * 1.42f
            val boxH = lines.size * lineHeight + pad * 1.5f
            val boxRect = RectF(pad, h - boxH - pad, w - pad, h - pad)
            val boxBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(196, 8, 15, 26)
            }
            canvas.drawRoundRect(boxRect, unit * 0.5f, unit * 0.5f, boxBg)

            // Green vertical accent bar on left edge of box
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(16, 185, 129)
            }
            canvas.drawRoundRect(
                RectF(boxRect.left, boxRect.top, boxRect.left + unit * 0.25f, boxRect.bottom),
                unit * 0.15f,
                unit * 0.15f,
                barPaint
            )

            var y = boxRect.top + pad * 0.75f + lineHeight * 0.78f
            lines.forEachIndexed { idx, line ->
                val p = when {
                    idx == 0 -> titlePaint
                    idx == lines.lastIndex && miningParts.isNotEmpty() -> accentPaint
                    else -> monoPaint
                }
                canvas.drawText(line, boxRect.left + pad * 1.0f, y, p)
                y += lineHeight
            }

            // v5.3.0 Visual Compass Rose & Directional Arrow Stamp on bottom-right of watermark box
            info.azimuthDeg?.let { az ->
                val compassR = (minOf(boxRect.height() * 0.40f, unit * 2.25f)).coerceAtLeast(unit * 1.35f)
                val ccx = boxRect.right - pad - compassR
                val ccy = boxRect.centerY()

                val dialBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(215, 15, 23, 42)
                }
                val dialRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (unit * 0.10f).coerceAtLeast(1.8f)
                    color = Color.argb(230, 52, 211, 153)
                }
                canvas.drawCircle(ccx, ccy, compassR, dialBg)
                canvas.drawCircle(ccx, ccy, compassR, dialRing)

                // Cardinal N marker at top
                val nPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(248, 113, 113)
                    textSize = compassR * 0.38f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("N", ccx, ccy - compassR * 0.56f, nPaint)

                // Rotated needle pointing along camera azimuth
                canvas.save()
                canvas.rotate(az, ccx, ccy)
                val northArrow = android.graphics.Path().apply {
                    moveTo(ccx, ccy - compassR * 0.70f)
                    lineTo(ccx - compassR * 0.22f, ccy)
                    lineTo(ccx + compassR * 0.22f, ccy)
                    close()
                }
                val southArrow = android.graphics.Path().apply {
                    moveTo(ccx, ccy + compassR * 0.65f)
                    lineTo(ccx - compassR * 0.18f, ccy)
                    lineTo(ccx + compassR * 0.18f, ccy)
                    close()
                }
                val redNeedle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(239, 68, 68) }
                val whiteNeedle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(226, 232, 240) }
                canvas.drawPath(northArrow, redNeedle)
                canvas.drawPath(southArrow, whiteNeedle)
                canvas.restore()

                val pivotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawCircle(ccx, ccy, compassR * 0.11f, pivotPaint)

                val degPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(167, 243, 208)
                    textSize = compassR * 0.30f
                    typeface = Typeface.MONOSPACE
                    textAlign = Paint.Align.CENTER
                }
                val normAz = ((az % 360f) + 360f) % 360f
                canvas.drawText(String.format(Locale.US, "%.0f°", normAz), ccx, ccy + compassR * 0.88f, degPaint)
            }

            FileOutputStream(photoFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
            bmp.recycle()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun readExifRotation(file: File): Float {
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
    }
}

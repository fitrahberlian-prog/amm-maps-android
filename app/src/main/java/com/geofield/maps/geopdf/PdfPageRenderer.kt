package com.geofield.maps.geopdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class RenderedPdfPage(
    val bitmap: Bitmap,
    val pageCount: Int,
    val pageWidthPt: Int,
    val pageHeightPt: Int
)

/**
 * High-resolution rendered viewport tile representing a normalized sub-rectangle [region]
 * of the PDF page, rendered directly from PDF vector/source data at native zoom resolution.
 */
data class RenderedPdfTile(
    val bitmap: Bitmap,
    val region: NormalizedRect
)

/**
 * Keeps a single PdfRenderer session open while viewing a PDF map so zooming in
 * can re-render the visible viewport directly from PDF vector primitives in ~40-90ms
 * without blur or pixelation (just like Avenza Maps).
 */
class PdfTileSession(
    private val pdfFile: File,
    private val pageIndex: Int = 0
) : Closeable {

    private val mutex = Mutex()
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var closed = false

    var pageCount: Int = 1
        private set
    var pageWidthPt: Int = 1
        private set
    var pageHeightPt: Int = 1
        private set

    private fun ensureOpen() {
        if (closed) throw IllegalStateException("PdfTileSession already closed")
        if (renderer == null) {
            val descriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val pdfRenderer = PdfRenderer(descriptor)
            pfd = descriptor
            renderer = pdfRenderer
            pageCount = pdfRenderer.pageCount
        }
    }

    /**
     * Renders the full-page base overview bitmap for smooth pan/zoom responsiveness.
     */
    suspend fun renderBasePage(maxDimensionPx: Int = 2200): RenderedPdfPage = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureOpen()
            val r = renderer!!
            val safeIdx = pageIndex.coerceIn(0, (r.pageCount - 1).coerceAtLeast(0))
            r.openPage(safeIdx).use { page ->
                pageWidthPt = page.width.coerceAtLeast(1)
                pageHeightPt = page.height.coerceAtLeast(1)
                val scale = maxDimensionPx.toDouble() / max(pageWidthPt, pageHeightPt).toDouble()
                val bmpW = (pageWidthPt * scale).roundToInt().coerceIn(256, maxDimensionPx)
                val bmpH = (pageHeightPt * scale).roundToInt().coerceIn(256, maxDimensionPx)

                val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                RenderedPdfPage(
                    bitmap = bitmap,
                    pageCount = r.pageCount,
                    pageWidthPt = pageWidthPt,
                    pageHeightPt = pageHeightPt
                )
            }
        }
    }

    /**
     * Renders ONLY the currently zoomed-in [region] (normalized 0..1 page coordinates)
     * directly from PDF vector data at crisp native screen resolution!
     */
    suspend fun renderViewportTile(
        region: NormalizedRect,
        maxTileWidthPx: Int = 1800,
        maxTileHeightPx: Int = 1800
    ): RenderedPdfTile? = withContext(Dispatchers.IO) {
        val left = region.left.coerceIn(0.0, 1.0)
        val top = region.top.coerceIn(0.0, 1.0)
        val right = region.right.coerceIn(0.0, 1.0)
        val bottom = region.bottom.coerceIn(0.0, 1.0)
        val rw = right - left
        val rh = bottom - top
        if (rw < 1e-4 || rh < 1e-4) return@withContext null

        val clampedRegion = NormalizedRect(left, top, right, bottom)

        mutex.withLock {
            if (closed) return@withContext null
            ensureOpen()
            val r = renderer ?: return@withContext null
            val safeIdx = pageIndex.coerceIn(0, (r.pageCount - 1).coerceAtLeast(0))
            r.openPage(safeIdx).use { page ->
                val pw = page.width.toFloat().coerceAtLeast(1f)
                val ph = page.height.toFloat().coerceAtLeast(1f)
                val srcLeftPt = (left * pw).toFloat()
                val srcTopPt = (top * ph).toFloat()
                val srcWidthPt = (rw * pw).toFloat().coerceAtLeast(1f)
                val srcHeightPt = (rh * ph).toFloat().coerceAtLeast(1f)

                // Match the exact aspect ratio of the cropped region while capping memory safely
                val regionAspect = srcWidthPt / srcHeightPt
                val targetW: Int
                val targetH: Int
                if (regionAspect >= maxTileWidthPx.toFloat() / maxTileHeightPx.toFloat()) {
                    targetW = maxTileWidthPx.coerceIn(256, 2048)
                    targetH = (targetW / regionAspect).roundToInt().coerceIn(128, 2048)
                } else {
                    targetH = maxTileHeightPx.coerceIn(256, 2048)
                    targetW = (targetH * regionAspect).roundToInt().coerceIn(128, 2048)
                }

                val matrix = Matrix().apply {
                    postTranslate(-srcLeftPt, -srcTopPt)
                    postScale(targetW.toFloat() / srcWidthPt, targetH.toFloat() / srcHeightPt)
                }

                val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(
                    bitmap,
                    null,
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )
                RenderedPdfTile(bitmap = bitmap, region = clampedRegion)
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
        renderer = null
        pfd = null
    }
}

/**
 * Stateless PDF rendering helpers for thumbnails and one-off page renders.
 */
object PdfPageRenderer {

    suspend fun renderPage(
        pdfFile: File,
        pageIndex: Int = 0,
        maxDimensionPx: Int = 2200
    ): RenderedPdfPage {
        return PdfTileSession(pdfFile, pageIndex).use { session ->
            session.renderBasePage(maxDimensionPx)
        }
    }

    suspend fun generateThumbnail(
        pdfFile: File,
        thumbnailFile: File,
        maxDimensionPx: Int = 420
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val rendered = renderPage(pdfFile, 0, maxDimensionPx)
            thumbnailFile.parentFile?.mkdirs()
            FileOutputStream(thumbnailFile).use { out ->
                rendered.bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            rendered.bitmap.recycle()
            true
        } catch (_: Exception) {
            false
        }
    }
}

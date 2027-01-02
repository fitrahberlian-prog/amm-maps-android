package com.geofield.maps.field

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val androidVersion: String = "7.3.0",
    val androidVersionCode: Int = 730,
    val androidDownloadUrl: String = "",
    val wearDownloadUrl: String = "",
    val androidNotes: String = "",
    val iosVersion: String = "7.3.0",
    val iosVersionCode: Int = 730,
    val iosInstallUrl: String = "",
    val iosFallbackIpaUrl: String = "",
    val iosNotes: String = "",
    val updatedBy: String = "Fitra Berlian",
    val updatedAt: Long = 0L,
    val sourceLabel: String = "Server AMM"
)

data class WeeklyMapItem(
    val id: String,
    val title: String,
    val weekLabel: String,
    val description: String,
    val originalUrl: String,
    val downloadUrl: String,
    val fileSizeLabel: String,
    val uploadedBy: String,
    val createdAt: Long
)

object AppUpdateAndWeeklyManager {
    private const val GITHUB_ANDROID_LATEST =
        "https://api.github.com/repos/fitrahberlian-prog/amm-maps-android/releases/latest"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(18, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun compareSemver(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").removePrefix("V").split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").removePrefix("V").split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun installedVersionInfo(context: Context): Pair<String, Int> {
        return runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val vName = pi.versionName ?: "7.3.0"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
            vName to vCode
        }.getOrDefault("7.3.0" to 730)
    }

    fun normalizeDirectUrl(raw: String): String {
        val url = raw.trim()
        if (url.isBlank()) return ""
        Regex("""drive\.google\.com/file/d/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.getOrNull(1)?.let { id ->
                return "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
            }
        Regex("""drive\.google\.com/(?:open|uc)\?[^#]*\bid=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.getOrNull(1)?.let { id ->
                return "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
            }
        if (url.contains("dropbox.com", ignoreCase = true)) {
            return when {
                url.contains("dl=0", ignoreCase = true) -> url.replace("dl=0", "dl=1", ignoreCase = true)
                !url.contains("dl=1", ignoreCase = true) -> url + (if (url.contains("?")) "&dl=1" else "?dl=1")
                else -> url
            }
        }
        return url
    }

    suspend fun fetchLatestRelease(serverBaseUrl: String = DEFAULT_COLLAB_SERVER_URL): Result<AppReleaseInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = serverBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
                var serverInfo: AppReleaseInfo? = null

                runCatching {
                    val req = Request.Builder().url("$base/api/app-release").get().build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            val root = JSONObject(body)
                            val rel = root.optJSONObject("release")
                            if (rel != null) {
                                serverInfo = AppReleaseInfo(
                                    androidVersion = rel.optString("androidVersion", "7.3.0"),
                                    androidVersionCode = rel.optInt("androidVersionCode", 730),
                                    androidDownloadUrl = rel.optString("androidDownloadUrl", ""),
                                    wearDownloadUrl = rel.optString("wearDownloadUrl", ""),
                                    androidNotes = rel.optString("androidNotes", ""),
                                    iosVersion = rel.optString("iosVersion", "7.3.0"),
                                    iosVersionCode = rel.optInt("iosVersionCode", 730),
                                    iosInstallUrl = rel.optString("iosInstallUrl", ""),
                                    iosFallbackIpaUrl = rel.optString("iosFallbackIpaUrl", ""),
                                    iosNotes = rel.optString("iosNotes", ""),
                                    updatedBy = rel.optString("updatedBy", "Fitra Berlian"),
                                    updatedAt = rel.optLong("updatedAt", 0L),
                                    sourceLabel = "Server AMM"
                                )
                            }
                        }
                    }
                }

                // Also check GitHub Releases automatically as free APK distribution fallback
                var ghVersion: String? = null
                var ghPhoneApkUrl = ""
                var ghWearApkUrl = ""
                var ghNotes = ""
                runCatching {
                    val req = Request.Builder()
                        .url(GITHUB_ANDROID_LATEST)
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "AMMMaps-Android/7.3.0")
                        .get()
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val root = JSONObject(resp.body?.string().orEmpty())
                            val tag = root.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
                            if (tag.isNotBlank()) {
                                ghVersion = tag
                                ghNotes = root.optString("body", "").take(800)
                                val assets = root.optJSONArray("assets")
                                if (assets != null) {
                                    for (i in 0 until assets.length()) {
                                        val a = assets.optJSONObject(i) ?: continue
                                        val name = a.optString("name", "").lowercase()
                                        val dl = a.optString("browser_download_url", "")
                                        if (name.endsWith(".apk") && dl.isNotBlank()) {
                                            if (name.contains("wear")) ghWearApkUrl = dl
                                            else if (ghPhoneApkUrl.isBlank() || name.contains("phone")) ghPhoneApkUrl = dl
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val baseInfo = serverInfo ?: AppReleaseInfo()
                val ghVer = ghVersion
                if (ghVer != null && compareSemver(ghVer, baseInfo.androidVersion) > 0 && ghPhoneApkUrl.isNotBlank()) {
                    baseInfo.copy(
                        androidVersion = ghVer,
                        androidDownloadUrl = ghPhoneApkUrl,
                        wearDownloadUrl = ghWearApkUrl.ifBlank { baseInfo.wearDownloadUrl },
                        androidNotes = ghNotes.ifBlank { baseInfo.androidNotes },
                        sourceLabel = "GitHub Releases"
                    )
                } else if (baseInfo.androidDownloadUrl.isBlank() && ghPhoneApkUrl.isNotBlank()) {
                    baseInfo.copy(
                        androidDownloadUrl = ghPhoneApkUrl,
                        wearDownloadUrl = ghWearApkUrl.ifBlank { baseInfo.wearDownloadUrl },
                        sourceLabel = "Server AMM + GitHub"
                    )
                } else {
                    baseInfo
                }
            }
        }

    suspend fun verifyAdminPin(pin: String, serverBaseUrl: String = DEFAULT_COLLAB_SERVER_URL): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = serverBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
                val payload = JSONObject().put("pin", pin.trim()).toString()
                val req = Request.Builder()
                    .url("$base/api/admin/verify")
                    .header("X-Admin-Pin", pin.trim())
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) true
                    else {
                        val err = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("error") }.getOrNull()
                        throw IllegalStateException(err?.ifBlank { null } ?: "PIN Admin salah")
                    }
                }
            }
        }

    suspend fun publishRelease(
        pin: String,
        info: AppReleaseInfo,
        serverBaseUrl: String = DEFAULT_COLLAB_SERVER_URL
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
            val bodyJson = JSONObject().apply {
                put("pin", pin.trim())
                put("androidVersion", info.androidVersion.trim())
                put("androidVersionCode", info.androidVersionCode)
                put("androidDownloadUrl", info.androidDownloadUrl.trim())
                put("wearDownloadUrl", info.wearDownloadUrl.trim())
                put("androidNotes", info.androidNotes.trim())
                put("iosVersion", info.iosVersion.trim())
                put("iosVersionCode", info.iosVersionCode)
                put("iosInstallUrl", info.iosInstallUrl.trim())
                put("iosFallbackIpaUrl", info.iosFallbackIpaUrl.trim())
                put("iosNotes", info.iosNotes.trim())
                put("updatedBy", info.updatedBy.trim().ifBlank { "Fitra Berlian" })
            }
            val req = Request.Builder()
                .url("$base/api/app-release")
                .header("X-Admin-Pin", pin.trim())
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                    throw IllegalStateException(err?.ifBlank { null } ?: "Gagal publikasi (${resp.code})")
                }
                val rel = JSONObject(raw).optJSONObject("release") ?: bodyJson
                info.copy(
                    androidVersion = rel.optString("androidVersion", info.androidVersion),
                    androidDownloadUrl = rel.optString("androidDownloadUrl", info.androidDownloadUrl),
                    iosVersion = rel.optString("iosVersion", info.iosVersion),
                    iosInstallUrl = rel.optString("iosInstallUrl", info.iosInstallUrl),
                    updatedAt = rel.optLong("updatedAt", System.currentTimeMillis())
                )
            }
        }
    }

    suspend fun fetchWeeklyMaps(serverBaseUrl: String = DEFAULT_COLLAB_SERVER_URL): Result<List<WeeklyMapItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = serverBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
                val req = Request.Builder().url("$base/api/weekly-maps").get().build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IllegalStateException("Gagal memuat peta weekly (${resp.code})")
                    val root = JSONObject(raw)
                    val arr = root.optJSONArray("maps")
                    val out = ArrayList<WeeklyMapItem>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            out.add(
                                WeeklyMapItem(
                                    id = o.optString("id"),
                                    title = o.optString("title"),
                                    weekLabel = o.optString("weekLabel"),
                                    description = o.optString("description"),
                                    originalUrl = o.optString("originalUrl"),
                                    downloadUrl = o.optString("downloadUrl"),
                                    fileSizeLabel = o.optString("fileSizeLabel"),
                                    uploadedBy = o.optString("uploadedBy", "Fitra Berlian"),
                                    createdAt = o.optLong("createdAt", 0L)
                                )
                            )
                        }
                    }
                    out
                }
            }
        }

    suspend fun publishWeeklyMap(
        pin: String,
        title: String,
        weekLabel: String,
        rawUrl: String,
        fileSizeLabel: String,
        description: String,
        serverBaseUrl: String = DEFAULT_COLLAB_SERVER_URL
    ): Result<WeeklyMapItem> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
            val bodyJson = JSONObject().apply {
                put("pin", pin.trim())
                put("title", title.trim())
                put("weekLabel", weekLabel.trim())
                put("url", rawUrl.trim())
                put("fileSizeLabel", fileSizeLabel.trim())
                put("description", description.trim())
                put("uploadedBy", "Fitra Berlian")
            }
            val req = Request.Builder()
                .url("$base/api/weekly-maps")
                .header("X-Admin-Pin", pin.trim())
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                    throw IllegalStateException(err?.ifBlank { null } ?: "Gagal publikasi (${resp.code})")
                }
                val o = JSONObject(raw).getJSONObject("map")
                WeeklyMapItem(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    weekLabel = o.optString("weekLabel"),
                    description = o.optString("description"),
                    originalUrl = o.optString("originalUrl"),
                    downloadUrl = o.optString("downloadUrl"),
                    fileSizeLabel = o.optString("fileSizeLabel"),
                    uploadedBy = o.optString("uploadedBy", "Fitra Berlian"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            }
        }
    }

    suspend fun deleteWeeklyMap(
        pin: String,
        mapId: String,
        serverBaseUrl: String = DEFAULT_COLLAB_SERVER_URL
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_COLLAB_SERVER_URL }
            val encodedId = URLEncoder.encode(mapId, "UTF-8")
            val req = Request.Builder()
                .url("$base/api/weekly-maps/$encodedId")
                .header("X-Admin-Pin", pin.trim())
                .delete(JSONObject().put("pin", pin.trim()).toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("error") }.getOrNull()
                    throw IllegalStateException(err?.ifBlank { null } ?: "Gagal hapus (${resp.code})")
                }
            }
        }
    }

    /**
     * Streams a remote file (PDF or APK) to [destFile] with live progress reporting,
     * automatically resolving Google Drive sharing links and large-file virus-scan HTML confirm pages.
     */
    suspend fun downloadFileWithDriveBypass(
        rawUrl: String,
        destFile: File,
        expectPdf: Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val initialUrl = normalizeDirectUrl(rawUrl)
            require(initialUrl.startsWith("http://") || initialUrl.startsWith("https://")) {
                "URL tidak valid: $initialUrl"
            }
            destFile.parentFile?.mkdirs()

            fun executeDownload(targetUrl: String, allowDriveRetry: Boolean): File {
                val req = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", "Mozilla/5.0 (Android; AMMMaps/7.3.0)")
                    .get()
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Server menolak unduhan (HTTP ${resp.code})")
                    }
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    val body = resp.body ?: throw IllegalStateException("Respons kosong dari server")

                    // Handle Google Drive large-file HTML virus-scan warning page
                    if (allowDriveRetry && ct.contains("text/html")) {
                        val html = body.string()
                        val driveFollowUrl = extractGoogleDriveConfirmUrl(html)
                        if (driveFollowUrl != null) {
                            return executeDownload(driveFollowUrl, allowDriveRetry = false)
                        }
                        throw IllegalStateException(
                            "Link mengarah ke halaman web, bukan file langsung. Pastikan akses Google Drive disetel ke 'Siapa saja yang memiliki link'."
                        )
                    }

                    val total = body.contentLength()
                    var downloaded = 0L
                    val buf = ByteArray(16 * 1024)
                    var lastEmit = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(destFile).use { output ->
                            var read = input.read(buf)
                            while (read != -1) {
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 120L) {
                                    lastEmit = now
                                    onProgress(downloaded, total)
                                }
                                read = input.read(buf)
                            }
                            output.flush()
                        }
                    }
                    onProgress(downloaded, if (total > 0) total else downloaded)

                    if (expectPdf) {
                        val header = ByteArray(5)
                        val r = destFile.inputStream().use { it.read(header) }
                        val sig = if (r >= 4) String(header, 0, 4) else ""
                        if (sig != "%PDF") {
                            throw IllegalStateException(
                                "File yang diunduh bukan PDF yang valid. Cek ulang link Google Drive / URL PDF."
                            )
                        }
                    }
                    return destFile
                }
            }

            executeDownload(initialUrl, allowDriveRetry = true)
        }
    }

    private fun extractGoogleDriveConfirmUrl(html: String): String? {
        // Parse <form id="download-form" action="https://drive.usercontent.google.com/download" ...>
        val actionMatch = Regex("""action="(https://[^"]+download[^"]*)"""", RegexOption.IGNORE_CASE).find(html)
        val idMatch = Regex("""name="id"\s+value="([^"]+)"""", RegexOption.IGNORE_CASE).find(html)
        val uuidMatch = Regex("""name="uuid"\s+value="([^"]+)"""", RegexOption.IGNORE_CASE).find(html)
        val confirmMatch = Regex("""name="confirm"\s+value="([^"]+)"""", RegexOption.IGNORE_CASE).find(html)
        if (actionMatch != null && idMatch != null) {
            val sb = StringBuilder(actionMatch.groupValues[1].replace("&amp;", "&"))
            sb.append(if (sb.contains("?")) "&" else "?")
            sb.append("id=").append(URLEncoder.encode(idMatch.groupValues[1], "UTF-8"))
            sb.append("&export=download")
            sb.append("&confirm=").append(URLEncoder.encode(confirmMatch?.groupValues?.getOrNull(1) ?: "t", "UTF-8"))
            if (uuidMatch != null) {
                sb.append("&uuid=").append(URLEncoder.encode(uuidMatch.groupValues[1], "UTF-8"))
            }
            return sb.toString()
        }
        return null
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                context,
                "Aktifkan izin 'Instal aplikasi tidak dikenal' untuk AMM Maps lalu coba pasang lagi.",
                Toast.LENGTH_LONG
            ).show()
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(settingsIntent) }
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

package com.geofield.maps.location

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

enum class RtkFixQuality(
    val code: Int,
    val label: String,
    val shortBadge: String,
    val spokenIndonesian: String,
    val colorHex: Long
) {
    INVALID(0, "No Fix", "NO FIX", "RTK tidak ada sinyal", 0xFF64748B),
    GPS_SINGLE(1, "Single", "SINGLE", "RTK Single", 0xFFD97706),
    DGPS(2, "DGPS", "DGPS", "RTK DGPS", 0xFF0284C7),
    RTK_FIXED(4, "Fix", "FIX", "RTK Fix", 0xFF059669),
    RTK_FLOAT(5, "Float", "FLOAT", "RTK Float", 0xFFEA580C);

    companion object {
        fun fromGgaCode(code: Int): RtkFixQuality = when (code) {
            4 -> RTK_FIXED
            5 -> RTK_FLOAT
            2, 9 -> DGPS
            1 -> GPS_SINGLE
            else -> INVALID
        }
    }
}

enum class RtkCorrectionMode(val label: String) {
    NTRIP_INTERNET("NTRIP (Internet)"),
    RADIO_BASE_UHF("Radio Base (UHF Offline)")
}

data class NmeaGnssFix(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val geoidSepMeters: Double?,
    val fixQuality: RtkFixQuality,
    val satellites: Int,
    val hdop: Float?,
    val hrmsMeters: Float?,
    val vrmsMeters: Float?,
    val diffAgeSeconds: Float? = null,
    val bearingDeg: Float? = null,
    val speedMps: Float? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * RTK GNSS configuration supporting BOTH:
 * 1) NTRIP CORS over Internet (pre-filled with IDN: PTVI MIND ID, NTRIP 2.0, bboh-rtcm3msm5)
 * 2) Direct UHF Radio Base (Offline / No Internet — reads live RTK NMEA directly from Stonex/GNSS Rover via BT/TCP)
 */
data class NtripConfig(
    val correctionMode: RtkCorrectionMode = RtkCorrectionMode.NTRIP_INTERNET,
    val profileName: String = "IDN: PTVI (MIND ID)",
    val host: String = "114.8.141.81",
    val port: Int = 2001,
    val ntripVersion: String = "2.0",
    val mountpoint: String = "bboh-rtcm3msm5",
    val username: String = "vale1234",
    val password: String = "vale1234",
    val ggaIntervalSec: Int = 5,
    val poleHeightMeters: Double = 2.0,
    val roverTransport: String = "BLUETOOTH", // "BLUETOOTH" (Stonex SPP) or "TCP"
    val roverTcpHost: String = "192.168.4.1",
    val roverTcpPort: Int = 9000,
    val bluetoothDeviceAddress: String = "",
    val bluetoothDeviceName: String = ""
)

data class NtripClientStatus(
    val isConnected: Boolean = false,
    val isNtripStreaming: Boolean = false,
    val activeCorrectionMode: RtkCorrectionMode = RtkCorrectionMode.NTRIP_INTERNET,
    val rtcmBytesReceived: Long = 0L,
    val nmeaSentencesCount: Int = 0,
    val latestFix: NmeaGnssFix? = null,
    val statusText: String = "Belum terhubung",
    val lastRawNmea: String = ""
)

/**
 * Pure-Kotlin NMEA-0183 parser supporting GGA, GST, and RMC from Stonex RTK GNSS
 * (S900A, S980A, S990A, S700A, S850A, S580) & standard external RTK GNSS rovers.
 */
object NmeaParser {
    private var lastLatStd: Float? = null
    private var lastLonStd: Float? = null
    private var lastAltStd: Float? = null
    private var lastBearing: Float? = null
    private var lastSpeedMps: Float? = null

    fun parseLine(line: String, poleHeightMeters: Double = 0.0): NmeaGnssFix? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("$")) return null
        val body = trimmed.substringBefore('*')
        val parts = body.split(',')
        if (parts.isEmpty()) return null
        val talkerAndType = parts[0].uppercase(Locale.US)

        return when {
            talkerAndType.endsWith("GST") && parts.size >= 9 -> {
                lastLatStd = parts[6].toFloatOrNull()
                lastLonStd = parts[7].toFloatOrNull()
                lastAltStd = parts[8].toFloatOrNull()
                null
            }
            talkerAndType.endsWith("RMC") && parts.size >= 9 -> {
                val knots = parts[7].toFloatOrNull()
                if (knots != null) lastSpeedMps = knots * 0.514444f
                lastBearing = parts[8].toFloatOrNull()
                null
            }
            talkerAndType.endsWith("GGA") && parts.size >= 12 -> {
                val lat = parseDmm(parts[2], parts[3]) ?: return null
                val lon = parseDmm(parts[4], parts[5]) ?: return null
                val q = parts[6].toIntOrNull() ?: 0
                val sats = parts[7].toIntOrNull() ?: 0
                val hdop = parts[8].toFloatOrNull()
                val rawAlt = parts[9].toDoubleOrNull()
                val groundAlt = rawAlt?.let { it - poleHeightMeters }
                val geoid = parts[11].toDoubleOrNull()
                val diffAge = parts.getOrNull(13)?.toFloatOrNull()
                val fixQ = RtkFixQuality.fromGgaCode(q)

                val hrms = if (lastLatStd != null && lastLonStd != null) {
                    sqrt(lastLatStd!! * lastLatStd!! + lastLonStd!! * lastLonStd!!)
                } else {
                    when (fixQ) {
                        RtkFixQuality.RTK_FIXED -> 0.015f
                        RtkFixQuality.RTK_FLOAT -> 0.25f
                        RtkFixQuality.DGPS -> 0.8f
                        RtkFixQuality.GPS_SINGLE -> (hdop ?: 1.5f) * 2.0f
                        RtkFixQuality.INVALID -> null
                    }
                }
                NmeaGnssFix(
                    latitude = lat,
                    longitude = lon,
                    altitudeMeters = groundAlt,
                    geoidSepMeters = geoid,
                    fixQuality = fixQ,
                    satellites = sats,
                    hdop = hdop,
                    hrmsMeters = hrms,
                    vrmsMeters = lastAltStd,
                    diffAgeSeconds = diffAge,
                    bearingDeg = lastBearing,
                    speedMps = lastSpeedMps
                )
            }
            else -> null
        }
    }

    private fun parseDmm(raw: String, hemi: String): Double? {
        val v = raw.toDoubleOrNull() ?: return null
        val deg = (v / 100.0).toInt()
        val min = v - deg * 100.0
        var dd = deg + min / 60.0
        if (hemi.equals("S", ignoreCase = true) || hemi.equals("W", ignoreCase = true)) {
            dd = -dd
        }
        return dd
    }
}

/**
 * Built-in Android NTRIP v1/v2 Caster + Stonex Bluetooth SPP / TCP GNSS Rover client.
 * Streams RTCM3 MSM5 corrections from NTRIP caster directly to Stonex rover and reads
 * live NMEA-0183 GGA/GST sentences (with Pole Height correction) into LocationTracker.
 */
class NtripGnssClient(
    private val context: Context,
    private val onFixReceived: (NmeaGnssFix) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val _status = MutableStateFlow(NtripClientStatus())
    val status: StateFlow<NtripClientStatus> = _status.asStateFlow()

    private var roverJob: Job? = null
    private var ntripJob: Job? = null
    @Volatile
    private var roverOutStream: OutputStream? = null
    @Volatile
    private var latestGgaForNtrip: String? = null

    private fun isLikelyStonex(name: String): Boolean {
        val up = name.uppercase(Locale.US)
        return up.contains("STONEX") || up.contains("S900") || up.contains("S980") ||
            up.contains("S990") || up.contains("S700") || up.contains("S850") ||
            up.contains("S580") || up.contains("S3") || up.contains("GNSS")
    }

    @SuppressLint("MissingPermission")
    fun listPairedBluetoothDevices(): List<Pair<String, String>> {
        return runCatching {
            val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = mgr?.adapter
            adapter?.bondedDevices?.map { dev: BluetoothDevice ->
                (dev.name ?: "Bluetooth GNSS") to dev.address
            }?.sortedWith(
                compareByDescending<Pair<String, String>> { isLikelyStonex(it.first) }
                    .thenBy { it.first }
            ) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches the NTRIP Caster Sourcetable ("GET MOUNTPOINT LIST") and parses all STR mountpoints.
     */
    suspend fun fetchMountpointList(
        host: String,
        port: Int,
        username: String,
        password: String,
        ntripVersion: String = "2.0"
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host.trim(), port), 8000)
                socket.soTimeout = 8000
                val out = socket.getOutputStream()
                val authHeader = if (username.isNotBlank()) {
                    val cred = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
                    "Authorization: Basic $cred\r\n"
                } else ""
                val isV2 = ntripVersion.startsWith("2")
                val req = buildString {
                    append(if (isV2) "GET / HTTP/1.1\r\n" else "GET / HTTP/1.0\r\n")
                    append("Host: ${host.trim()}:$port\r\n")
                    if (isV2) append("Ntrip-Version: Ntrip/2.0\r\n")
                    append("User-Agent: NTRIP AMM-Maps/5.1\r\n")
                    append("Accept: */*\r\n")
                    append("Connection: close\r\n")
                    append(authHeader)
                    append("\r\n")
                }
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()

                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
                val mounts = mutableListOf<String>()
                var linesRead = 0
                while (linesRead < 600) {
                    val line = reader.readLine() ?: break
                    linesRead++
                    if (line.startsWith("ENDSOURCETABLE")) break
                    if (line.startsWith("STR;")) {
                        val cols = line.split(';')
                        val mp = cols.getOrNull(1)?.trim().orEmpty()
                        if (mp.isNotBlank()) mounts.add(mp)
                    }
                }
                mounts.distinct()
            } finally {
                runCatching { socket.close() }
            }
        }
    }

    fun connect(config: NtripConfig) {
        disconnect()
        _status.value = NtripClientStatus(
            isConnected = false,
            statusText = "Menghubungkan rover..."
        )

        roverJob = scope.launch {
            var btSocket: BluetoothSocket? = null
            var tcpSocket: Socket? = null
            try {
                val inputStream = if (config.roverTransport == "BLUETOOTH" && config.bluetoothDeviceAddress.isNotBlank()) {
                    @SuppressLint("MissingPermission")
                    val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                    val dev = mgr?.adapter?.getRemoteDevice(config.bluetoothDeviceAddress)
                        ?: throw IllegalStateException("Perangkat Bluetooth tidak ditemukan")
                    @SuppressLint("MissingPermission")
                    val sock = try {
                        dev.createRfcommSocketToServiceRecord(sppUuid).also { it.connect() }
                    } catch (_: Exception) {
                        // Insecure RFCOMM fallback often required by Stonex S900A/S980A/S990A boards
                        dev.createInsecureRfcommSocketToServiceRecord(sppUuid).also { it.connect() }
                    }
                    btSocket = sock
                    roverOutStream = sock.outputStream
                    sock.inputStream
                } else {
                    val sock = Socket()
                    sock.connect(InetSocketAddress(config.roverTcpHost.trim(), config.roverTcpPort), 8000)
                    sock.soTimeout = 12000
                    tcpSocket = sock
                    roverOutStream = sock.getOutputStream()
                    sock.getInputStream()
                }

                val isRadioBase = config.correctionMode == RtkCorrectionMode.RADIO_BASE_UHF
                _status.value = _status.value.copy(
                    isConnected = true,
                    activeCorrectionMode = config.correctionMode,
                    statusText = if (isRadioBase) "Radio Base UHF • Membaca NMEA" else "Terhubung • Membaca NMEA"
                )

                if (!isRadioBase && config.host.isNotBlank() && config.mountpoint.isNotBlank()) {
                    startNtripStream(config)
                }

                val reader = BufferedReader(InputStreamReader(inputStream, Charsets.US_ASCII))
                while (isActive) {
                    val line = reader.readLine() ?: break
                    if (line.contains("GGA", ignoreCase = true) && line.startsWith("$")) {
                        latestGgaForNtrip = line.trim()
                    }
                    val parsed = NmeaParser.parseLine(line, poleHeightMeters = config.poleHeightMeters)
                    val cur = _status.value
                    if (parsed != null) {
                        val ageSuffix = parsed.diffAgeSeconds?.let { String.format(Locale.US, " • Age %.1fs", it) } ?: ""
                        val modePrefix = if (isRadioBase) "UHF " else ""
                        _status.value = cur.copy(
                            isConnected = true,
                            activeCorrectionMode = config.correctionMode,
                            nmeaSentencesCount = cur.nmeaSentencesCount + 1,
                            latestFix = parsed,
                            lastRawNmea = line.take(80),
                            statusText = "$modePrefix${parsed.fixQuality.shortBadge} • ${parsed.satellites} sat$ageSuffix"
                        )
                        onFixReceived(parsed)
                    } else if (line.startsWith("$")) {
                        _status.value = cur.copy(
                            nmeaSentencesCount = cur.nmeaSentencesCount + 1,
                            lastRawNmea = line.take(80)
                        )
                    }
                }
            } catch (e: Exception) {
                _status.value = _status.value.copy(
                    isConnected = false,
                    isNtripStreaming = false,
                    statusText = "Terputus: ${e.message ?: "gagal koneksi"}"
                )
            } finally {
                roverOutStream = null
                runCatching { btSocket?.close() }
                runCatching { tcpSocket?.close() }
            }
        }
    }

    private fun startNtripStream(config: NtripConfig) {
        ntripJob?.cancel()
        ntripJob = scope.launch {
            var socket: Socket? = null
            try {
                socket = Socket()
                socket.connect(InetSocketAddress(config.host.trim(), config.port), 8000)
                val out = socket.getOutputStream()
                val inp = socket.getInputStream()

                val authHeader = if (config.username.isNotBlank()) {
                    val cred = Base64.encodeToString("${config.username}:${config.password}".toByteArray(), Base64.NO_WRAP)
                    "Authorization: Basic $cred\r\n"
                } else ""

                val mount = config.mountpoint.trim().removePrefix("/")
                val isV2 = config.ntripVersion.startsWith("2")
                val req = buildString {
                    append(if (isV2) "GET /$mount HTTP/1.1\r\n" else "GET /$mount HTTP/1.0\r\n")
                    append("Host: ${config.host.trim()}:${config.port}\r\n")
                    if (isV2) append("Ntrip-Version: Ntrip/2.0\r\n")
                    append("User-Agent: NTRIP AMM-Maps/5.1\r\n")
                    append("Accept: */*\r\n")
                    append("Connection: close\r\n")
                    append(authHeader)
                    append("\r\n")
                }
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()

                val delayMs = (config.ggaIntervalSec.coerceIn(1, 30) * 1000L)
                val ggaUplink = launch {
                    while (isActive) {
                        latestGgaForNtrip?.let { gga ->
                            runCatching {
                                out.write("$gga\r\n".toByteArray(Charsets.US_ASCII))
                                out.flush()
                            }
                        }
                        delay(delayMs)
                    }
                }

                val buf = ByteArray(2048)
                var headerSkipped = false
                var totalBytes = 0L
                while (isActive) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    if (!headerSkipped) {
                        val txt = String(buf, 0, n, Charsets.US_ASCII)
                        if (txt.contains("ICY 200") || txt.contains("200 OK")) {
                            headerSkipped = true
                            _status.value = _status.value.copy(isNtripStreaming = true)
                            val bodyIdx = txt.indexOf("\r\n\r\n")
                            if (bodyIdx >= 0 && bodyIdx + 4 < n) {
                                val rem = n - (bodyIdx + 4)
                                runCatching {
                                    roverOutStream?.write(buf, bodyIdx + 4, rem)
                                    roverOutStream?.flush()
                                }
                                totalBytes += rem
                            }
                        } else {
                            throw IllegalStateException("NTRIP ditolak: ${txt.lines().firstOrNull().orEmpty()}")
                        }
                    } else {
                        runCatching {
                            roverOutStream?.write(buf, 0, n)
                            roverOutStream?.flush()
                        }
                        totalBytes += n
                        _status.value = _status.value.copy(
                            isNtripStreaming = true,
                            rtcmBytesReceived = totalBytes
                        )
                    }
                }
                ggaUplink.cancel()
            } catch (e: Exception) {
                _status.value = _status.value.copy(
                    isNtripStreaming = false,
                    statusText = "NTRIP error: ${e.message ?: "terputus"}"
                )
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

    fun disconnect() {
        ntripJob?.cancel()
        roverJob?.cancel()
        ntripJob = null
        roverJob = null
        roverOutStream = null
        _status.value = NtripClientStatus(
            isConnected = false,
            isNtripStreaming = false,
            statusText = "Terputus"
        )
    }
}

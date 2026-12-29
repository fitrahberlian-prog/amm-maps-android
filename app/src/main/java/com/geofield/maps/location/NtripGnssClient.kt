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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

enum class RtkFixQuality(val code: Int, val label: String, val shortBadge: String, val colorHex: Long) {
    INVALID(0, "No Fix", "NO FIX", 0xFF64748B),
    GPS_SINGLE(1, "GPS Single (Autonomous)", "SINGLE", 0xFFD97706),
    DGPS(2, "DGPS / SBAS", "DGPS", 0xFF0284C7),
    RTK_FIXED(4, "RTK FIXED (Presisi cm)", "RTK FIXED", 0xFF059669),
    RTK_FLOAT(5, "RTK FLOAT (Desimeter)", "RTK FLOAT", 0xFFEA580C);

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
    val bearingDeg: Float? = null,
    val speedMps: Float? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

data class NtripConfig(
    val host: String = "rtk.big.go.id",
    val port: Int = 2101,
    val mountpoint: String = "NEAR-RTCM3",
    val username: String = "",
    val password: String = "",
    val roverTransport: String = "TCP", // "TCP" or "BLUETOOTH"
    val roverTcpHost: String = "192.168.4.1",
    val roverTcpPort: Int = 9000,
    val bluetoothDeviceAddress: String = "",
    val bluetoothDeviceName: String = ""
)

data class NtripClientStatus(
    val isConnected: Boolean = false,
    val isNtripStreaming: Boolean = false,
    val rtcmBytesReceived: Long = 0L,
    val nmeaSentencesCount: Int = 0,
    val latestFix: NmeaGnssFix? = null,
    val statusText: String = "Belum terhubung ke rover RTK",
    val lastRawNmea: String = ""
)

/**
 * Pure-Kotlin NMEA-0183 parser supporting GGA, GST, and RMC from external RTK GNSS rovers
 * (Emlid Reach, CHCNAV, ComNav, South, Trimble, u-blox ZED-F9P).
 */
object NmeaParser {
    private var lastLatStd: Float? = null
    private var lastLonStd: Float? = null
    private var lastAltStd: Float? = null
    private var lastBearing: Float? = null
    private var lastSpeedMps: Float? = null

    fun parseLine(line: String): NmeaGnssFix? {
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
                val alt = parts[9].toDoubleOrNull()
                val geoid = parts[11].toDoubleOrNull()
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
                    altitudeMeters = alt,
                    geoidSepMeters = geoid,
                    fixQuality = fixQ,
                    satellites = sats,
                    hdop = hdop,
                    hrmsMeters = hrms,
                    vrmsMeters = lastAltStd,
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
 * Built-in Android NTRIP v1/v2 Caster + Bluetooth SPP / TCP GNSS Rover client.
 * Streams RTCM3 corrections from NTRIP caster directly to the connected rover and reads
 * live NMEA-0183 GGA/GST sentences back into LocationTracker.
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

    @SuppressLint("MissingPermission")
    fun listPairedBluetoothDevices(): List<Pair<String, String>> {
        return runCatching {
            val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = mgr?.adapter
            adapter?.bondedDevices?.map { dev: BluetoothDevice ->
                (dev.name ?: "Bluetooth GNSS") to dev.address
            }?.sortedBy { it.first } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun connect(config: NtripConfig) {
        disconnect()
        _status.value = NtripClientStatus(
            isConnected = false,
            statusText = "Menghubungkan ke rover (${config.roverTransport})..."
        )

        // 1) Connect to external RTK Rover via Bluetooth SPP or TCP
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
                    val sock = dev.createRfcommSocketToServiceRecord(sppUuid)
                    @SuppressLint("MissingPermission")
                    sock.connect()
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

                _status.value = _status.value.copy(
                    isConnected = true,
                    statusText = "Terhubung ke rover • Membaca NMEA..."
                )

                // Start NTRIP RTCM3 stream if host & mountpoint configured
                if (config.host.isNotBlank() && config.mountpoint.isNotBlank()) {
                    startNtripStream(config)
                }

                val reader = BufferedReader(InputStreamReader(inputStream, Charsets.US_ASCII))
                while (isActive) {
                    val line = reader.readLine() ?: break
                    if (line.contains("GGA", ignoreCase = true) && line.startsWith("$")) {
                        latestGgaForNtrip = line.trim()
                    }
                    val parsed = NmeaParser.parseLine(line)
                    val cur = _status.value
                    if (parsed != null) {
                        _status.value = cur.copy(
                            isConnected = true,
                            nmeaSentencesCount = cur.nmeaSentencesCount + 1,
                            latestFix = parsed,
                            lastRawNmea = line.take(80),
                            statusText = "${parsed.fixQuality.shortBadge} • ${parsed.satellites} sat • HDOP ${parsed.hdop ?: "-"}"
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
                    statusText = "Rover terputus: ${e.message ?: "gagal koneksi"}"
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
                val req = buildString {
                    append("GET /$mount HTTP/1.0\r\n")
                    append("User-Agent: NTRIP AMM-Maps/5.0.0\r\n")
                    append("Accept: */*\r\n")
                    append("Connection: close\r\n")
                    append(authHeader)
                    append("\r\n")
                }
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()

                // Launch periodic GGA sender for VRS/NEAR casters (every 5 seconds)
                val ggaUplink = launch {
                    while (isActive) {
                        latestGgaForNtrip?.let { gga ->
                            runCatching {
                                out.write("$gga\r\n".toByteArray(Charsets.US_ASCII))
                                out.flush()
                            }
                        }
                        delay(5000)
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
                            throw IllegalStateException("NTRIP Caster menolak: ${txt.lines().firstOrNull().orEmpty()}")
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

    /**
     * Reads one shot from a paired Bluetooth SPP Laser Rangefinder (TruPulse / Leica).
     */
    @SuppressLint("MissingPermission")
    suspend fun readSingleBluetoothLaserShot(deviceAddress: String): Result<String> {
        return runCatching {
            val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val dev = mgr?.adapter?.getRemoteDevice(deviceAddress)
                ?: error("Perangkat Bluetooth tidak ditemukan")
            val sock = dev.createRfcommSocketToServiceRecord(sppUuid)
            sock.connect()
            try {
                val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.US_ASCII))
                val line = reader.readLine() ?: error("Tidak ada data laser masuk")
                line
            } finally {
                runCatching { sock.close() }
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
            statusText = "Terputus dari rover RTK"
        )
    }
}

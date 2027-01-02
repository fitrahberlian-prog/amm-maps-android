package com.geofield.maps.location

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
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
    RADIO_BASE_UHF("Internal Radio (UHF)")
}

/**
 * Exact Stonex Internal UHF Radio preset channels (matching Stonex Cube-a Radio Mode).
 */
data class StonexRadioChannelPreset(
    val channel: Int,
    val frequencyMhz: Double
) {
    val label: String
        get() = String.format(Locale.US, "%d: %.5f", channel, frequencyMhz)

    companion object {
        val defaults: List<StonexRadioChannelPreset> = listOf(
            StonexRadioChannelPreset(1, 438.12500),
            StonexRadioChannelPreset(2, 440.12500),
            StonexRadioChannelPreset(3, 441.12500),
            StonexRadioChannelPreset(4, 442.12500),
            StonexRadioChannelPreset(5, 443.12500),
            StonexRadioChannelPreset(6, 444.12500),
            StonexRadioChannelPreset(7, 446.12500),
            StonexRadioChannelPreset(8, 447.12500)
        )

        fun frequencyForChannel(channel: Int): Double =
            defaults.firstOrNull { it.channel == channel }?.frequencyMhz ?: 441.12500
    }
}

/**
 * Exact Stonex Internal UHF Radio protocols (matching Stonex Cube-a Radio Mode).
 */
enum class StonexRadioProtocol(
    val label: String,
    val sicCode: String,
    val airBaud: Int
) {
    SATEL("SATEL", "SATEL", 19200),
    PCC_EOT_4FSK("PCC-EOT(4FSK)", "PCC_EOT_4FSK", 9600),
    PCC_EOT_GMSK("PCC-EOT(GMSK)", "PCC_EOT_GMSK", 9600),
    TRIMTALK_450S("TrimTalk 450S(T)", "TRIMTALK", 9600),
    SOUTH_9600("South 9600", "SOUTH", 9600),
    TRIMMARK_III_19200("TrimMark III 19200", "TRIMMARK3", 19200),
    SOUTH_19200("South 19200", "SOUTH19200", 19200),
    TRIMTALK_4800("TrimTalk 4800", "TRIMTALK4800", 4800);

    companion object {
        fun fromNameOrDefault(raw: String?): StonexRadioProtocol =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) || it.label.equals(raw, ignoreCase = true) }
                ?: TRIMTALK_4800
    }
}

/**
 * Stonex Antenna Measurement Type (Vertical height / Slant height / Phase center).
 * Matches Cube-a: Measured Height 1.600 m + Vertical offset 0.078 m = Antenna Height 1.678 m.
 */
enum class AntennaMeasurementType(val label: String) {
    VERTICAL_HEIGHT("Vertical height"),
    SLANT_HEIGHT("Slant height"),
    PHASE_CENTER("Phase center (APC)");

    companion object {
        const val STONEX_ARP_TO_APC_METERS = 0.078
        const val STONEX_SLANT_RADIUS_METERS = 0.077

        fun fromNameOrDefault(raw: String?): AntennaMeasurementType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) || it.label.equals(raw, ignoreCase = true) }
                ?: VERTICAL_HEIGHT
    }
}

data class BtDeviceItem(
    val name: String,
    val address: String,
    val isPaired: Boolean,
    val isBleOnly: Boolean = false,
    val isLikelyGnss: Boolean = false,
    val rssi: Int? = null,
    val bondState: Int = BluetoothDevice.BOND_NONE
)

data class BtDiscoveryState(
    val devices: List<BtDeviceItem> = emptyList(),
    val isScanning: Boolean = false,
    val isBluetoothEnabled: Boolean = true,
    val hasPermissions: Boolean = false,
    val statusMessage: String = "Ketuk 'Cari Perangkat' untuk memindai RTK GNSS"
)

data class RtkTiltData(
    val tiltDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val azimuthDeg: Float? = null,
    val isFromRtkImu: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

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
    val diffStationId: String? = null,
    val bearingDeg: Float? = null,
    val speedMps: Float? = null,
    val tiltData: RtkTiltData? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * RTK GNSS configuration supporting BOTH:
 * 1) NTRIP CORS over Internet (pre-filled with IDN: PTVI MIND ID, NTRIP 2.0, bboh-rtcm3msm5)
 * 2) Stonex Internal Radio (UHF Offline — Channel 1..8, Frequency MHz, Protocol, Advanced Spacing,
 *    Base Coordinate Change Notification, Measured Height + Measurement Type -> Antenna Height)
 */
data class NtripConfig(
    val correctionMode: RtkCorrectionMode = RtkCorrectionMode.RADIO_BASE_UHF,
    val profileName: String = "IDN: PTVI (MIND ID)",
    val host: String = "114.8.141.81",
    val port: Int = 2001,
    val ntripVersion: String = "2.0",
    val mountpoint: String = "bboh-rtcm3msm5",
    val username: String = "vale1234",
    val password: String = "vale1234",
    val ggaIntervalSec: Int = 5,
    val poleHeightMeters: Double = 1.600,
    val antennaMeasurementType: AntennaMeasurementType = AntennaMeasurementType.VERTICAL_HEIGHT,
    val antennaPhaseOffsetMeters: Double = AntennaMeasurementType.STONEX_ARP_TO_APC_METERS,
    val radioChannel: Int = 3,
    val radioFrequencyMhz: Double = 441.12500,
    val radioProtocol: StonexRadioProtocol = StonexRadioProtocol.TRIMTALK_4800,
    val radioChannelSpacingKhz: Double = 12.5,
    val radioAutoSendSic: Boolean = true,
    val notifyBaseCoordChange: Boolean = false,
    val roverTransport: String = "BLUETOOTH", // "BLUETOOTH" (Classic SPP + BLE UART) or "TCP"
    val roverTcpHost: String = "192.168.4.1",
    val roverTcpPort: Int = 9000,
    val bluetoothDeviceAddress: String = "",
    val bluetoothDeviceName: String = ""
) {
    val effectiveAntennaHeightMeters: Double
        get() {
            val h = poleHeightMeters.coerceIn(0.0, 10.0)
            val apc = antennaPhaseOffsetMeters.coerceIn(0.0, 0.5)
            return when (antennaMeasurementType) {
                AntennaMeasurementType.VERTICAL_HEIGHT -> h + apc
                AntennaMeasurementType.SLANT_HEIGHT -> {
                    val r = AntennaMeasurementType.STONEX_SLANT_RADIUS_METERS
                    val vert = if (h > r) sqrt(h * h - r * r) else h
                    vert + apc
                }
                AntennaMeasurementType.PHASE_CENTER -> h
            }
        }

    companion object {
        private const val PREF_NAME = "amm_rtk_config_v71"

        fun load(context: Context): NtripConfig {
            val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            if (!sp.contains("saved")) return NtripConfig()
            val modeName = sp.getString("correctionMode", RtkCorrectionMode.RADIO_BASE_UHF.name)
            val mode = runCatching { RtkCorrectionMode.valueOf(modeName ?: "") }.getOrDefault(RtkCorrectionMode.RADIO_BASE_UHF)
            return NtripConfig(
                correctionMode = mode,
                profileName = sp.getString("profileName", "IDN: PTVI (MIND ID)") ?: "IDN: PTVI (MIND ID)",
                host = sp.getString("host", "114.8.141.81") ?: "114.8.141.81",
                port = sp.getInt("port", 2001),
                ntripVersion = sp.getString("ntripVersion", "2.0") ?: "2.0",
                mountpoint = sp.getString("mountpoint", "bboh-rtcm3msm5") ?: "bboh-rtcm3msm5",
                username = sp.getString("username", "vale1234") ?: "vale1234",
                password = sp.getString("password", "vale1234") ?: "vale1234",
                ggaIntervalSec = sp.getInt("ggaIntervalSec", 5),
                poleHeightMeters = sp.getFloat("poleHeightMeters", 1.600f).toDouble(),
                antennaMeasurementType = AntennaMeasurementType.fromNameOrDefault(sp.getString("antennaMeasurementType", null)),
                antennaPhaseOffsetMeters = sp.getFloat("antennaPhaseOffsetMeters", 0.078f).toDouble(),
                radioChannel = sp.getInt("radioChannel", 3).coerceIn(1, 8),
                radioFrequencyMhz = java.lang.Double.longBitsToDouble(
                    sp.getLong("radioFrequencyMhzBits", java.lang.Double.doubleToRawLongBits(441.12500))
                ),
                radioProtocol = StonexRadioProtocol.fromNameOrDefault(sp.getString("radioProtocol", null)),
                radioChannelSpacingKhz = sp.getFloat("radioChannelSpacingKhz", 12.5f).toDouble(),
                radioAutoSendSic = sp.getBoolean("radioAutoSendSic", true),
                notifyBaseCoordChange = sp.getBoolean("notifyBaseCoordChange", false),
                roverTransport = sp.getString("roverTransport", "BLUETOOTH") ?: "BLUETOOTH",
                roverTcpHost = sp.getString("roverTcpHost", "192.168.4.1") ?: "192.168.4.1",
                roverTcpPort = sp.getInt("roverTcpPort", 9000),
                bluetoothDeviceAddress = sp.getString("bluetoothDeviceAddress", "") ?: "",
                bluetoothDeviceName = sp.getString("bluetoothDeviceName", "") ?: ""
            )
        }

        fun save(context: Context, cfg: NtripConfig) {
            context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean("saved", true)
                .putString("correctionMode", cfg.correctionMode.name)
                .putString("profileName", cfg.profileName)
                .putString("host", cfg.host)
                .putInt("port", cfg.port)
                .putString("ntripVersion", cfg.ntripVersion)
                .putString("mountpoint", cfg.mountpoint)
                .putString("username", cfg.username)
                .putString("password", cfg.password)
                .putInt("ggaIntervalSec", cfg.ggaIntervalSec)
                .putFloat("poleHeightMeters", cfg.poleHeightMeters.toFloat())
                .putString("antennaMeasurementType", cfg.antennaMeasurementType.name)
                .putFloat("antennaPhaseOffsetMeters", cfg.antennaPhaseOffsetMeters.toFloat())
                .putInt("radioChannel", cfg.radioChannel)
                .putLong("radioFrequencyMhzBits", java.lang.Double.doubleToRawLongBits(cfg.radioFrequencyMhz))
                .putString("radioProtocol", cfg.radioProtocol.name)
                .putFloat("radioChannelSpacingKhz", cfg.radioChannelSpacingKhz.toFloat())
                .putBoolean("radioAutoSendSic", cfg.radioAutoSendSic)
                .putBoolean("notifyBaseCoordChange", cfg.notifyBaseCoordChange)
                .putString("roverTransport", cfg.roverTransport)
                .putString("roverTcpHost", cfg.roverTcpHost)
                .putInt("roverTcpPort", cfg.roverTcpPort)
                .putString("bluetoothDeviceAddress", cfg.bluetoothDeviceAddress)
                .putString("bluetoothDeviceName", cfg.bluetoothDeviceName)
                .apply()
        }
    }
}

data class NtripClientStatus(
    val isConnected: Boolean = false,
    val isNtripStreaming: Boolean = false,
    val activeCorrectionMode: RtkCorrectionMode = RtkCorrectionMode.RADIO_BASE_UHF,
    val rtcmBytesReceived: Long = 0L,
    val roverBytesReceived: Long = 0L,
    val nmeaSentencesCount: Int = 0,
    val latestFix: NmeaGnssFix? = null,
    val latestTilt: RtkTiltData? = null,
    val statusText: String = "Belum terhubung",
    val lastRawNmea: String = "",
    val lastRadioAck: String? = null,
    val baseChangeAlert: String? = null
)

/**
 * Pure-Kotlin NMEA-0183 parser supporting GGA, GST, RMC, and IMU Tilt sentences
 * (KSXT, PASHR, PSTMTILT, STXTILT, GNTILT, PSAT HPR) from Stonex RTK GNSS
 * (S900A, S980A, S990A, S700A, S850A, S580), CHCNAV, Hi-Target, South, Emlid, Trimble & standard RTK rovers.
 */
object NmeaParser {
    private var lastLatStd: Float? = null
    private var lastLonStd: Float? = null
    private var lastAltStd: Float? = null
    private var lastBearing: Float? = null
    private var lastSpeedMps: Float? = null
    private var lastTilt: RtkTiltData? = null

    fun parseTiltLine(line: String): RtkTiltData? {
        val trimmed = line.trim()
        val dollarIdx = trimmed.indexOf('$')
        if (dollarIdx < 0) return null
        val nmea = if (dollarIdx > 0) trimmed.substring(dollarIdx) else trimmed
        val body = nmea.substringBefore('*')
        val parts = body.split(',')
        if (parts.size < 4) return null
        val head = parts[0].uppercase(Locale.US)

        val parsed: RtkTiltData? = when {
            // Unicore / Stonex / CHCNAV $KSXT: ..., heading(14), pitch(15), track(16), vel(17), roll(18 or 19)...
            head == "\$KSXT" && parts.size >= 16 -> {
                val heading = parts.getOrNull(14)?.toFloatOrNull()
                val pitch = parts.getOrNull(15)?.toFloatOrNull()
                val roll = parts.getOrNull(18)?.toFloatOrNull() ?: parts.getOrNull(16)?.toFloatOrNull()
                if (pitch != null && roll != null && kotlin.math.abs(pitch) <= 90f && kotlin.math.abs(roll) <= 90f) {
                    val total = kotlin.math.hypot(pitch.toDouble(), roll.toDouble()).toFloat()
                    RtkTiltData(tiltDeg = total, rollDeg = roll, pitchDeg = pitch, azimuthDeg = heading, isFromRtkImu = true)
                } else null
            }
            // Standard $PASHR,time,heading,T,roll,pitch,heave,...
            head == "\$PASHR" && parts.size >= 6 -> {
                val heading = parts.getOrNull(2)?.toFloatOrNull()
                val roll = parts.getOrNull(4)?.toFloatOrNull()
                val pitch = parts.getOrNull(5)?.toFloatOrNull()
                if (roll != null && pitch != null) {
                    val total = kotlin.math.hypot(pitch.toDouble(), roll.toDouble()).toFloat()
                    RtkTiltData(tiltDeg = total, rollDeg = roll, pitchDeg = pitch, azimuthDeg = heading, isFromRtkImu = true)
                } else null
            }
            // Hemisphere / Stonex $PSAT,HPR,time,heading,pitch,roll,...
            head == "\$PSAT" && parts.getOrNull(1).equals("HPR", ignoreCase = true) && parts.size >= 6 -> {
                val heading = parts.getOrNull(3)?.toFloatOrNull()
                val pitch = parts.getOrNull(4)?.toFloatOrNull()
                val roll = parts.getOrNull(5)?.toFloatOrNull()
                if (pitch != null && roll != null) {
                    val total = kotlin.math.hypot(pitch.toDouble(), roll.toDouble()).toFloat()
                    RtkTiltData(tiltDeg = total, rollDeg = roll, pitchDeg = pitch, azimuthDeg = heading, isFromRtkImu = true)
                } else null
            }
            // Stonex / Generic IMU tilt: $PSTMTILT / $STXTILT / $GNTILT / $GNATT / $TILT
            head.contains("TILT") || head.endsWith("ATT") -> {
                val nums = parts.drop(1).mapNotNull { it.toFloatOrNull() }
                if (nums.size >= 2) {
                    val p = nums[0].coerceIn(-90f, 90f)
                    val r = nums[1].coerceIn(-90f, 90f)
                    val az = nums.getOrNull(2)
                    val total = kotlin.math.hypot(p.toDouble(), r.toDouble()).toFloat()
                    RtkTiltData(tiltDeg = total, rollDeg = r, pitchDeg = p, azimuthDeg = az, isFromRtkImu = true)
                } else null
            }
            else -> null
        }
        if (parsed != null) lastTilt = parsed
        return parsed
    }

    fun parseLine(line: String, poleHeightMeters: Double = 0.0): NmeaGnssFix? {
        val trimmed = line.trim()
        val dollarIdx = trimmed.indexOf('$')
        if (dollarIdx < 0) return null
        val nmea = if (dollarIdx > 0) trimmed.substring(dollarIdx) else trimmed
        val body = nmea.substringBefore('*')
        val parts = body.split(',')
        if (parts.isEmpty()) return null
        val talkerAndType = parts[0].uppercase(Locale.US)

        // Check IMU tilt sentence first
        if (parseTiltLine(nmea) != null) return null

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
                val diffStationId = parts.getOrNull(14)?.trim()?.takeIf { it.isNotEmpty() }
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
                val activeTilt = lastTilt?.takeIf { System.currentTimeMillis() - it.timestampMs < 5000L }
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
                    diffStationId = diffStationId,
                    bearingDeg = lastBearing,
                    speedMps = lastSpeedMps,
                    tiltData = activeTilt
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
 * Built-in Android NTRIP v1/v2 Caster + Bluetooth Classic SPP / BLE UART / TCP GNSS Rover client.
 *
 * v5.4.0 upgrades:
 * - Full runtime Android 12-15 Bluetooth permission checks & live discovery (Classic + BLE dual-scan).
 * - In-app pairing (`createBond`) & bond-state updates so RTK rovers can be discovered and picked directly.
 * - 4-tier Classic RFCOMM SPP fallback (Secure -> Insecure -> Reflection ch 1 Insecure -> Reflection ch 1 Secure)
 *   plus automatic BLE GATT UART fallback (Nordic NUS / HM-10 / ISSC / u-blox / generic UART).
 * - Binary-safe NMEA byte stream decoder (handles \r-only lines and mixed RTCM/UBX streams cleanly).
 */
class NtripGnssClient(
    private val context: Context,
    private val onFixReceived: (NmeaGnssFix) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val cccdUuid: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Common BLE Serial/UART service & characteristic UUIDs used by RTK GNSS receivers
    private val knownBleUartNotifyUuids = setOf(
        "6e400003-b5a3-f393-e0a9-e50e24dcca9e", // Nordic UART TX (notify)
        "0000ffe1-0000-1000-8000-00805f9b34fb", // HM-10 / TI CC2541 / CHC / South BLE
        "49535343-1e4d-4bd9-ba61-23c647249616", // Microchip / ISSC Transparent UART TX
        "2456e1b9-26e2-8f83-e744-f34f01e9d703", // u-blox SPS FIFO
        "0000fff1-0000-1000-8000-00805f9b34fb"  // Generic GNSS BLE notify
    )
    private val knownBleUartWriteUuids = setOf(
        "6e400002-b5a3-f393-e0a9-e50e24dcca9e", // Nordic UART RX (write)
        "0000ffe1-0000-1000-8000-00805f9b34fb", // HM-10 bidirectional
        "49535343-8841-43f4-a8d4-ecbe34729bb3", // Microchip / ISSC Transparent UART RX
        "2456e1b9-26e2-8f83-e744-f34f01e9d703", // u-blox SPS FIFO
        "0000fff2-0000-1000-8000-00805f9b34fb"  // Generic GNSS BLE write
    )

    private val _status = MutableStateFlow(NtripClientStatus())
    val status: StateFlow<NtripClientStatus> = _status.asStateFlow()

    private val _btDiscovery = MutableStateFlow(BtDiscoveryState())
    val btDiscovery: StateFlow<BtDiscoveryState> = _btDiscovery.asStateFlow()

    private val discoveredMap = ConcurrentHashMap<String, BtDeviceItem>()
    private var btReceiver: BroadcastReceiver? = null
    private var bleScanCallback: ScanCallback? = null
    private var scanTimeoutJob: Job? = null

    private var roverJob: Job? = null
    private var ntripJob: Job? = null
    @Volatile
    private var roverOutStream: OutputStream? = null
    @Volatile
    private var activeBleGatt: BluetoothGatt? = null
    @Volatile
    private var activeBleWriteChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var latestGgaForNtrip: String? = null
    @Volatile
    private var activeConfig: NtripConfig = NtripConfig.load(appContext)
    @Volatile
    private var activeConfigForBle: NtripConfig? = null
    @Volatile
    private var lastDiffStationId: String? = null

    /**
     * Live Apply (Stonex Cube-a "Apply" button):
     * Saves config, immediately applies new Measured Height / Measurement Type -> Antenna Height,
     * and if currently connected to rover in Internal Radio mode, immediately pushes Stonex #SIC
     * channel / frequency / protocol commands without disconnecting Bluetooth/TCP!
     */
    fun applyConfigLive(newConfig: NtripConfig) {
        NtripConfig.save(appContext, newConfig)
        activeConfig = newConfig
        activeConfigForBle = newConfig
        val cur = _status.value
        if (!cur.isConnected) {
            _status.value = cur.copy(
                activeCorrectionMode = newConfig.correctionMode,
                lastRadioAck = "Pengaturan disimpan (Ch ${newConfig.radioChannel} • ${String.format(Locale.US, "%.5f", newConfig.radioFrequencyMhz)} MHz • ${newConfig.radioProtocol.label})"
            )
            return
        }
        if (newConfig.correctionMode == RtkCorrectionMode.RADIO_BASE_UHF) {
            ntripJob?.cancel()
            ntripJob = null
            _status.value = cur.copy(
                isNtripStreaming = false,
                activeCorrectionMode = RtkCorrectionMode.RADIO_BASE_UHF
            )
            scope.launch {
                sendStonexInternalRadioConfig(newConfig)
            }
        } else {
            _status.value = cur.copy(activeCorrectionMode = RtkCorrectionMode.NTRIP_INTERNET)
            if (newConfig.host.isNotBlank() && newConfig.mountpoint.isNotBlank()) {
                startNtripStream(newConfig)
            }
        }
    }

    /**
     * Sends standard Stonex / South SIC ASCII commands over the active Bluetooth/TCP rover link
     * to configure Rover Internal UHF Radio Channel, Frequency (MHz), Protocol, Baud & Bandwidth.
     */
    private suspend fun sendStonexInternalRadioConfig(cfg: NtripConfig) {
        val freqStr = String.format(Locale.US, "%.5f", cfg.radioFrequencyMhz.coerceIn(400.0, 480.0))
        val bwStr = if (cfg.radioChannelSpacingKhz >= 20.0) "25" else "12.5"
        val ch = cfg.radioChannel.coerceIn(1, 8)
        val commands = listOf(
            "#SIC,,SET,DEVICE.SYS_MODE,ROVER\r\n",
            "#SIC,,SET,DEVICE.CUR_DATALINK,UHF\r\n",
            "#SIC,,SET,RADIO.PROTOCOL,${cfg.radioProtocol.sicCode}\r\n",
            "#SIC,,SET,RADIO.BAUD,${cfg.radioProtocol.airBaud}\r\n",
            "#SIC,,SET,RADIO.BANDWIDTH,$bwStr\r\n",
            "#SIC,,SET,RADIO.CHANNEL,$ch\r\n",
            "#SIC,,SET,RADIO.FREQUENCE,$freqStr\r\n",
            "#SIC,,SET,RADIO.CHANNEL_FREQUENCY,$ch,$freqStr\r\n"
        )
        for (cmd in commands) {
            val bytes = cmd.toByteArray(Charsets.US_ASCII)
            writeBytesToRover(bytes, 0, bytes.size)
            delay(110L)
        }
        _status.value = _status.value.copy(
            lastRadioAck = "Radio diterapkan: Ch $ch ($freqStr MHz) • ${cfg.radioProtocol.label}"
        )
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val mgr = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasBluetoothScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun requiredBluetoothPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    fun isBluetoothEnabled(): Boolean {
        return runCatching { getBluetoothAdapter()?.isEnabled == true }.getOrDefault(false)
    }

    private fun isLikelyGnssName(name: String): Boolean {
        val up = name.uppercase(Locale.US)
        val keywords = listOf(
            "STONEX", "S900", "S980", "S990", "S700", "S850", "S580", "S3", "S5", "S7", "S8", "S9",
            "CHC", "I73", "I83", "I90", "I93", "T40", "X91",
            "SOUTH", "GALAXY", "G1", "G6", "G7", "INNO",
            "HITARGET", "HI-TARGET", "V30", "V60", "V90", "V200", "IRT",
            "COMNAV", "SINO", "T300", "N3", "N5",
            "EMLID", "REACH", "TRIMBLE", "R2", "R8", "R10", "R12", "DA2", "CATALYST",
            "LEICA", "GS18", "GS16", "FLX", "SOKKIA", "TOPCON", "TERSUS", "OSCAR",
            "KOLIDA", "FOIF", "UNICORE", "UBLOX", "U-BLOX", "GPS", "GNSS", "RTK", "ROVER", "BASE", "NMEA"
        )
        return keywords.any { up.contains(it) }
    }

    private fun publishDeviceList(isScanning: Boolean, message: String? = null) {
        val sorted = discoveredMap.values.sortedWith(
            compareByDescending<BtDeviceItem> { it.isLikelyGnss }
                .thenByDescending { it.isPaired }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.name.lowercase(Locale.US) }
        )
        val hasPerm = hasBluetoothScanPermission()
        val btOn = isBluetoothEnabled()
        val msg = message ?: when {
            !hasPerm -> "Izin Bluetooth belum diaktifkan — ketuk 'Izinkan Bluetooth'"
            !btOn -> "Bluetooth HP mati — nyalakan Bluetooth terlebih dahulu"
            isScanning -> "Memindai perangkat RTK GNSS (${sorted.size} ditemukan)..."
            sorted.isEmpty() -> "Belum ada perangkat ditemukan. Pastikan RTK menyala lalu ketuk 'Cari Perangkat'."
            else -> "${sorted.size} perangkat siap dipilih (RTK GNSS di urutan atas)"
        }
        _btDiscovery.value = BtDiscoveryState(
            devices = sorted,
            isScanning = isScanning,
            isBluetoothEnabled = btOn,
            hasPermissions = hasPerm,
            statusMessage = msg
        )
    }

    @SuppressLint("MissingPermission")
    fun refreshPairedBluetoothDevices(): List<BtDeviceItem> {
        val adapter = getBluetoothAdapter()
        if (adapter == null) {
            _btDiscovery.value = BtDiscoveryState(
                devices = emptyList(),
                isScanning = false,
                isBluetoothEnabled = false,
                hasPermissions = false,
                statusMessage = "Perangkat ini tidak mendukung Bluetooth"
            )
            return emptyList()
        }

        if (!hasBluetoothConnectPermission()) {
            publishDeviceList(
                isScanning = false,
                message = "Izin Bluetooth (Perangkat Terdekat) belum diberikan. Ketuk 'Izinkan Bluetooth'."
            )
            return emptyList()
        }

        if (!adapter.isEnabled) {
            publishDeviceList(
                isScanning = false,
                message = "Bluetooth HP sedang mati. Ketuk 'Nyalakan Bluetooth'."
            )
            return emptyList()
        }

        runCatching {
            val bonded = adapter.bondedDevices.orEmpty()
            // Update paired status on existing entries and insert all bonded devices
            val bondedAddrs = bonded.map { it.address }.toSet()
            discoveredMap.entries.forEach { (addr, item) ->
                if (item.isPaired && addr !in bondedAddrs) {
                    discoveredMap[addr] = item.copy(isPaired = false, bondState = BluetoothDevice.BOND_NONE)
                }
            }
            bonded.forEach { dev ->
                val rawName = runCatching { dev.name }.getOrNull()?.trim().orEmpty()
                val label = rawName.ifBlank { "Bluetooth (${dev.address.takeLast(5)})" }
                val isBleOnly = runCatching { dev.type == BluetoothDevice.DEVICE_TYPE_LE }.getOrDefault(false)
                val prev = discoveredMap[dev.address]
                discoveredMap[dev.address] = BtDeviceItem(
                    name = if (rawName.isNotBlank()) rawName else (prev?.name ?: label),
                    address = dev.address,
                    isPaired = true,
                    isBleOnly = isBleOnly,
                    isLikelyGnss = isLikelyGnssName(label),
                    rssi = prev?.rssi,
                    bondState = BluetoothDevice.BOND_BONDED
                )
            }
        }

        publishDeviceList(isScanning = _btDiscovery.value.isScanning)
        return _btDiscovery.value.devices
    }

    @SuppressLint("MissingPermission")
    fun listPairedBluetoothDevices(): List<Pair<String, String>> {
        return refreshPairedBluetoothDevices().map { it.name to it.address }
    }

    @SuppressLint("MissingPermission")
    fun startBluetoothScan() {
        stopBluetoothScan(keepList = true)
        val adapter = getBluetoothAdapter()
        if (adapter == null) {
            publishDeviceList(false, "Perangkat ini tidak memiliki modul Bluetooth")
            return
        }
        if (!hasBluetoothScanPermission()) {
            publishDeviceList(false, "Izin Bluetooth belum diberikan — ketuk 'Izinkan Bluetooth'")
            return
        }
        if (!adapter.isEnabled) {
            publishDeviceList(false, "Bluetooth HP mati — nyalakan Bluetooth terlebih dahulu")
            return
        }

        // Load all paired devices immediately first
        refreshPairedBluetoothDevices()

        // 1. Register BroadcastReceiver for Classic Bluetooth Discovery & Pairing state changes
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val dev = extractBluetoothDevice(intent) ?: return
                        val rssiShort = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                        val rssi = if (rssiShort != Short.MIN_VALUE) rssiShort.toInt() else null
                        upsertDiscoveredDevice(dev, rssi = rssi, fromBle = false)
                        publishDeviceList(isScanning = true)
                    }
                    BluetoothDevice.ACTION_NAME_CHANGED -> {
                        val dev = extractBluetoothDevice(intent) ?: return
                        upsertDiscoveredDevice(dev, rssi = null, fromBle = false)
                        publishDeviceList(isScanning = _btDiscovery.value.isScanning)
                    }
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        val dev = extractBluetoothDevice(intent) ?: return
                        upsertDiscoveredDevice(dev, rssi = null, fromBle = false)
                        val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                        val msg = when (bondState) {
                            BluetoothDevice.BOND_BONDING -> "Memasangkan ${runCatching { dev.name }.getOrNull() ?: dev.address}..."
                            BluetoothDevice.BOND_BONDED -> "Berhasil dipasangkan: ${runCatching { dev.name }.getOrNull() ?: dev.address}"
                            else -> null
                        }
                        publishDeviceList(isScanning = _btDiscovery.value.isScanning, message = msg)
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        // Keep BLE running briefly if active, or finalize if timeout reached
                        if (bleScanCallback == null) {
                            publishDeviceList(isScanning = false)
                        }
                    }
                }
            }
        }
        btReceiver = receiver
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        runCatching {
            ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }

        // Start Classic Discovery (essential for Stonex S900A/S980A/S990A, CHCNAV, South, Hi-Target, Trimble)
        val classicStarted = runCatching {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
            adapter.startDiscovery()
        }.getOrDefault(false)

        // 2. Also start BLE scan in parallel (for modern Dual-Mode & BLE RTK rovers like Emlid/u-blox/Stonex BLE)
        val bleScanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
        if (bleScanner != null) {
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult?) {
                    val dev = result?.device ?: return
                    val advName = result.scanRecord?.deviceName?.trim().orEmpty()
                    val devName = runCatching { dev.name }.getOrNull()?.trim().orEmpty()
                    val bestName = devName.ifBlank { advName }
                    // Ignore completely unnamed generic BLE clutter unless already known or GNSS
                    if (bestName.isBlank() && !discoveredMap.containsKey(dev.address)) return
                    upsertDiscoveredDevice(dev, rssi = result.rssi, fromBle = true, explicitName = bestName)
                    publishDeviceList(isScanning = true)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                    var changed = false
                    results?.forEach { res ->
                        val dev = res.device ?: return@forEach
                        val advName = res.scanRecord?.deviceName?.trim().orEmpty()
                        val devName = runCatching { dev.name }.getOrNull()?.trim().orEmpty()
                        val bestName = devName.ifBlank { advName }
                        if (bestName.isNotBlank() || discoveredMap.containsKey(dev.address)) {
                            upsertDiscoveredDevice(dev, rssi = res.rssi, fromBle = true, explicitName = bestName)
                            changed = true
                        }
                    }
                    if (changed) publishDeviceList(isScanning = true)
                }
            }
            bleScanCallback = cb
            runCatching {
                val settings = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build()
                bleScanner.startScan(null, settings, cb)
            }
        }

        val startMsg = if (classicStarted || bleScanCallback != null) {
            "Memindai Bluetooth Classic & BLE RTK GNSS..."
        } else {
            "Gagal memulai scan Bluetooth — pastikan Lokasi/GPS HP & Bluetooth aktif"
        }
        publishDeviceList(isScanning = classicStarted || bleScanCallback != null, message = startMsg)

        // Auto-stop scan after 14 seconds to conserve battery and keep Bluetooth radio ready for SPP connect
        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(14_000L)
            stopBluetoothScan(keepList = true)
        }
    }

    @SuppressLint("MissingPermission")
    fun stopBluetoothScan(keepList: Boolean = true) {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null

        val adapter = getBluetoothAdapter()
        runCatching {
            if (hasBluetoothScanPermission() && adapter?.isDiscovering == true) {
                adapter.cancelDiscovery()
            }
        }
        bleScanCallback?.let { cb ->
            runCatching {
                if (hasBluetoothScanPermission()) {
                    adapter?.bluetoothLeScanner?.stopScan(cb)
                }
            }
        }
        bleScanCallback = null

        btReceiver?.let { rcv ->
            runCatching { appContext.unregisterReceiver(rcv) }
        }
        btReceiver = null

        if (!keepList) discoveredMap.clear()
        publishDeviceList(isScanning = false)
    }

    @SuppressLint("MissingPermission")
    fun pairBluetoothDevice(address: String): Boolean {
        if (!hasBluetoothConnectPermission()) return false
        val adapter = getBluetoothAdapter() ?: return false
        return runCatching {
            if (hasBluetoothScanPermission() && adapter.isDiscovering) adapter.cancelDiscovery()
            val dev = adapter.getRemoteDevice(address)
            if (dev.bondState == BluetoothDevice.BOND_BONDED) {
                upsertDiscoveredDevice(dev, rssi = null, fromBle = false)
                publishDeviceList(isScanning = _btDiscovery.value.isScanning, message = "Perangkat sudah terpasang")
                true
            } else {
                publishDeviceList(
                    isScanning = _btDiscovery.value.isScanning,
                    message = "Meminta pemasangan (pairing) ke ${dev.name ?: address}..."
                )
                dev.createBond()
            }
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private fun upsertDiscoveredDevice(
        dev: BluetoothDevice,
        rssi: Int?,
        fromBle: Boolean,
        explicitName: String = ""
    ) {
        val addr = dev.address ?: return
        val sysName = runCatching { dev.name }.getOrNull()?.trim().orEmpty()
        val prev = discoveredMap[addr]
        val chosenName = when {
            explicitName.isNotBlank() -> explicitName
            sysName.isNotBlank() -> sysName
            prev != null && !prev.name.startsWith("Perangkat ") -> prev.name
            else -> "Perangkat (${addr.takeLast(5)})"
        }
        val bondState = runCatching { dev.bondState }.getOrDefault(prev?.bondState ?: BluetoothDevice.BOND_NONE)
        val isPaired = bondState == BluetoothDevice.BOND_BONDED
        val devType = runCatching { dev.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
        val isBleOnly = when {
            !fromBle -> false // Seen via Classic inquiry -> definitely supports Classic SPP
            devType == BluetoothDevice.DEVICE_TYPE_CLASSIC || devType == BluetoothDevice.DEVICE_TYPE_DUAL -> false
            prev != null && !prev.isBleOnly -> false
            else -> devType == BluetoothDevice.DEVICE_TYPE_LE || fromBle
        }

        discoveredMap[addr] = BtDeviceItem(
            name = chosenName,
            address = addr,
            isPaired = isPaired,
            isBleOnly = isBleOnly,
            isLikelyGnss = isLikelyGnssName(chosenName),
            rssi = rssi ?: prev?.rssi,
            bondState = bondState
        )
    }

    @Suppress("DEPRECATION")
    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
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
                    append("User-Agent: NTRIP AMM-Maps/5.4\r\n")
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

    @SuppressLint("MissingPermission")
    fun connect(config: NtripConfig) {
        disconnect()
        stopBluetoothScan(keepList = true)
        NtripConfig.save(appContext, config)
        activeConfig = config
        activeConfigForBle = config
        lastDiffStationId = null

        if (config.roverTransport == "BLUETOOTH") {
            if (!hasBluetoothConnectPermission()) {
                _status.value = NtripClientStatus(
                    isConnected = false,
                    statusText = "Izin Bluetooth belum diberikan — izinkan Bluetooth dulu"
                )
                return
            }
            if (!isBluetoothEnabled()) {
                _status.value = NtripClientStatus(
                    isConnected = false,
                    statusText = "Bluetooth HP mati — nyalakan Bluetooth dulu"
                )
                return
            }
            if (config.bluetoothDeviceAddress.isBlank()) {
                _status.value = NtripClientStatus(
                    isConnected = false,
                    statusText = "Pilih perangkat Bluetooth RTK terlebih dahulu"
                )
                return
            }
        }

        _status.value = NtripClientStatus(
            isConnected = false,
            activeCorrectionMode = config.correctionMode,
            statusText = "Menghubungkan ke ${config.bluetoothDeviceName.ifBlank { config.roverTcpHost }}..."
        )

        roverJob = scope.launch {
            var btSocket: BluetoothSocket? = null
            var tcpSocket: Socket? = null
            try {
                if (config.roverTransport == "BLUETOOTH") {
                    val adapter = getBluetoothAdapter()
                        ?: throw IllegalStateException("Adapter Bluetooth tidak tersedia")
                    runCatching {
                        if (hasBluetoothScanPermission() && adapter.isDiscovering) {
                            adapter.cancelDiscovery()
                            delay(250L)
                        }
                    }

                    val dev = adapter.getRemoteDevice(config.bluetoothDeviceAddress.trim())
                    val discoveredItem = discoveredMap[dev.address]
                    val preferBle = (discoveredItem?.isBleOnly == true) ||
                        (runCatching { dev.type == BluetoothDevice.DEVICE_TYPE_LE }.getOrDefault(false))

                    var classicConnected: BluetoothSocket? = null
                    if (!preferBle) {
                        classicConnected = openClassicSppSocketWithFallbacks(dev)
                    }

                    if (classicConnected != null) {
                        btSocket = classicConnected
                        roverOutStream = classicConnected.outputStream
                        runStreamLoop(classicConnected.inputStream, config)
                    } else {
                        // Automatic BLE GATT UART fallback for BLE-only or dual-mode GNSS rovers
                        _status.value = _status.value.copy(statusText = "Mencoba koneksi BLE UART GNSS...")
                        val bleOk = connectBleUartRover(dev, config)
                        if (!bleOk) {
                            throw IllegalStateException(
                                "Gagal terhubung ke ${config.bluetoothDeviceName.ifBlank { dev.address }}. " +
                                    "Pastikan RTK menyala, sudah terpasang (paired), & tidak dipakai aplikasi lain."
                            )
                        }
                        // Keep coroutine alive while BLE GATT is connected
                        while (isActive && activeBleGatt != null) {
                            delay(500L)
                        }
                    }
                } else {
                    val sock = Socket()
                    sock.connect(InetSocketAddress(config.roverTcpHost.trim(), config.roverTcpPort), 8000)
                    sock.soTimeout = 15000
                    tcpSocket = sock
                    roverOutStream = sock.getOutputStream()
                    runStreamLoop(sock.getInputStream(), config)
                }
            } catch (e: Exception) {
                if (isActive) {
                    _status.value = _status.value.copy(
                        isConnected = false,
                        isNtripStreaming = false,
                        statusText = "Terputus: ${e.message ?: "gagal koneksi"}"
                    )
                }
            } finally {
                roverOutStream = null
                closeBleGatt()
                runCatching { btSocket?.close() }
                runCatching { tcpSocket?.close() }
            }
        }
    }

    /**
     * 4-tier Classic Bluetooth SPP connection strategy for maximum compatibility across
     * Stonex, CHCNAV, Hi-Target, South, ComNav, Trimble, and Android 12-15 / Xiaomi HyperOS / Samsung.
     */
    @SuppressLint("MissingPermission")
    private fun openClassicSppSocketWithFallbacks(dev: BluetoothDevice): BluetoothSocket? {
        val strategies: List<Pair<String, () -> BluetoothSocket>> = listOf(
            "SPP Secure" to { dev.createRfcommSocketToServiceRecord(sppUuid) },
            "SPP Insecure" to { dev.createInsecureRfcommSocketToServiceRecord(sppUuid) },
            "RFCOMM Ch.1 Insecure" to {
                val m = dev.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(dev, 1) as BluetoothSocket
            },
            "RFCOMM Ch.1 Secure" to {
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(dev, 1) as BluetoothSocket
            }
        )

        for ((label, creator) in strategies) {
            var sock: BluetoothSocket? = null
            try {
                _status.value = _status.value.copy(statusText = "Menghubungkan Bluetooth ($label)...")
                sock = creator()
                sock.connect()
                if (sock.isConnected) return sock
            } catch (_: Exception) {
                runCatching { sock?.close() }
            }
        }
        return null
    }

    private suspend fun runStreamLoop(inputStream: java.io.InputStream, config: NtripConfig) {
        val isRadioBase = config.correctionMode == RtkCorrectionMode.RADIO_BASE_UHF
        _status.value = _status.value.copy(
            isConnected = true,
            activeCorrectionMode = config.correctionMode,
            statusText = if (isRadioBase) {
                "Internal Radio Ch ${config.radioChannel} (${String.format(Locale.US, "%.5f", config.radioFrequencyMhz)} MHz) • Menunggu NMEA..."
            } else {
                "Terhubung • Menunggu NMEA..."
            }
        )

        if (isRadioBase && config.radioAutoSendSic) {
            scope.launch {
                delay(250L)
                sendStonexInternalRadioConfig(activeConfig)
            }
        } else if (!isRadioBase && config.host.isNotBlank() && config.mountpoint.isNotBlank()) {
            startNtripStream(config)
        }

        // Binary-safe byte stream reader (handles \r, \n, \r\n, @SIC replies, and mixed RTCM/binary packets cleanly)
        val rawBuf = ByteArray(2048)
        val lineBuilder = StringBuilder(256)
        var totalRxBytes = 0L
        var lastNmeaTime = System.currentTimeMillis()

        while (roverJob?.isActive == true) {
            val n = inputStream.read(rawBuf)
            if (n < 0) break
            if (n == 0) continue
            totalRxBytes += n

            for (i in 0 until n) {
                val c = (rawBuf[i].toInt() and 0xFF).toChar()
                if (c == '\r' || c == '\n') {
                    if (lineBuilder.isNotEmpty()) {
                        val sentence = lineBuilder.toString()
                        lineBuilder.setLength(0)
                        if (sentence.contains('@') && sentence.uppercase(Locale.US).contains("SIC")) {
                            handleSicResponse(sentence)
                        } else if (sentence.contains('$')) {
                            lastNmeaTime = System.currentTimeMillis()
                            processIncomingNmeaLine(sentence, activeConfig, totalRxBytes)
                        }
                    }
                } else if (c == '$' || c == '@') {
                    if (lineBuilder.isNotEmpty()) {
                        val prev = lineBuilder.toString()
                        if (prev.startsWith("$")) {
                            lastNmeaTime = System.currentTimeMillis()
                            processIncomingNmeaLine(prev, activeConfig, totalRxBytes)
                        } else if (prev.startsWith("@") && prev.uppercase(Locale.US).contains("SIC")) {
                            handleSicResponse(prev)
                        }
                        lineBuilder.setLength(0)
                    }
                    lineBuilder.append(c)
                } else if (lineBuilder.isNotEmpty() && lineBuilder.length < 220 && c.code in 32..126) {
                    lineBuilder.append(c)
                }
            }

            // Show live raw byte counter even before first GGA arrives so user knows Bluetooth link is alive
            val cur = _status.value
            if (cur.nmeaSentencesCount == 0 && totalRxBytes > 0) {
                val elapsed = System.currentTimeMillis() - lastNmeaTime
                val hint = if (elapsed > 6000L) {
                    "BT aktif (${totalRxBytes} B) • Aktifkan output NMEA GGA di rover"
                } else {
                    "Terhubung (${totalRxBytes} B masuk) • Membaca NMEA..."
                }
                _status.value = cur.copy(
                    isConnected = true,
                    roverBytesReceived = totalRxBytes,
                    statusText = hint
                )
            }
        }
    }

    private fun handleSicResponse(line: String) {
        val clean = line.trim().take(72)
        if (clean.contains("OK", ignoreCase = true)) {
            val cfg = activeConfig
            _status.value = _status.value.copy(
                lastRadioAck = "Rover OK • Ch ${cfg.radioChannel} (${String.format(Locale.US, "%.5f", cfg.radioFrequencyMhz)} MHz • ${cfg.radioProtocol.label})"
            )
        }
    }

    private fun processIncomingNmeaLine(line: String, config: NtripConfig, totalRxBytes: Long) {
        val trimmed = line.trim()
        val dollar = trimmed.indexOf('$')
        if (dollar < 0) return
        val clean = trimmed.substring(dollar)
        val isRadioBase = config.correctionMode == RtkCorrectionMode.RADIO_BASE_UHF

        if (clean.contains("GGA", ignoreCase = true)) {
            latestGgaForNtrip = clean
        }
        val parsedTilt = NmeaParser.parseTiltLine(clean)
        if (parsedTilt != null) {
            _status.value = _status.value.copy(
                isConnected = true,
                roverBytesReceived = totalRxBytes,
                latestTilt = parsedTilt
            )
            return
        }
        val parsed = NmeaParser.parseLine(clean, poleHeightMeters = config.effectiveAntennaHeightMeters)
        val cur = _status.value
        if (parsed != null) {
            var baseAlert = cur.baseChangeAlert
            val stId = parsed.diffStationId
            if (stId != null && parsed.fixQuality != RtkFixQuality.INVALID && parsed.fixQuality != RtkFixQuality.GPS_SINGLE) {
                val prevId = lastDiffStationId
                if (prevId != null && prevId != stId && config.notifyBaseCoordChange) {
                    baseAlert = "Koordinat / Stasiun Base berubah (ID $prevId → $stId)"
                }
                lastDiffStationId = stId
            }

            val ageSuffix = parsed.diffAgeSeconds?.let { String.format(Locale.US, " • Age %.1fs", it) } ?: ""
            val modePrefix = if (isRadioBase) "Ch${config.radioChannel} " else ""
            _status.value = cur.copy(
                isConnected = true,
                activeCorrectionMode = config.correctionMode,
                roverBytesReceived = totalRxBytes,
                nmeaSentencesCount = cur.nmeaSentencesCount + 1,
                latestFix = parsed,
                latestTilt = parsed.tiltData ?: cur.latestTilt,
                lastRawNmea = clean.take(80),
                baseChangeAlert = baseAlert,
                statusText = "$modePrefix${parsed.fixQuality.shortBadge} • ${parsed.satellites} sat$ageSuffix"
            )
            onFixReceived(parsed)
        } else {
            _status.value = cur.copy(
                isConnected = true,
                roverBytesReceived = totalRxBytes,
                nmeaSentencesCount = cur.nmeaSentencesCount + 1,
                lastRawNmea = clean.take(80)
            )
        }
    }

    // MARK: - BLE GATT UART Client for BLE RTK GNSS Receivers

    @SuppressLint("MissingPermission")
    private suspend fun connectBleUartRover(dev: BluetoothDevice, config: NtripConfig): Boolean {
        val ready = CompletableDeferred<Boolean>()
        val lineBuf = StringBuilder(256)
        var rxTotal = 0L
        activeConfigForBle = config

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    activeBleGatt = gatt
                    runCatching { gatt.requestMtu(247) }
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!ready.isCompleted) ready.complete(false)
                    closeBleGatt()
                    _status.value = _status.value.copy(
                        isConnected = false,
                        isNtripStreaming = false,
                        statusText = "Koneksi BLE RTK terputus"
                    )
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    if (!ready.isCompleted) ready.complete(false)
                    return
                }
                var notifyChar: BluetoothGattCharacteristic? = null
                var writeChar: BluetoothGattCharacteristic? = null

                for (svc in gatt.services.orEmpty()) {
                    for (ch in svc.characteristics.orEmpty()) {
                        val u = ch.uuid.toString().lowercase(Locale.US)
                        val props = ch.properties
                        val canNotify = (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                            (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                        val canWrite = (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                            (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

                        if (canNotify && (u in knownBleUartNotifyUuids || notifyChar == null)) {
                            if (notifyChar == null || u in knownBleUartNotifyUuids) notifyChar = ch
                        }
                        if (canWrite && (u in knownBleUartWriteUuids || writeChar == null)) {
                            if (writeChar == null || u in knownBleUartWriteUuids) writeChar = ch
                        }
                    }
                }

                if (notifyChar == null) {
                    if (!ready.isCompleted) ready.complete(false)
                    return
                }

                activeBleWriteChar = writeChar
                gatt.setCharacteristicNotification(notifyChar, true)
                val desc = notifyChar.getDescriptor(cccdUuid)
                if (desc != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(desc)
                    }
                }

                val isRadioBase = activeConfig.correctionMode == RtkCorrectionMode.RADIO_BASE_UHF
                _status.value = _status.value.copy(
                    isConnected = true,
                    activeCorrectionMode = activeConfig.correctionMode,
                    statusText = if (isRadioBase) {
                        "BLE Internal Radio Ch ${activeConfig.radioChannel} • Membaca NMEA..."
                    } else {
                        "BLE Terhubung • Membaca NMEA..."
                    }
                )
                if (isRadioBase && activeConfig.radioAutoSendSic) {
                    scope.launch {
                        delay(400L)
                        sendStonexInternalRadioConfig(activeConfig)
                    }
                } else if (!isRadioBase && activeConfig.host.isNotBlank() && activeConfig.mountpoint.isNotBlank()) {
                    startNtripStream(activeConfig)
                }
                if (!ready.isCompleted) ready.complete(true)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleBleChunk(value)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                handleBleChunk(bytes)
            }

            private fun handleBleChunk(bytes: ByteArray) {
                val cfg = activeConfig
                rxTotal += bytes.size
                for (b in bytes) {
                    val c = (b.toInt() and 0xFF).toChar()
                    if (c == '\r' || c == '\n') {
                        if (lineBuf.isNotEmpty()) {
                            val line = lineBuf.toString()
                            lineBuf.setLength(0)
                            if (line.contains('@') && line.uppercase(Locale.US).contains("SIC")) {
                                handleSicResponse(line)
                            } else if (line.contains('$')) {
                                processIncomingNmeaLine(line, cfg, rxTotal)
                            }
                        }
                    } else if (c == '$' || c == '@') {
                        if (lineBuf.isNotEmpty()) {
                            val prev = lineBuf.toString()
                            if (prev.startsWith("$")) {
                                processIncomingNmeaLine(prev, cfg, rxTotal)
                            } else if (prev.startsWith("@") && prev.uppercase(Locale.US).contains("SIC")) {
                                handleSicResponse(prev)
                            }
                        }
                        lineBuf.setLength(0)
                        lineBuf.append(c)
                    } else if (lineBuf.isNotEmpty() && lineBuf.length < 220 && c.code in 32..126) {
                        lineBuf.append(c)
                    }
                }
            }
        }

        val gatt = dev.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        activeBleGatt = gatt
        return withTimeoutOrNull(10_000L) { ready.await() } == true
    }

    @SuppressLint("MissingPermission")
    private fun writeBytesToRover(buf: ByteArray, offset: Int, length: Int) {
        val stream = roverOutStream
        if (stream != null) {
            runCatching {
                stream.write(buf, offset, length)
                stream.flush()
            }
            return
        }
        val gatt = activeBleGatt
        val ch = activeBleWriteChar
        if (gatt != null && ch != null) {
            // Chunk writes to 20-180 byte MTU slices for BLE UART compatibility
            val chunkSize = 120
            var pos = offset
            val end = offset + length
            while (pos < end) {
                val sliceLen = minOf(chunkSize, end - pos)
                val slice = buf.copyOfRange(pos, pos + sliceLen)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        } else {
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        }
                        gatt.writeCharacteristic(ch, slice, writeType)
                    } else {
                        @Suppress("DEPRECATION")
                        ch.value = slice
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(ch)
                    }
                }
                pos += sliceLen
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeBleGatt() {
        val g = activeBleGatt
        activeBleGatt = null
        activeBleWriteChar = null
        activeConfigForBle = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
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
                    append("User-Agent: NTRIP AMM-Maps/5.4\r\n")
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
                                writeBytesToRover(buf, bodyIdx + 4, rem)
                                totalBytes += rem
                            }
                        } else {
                            throw IllegalStateException("NTRIP ditolak: ${txt.lines().firstOrNull().orEmpty()}")
                        }
                    } else {
                        writeBytesToRover(buf, 0, n)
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
        closeBleGatt()
        _status.value = NtripClientStatus(
            isConnected = false,
            isNtripStreaming = false,
            statusText = "Terputus"
        )
    }

    fun shutdown() {
        stopBluetoothScan(keepList = false)
        disconnect()
    }
}

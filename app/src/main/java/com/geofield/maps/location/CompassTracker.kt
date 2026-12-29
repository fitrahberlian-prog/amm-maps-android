package com.geofield.maps.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.geofield.maps.geopdf.GeoMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class CompassState(
    val azimuthDeg: Float? = null,
    val cardinal: String = "--",
    val accuracy: Int = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM,
    val fieldStrengthUt: Float? = null,
    val isAvailable: Boolean = true,
    val needsCalibration: Boolean = false
) {
    val accuracyLabel: String
        get() = when {
            !isAvailable -> "Sensor Tidak Tersedia"
            needsCalibration && accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE -> "Tidak Akurat (Perlu Kalibrasi)"
            needsCalibration -> "Rendah (Perlu Kalibrasi)"
            accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "Tinggi (Akurat)"
            else -> "Sedang"
        }
}

/**
 * Real-time digital compass using Rotation Vector (or Accelerometer + Magnetometer fallback)
 * plus magnetometer accuracy & magnetic-interference monitoring for calibration alerts.
 */
class CompassTracker(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val magSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val accelSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _state = MutableStateFlow(
        CompassState(isAvailable = rotationSensor != null || (magSensor != null && accelSensor != null))
    )
    val state: StateFlow<CompassState> = _state.asStateFlow()

    private var isStarted = false
    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private var lastAccel: FloatArray? = null
    private var lastMag: FloatArray? = null
    private var smoothSin = 0.0
    private var smoothCos = 1.0
    private var hasHeading = false
    private var magAccuracy: Int = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    private var fieldStrengthUt: Float? = null

    fun start() {
        if (isStarted) return
        val sm = sensorManager ?: return
        val available = rotationSensor != null || (magSensor != null && accelSensor != null)
        if (!available) {
            _state.value = CompassState(isAvailable = false)
            return
        }
        if (rotationSensor != null) {
            sm.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME)
        } else {
            accelSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        // Always listen to magnetometer so we receive real accuracy & µT interference readings
        magSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        isStarted = true
    }

    fun stop() {
        if (!isStarted) return
        sensorManager?.unregisterListener(this)
        isStarted = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientation)
                val deg = ((Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0).toFloat()
                publishHeading(deg)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                lastAccel = event.values.clone()
                computeFallbackHeading()
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                fieldStrengthUt = sqrt(x * x + y * y + z * z)
                magAccuracy = event.accuracy
                lastMag = event.values.clone()
                if (rotationSensor == null) {
                    computeFallbackHeading()
                } else {
                    refreshCalibrationOnly()
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            magAccuracy = accuracy
            refreshCalibrationOnly()
        }
    }

    private fun computeFallbackHeading() {
        val acc = lastAccel ?: return
        val mag = lastMag ?: return
        if (SensorManager.getRotationMatrix(rotationMatrix, null, acc, mag)) {
            SensorManager.getOrientation(rotationMatrix, orientation)
            val deg = ((Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0).toFloat()
            publishHeading(deg)
        }
    }

    private fun isCalibrationNeeded(): Boolean {
        val lowAcc = magAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
            magAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
        val field = fieldStrengthUt
        val abnormalField = field != null && (field < 18f || field > 72f)
        return lowAcc || abnormalField
    }

    private fun publishHeading(rawDeg: Float) {
        val rad = Math.toRadians(rawDeg.toDouble())
        val alpha = if (!hasHeading) 1.0 else 0.22
        smoothSin = smoothSin * (1.0 - alpha) + sin(rad) * alpha
        smoothCos = smoothCos * (1.0 - alpha) + cos(rad) * alpha
        hasHeading = true
        val filteredDeg = ((Math.toDegrees(atan2(smoothSin, smoothCos)) + 360.0) % 360.0).toFloat()
        _state.value = CompassState(
            azimuthDeg = filteredDeg,
            cardinal = GeoMath.cardinalDirection(filteredDeg.toDouble()),
            accuracy = magAccuracy,
            fieldStrengthUt = fieldStrengthUt,
            isAvailable = true,
            needsCalibration = isCalibrationNeeded()
        )
    }

    private fun refreshCalibrationOnly() {
        val cur = _state.value
        _state.value = cur.copy(
            accuracy = magAccuracy,
            fieldStrengthUt = fieldStrengthUt,
            needsCalibration = isCalibrationNeeded()
        )
    }
}

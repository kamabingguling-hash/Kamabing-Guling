package com.example.data.domain

import com.example.data.model.CalibrationPoint
import com.example.data.model.HardwareIndicators
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.WaterLevelStatus
import kotlin.math.roundToLong

data class CalibratedSensorReading(
    val rawHx711: Long,
    val pressureKpa: Float,
    val levelPercent: Float,
    val sensorFault: Boolean,
    val faultReason: String? = null
)

/**
 * Non-linear calibration and hardware indicator derivation engine for the
 * MPS20N0040D pressure sensor coupled with the 24-bit HX711 ADC module.
 *
 * Raw HX711 counts are NOT assumed linear against water percentage; instead,
 * multi-point piecewise interpolation maps raw counts to hydrostatic pressure (kPa)
 * and calibrated tank fill percentage (0..100%).
 */
object TankCalibrationEngine {

    /**
     * Converts raw HX711 ADC reading to pressure (kPa) and calibrated level (%)
     * using sorted piecewise non-linear calibration segments.
     */
    fun computeFromRaw(
        rawHx711: Long,
        calibration: TankCalibration
    ): CalibratedSensorReading {
        if (isRawFault(rawHx711, calibration)) {
            return CalibratedSensorReading(
                rawHx711 = rawHx711,
                pressureKpa = 0f,
                levelPercent = 0f,
                sensorFault = true,
                faultReason = when {
                    rawHx711 == 0L || rawHx711 == -1L ->
                        "HX711 tidak merespons (DOUT GPIO 19 / SCK GPIO 18)"
                    rawHx711 >= 8388607L || rawHx711 <= -8388608L ->
                        "Pembacaan ADC HX711 jenuh (sensor terbuka / korslet)"
                    else ->
                        "Nilai mentah HX711 ($rawHx711) di luar rentang kalibrasi aman"
                }
            )
        }

        val sorted = calibration.points
            .distinctBy { it.rawHx711 }
            .sortedBy { it.rawHx711 }

        if (sorted.size < 2) {
            return CalibratedSensorReading(
                rawHx711 = rawHx711,
                pressureKpa = 0f,
                levelPercent = 0f,
                sensorFault = true,
                faultReason = "Titik kalibrasi minimal 2 titik diperlukan"
            )
        }

        if (rawHx711 <= sorted.first().rawHx711) {
            return CalibratedSensorReading(
                rawHx711 = rawHx711,
                pressureKpa = sorted.first().pressureKpa,
                levelPercent = sorted.first().levelPercent.coerceIn(0f, 100f),
                sensorFault = false
            )
        }

        if (rawHx711 >= sorted.last().rawHx711) {
            val last = sorted.last()
            val prev = sorted[sorted.size - 2]
            val slopeKpa = (last.pressureKpa - prev.pressureKpa) /
                (last.rawHx711 - prev.rawHx711).coerceAtLeast(1L).toFloat()
            val extraKpa = last.pressureKpa + slopeKpa * (rawHx711 - last.rawHx711)
            return CalibratedSensorReading(
                rawHx711 = rawHx711,
                pressureKpa = extraKpa.coerceAtLeast(0f),
                levelPercent = last.levelPercent.coerceIn(0f, 100f),
                sensorFault = false
            )
        }

        for (i in 0 until sorted.lastIndex) {
            val p0 = sorted[i]
            val p1 = sorted[i + 1]
            if (rawHx711 in p0.rawHx711..p1.rawHx711) {
                val span = (p1.rawHx711 - p0.rawHx711).coerceAtLeast(1L).toFloat()
                val t = (rawHx711 - p0.rawHx711).toFloat() / span
                val pressure = p0.pressureKpa + t * (p1.pressureKpa - p0.pressureKpa)
                val level = (p0.levelPercent + t * (p1.levelPercent - p0.levelPercent))
                    .coerceIn(0f, 100f)
                return CalibratedSensorReading(
                    rawHx711 = rawHx711,
                    pressureKpa = pressure.coerceAtLeast(0f),
                    levelPercent = level,
                    sensorFault = false
                )
            }
        }

        return CalibratedSensorReading(
            rawHx711 = rawHx711,
            pressureKpa = 0f,
            levelPercent = 0f,
            sensorFault = false
        )
    }

    /**
     * Inverse lookup from target levelPercent (0..100%) to expected raw HX711 and pressure (kPa)
     * along the non-linear calibration curve. Useful for calibration preview and demo physics.
     */
    fun estimateRawAndPressureForLevel(
        levelPercent: Float,
        calibration: TankCalibration
    ): Pair<Long, Float> {
        val clamped = levelPercent.coerceIn(0f, 100f)
        val sorted = calibration.points.sortedBy { it.levelPercent }
        if (sorted.size < 2) return calibration.zeroOffsetRaw to 0f

        if (clamped <= sorted.first().levelPercent) {
            return sorted.first().rawHx711 to sorted.first().pressureKpa
        }
        if (clamped >= sorted.last().levelPercent) {
            return sorted.last().rawHx711 to sorted.last().pressureKpa
        }
        for (i in 0 until sorted.lastIndex) {
            val p0 = sorted[i]
            val p1 = sorted[i + 1]
            if (clamped >= p0.levelPercent && clamped <= p1.levelPercent) {
                val span = (p1.levelPercent - p0.levelPercent).coerceAtLeast(0.001f)
                val t = (clamped - p0.levelPercent) / span
                val raw = (p0.rawHx711 + t * (p1.rawHx711 - p0.rawHx711)).roundToLong()
                val kpa = p0.pressureKpa + t * (p1.pressureKpa - p0.pressureKpa)
                return raw to kpa
            }
        }
        return sorted.last().rawHx711 to sorted.last().pressureKpa
    }

    fun isRawFault(rawHx711: Long, calibration: TankCalibration): Boolean {
        return rawHx711 == 0L ||
            rawHx711 == -1L ||
            rawHx711 >= 8388607L ||
            rawHx711 <= -8388608L ||
            rawHx711 < calibration.minValidRaw ||
            rawHx711 > calibration.maxValidRaw
    }

    fun classifyWaterStatus(
        levelPercent: Float,
        thresholds: TankThresholds
    ): WaterLevelStatus {
        return when {
            levelPercent <= thresholds.emptyPercent -> WaterLevelStatus.EMPTY
            levelPercent <= thresholds.lowPercent -> WaterLevelStatus.LOW
            levelPercent <= thresholds.halfPercent -> WaterLevelStatus.HALF
            levelPercent < thresholds.highPercent -> WaterLevelStatus.HIGH
            else -> WaterLevelStatus.FULL
        }
    }

    /**
     * Derives physical ESP32 LED states and Active-Low Relay GPIO 33 state:
     * - Low/Empty water: Red LED ON (GPIO 25)
     * - Half/High water: Yellow LED ON (GPIO 26)
     * - Full water: Green LED ON (GPIO 27)
     * - Relay GPIO 33: LOW when pumpOn == true, HIGH when pumpOn == false.
     */
    fun deriveHardwareIndicators(
        status: WaterLevelStatus,
        pumpOn: Boolean,
        sensorFault: Boolean
    ): HardwareIndicators {
        if (sensorFault) {
            return HardwareIndicators(
                relayPinLow = false, // Force relay HIGH (OFF) on sensor failure
                redLedOn = true,
                yellowLedOn = false,
                greenLedOn = false
            )
        }
        return when (status) {
            WaterLevelStatus.EMPTY, WaterLevelStatus.LOW -> HardwareIndicators(
                relayPinLow = pumpOn,
                redLedOn = true,
                yellowLedOn = false,
                greenLedOn = false
            )
            WaterLevelStatus.HALF, WaterLevelStatus.HIGH -> HardwareIndicators(
                relayPinLow = pumpOn,
                redLedOn = false,
                yellowLedOn = true,
                greenLedOn = false
            )
            WaterLevelStatus.FULL -> HardwareIndicators(
                relayPinLow = false, // Full protection always ensures relay OFF
                redLedOn = false,
                yellowLedOn = false,
                greenLedOn = true
            )
        }
    }
}

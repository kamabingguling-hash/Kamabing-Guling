package com.example.data.simulation

import com.example.data.domain.TankCalibrationEngine
import com.example.data.model.Esp32StatusPayload
import com.example.data.model.OperatingMode
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import kotlin.math.sin
import kotlin.random.Random

/**
 * Isolated physics simulator used ONLY in DEMO MODE.
 * Generates non-linear MPS20N0040D / HX711 raw ADC counts, simulates Active-Low pump relay
 * behavior, vessel consumption, and allows fault/stale testing without ESP32 hardware.
 */
class ShipTankSimulator {

    private var levelPercent: Float = 38.0f
    private var pumpOn: Boolean = false
    private var mode: OperatingMode = OperatingMode.AUTO
    private var sensorFault: Boolean = false
    private var emergencyStop: Boolean = false
    private var freezeTelemetryForStaleTest: Boolean = false
    private var lastFrozenPayload: Esp32StatusPayload? = null
    private var tickCount: Long = 0L
    private val startMs: Long = System.currentTimeMillis()

    @Synchronized
    fun step(
        intervalSec: Float,
        capacityLiters: Float,
        thresholds: TankThresholds,
        calibration: TankCalibration
    ): Esp32StatusPayload? {
        if (freezeTelemetryForStaleTest) {
            // Simulate ESP32 stopping packet transmission so stale detector triggers
            return null
        }

        tickCount++
        val dtMin = (intervalSec / 60f).coerceAtLeast(0.01f)

        // Autonomous ESP32 control loop (runs independently even without phone/internet)
        if (sensorFault || emergencyStop || levelPercent >= thresholds.maxProtectionPercent) {
            pumpOn = false
        } else if (mode == OperatingMode.AUTO) {
            if (levelPercent <= thresholds.lowPercent) {
                pumpOn = true
            } else if (levelPercent >= thresholds.highPercent) {
                pumpOn = false
            }
        }

        val inflowLpm = if (pumpOn) 140f else 0f
        val vesselUsageLpm = 18f
        val slosh = sin(tickCount * 0.45) * 0.22f
        val deltaLiters = (inflowLpm - vesselUsageLpm) * dtMin * 3.8f
        val currentLiters = (levelPercent / 100f) * capacityLiters
        val nextLiters = (currentLiters + deltaLiters).coerceIn(0f, capacityLiters)
        levelPercent = ((nextLiters / capacityLiters) * 100f + slosh.toFloat()).coerceIn(0f, 100f)

        if (levelPercent >= thresholds.maxProtectionPercent && pumpOn) {
            pumpOn = false
        }

        val rawHx711 = if (sensorFault) {
            8388607L // Saturated rail indicating sensor disconnect/fault
        } else {
            val (baseRaw, _) = TankCalibrationEngine.estimateRawAndPressureForLevel(levelPercent, calibration)
            (baseRaw + Random.nextLong(-1400L, 1400L)).coerceAtLeast(calibration.minValidRaw)
        }

        val reading = TankCalibrationEngine.computeFromRaw(rawHx711, calibration)

        val payload = Esp32StatusPayload(
            deviceId = "DEMO-ESP32-SHIP",
            firmwareVersion = "v2.1.0-demo",
            uptimeSec = (System.currentTimeMillis() - startMs) / 1000L,
            rssi = -54 + Random.nextInt(-3, 4),
            rawHx711 = rawHx711,
            pressureKpa = reading.pressureKpa,
            levelPercent = reading.levelPercent,
            pumpOn = pumpOn,
            relayPinLow = pumpOn, // Active Low: LOW when pumpOn == true
            mode = mode.name,
            sensorFault = sensorFault,
            emergencyStop = emergencyStop,
            timestampMs = System.currentTimeMillis()
        )
        lastFrozenPayload = payload
        return payload
    }

    @Synchronized
    fun setPump(on: Boolean) {
        if (sensorFault || emergencyStop) {
            pumpOn = false
            return
        }
        pumpOn = on
    }

    @Synchronized
    fun setMode(newMode: OperatingMode) {
        mode = newMode
    }

    @Synchronized
    fun setEmergencyStop(active: Boolean) {
        emergencyStop = active
        if (active) pumpOn = false
    }

    @Synchronized
    fun forceLevel(targetPercent: Float) {
        freezeTelemetryForStaleTest = false
        levelPercent = targetPercent.coerceIn(0f, 100f)
        if (levelPercent >= 95f) pumpOn = false
    }

    @Synchronized
    fun toggleSensorFault(fault: Boolean) {
        freezeTelemetryForStaleTest = false
        sensorFault = fault
        if (fault) pumpOn = false
    }

    @Synchronized
    fun setStaleFreeze(freeze: Boolean) {
        freezeTelemetryForStaleTest = freeze
    }

    @Synchronized
    fun resetNominal() {
        freezeTelemetryForStaleTest = false
        sensorFault = false
        emergencyStop = false
        levelPercent = 42f
        mode = OperatingMode.AUTO
        pumpOn = false
    }
}

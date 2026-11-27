package com.example

import com.example.data.domain.TankCalibrationEngine
import com.example.data.model.OperatingMode
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.WaterLevelStatus
import com.example.data.simulation.ShipTankSimulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `water status classification covers EMPTY LOW HALF HIGH FULL boundaries`() {
        val thresholds = TankThresholds(
            emptyPercent = 5f,
            lowPercent = 25f,
            halfPercent = 55f,
            highPercent = 85f,
            maxProtectionPercent = 95f
        )
        assertEquals(WaterLevelStatus.EMPTY, TankCalibrationEngine.classifyWaterStatus(3f, thresholds))
        assertEquals(WaterLevelStatus.LOW, TankCalibrationEngine.classifyWaterStatus(18f, thresholds))
        assertEquals(WaterLevelStatus.HALF, TankCalibrationEngine.classifyWaterStatus(45f, thresholds))
        assertEquals(WaterLevelStatus.HIGH, TankCalibrationEngine.classifyWaterStatus(72f, thresholds))
        assertEquals(WaterLevelStatus.FULL, TankCalibrationEngine.classifyWaterStatus(92f, thresholds))
    }

    @Test
    fun `demo simulator enforces autonomous pump start, max level cutoff, sensor fault lock, and stale test`() {
        val sim = ShipTankSimulator()
        val thresholds = TankThresholds()
        val calibration = TankCalibration()

        // Force low level -> AUTO mode should turn pump ON (relayPinLow = true)
        sim.forceLevel(15f)
        val lowPayload = sim.step(1f, 5000f, thresholds, calibration)
        assertNotNull(lowPayload)
        assertTrue(lowPayload!!.pumpOn)
        assertEquals(true, lowPayload.relayPinLow)

        // Force above max protection -> pump must turn OFF automatically
        sim.forceLevel(96f)
        val fullPayload = sim.step(1f, 5000f, thresholds, calibration)
        assertNotNull(fullPayload)
        assertFalse(fullPayload!!.pumpOn)

        // Sensor fault -> pump must lock OFF
        sim.setMode(OperatingMode.MANUAL)
        sim.forceLevel(40f)
        sim.setPump(true)
        sim.toggleSensorFault(true)
        val faultPayload = sim.step(1f, 5000f, thresholds, calibration)
        assertNotNull(faultPayload)
        assertTrue(faultPayload!!.sensorFault)
        assertFalse(faultPayload.pumpOn)

        // Stale freeze -> stops returning packets
        sim.toggleSensorFault(false)
        sim.setStaleFreeze(true)
        assertNull(sim.step(1f, 5000f, thresholds, calibration))
    }
}

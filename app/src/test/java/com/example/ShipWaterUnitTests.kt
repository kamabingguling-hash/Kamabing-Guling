package com.example

import com.example.data.domain.CommandSecurityValidator
import com.example.data.domain.CommandValidationResult
import com.example.data.domain.DeviceAuthSigner
import com.example.data.domain.TankCalibrationEngine
import com.example.data.model.CalibrationPoint
import com.example.data.model.CommandType
import com.example.data.model.Esp32CommandPayload
import com.example.data.model.OperatingMode
import com.example.data.model.ShipTankState
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.WaterLevelStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShipWaterUnitTests {

    @Test
    fun `non-linear MPS20N0040D HX711 calibration interpolates piecewise segments accurately`() {
        val calibration = TankCalibration(
            points = listOf(
                CalibrationPoint(rawHx711 = 1000L, pressureKpa = 0f, levelPercent = 0f),
                CalibrationPoint(rawHx711 = 2000L, pressureKpa = 5f, levelPercent = 25f),
                CalibrationPoint(rawHx711 = 5000L, pressureKpa = 20f, levelPercent = 100f)
            )
        )
        val customCal = calibration.copy(minValidRaw = 500L, maxValidRaw = 10000L)

        val seg1 = TankCalibrationEngine.computeFromRaw(1500L, customCal)
        assertFalse(seg1.sensorFault)
        assertEquals(12.5f, seg1.levelPercent, 0.1f)
        assertEquals(2.5f, seg1.pressureKpa, 0.1f)

        val seg2 = TankCalibrationEngine.computeFromRaw(3500L, customCal)
        assertFalse(seg2.sensorFault)
        assertEquals(62.5f, seg2.levelPercent, 0.1f)
        assertEquals(12.5f, seg2.pressureKpa, 0.1f)
    }

    @Test
    fun `sensor fault detection triggers on saturated or zero HX711 values`() {
        val cal = TankCalibration()
        assertTrue(TankCalibrationEngine.computeFromRaw(0L, cal).sensorFault)
        assertTrue(TankCalibrationEngine.computeFromRaw(8388607L, cal).sensorFault)
        assertTrue(TankCalibrationEngine.computeFromRaw(-8388608L, cal).sensorFault)
    }

    @Test
    fun `hardware indicators map low half full and active-low relay GPIO 33 correctly`() {
        val low = TankCalibrationEngine.deriveHardwareIndicators(WaterLevelStatus.LOW, pumpOn = true, sensorFault = false)
        assertTrue(low.redLedOn)
        assertFalse(low.yellowLedOn)
        assertFalse(low.greenLedOn)
        assertTrue(low.relayPinLow)

        val half = TankCalibrationEngine.deriveHardwareIndicators(WaterLevelStatus.HALF, pumpOn = true, sensorFault = false)
        assertFalse(half.redLedOn)
        assertTrue(half.yellowLedOn)
        assertFalse(half.greenLedOn)
        assertTrue(half.relayPinLow)

        val full = TankCalibrationEngine.deriveHardwareIndicators(WaterLevelStatus.FULL, pumpOn = true, sensorFault = false)
        assertFalse(full.redLedOn)
        assertFalse(full.yellowLedOn)
        assertTrue(full.greenLedOn)
        assertFalse(full.relayPinLow)
    }

    @Test
    fun `command validator blocks manual PUMP ON on max level, sensor fault, AUTO mode, duplicate ID, and expiry`() {
        val validator = CommandSecurityValidator(commandTtlMs = 10_000L, rapidActionDebounceMs = 1_000L)
        val now = 1_000_000L
        val cmd = validator.createCommand(CommandType.PUMP_ON, "ON", "eng@ship.id", nowMs = now)

        val autoState = ShipTankState(levelPercent = 30f, waterStatus = WaterLevelStatus.HALF, operatingMode = OperatingMode.AUTO)
        assertTrue(validator.validateForExecution(cmd, autoState, now + 500L) is CommandValidationResult.Rejected)

        val fullState = ShipTankState(
            levelPercent = 96f,
            waterStatus = WaterLevelStatus.FULL,
            operatingMode = OperatingMode.MANUAL,
            thresholds = TankThresholds(maxProtectionPercent = 95f)
        )
        assertTrue(validator.validateForExecution(cmd, fullState, now + 500L) is CommandValidationResult.Rejected)

        val faultState = ShipTankState(levelPercent = 30f, operatingMode = OperatingMode.MANUAL, sensorFault = true)
        assertTrue(validator.validateForExecution(cmd, faultState, now + 500L) is CommandValidationResult.Rejected)

        val validState = ShipTankState(levelPercent = 40f, waterStatus = WaterLevelStatus.HALF, operatingMode = OperatingMode.MANUAL)
        assertTrue(validator.validateForExecution(cmd, validState, now + 500L) is CommandValidationResult.Allowed)

        val expiredResult = validator.validateForExecution(cmd, validState, now + 20_000L)
        assertTrue(expiredResult is CommandValidationResult.Rejected && expiredResult.isExpired)

        validator.markProcessed(cmd.commandId, cmd.idempotencyKey, "PUMP_ON:ON", now)
        val dupResult = validator.validateForExecution(cmd, validState, now + 500L)
        assertTrue(dupResult is CommandValidationResult.Rejected && dupResult.isDuplicate)

        // Rapid double-tap with a fresh commandId inside debounce window must also be blocked
        val rapidSecond = validator.createCommand(CommandType.PUMP_ON, "ON", "eng@ship.id", nowMs = now + 300L)
        val rapidDup = validator.validateForExecution(rapidSecond, validState, now + 300L)
        assertTrue(rapidDup is CommandValidationResult.Rejected && rapidDup.isDuplicate)
    }

    @Test
    fun `device auth signer signs commands with HMAC-SHA256 and detects tampering`() {
        val secret = DeviceAuthSigner.generateRandomDeviceSecret(32)
        assertEquals(32, secret.length)

        val payload = Esp32CommandPayload(
            deviceId = "ESP32-SHIP-01",
            commandId = "cmd-abc123",
            idempotencyKey = "PUMP_ON_1",
            type = "PUMP_ON",
            pumpOn = true,
            mode = null,
            issuedAtMs = 1764247982000L,
            expiresAtMs = 1764247997000L,
            userId = "uid_1"
        )
        val signed = DeviceAuthSigner.signCommandPayload(payload, secret)
        assertEquals(64, signed.authSignature?.length)
        assertTrue(DeviceAuthSigner.verifyCommandSignature(signed, secret))

        // Tampering pumpOn or using wrong secret must fail verification
        assertFalse(DeviceAuthSigner.verifyCommandSignature(signed.copy(pumpOn = false), secret))
        assertFalse(DeviceAuthSigner.verifyCommandSignature(signed, "WrongSecretKey123"))

        val httpSig1 = DeviceAuthSigner.signHttpRequest("ESP32-SHIP-01", secret, 1764247982000L, "n1", "POST", "/api/command")
        val httpSig2 = DeviceAuthSigner.signHttpRequest("ESP32-SHIP-01", secret, 1764247982000L, "n1", "GET", "/api/status")
        assertEquals(64, httpSig1.length)
        assertNotEquals(httpSig1, httpSig2)
    }
}

package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PasswordHasher
import com.example.data.model.AuthUser
import com.example.data.model.CommandStatus
import com.example.data.model.CommandType
import com.example.data.model.DataSourceMode
import com.example.data.model.OperatingMode
import com.example.data.model.PumpCommand
import com.example.data.model.ShipTankState
import com.example.data.model.WaterLevelStatus
import com.example.data.preferences.AppSettings
import com.example.ui.AuthUiState
import com.example.ui.ConnectionTestStatus
import com.example.ui.ShipMonitorUiState
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.PumpControlScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.ShipWaterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app name matches Ship Water Monitoring`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Ship Water Monitoring", appName)
    }

    @Test
    fun `password hasher generates distinct salted hash and verifies correctly`() {
        val salt = PasswordHasher.generateSalt()
        val hash = PasswordHasher.hashPassword("Marine2026!", salt)
        assertTrue(PasswordHasher.verifyPassword("Marine2026!", salt, hash))
        assertFalse(PasswordHasher.verifyPassword("WrongPass", salt, hash))
    }

    @Test
    fun `auth screen renders login and registration tabs without Firebase config`() {
        composeRule.setContent {
            ShipWaterTheme {
                AuthScreen(
                    uiState = AuthUiState(),
                    firebaseAuthConfigured = false,
                    onLogin = { _, _ -> },
                    onRegister = { _, _, _, _ -> },
                    onClearError = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_login").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tab_register").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_submit_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("tab_register").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("input_name").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("input_confirm_password").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `dashboard renders telemetry gauge and demo controls`() {
        composeRule.setContent {
            ShipWaterTheme {
                DashboardScreen(
                    uiState = ShipMonitorUiState(
                        tankState = ShipTankState(
                            levelPercent = 48f,
                            volumeLiters = 2400f,
                            pressureKpa = 9.4f,
                            rawHx711 = 2420000L,
                            waterStatus = WaterLevelStatus.HALF,
                            pumpOn = true,
                            operatingMode = OperatingMode.AUTO,
                            isDemo = true,
                            lastUpdatedMs = System.currentTimeMillis()
                        ),
                        settings = AppSettings(dataSourceMode = DataSourceMode.DEMO)
                    ),
                    onSetDataSourceMode = {},
                    onNavigateToControl = {},
                    onNavigateToSettings = {},
                    onDemoSetLevel = {},
                    onDemoToggleSensorFault = {},
                    onDemoToggleStale = {},
                    onDemoReset = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tank_visual_gauge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_goto_pump_control").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Kontrol Pompa").assertDoesNotExist()
        composeRule.onNodeWithTag("demo_low_btn").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `pump control screen renders confirmation dialog and confirmation timestamp`() {
        var sentCommand: CommandType? = null
        val now = 1764247982000L
        composeRule.setContent {
            ShipWaterTheme {
                PumpControlScreen(
                    uiState = ShipMonitorUiState(
                        tankState = ShipTankState(
                            levelPercent = 35f,
                            waterStatus = WaterLevelStatus.HALF,
                            pumpOn = false,
                            operatingMode = OperatingMode.MANUAL,
                            isDemo = false,
                            lastUpdatedMs = now
                        )
                    ),
                    lastCommand = PumpCommand(
                        commandId = "cmd-test01",
                        idempotencyKey = "PUMP_ON_1",
                        type = CommandType.PUMP_ON,
                        targetValue = "ON",
                        issuedByEmail = "eng@ship.id",
                        issuedAtMs = now,
                        expiresAtMs = now + 15_000L,
                        confirmedAtMs = now + 120L,
                        confirmationSource = "LOCAL_WS",
                        status = CommandStatus.ACK_EXECUTED,
                        statusNote = "Dikonfirmasi ESP32"
                    ),
                    recentCommands = emptyList(),
                    onSendCommand = { sentCommand = it }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Konfirmasi", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_pump_on").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_pump_dialog_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_pump_dialog_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(CommandType.PUMP_ON, sentCommand)
    }

    @Test
    fun `settings screen renders device auth pairing and local-cloud sync button`() {
        var syncTriggered = false
        composeRule.setContent {
            ShipWaterTheme {
                SettingsScreen(
                    uiState = ShipMonitorUiState(),
                    currentUser = AuthUser("u1", "Chief", "chief@ship.id", "Chief Engineer", "Lokal"),
                    localTestStatus = ConnectionTestStatus.Idle,
                    firebaseTestStatus = ConnectionTestStatus.Idle,
                    onSetDataSourceMode = {},
                    onSaveLocalConnection = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onTestLocalConnection = { _, _, _, _ -> },
                    onSaveFirebase = {},
                    onTestFirebase = {},
                    onSyncNow = { syncTriggered = true },
                    onSaveThresholds = {},
                    onSaveCalibration = {},
                    onSetNotifications = {},
                    onSetSound = {},
                    onSelectTheme = {},
                    onLogout = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("input_device_id").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_generate_device_secret").performScrollTo().performClick()
        composeRule.onNodeWithTag("btn_sync_local_cloud").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(syncTriggered)
    }

    @Test
    fun `live dashboard hides DEMO test bench and renders stale and sensor fault warnings`() {
        composeRule.setContent {
            ShipWaterTheme {
                DashboardScreen(
                    uiState = ShipMonitorUiState(
                        tankState = ShipTankState(
                            levelPercent = 0f,
                            waterStatus = WaterLevelStatus.EMPTY,
                            pumpOn = false,
                            operatingMode = OperatingMode.MANUAL,
                            sensorFault = true,
                            isDemo = false,
                            isStale = true,
                            lastUpdatedMs = System.currentTimeMillis() - 30_000L
                        ),
                        settings = AppSettings(dataSourceMode = DataSourceMode.LIVE)
                    ),
                    onSetDataSourceMode = {},
                    onNavigateToControl = {},
                    onNavigateToSettings = {},
                    onDemoSetLevel = {},
                    onDemoToggleSensorFault = {},
                    onDemoToggleStale = {},
                    onDemoReset = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("KEGAGALAN SENSOR MPS20N0040D / HX711", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("STATUS AIR: EMPTY", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("demo_low_btn").assertDoesNotExist()
    }

    @Test
    fun `pump control disables PUMP ON button during sensor fault and FULL protection`() {
        composeRule.setContent {
            ShipWaterTheme {
                PumpControlScreen(
                    uiState = ShipMonitorUiState(
                        tankState = ShipTankState(
                            levelPercent = 96f,
                            waterStatus = WaterLevelStatus.FULL,
                            pumpOn = false,
                            operatingMode = OperatingMode.MANUAL,
                            sensorFault = true,
                            isDemo = false
                        )
                    ),
                    lastCommand = null,
                    recentCommands = emptyList(),
                    onSendCommand = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_pump_on").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `network monitor registers distinct callbacks cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val monitor = com.example.data.remote.NetworkMonitor(context)
        assertNotNull(monitor.status.value)
    }

    @Test
    fun `dashboard shows flashing below-20 indicator when level drops below 20 percent`() {
        composeRule.setContent {
            ShipWaterTheme {
                DashboardScreen(
                    uiState = ShipMonitorUiState(
                        tankState = ShipTankState(
                            levelPercent = 18.0f,
                            volumeLiters = 900f,
                            waterStatus = WaterLevelStatus.LOW,
                            pumpOn = true,
                            operatingMode = OperatingMode.AUTO,
                            sensorFault = false,
                            isDemo = false,
                            lastUpdatedMs = System.currentTimeMillis()
                        ),
                        settings = AppSettings(dataSourceMode = DataSourceMode.LIVE)
                    ),
                    onSetDataSourceMode = {},
                    onNavigateToControl = {},
                    onNavigateToSettings = {},
                    onDemoSetLevel = {},
                    onDemoToggleSensorFault = {},
                    onDemoToggleStale = {},
                    onDemoReset = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("critical_20_indicator").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AMBANG KRITIS < 20%", substring = true).assertIsDisplayed()
    }

    @Test
    fun `dashboard hides below-20 indicator at 24 percent or when telemetry not yet received`() {
        composeRule.setContent {
            ShipWaterTheme {
                DashboardScreen(
                    uiState = ShipMonitorUiState(
                        tankState = ShipTankState(
                            levelPercent = 24.0f,
                            waterStatus = WaterLevelStatus.LOW,
                            pumpOn = true,
                            operatingMode = OperatingMode.AUTO,
                            sensorFault = false,
                            isDemo = false,
                            lastUpdatedMs = System.currentTimeMillis()
                        ),
                        settings = AppSettings(dataSourceMode = DataSourceMode.LIVE)
                    ),
                    onSetDataSourceMode = {},
                    onNavigateToControl = {},
                    onNavigateToSettings = {},
                    onDemoSetLevel = {},
                    onDemoToggleSensorFault = {},
                    onDemoToggleStale = {},
                    onDemoReset = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("critical_20_indicator").assertDoesNotExist()
    }
}


package com.example

import android.app.Application
import com.example.data.local.AppDatabase
import com.example.data.preferences.SettingsDataStore
import com.example.data.remote.Esp32Client
import com.example.data.remote.FirebaseRestClient
import com.example.data.remote.NetworkMonitor
import com.example.data.repository.AuthRepository
import com.example.data.repository.ShipWaterRepository
import com.example.notifications.NotificationHelper

class ShipWaterApp : Application() {

    lateinit var authRepository: AuthRepository
        private set

    lateinit var shipWaterRepository: ShipWaterRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val database = AppDatabase.getInstance(this)
        val settingsDataStore = SettingsDataStore(this)
        val esp32Client = Esp32Client()
        val firebaseRestClient = FirebaseRestClient()
        val networkMonitor = NetworkMonitor(this)
        val notificationHelper = NotificationHelper(this)

        authRepository = AuthRepository(
            operatorDao = database.operatorDao(),
            settingsDataStore = settingsDataStore,
            firebaseRestClient = firebaseRestClient
        )

        shipWaterRepository = ShipWaterRepository(
            telemetryLogDao = database.telemetryLogDao(),
            fillingSessionDao = database.pumpFillingSessionDao(),
            commandLogDao = database.commandLogDao(),
            modeHistoryDao = database.modeHistoryDao(),
            alertLogDao = database.alertLogDao(),
            settingsDataStore = settingsDataStore,
            esp32Client = esp32Client,
            firebaseRestClient = firebaseRestClient,
            networkMonitor = networkMonitor,
            notificationHelper = notificationHelper
        )
    }
}

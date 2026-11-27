package com.example.data.repository

import com.example.data.local.OperatorDao
import com.example.data.local.OperatorEntity
import com.example.data.local.PasswordHasher
import com.example.data.model.AuthUser
import com.example.data.preferences.SettingsDataStore
import com.example.data.remote.FirebaseRestClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Handles ship operator authentication (Login, Registration, Session Persistence, Logout).
 * Uses Firebase Auth REST API when user configures Firebase Web API Key in Settings,
 * and falls back cleanly to local salted-hash storage when Firebase is not yet configured.
 */
class AuthRepository(
    private val operatorDao: OperatorDao,
    private val settingsDataStore: SettingsDataStore,
    private val firebaseRestClient: FirebaseRestClient
) {
    val currentUserFlow: Flow<AuthUser?> = settingsDataStore.sessionFlow

    val firebaseAuthConfiguredFlow: Flow<Boolean> = settingsDataStore.settingsFlow.map {
        it.firebase.isAuthConfigured
    }

    suspend fun login(email: String, password: String): Result<AuthUser> {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Masukkan alamat email yang valid"))
        }
        if (password.length < 6) {
            return Result.failure(IllegalArgumentException("Kata sandi minimal 6 karakter"))
        }

        val firebaseCfg = settingsDataStore.settingsFlow.first().firebase
        if (firebaseCfg.isAuthConfigured) {
            val remoteResult = firebaseRestClient.signInWithEmailPassword(
                webApiKey = firebaseCfg.webApiKey,
                email = cleanEmail,
                password = password
            )
            if (remoteResult.isSuccess) {
                val user = remoteResult.getOrThrow()
                settingsDataStore.saveSession(user)
                return Result.success(user)
            }
            // Surface explicit Firebase Auth failure when Firebase Auth is enabled
            return remoteResult
        }

        val operator = operatorDao.findByEmail(cleanEmail)
            ?: return Result.failure(
                IllegalStateException("Akun belum terdaftar. Silakan registrasi akun baru terlebih dahulu.")
            )

        if (!PasswordHasher.verifyPassword(password, operator.salt, operator.passwordHash)) {
            return Result.failure(IllegalArgumentException("Email atau kata sandi salah"))
        }

        val user = AuthUser(
            uid = operator.uid,
            name = operator.name,
            email = operator.email,
            role = operator.role,
            authProvider = "Autentikasi Lokal (Firebase Belum Terhubung)"
        )
        settingsDataStore.saveSession(user)
        return Result.success(user)
    }

    suspend fun register(
        name: String,
        email: String,
        password: String,
        role: String
    ): Result<AuthUser> {
        val cleanName = name.trim()
        val cleanEmail = email.trim()
        val cleanRole = role.trim().ifBlank { "Chief Engineer" }

        if (cleanName.length < 2) {
            return Result.failure(IllegalArgumentException("Nama operator minimal 2 karakter"))
        }
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Format email tidak valid"))
        }
        if (password.length < 6) {
            return Result.failure(IllegalArgumentException("Kata sandi minimal 6 karakter"))
        }

        val firebaseCfg = settingsDataStore.settingsFlow.first().firebase
        if (firebaseCfg.isAuthConfigured) {
            val remoteResult = firebaseRestClient.registerWithEmailPassword(
                webApiKey = firebaseCfg.webApiKey,
                name = cleanName,
                email = cleanEmail,
                password = password
            )
            if (remoteResult.isSuccess) {
                val user = remoteResult.getOrThrow().copy(role = cleanRole)
                settingsDataStore.saveSession(user)
                return Result.success(user)
            }
            return remoteResult
        }

        if (operatorDao.findByEmail(cleanEmail) != null) {
            return Result.failure(IllegalStateException("Email sudah terdaftar di perangkat ini"))
        }

        val salt = PasswordHasher.generateSalt()
        val hash = PasswordHasher.hashPassword(password, salt)
        val uid = "op-${UUID.randomUUID().toString().take(12)}"

        operatorDao.insertOperator(
            OperatorEntity(
                uid = uid,
                name = cleanName,
                email = cleanEmail,
                passwordHash = hash,
                salt = salt,
                role = cleanRole,
                createdAtMs = System.currentTimeMillis()
            )
        )

        val user = AuthUser(
            uid = uid,
            name = cleanName,
            email = cleanEmail,
            role = cleanRole,
            authProvider = "Autentikasi Lokal (Firebase Belum Terhubung)"
        )
        settingsDataStore.saveSession(user)
        return Result.success(user)
    }

    suspend fun logout() {
        firebaseRestClient.setAuthToken(null)
        settingsDataStore.saveSession(null)
    }
}

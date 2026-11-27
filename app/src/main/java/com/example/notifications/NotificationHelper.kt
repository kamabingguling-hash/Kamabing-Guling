package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.AlertSeverity

class NotificationHelper(private val context: Context) {

    companion object {
        const val CHANNEL_CRITICAL_ALERTS = "channel_critical_tank_alerts"
        const val CHANNEL_SYSTEM_EVENTS = "channel_pump_events"
    }

    init {
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val criticalChannel = NotificationChannel(
                CHANNEL_CRITICAL_ALERTS,
                context.getString(R.string.notification_channel_critical_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notification_channel_critical_desc)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 350, 150, 350, 150, 500)
                setSound(alarmSound, audioAttributes)
            }

            val systemChannel = NotificationChannel(
                CHANNEL_SYSTEM_EVENTS,
                context.getString(R.string.notification_channel_system_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notification_channel_system_desc)
            }

            manager.createNotificationChannel(criticalChannel)
            manager.createNotificationChannel(systemChannel)
        }
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showTankAlertNotification(
        notificationId: Int,
        title: String,
        message: String,
        severity: AlertSeverity,
        playSound: Boolean
    ) {
        if (!hasNotificationPermission()) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = when (severity) {
            AlertSeverity.CRITICAL_LOW,
            AlertSeverity.CRITICAL_HIGH,
            AlertSeverity.SENSOR_FAULT,
            AlertSeverity.CONNECTION_LOST -> CHANNEL_CRITICAL_ALERTS
            AlertSeverity.WARNING,
            AlertSeverity.INFO -> CHANNEL_SYSTEM_EVENTS
        }

        val priority = when (severity) {
            AlertSeverity.CRITICAL_LOW,
            AlertSeverity.CRITICAL_HIGH,
            AlertSeverity.SENSOR_FAULT,
            AlertSeverity.CONNECTION_LOST -> NotificationCompat.PRIORITY_HIGH
            else -> NotificationCompat.PRIORITY_DEFAULT
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification_tank)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(priority)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (!playSound) {
            builder.setSilent(true)
        }

        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked at runtime
        }
    }
}

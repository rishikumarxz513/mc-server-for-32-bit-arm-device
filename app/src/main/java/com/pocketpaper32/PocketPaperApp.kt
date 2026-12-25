package com.pocketpaper32

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.pocketpaper32.data.repository.ServerRepository
import com.pocketpaper32.service.ServerService

class PocketPaperApp : Application() {

    val repository: ServerRepository by lazy {
        ServerRepository(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        createServerNotificationChannel()
    }

    private fun createServerNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ServerService.NOTIFICATION_CHANNEL_ID,
                "PaperMC Server Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent status and live RAM usage while a PaperMC server is running"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }
}

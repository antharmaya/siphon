package com.antharmaya.siphon

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.antharmaya.siphon.data.SiphonRepository

class SiphonApp : Application() {
    lateinit var repository: SiphonRepository
        private set

    override fun onCreate() {
        super.onCreate()
        createChannels()
        repository = SiphonRepository(this)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    "Active downloads",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_COMPLETE,
                    "Completed downloads",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    companion object {
        const val CHANNEL_PROGRESS = "siphon_downloads"
        const val CHANNEL_COMPLETE = "siphon_complete"
    }
}

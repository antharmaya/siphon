package com.antharmaya.siphon

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.video.VideoFrameDecoder
import com.antharmaya.siphon.data.SiphonRepository
import com.antharmaya.siphon.engine.WhyClosed
import com.antharmaya.siphon.engine.guarded
import okhttp3.OkHttpClient

class SiphonApp : Application() {
    lateinit var repository: SiphonRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val why = WhyClosed(this).also { it.listen() }
        createChannels()
        repository = SiphonRepository(this, why)
        // Named here rather than found by reflection, so a shrunken release build keeps them.
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx).components {
                add(OkHttpNetworkFetcherFactory(callFactory = { OkHttpClient().guarded() }))
                add(VideoFrameDecoder.Factory())
            }.build()
        }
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
